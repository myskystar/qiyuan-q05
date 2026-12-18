package com.qiyuanq05.cube.ai;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.qiyuanq05.cube.ToolboxAccessibilityService;
import com.qiyuanq05.cube.ToolboxPrefs;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Central AI Car Control orchestrator.
 * Connects Steering-Wheel Voice Key (KEYCODE_VOICE_ASSIST 231), Custom Wake-Word Listener, and Manual UI
 * to AudioRecord VAD -> OpenAI-compatible ASR -> Local Offline Fast-Path / DeepSeek Tool Calling ->
 * Q05 VHAL + Native Intents + Accessibility UI Agent -> Voice TTS + Transient HUD.
 */
public final class AiAgentController {

    private static final int MAX_TOOL_ROUNDS = 12;

    private static volatile AiAgentController sInstance;

    private final Context appContext;
    private final ToolboxPrefs prefs;
    private final CarControlTools tools;
    private final AiAudioRecorder recorder;
    private final AiVoiceSpeaker speaker;
    private final AiHudOverlay hud;
    private final AiWakeWordEngine wakeWordEngine;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private final AtomicInteger sessionSeq = new AtomicInteger(0);
    private final AtomicBoolean processing = new AtomicBoolean(false);
    private final AtomicBoolean wakePausedForRec = new AtomicBoolean(false);
    private final AtomicBoolean wakePausedForTts = new AtomicBoolean(false);
    private volatile boolean voiceKeyYieldedForPress = false;

    private AiAgentController(Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = new ToolboxPrefs(this.appContext);
        this.tools = new CarControlTools(this.appContext);
        this.recorder = new AiAudioRecorder();
        this.speaker = new AiVoiceSpeaker(this.appContext);
        this.hud = new AiHudOverlay(this.appContext);
        this.wakeWordEngine = new AiWakeWordEngine(this.appContext, this.prefs, new AiWakeWordEngine.WakeCallback() {
            @Override
            public void onWakeWordDetected(String wakeWord, String trailingCommand) {
                handleWakeWordTriggered(wakeWord, trailingCommand);
            }
        });
        this.speaker.setSpeakingListener(new AiVoiceSpeaker.SpeakingListener() {
            @Override
            public void onSpeakingStateChanged(boolean speaking) {
                if (speaking) {
                    if (wakePausedForTts.compareAndSet(false, true)) {
                        wakeWordEngine.pauseForPriority();
                    }
                } else {
                    if (wakePausedForTts.compareAndSet(true, false)) {
                        wakeWordEngine.resumeFromPriority();
                    }
                }
            }
        });
        this.hud.setActionListener(new AiHudOverlay.OnActionListener() {
            @Override
            public void onHudTapped() {
                if (recorder.isRecording()) {
                    recorder.stopAndCommit();
                } else if (processing.get()) {
                    cancelCurrentSession();
                } else {
                    hud.hideHud();
                }
            }
        });
    }

    public static AiAgentController getInstance(Context context) {
        if (sInstance == null) {
            synchronized (AiAgentController.class) {
                if (sInstance == null) {
                    sInstance = new AiAgentController(context);
                }
            }
        }
        return sInstance;
    }

    public CarControlTools getTools() {
        return tools;
    }

    public String getWakeWordStatus() {
        return wakeWordEngine.getStatusText();
    }

    public void syncWakeWordListening() {
        wakeWordEngine.syncState();
    }

    public void onScreenStateChanged(boolean interactive) {
        wakeWordEngine.onScreenStateChanged(interactive);
    }

    public void onAccessibilityReady() {
        syncWakeWordListening();
        // Warm up CarService/VHAL connection in background so first Sport Mode / RPM / Coolant query is instant
        executor.execute(new Runnable() {
            @Override
            public void run() {
                tools.getVhal().ensureConnected();
                ToolboxAccessibilityService.notifyUiGlobal();
            }
        });
    }

    public void shutdown() {
        cancelCurrentSession();
        wakeWordEngine.shutdown();
        hud.destroy();
        speaker.shutdown();
    }

    // ---- Steering-Wheel Voice Key (KEYCODE_VOICE_ASSIST = 231) Handling ----

