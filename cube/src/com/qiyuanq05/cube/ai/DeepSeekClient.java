package com.qiyuanq05.cube.ai;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java official DeepSeek API client (https://api.deepseek.com).
 * Supports:
 *   - GET /models (API Key validation & live available model discovery)
 *   - POST /chat/completions with official reasoning_effort (none/low/high/max),
 *     thinking toggle, multi-turn Function Calling, and reasoning_content preservation.
 */
public final class DeepSeekClient {

    public static final String OFFICIAL_BASE_URL = "https://api.deepseek.com";
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 35_000;

    public static final class ModelsResult {
        public final boolean ok;
        public final List<String> models;
        public final String error;

        public ModelsResult(boolean ok, List<String> models, String error) {
            this.ok = ok;
            this.models = models == null ? new ArrayList<String>() : models;
            this.error = error == null ? "" : error;
        }
    }

    public static final class ToolCall {
        public final String id;
        public final String name;
        public final String argumentsJson;

        public ToolCall(String id, String name, String argumentsJson) {
            this.id = id;
            this.name = name;
            this.argumentsJson = argumentsJson == null ? "{}" : argumentsJson;
        }
    }

    public static final class ChatResponse {
        public final boolean ok;
        public final String content;
        public final List<ToolCall> toolCalls;
        public final JSONObject rawAssistantMessage;
        public final String error;

        public ChatResponse(boolean ok, String content, List<ToolCall> toolCalls,
                            JSONObject rawAssistantMessage, String error) {
            this.ok = ok;
            this.content = content == null ? "" : content;
            this.toolCalls = toolCalls == null ? new ArrayList<ToolCall>() : toolCalls;
            this.rawAssistantMessage = rawAssistantMessage;
            this.error = error == null ? "" : error;
        }

        public boolean hasToolCalls() {
            return toolCalls != null && !toolCalls.isEmpty();
        }
    }

    private DeepSeekClient() {
    }

    /** Validates the API key via official GET https://api.deepseek.com/models and returns available models. */
    public static ModelsResult fetchAvailableModels(String apiKey) {
        String key = apiKey == null ? "" : apiKey.trim();
        if (key.isEmpty()) {
            return new ModelsResult(false, null, "请输入 DeepSeek API 密钥");
        }
        HttpURLConnection conn = null;
        try {
            URL url = new URL(OFFICIAL_BASE_URL + "/models");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(12_000);
            conn.setUseCaches(false);
            conn.setRequestProperty("Authorization", "Bearer " + key);
            conn.setRequestProperty("Accept", "application/json");

            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            String respText = readAllUtf8(is);
            if (code == 401 || code == 403) {
                return new ModelsResult(false, null, "API 密钥无效或无访问权限（HTTP " + code + "）");
            }
            if (code < 200 || code >= 300) {
                return new ModelsResult(false, null, "校验失败（HTTP " + code + "）：" + trimErr(respText));
            }
            JSONObject root = new JSONObject(respText);
            JSONArray data = root.optJSONArray("data");
            List<String> models = new ArrayList<String>();
            if (data != null) {
                for (int i = 0; i < data.length(); i++) {
                    JSONObject item = data.optJSONObject(i);
                    if (item == null) continue;
                    String id = item.optString("id", "").trim();
                    if (!id.isEmpty() && !models.contains(id)) {
                        models.add(id);
                    }
                }
            }
            if (models.isEmpty()) {
                models.add("deepseek-flash");
                models.add("deepseek-v4-pro");
            } else {
                Collections.sort(models, new Comparator<String>() {
                    @Override
                    public int compare(String a, String b) {
                        int pa = modelPriority(a);
                        int pb = modelPriority(b);
                        return pa != pb ? Integer.compare(pa, pb) : a.compareToIgnoreCase(b);
                    }
                });
            }
            return new ModelsResult(true, models, "");
        } catch (Throwable t) {
            return new ModelsResult(false, null, "网络请求失败：" + t.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static int modelPriority(String id) {
        String low = id.toLowerCase(Locale.US);
        if (low.contains("flash")) return 0;
        if (low.contains("v4-pro")) return 1;
        if (low.contains("chat")) return 2;
        if (low.contains("reasoner")) return 3;
        return 10;
    }

    public static ChatResponse sendChat(
            String apiKey,
            String model,
            String reasoningEffort,
            JSONArray messages,
            JSONArray tools) {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return new ChatResponse(false, "", null, null, "请先在系统设置中配置 DeepSeek API 密钥");
        }
        HttpURLConnection conn = null;
        try {
            URL url = new URL(OFFICIAL_BASE_URL + "/chat/completions");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setDoInput(true);
            conn.setUseCaches(false);
            conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("Accept", "application/json");

            JSONObject payload = buildRequestPayload(model, reasoningEffort, messages, tools);
            byte[] reqBytes = payload.toString().getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(reqBytes.length);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(reqBytes);
                os.flush();
            }

            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            String respText = readAllUtf8(is);

            if (code < 200 || code >= 300) {
                return new ChatResponse(false, "", null, null, "DeepSeek 返回 HTTP " + code + "：" + trimErr(respText));
            }
            return parseChatResponse(respText);
        } catch (Throwable t) {
            return new ChatResponse(false, "", null, null, "DeepSeek 请求失败：" + t.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static JSONObject buildRequestPayload(
            String model, String reasoningEffort, JSONArray messages, JSONArray tools) throws Exception {
        JSONObject req = new JSONObject();
        String actualModel = (model == null || model.trim().isEmpty()) ? "deepseek-flash" : model.trim();
        String effort = (reasoningEffort == null || reasoningEffort.trim().isEmpty())
                ? "none" : reasoningEffort.trim().toLowerCase(Locale.US);

        req.put("model", actualModel);
        req.put("messages", messages);

        boolean thinkingOn = !"none".equals(effort);
        req.put("reasoning_effort", effort);
        req.put("thinking", new JSONObject().put("type", thinkingOn ? "enabled" : "disabled"));
        if (!thinkingOn) {
            req.put("temperature", 0.1);
            req.put("max_tokens", 1024);
        } else {
            // Per official DeepSeek thinking-mode docs, omit temperature and provide generous token budget
            req.put("max_tokens", 4096);
        }
        if (tools != null && tools.length() > 0) {
            req.put("tools", tools);
            req.put("tool_choice", "auto");
        }
        return req;
    }

    public static ChatResponse parseChatResponse(String jsonText) {
        if (jsonText == null || jsonText.trim().isEmpty()) {
            return new ChatResponse(false, "", null, null, "DeepSeek 返回空响应");
        }
        try {
            JSONObject root = new JSONObject(jsonText);
            JSONArray choices = root.optJSONArray("choices");
            if (choices == null || choices.length() == 0) {
                JSONObject errObj = root.optJSONObject("error");
                String msg = errObj != null ? errObj.optString("message", jsonText) : "未返回有效响应";
                return new ChatResponse(false, "", null, null, trimErr(msg));
            }
            JSONObject first = choices.getJSONObject(0);
            JSONObject message = first.getJSONObject("message");
            String content = message.isNull("content") ? "" : message.optString("content", "").trim();

            List<ToolCall> calls = new ArrayList<ToolCall>();
            JSONArray tcArr = message.optJSONArray("tool_calls");
            if (tcArr != null) {
                for (int i = 0; i < tcArr.length(); i++) {
                    JSONObject tc = tcArr.optJSONObject(i);
                    if (tc == null) continue;
                    String id = tc.optString("id", "call_" + i);
                    JSONObject fn = tc.optJSONObject("function");
                    if (fn == null) continue;
                    String name = fn.optString("name", "").trim();
                    String args = fn.optString("arguments", "{}");
                    if (!name.isEmpty()) {
                        calls.add(new ToolCall(id, name, args));
                    }
                }
            }
            // Preserves full assistant message including reasoning_content for multi-turn tool calling
            return new ChatResponse(true, content, calls, message, "");
        } catch (Throwable t) {
            return new ChatResponse(false, "", null, null, "解析 DeepSeek 响应失败：" + t.getMessage());
        }
    }

    private static String readAllUtf8(InputStream is) throws Exception {
        if (is == null) return "";
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) > 0) {
            baos.write(buf, 0, n);
        }
        return new String(baos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String trimErr(String s) {
        if (s == null) return "";
        s = s.replace('\n', ' ').replace('\r', ' ').trim();
        return s.length() > 180 ? s.substring(0, 180) + "..." : s;
    }
}