    public boolean handleVoiceKeyDown(int repeatCount) {
        if (!prefs.isAiEnabled() || !prefs.isVoiceKeyTakeoverEnabled()) {
            voiceKeyYieldedForPress = false;
            return false;
        }
        if (prefs.isPhoneLinkVoiceYieldEnabled()
                && PhoneLinkMonitor.isPhoneLinkConnected(ToolboxAccessibilityService.getInstance(), true)) {
            voiceKeyYieldedForPress = true;
            return false;
        }
        voiceKeyYieldedForPress = false;
        return true;
    }

    public boolean handleVoiceKeyUp() {
        if (voiceKeyYieldedForPress) {
            voiceKeyYieldedForPress = false;
            return false;
        }
        if (!prefs.isAiEnabled() || !prefs.isVoiceKeyTakeoverEnabled()) {
            return false;
        }
        if (prefs.isPhoneLinkVoiceYieldEnabled()
                && PhoneLinkMonitor.isPhoneLinkConnected(ToolboxAccessibilityService.getInstance(), true)) {
            return false;
        }
        toggleVoiceListening();
        return true;
    }

    // ---- Custom Wake-Word Callback (One-Shot & Two-Step) ----

    private void handleWakeWordTriggered(final String wakeWord, final String trailingCommand) {
        if (!prefs.isAiEnabled() || !prefs.isWakeWordEnabled()) return;
        if (recorder.isRecording() || processing.get()) return;

        prefs.addLog("[AI唤醒] 命中唤醒词「" + wakeWord + "」"
                + (trailingCommand.isEmpty() ? " -> 进入聆听" : (" -> 直达指令: " + trailingCommand)));

        if (!trailingCommand.isEmpty()) {
            // One-Shot: user said "你好启源切运动模式" in one breath -> execute immediately!
            speaker.playListenStartCue();
            executeTextCommand(trailingCommand, true);
        } else {
            // Two-Step: user said "你好启源" -> release wake mic & start full 12s command recording
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    startVoiceListeningInternal("「" + wakeWord + "」已唤醒，请说指令（说完自动识别）");
                }
            });
        }
    }

    private void pauseWakeForRecorder() {
        if (wakePausedForRec.compareAndSet(false, true)) {
            wakeWordEngine.pauseForPriority();
        }
    }

    private void releaseWakeForRecorder() {
        if (wakePausedForRec.compareAndSet(true, false)) {
            wakeWordEngine.resumeFromPriority();
        }
    }

    // ---- Voice Capture -> ASR -> Command Execution ----

    public void toggleVoiceListening() {
        if (!prefs.isAiEnabled()) {
            hud.showResult("智慧启源未启用", "请在「智慧启源」页面开启 AI 语音控车服务", true, 3_500L);
            return;
        }
        if (recorder.isRecording()) {
            recorder.stopAndCommit();
            return;
        }
        if (processing.get()) {
            cancelCurrentSession();
            return;
        }
        startVoiceListeningInternal("请说出指令（例如：切换运动模式、查询转速水温、空调设为 23 度）");
    }

    private void startVoiceListeningInternal(String promptHint) {
        final int mySeq = sessionSeq.incrementAndGet();
        speaker.stopSpeaking();
        pauseWakeForRecorder();
        speaker.playListenStartCue();
        hud.showListening(promptHint);

        boolean started = recorder.start(new AiAudioRecorder.RecordCallback() {
            @Override
            public void onAudioLevel(float normalizedLevel) {
                if (sessionSeq.get() == mySeq) {
                    hud.updateAudioLevel(normalizedLevel);
                }
            }

            @Override
            public void onFinished(final byte[] wavBytes, long durationMs, boolean speechDetected) {
                releaseWakeForRecorder();
                if (sessionSeq.get() != mySeq) return;
                if (!speechDetected && durationMs >= 4_500L) {
                    hud.showResult("未检测到有效语音", "请通过唤醒词或方向盘语音键重新发起", true, 3_200L);
                    speaker.playErrorCue();
                    return;
                }
                hud.showThinking("音频 " + (durationMs / 1000.0) + "s", "正在进行语音识别...");
                executor.execute(new Runnable() {
                    @Override
                    public void run() {
                        if (sessionSeq.get() != mySeq) return;
                        AiAsrClient.AsrResult asr = AiAsrClient.transcribeWav(
                                prefs.getDeepSeekApiKey(),
                                wavBytes);
                        if (sessionSeq.get() != mySeq) return;
                        if (!asr.ok) {
                            prefs.recordAiInteraction("语音识别请求", asr.error, false, "语音识别");
                            hud.showResult("语音识别失败", asr.error, true, 5_000L);
                            speaker.playErrorCue();
                            ToolboxAccessibilityService.notifyUiGlobal();
                            return;
                        }
                        runCommandPipeline(mySeq, asr.text, true);
                    }
                });
            }

            @Override
            public void onError(String error) {
                releaseWakeForRecorder();
                if (sessionSeq.get() != mySeq) return;
                prefs.recordAiInteraction("音频采集", error, false, "麦克风");
                hud.showResult("录音异常", error, true, 4_500L);
                speaker.playErrorCue();
                ToolboxAccessibilityService.notifyUiGlobal();
            }
        });

        if (!started) {
            releaseWakeForRecorder();
            hud.showResult("正在录音中", "请说完指令后稍等自动识别", false, 2_500L);
        }
    }

    public void executeTextCommand(final String text, final boolean speakReply) {
        if (text == null || text.trim().isEmpty()) return;
        final int mySeq = sessionSeq.incrementAndGet();
        recorder.cancel();
        releaseWakeForRecorder();
        speaker.stopSpeaking();
        final String clean = text.trim();
        hud.showThinking(clean, "正在处理指令...");

        executor.execute(new Runnable() {
            @Override
            public void run() {
                runCommandPipeline(mySeq, clean, speakReply);
            }
        });
    }

    public void cancelCurrentSession() {
        sessionSeq.incrementAndGet();
        recorder.cancel();
        releaseWakeForRecorder();
        speaker.stopSpeaking();
        processing.set(false);
        hud.hideHud();
    }

    // ---- Core Command Pipeline (Offline Fast-Path + DeepSeek Multi-Turn Tool Calling) ----

    private void runCommandPipeline(int mySeq, String userText, boolean speakReply) {
        processing.set(true);
        try {
            if (sessionSeq.get() != mySeq) return;

            // 1. Offline Voice Control fast-path (instant <150ms & works offline)
            if (prefs.isOfflineFastPathEnabled()) {
                LocalOfflineRuleEngine.MatchResult fast = LocalOfflineRuleEngine.match(userText);
                if (fast != null) {
                    hud.showThinking(userText, "离线语音指令执行中...");
                    String execRes = tools.executeTool(fast.toolName, fast.arguments);
                    boolean ok = execRes.startsWith("OK:");
                    String reply = execRes.startsWith("OK:") ? execRes.substring(3)
                            : (execRes.startsWith("FAIL:") ? execRes.substring(5) : execRes);
                    finishInteraction(mySeq, userText, reply, !ok, speakReply, "离线语音");
                    return;
                }
            }

            // 2. DeepSeek Tool Calling Loop
            String dsKey = prefs.getDeepSeekApiKey();
            if (dsKey.isEmpty()) {
                LocalOfflineRuleEngine.MatchResult fallback = LocalOfflineRuleEngine.match(userText);
                if (fallback != null) {
                    String execRes = tools.executeTool(fallback.toolName, fallback.arguments);
                    boolean ok = execRes.startsWith("OK:");
                    String reply = execRes.startsWith("OK:") ? execRes.substring(3)
                            : (execRes.startsWith("FAIL:") ? execRes.substring(5) : execRes);
                    finishInteraction(mySeq, userText, reply, !ok, speakReply, "离线语音");
                    return;
                }
                finishInteraction(mySeq, userText,
                        "请在「智慧启源」中配置 DeepSeek API 密钥（基础车辆控制支持离线语音执行）",
                        true, false, "未配置密钥");
                return;
            }

            hud.showThinking(userText, "智慧启源解析指令中...");
            String telemetry = tools.getVehicleContextSummary();
            String learnedCtx = CarSkillRepository.getInstance(appContext).buildCompactPromptContext(userText);
            JSONArray messages = new JSONArray();
            messages.put(new JSONObject()
                    .put("role", "system")
                    .put("content", buildSystemPrompt(telemetry, learnedCtx)));
            messages.put(new JSONObject()
                    .put("role", "user")
                    .put("content", userText));

            JSONArray toolDefs = tools.getToolDefinitionsJson();
            String finalReply = "";
            StringBuilder actionSummary = new StringBuilder();
            JSONArray uiTrace = new JSONArray();
            String traceAppPkg = "";

            for (int round = 0; round < MAX_TOOL_ROUNDS; round++) {
                if (sessionSeq.get() != mySeq) return;
                DeepSeekClient.ChatResponse resp = DeepSeekClient.sendChat(
                        dsKey,
                        prefs.getDeepSeekModel(),
                        prefs.getDeepSeekReasoningEffort(),
                        messages,
                        toolDefs);

                if (sessionSeq.get() != mySeq) return;
                if (!resp.ok) {
                    // Network error fallback: try local offline rule engine before giving up!
                    LocalOfflineRuleEngine.MatchResult offline = LocalOfflineRuleEngine.match(userText);
                    if (offline != null) {
                        String execRes = tools.executeTool(offline.toolName, offline.arguments);
                        boolean ok = execRes.startsWith("OK:");
                        String reply = (execRes.startsWith("OK:") ? execRes.substring(3) : execRes) + "（离线回退）";
                        finishInteraction(mySeq, userText, reply, !ok, speakReply, "离线回退");
                        return;
                    }
                    finishInteraction(mySeq, userText, resp.error, true, false, "云端服务异常");
                    return;
                }

                if (!resp.hasToolCalls()) {
                    finalReply = resp.content;
                    break;
                }

                // Append assistant message with tool_calls (preserving reasoning_content for thinking mode)
                messages.put(resp.rawAssistantMessage);

                // Execute all tool calls requested in this turn
                for (DeepSeekClient.ToolCall tc : resp.toolCalls) {
                    if (sessionSeq.get() != mySeq) return;
                    hud.showThinking(userText, "执行: " + describeToolShort(tc.name));
                    String result = tools.executeTool(tc.name, tc.argumentsJson);
                    String shortRes = result;
                    int scrIdx = result.indexOf("\n[最新屏幕]");
                    if (scrIdx > 0) shortRes = result.substring(0, scrIdx);
                    if (actionSummary.length() > 0) actionSummary.append("；");
                    actionSummary.append(shortRes.startsWith("OK:") ? shortRes.substring(3) : shortRes);

                    // Record successful UI steps for runtime self-learning
                    if (result.startsWith("OK:")) {
                        String capturedPkg = recordUiTraceStep(uiTrace, tc.name, tc.argumentsJson);
                        if (!capturedPkg.isEmpty()) traceAppPkg = capturedPkg;
                    }

                    JSONObject toolMsg = new JSONObject();
                    toolMsg.put("role", "tool");
                    toolMsg.put("tool_call_id", tc.id);
                    toolMsg.put("content", result);
                    messages.put(toolMsg);
                }
            }

            // Persist verified multi-step UI path automatically for instant reuse next time
            if (uiTrace.length() >= 2 && !traceAppPkg.isEmpty()) {
                CarSkillRepository.getInstance(appContext).recordVerifiedMacro(userText, traceAppPkg, uiTrace);
            }

            if (finalReply == null || finalReply.trim().isEmpty()) {
                finalReply = actionSummary.length() > 0 ? actionSummary.toString() : "指令已执行完成";
            }
            finishInteraction(mySeq, userText, finalReply.trim(), false, speakReply, "DeepSeek");
        } catch (Throwable t) {
            finishInteraction(mySeq, userText, "执行异常: " + t.getMessage(), true, false, "异常");
        } finally {
            processing.set(false);
        }
    }

    private void finishInteraction(int mySeq, String cmd, String reply, boolean isError, boolean speakReply, String tag) {
        if (sessionSeq.get() != mySeq) return;
        prefs.recordAiInteraction(cmd, reply, !isError, tag);
        hud.showResult("启源魔方 · " + tag, reply, isError, isError ? 5_500L : 4_800L);
        if (isError) {
            speaker.playErrorCue();
        } else if (speakReply) {
            speaker.speakAsync(reply, prefs);
        } else {
            speaker.playSuccessCue();
        }
        ToolboxAccessibilityService.notifyUiGlobal();
    }

    private String recordUiTraceStep(JSONArray trace, String toolName, String argsJson) {
        try {
            JSONObject a = (argsJson == null || argsJson.isEmpty()) ? new JSONObject() : new JSONObject(argsJson);
            if ("launch_app".equals(toolName)) {
                String appName = a.optString("app_name", "");
                String pkg = CarSkillRepository.getInstance(appContext).resolvePackageByLabel(appName);
                return pkg != null ? pkg : appName;
            }
            if ("click_node".equals(toolName)) {
                String text = a.optString("text", "").trim();
                if (!text.isEmpty()) trace.put(new JSONObject().put("op", "click").put("text", text));
            } else if ("tap_xy".equals(toolName)) {
                trace.put(new JSONObject().put("op", "tap").put("x", a.optInt("x")).put("y", a.optInt("y")));
            } else if ("input_text".equals(toolName)) {
                trace.put(new JSONObject().put("op", "input").put("value", a.optString("text", ""))
                        .put("submit", a.optBoolean("submit", true)));
            } else if ("scroll_screen".equals(toolName)) {
                trace.put(new JSONObject().put("op", "scroll").put("direction", a.optString("direction", "up")));
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private static String buildSystemPrompt(String telemetry, String learnedContext) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是运行在启源(Q05)车机上的全能AI控车智能体「智慧启源」。\n")
                .append("当前实时车况：").append(telemetry).append("\n");
        if (learnedContext != null && !learnedContext.isEmpty()) {
            sb.append(learnedContext);
        }
        sb.append("核心规则：\n")
                .append("1. 车机原生能力（动力模式：智能/增程/混动/纯电；驾驶风格：运动/经济/舒适/个性化；空调/内外循环、360、车窗/天窗、高德导航、媒体播放切歌、车况查询）必须优先直接调用原生车控工具。\n")
                .append("2. 切换动力模式（智能/增程/混动/纯电）与驾驶风格（运动/经济/舒适/个性化）在行车中完全安全，绝不拒绝或提醒停车。\n")
                .append("3. 操作第三方App（如网易云音乐搜歌播放、进「我的」播放「我喜欢的音乐/收藏」等）：\n")
                .append("   - 若上方已提供该应用的界面图谱或记住的快捷路径，优先直接用 run_action_sequence 一次连贯执行；\n")
                .append("   - 否则先 launch_app（已自动返回新屏幕），再用 click_node / input_text(submit=true) / scroll_screen 步步闭环直到真正开始播放；每次操作都会自动返回最新屏幕，无需重复调用 inspect_screen。\n")
                .append("4. 最终回复简洁自然（12~40字），适合驾驶中语音播报与HUD展示，不输出Markdown。");
        return sb.toString();
    }

    private static String describeToolShort(String name) {
        if (name == null) return "车控";
        switch (name) {
            case "set_drive_mode": return "切换驾驶风格";
            case "set_energy_mode": return "调节能源/保电";
            case "control_ac": return "控制空调";
            case "control_360_camera": return "控制360全景";
            case "control_navigation": return "高德导航";
            case "control_media": return "媒体与音量";
            case "control_vehicle_body": return "车窗/天窗/车身";
            case "get_vehicle_status": return "读取实时车况";
            case "launch_app": return "打开应用";
            case "phone_call": return "蓝牙电话";
            case "inspect_screen": return "识别当前屏幕";
            case "click_node": return "点击屏幕控件";
            case "tap_xy": return "点击坐标";
            case "input_text": return "输入并搜索";
            case "scroll_screen": return "滑动屏幕";
            case "press_back": return "返回上一页";
            case "go_home": return "回到桌面";
            case "get_learned_app_map": return "读取应用图谱";
            case "run_action_sequence": return "执行快捷操作流";
            default: return name;
        }
    }
}
