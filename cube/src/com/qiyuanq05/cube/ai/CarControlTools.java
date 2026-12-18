package com.qiyuanq05.cube.ai;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioManager;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.view.KeyEvent;

import com.qiyuanq05.cube.ToolboxAccessibilityService;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Full Q05 car-control toolset exposed to DeepSeek Function Calling and LocalOfflineRuleEngine.
 * Combines:
 *   1. Direct Q05 VHAL (Drive Mode, PHEV Energy Mode, AC + Circulation, 360 AVM, Windows/Sunroof/Trunk/Brightness)
 *   2. Native Headunit Broadcasts/Intents (AutoNavi, Media/Volume, BT Phone, App Launcher, Renaco Recovery)
 *   3. Universal Accessibility UI Agent (inspect_screen, click_node, tap_xy, input_text, scroll_screen, back/home)
 */
public final class CarControlTools {

    private static final String ACTION_AUTONAVI_RECV = "AUTONAVI_STANDARD_BROADCAST_RECV";
    private static final String PKG_AUTONAVI = "com.autonavi.amapauto";
    private static final String PKG_CAMERA_360 = "com.incall.apps.carcamera";
    private static final String PKG_PHONE = "com.incall.apps.btphone";
    private static final String PKG_MEDIA = "com.iflytek.autofly.mediagroup";
    private static final String PKG_AC = "com.incall.apps.airconditioner";
    private static final String PKG_VEH_SETTING = "com.incall.apps.vehiclesetting";
    private static final String PKG_SETTING = "com.incall.apps.setting";

    private static final Map<String, String> APP_ALIASES = new HashMap<String, String>();

    static {
        APP_ALIASES.put("高德", PKG_AUTONAVI);
        APP_ALIASES.put("高德地图", PKG_AUTONAVI);
        APP_ALIASES.put("地图", PKG_AUTONAVI);
        APP_ALIASES.put("导航", PKG_AUTONAVI);
        APP_ALIASES.put("音乐", PKG_MEDIA);
        APP_ALIASES.put("媒体", PKG_MEDIA);
        APP_ALIASES.put("收音机", PKG_MEDIA);
        APP_ALIASES.put("酷我", "cn.kuwo.kwmusiccar");
        APP_ALIASES.put("qq音乐", "com.tencent.qqmusiccar");
        APP_ALIASES.put("网易云", "com.netease.cloudmusic.iot");
        APP_ALIASES.put("网易云音乐", "com.netease.cloudmusic.iot");
        APP_ALIASES.put("汽水音乐", "com.luna.music");
        APP_ALIASES.put("空调", PKG_AC);
        APP_ALIASES.put("车辆设置", PKG_VEH_SETTING);
        APP_ALIASES.put("车控", PKG_VEH_SETTING);
        APP_ALIASES.put("系统设置", PKG_SETTING);
        APP_ALIASES.put("设置", PKG_SETTING);
        APP_ALIASES.put("电话", PKG_PHONE);
        APP_ALIASES.put("蓝牙电话", PKG_PHONE);
        APP_ALIASES.put("全景", PKG_CAMERA_360);
        APP_ALIASES.put("360", PKG_CAMERA_360);
        APP_ALIASES.put("行车记录仪", "com.incall.dvr");
        APP_ALIASES.put("记录仪", "com.incall.dvr");
        APP_ALIASES.put("工厂模式", "com.chinatsp.tfactoryapp");
        APP_ALIASES.put("工程模式", "com.chinatsp.tfactoryapp");
        APP_ALIASES.put("evs调试", "com.changan.evstool");
        APP_ALIASES.put("启源魔方", "com.qiyuanq05.cube");
        APP_ALIASES.put("魔方", "com.qiyuanq05.cube");
        APP_ALIASES.put("抖音", "com.ss.android.ugc.aweme");
        APP_ALIASES.put("哔哩哔哩", "tv.danmaku.bili");
        APP_ALIASES.put("b站", "tv.danmaku.bili");
        APP_ALIASES.put("爱奇艺", "com.iflytek.autofly.iqiyi");
        APP_ALIASES.put("微信", "com.tencent.wecarflow");
        APP_ALIASES.put("浏览器", "mark.via");
    }

    private final Context appContext;
    private final Q05VhalBridge vhal;

    public CarControlTools(Context context) {
        this.appContext = context.getApplicationContext();
        this.vhal = Q05VhalBridge.getInstance(this.appContext);
    }

    public Q05VhalBridge getVhal() {
        return vhal;
    }

    public String getVehicleContextSummary() {
        return vhal.readVehicleTelemetrySummary();
    }

    // =========================================================================
    // DeepSeek OpenAI-Compatible Tool Definitions (JSON Schema)
    // =========================================================================

    public JSONArray getToolDefinitionsJson() {
        JSONArray tools = new JSONArray();
        try {
            // 1. Driving mode (TOP PRIORITY - allowed at any speed!)
            tools.put(makeTool("set_drive_mode",
                    "切换车辆驾驶风格（运动sport、经济eco、舒适normal、个性化custom），不影响动力模式。行车中切换完全安全，尤其当电量低动力不足时用户需要立刻切运动风格，绝不限制行车中切换。",
                    obj()
                            .put("mode", propEnum("目标驾驶风格", "eco", "normal", "sport", "custom")),
                    "mode"));

            // 2. PHEV Energy mode & recovery & steering
            tools.put(makeTool("set_energy_mode",
                    "切换启源动力模式（智能smart、增程phev、混动hev、纯电ev、强制保电force_save、开启/关闭强制纯电），以及设置保电目标电量SOC(20-80)、能量回收强度(weak/standard/strong)、转向助力(light/normal/sport)。",
                    obj()
                            .put("energy_mode", propEnum("动力模式(可选)", "smart", "phev", "hev", "ev", "force_save", "force_pure", "cancel_force_pure"))
                            .put("target_soc", propInt("保电目标电量百分比20-80(可选)"))
                            .put("recovery", propEnum("能量回收强度(可选)", "weak", "standard", "strong"))
                            .put("steering", propEnum("转向助力风格(可选)", "light", "normal", "sport"))));

            // 3. Air Conditioning (incl. Inner/Outer Circulation, Temp, Fan, Defrost, Seats, Ionizer)
            tools.put(makeTool("control_ac",
                    "控制全车空调系统：电源开关、温度设定(17-32度)或增减、风量(1-8档)或增减、内外循环切换(inner内循环/outer外循环/auto自动)、AC制冷、AUTO自动、MAX最大制冷、前/后除雾、吹风方向、主副驾座椅加热/通风、负离子净化。",
                    obj()
                            .put("power", propEnum("空调电源(可选)", "on", "off"))
                            .put("temperature", propNumber("目标温度17.0~32.0摄氏度(可选)"))
                            .put("temp_delta", propNumber("相对温度增减，如-2降低两度或+2升高两度(可选)"))
                            .put("zone", propEnum("温区(可选，默认both)", "driver", "passenger", "both"))
                            .put("fan_speed", propInt("目标风量1~8档(可选)"))
                            .put("fan_delta", propInt("相对风量增减，如+2或-2(可选)"))
                            .put("circulation", propEnum("内外循环模式(可选)", "inner", "outer", "auto"))
                            .put("ac", propEnum("A/C制冷开关(可选)", "on", "off"))
                            .put("auto_mode", propEnum("AUTO自动空调(可选)", "on", "off"))
                            .put("max_ac", propEnum("MAX最大制冷(可选)", "on", "off"))
                            .put("front_defrost", propEnum("前挡风除雾(可选)", "on", "off"))
                            .put("rear_defrost", propEnum("后挡风除霜/后视镜加热(可选)", "on", "off"))
                            .put("fan_direction", propEnum("吹风方向(可选)", "face", "foot", "face_foot", "defrost", "foot_defrost"))
                            .put("seat_heat_level", propInt("座椅加热档位0关1-3档(可选)"))
                            .put("seat_vent_level", propInt("座椅通风档位0关1-3档(可选)"))
                            .put("seat", propEnum("座椅位置(可选，默认driver)", "driver", "passenger", "all"))
                            .put("ionizer", propEnum("负离子空气净化(可选)", "on", "off"))));

            // 4. 360 AVM Panoramic Camera
            tools.put(makeTool("control_360_camera",
                    "控制360度全景影像：打开/关闭360、切换2D/3D视角、开关透明底盘。",
                    obj()
                            .put("action", propEnum("操作类型", "open", "close", "2d", "3d", "transparent_on", "transparent_off")),
                    "action"));

            // 5. Navigation (AutoNavi Car Edition)
            tools.put(makeTool("control_navigation",
                    "控制高德车机导航：导航到目的地、回家、去公司、沿途搜索(加油站/充电站/服务区/洗手间)、退出导航、静音/取消静音、缩放地图。",
                    obj()
                            .put("action", propEnum("导航动作", "navigate", "go_home", "go_company", "search_along", "exit", "mute", "unmute", "zoom_in", "zoom_out", "open_map"))
                            .put("destination", propStr("目的地或沿途搜索关键词(action为navigate或search_along时填写)")),
                    "action"));

            // 6. Media, Volume & Sound Effect
            tools.put(makeTool("control_media",
                    "控制媒体播放、音量及车机Renaco音效恢复：播放/暂停/下一首/上一首、搜索播放指定歌曲歌手、音量加减/设值/静音/取消静音、恢复Renaco音效。",
                    obj()
                            .put("action", propEnum("媒体动作", "play", "pause", "next", "previous", "volume_up", "volume_down", "volume_set", "mute", "unmute", "play_song", "recover_renaco"))
                            .put("level", propInt("音量百分比0-100或档位(volume_set时可选)"))
                            .put("song", propStr("歌名(play_song时可选)"))
                            .put("singer", propStr("歌手名(play_song时可选)")),
                    "action"));

            // 7. Body: Windows, Sunroof, Sunshade, Trunk, Screen Brightness, Ambient Light
            tools.put(makeTool("control_vehicle_body",
                    "控制车身附件与屏幕：四门车窗开关/开度(0关~100全开)、天窗(open/close/half/tilt)、遮阳帘(open/close/half)、后备箱尾门(驻车时)、车机屏幕亮度(0息屏~100最亮)、氛围灯亮度/颜色。",
                    obj()
                            .put("window_target", propEnum("车窗位置(可选)", "driver", "passenger", "rl", "rr", "all"))
                            .put("window_percent", propInt("车窗开度0关~100全开，透气可设15(可选)"))
                            .put("sunroof", propEnum("天窗动作(可选)", "open", "close", "half", "tilt"))
                            .put("sunshade", propEnum("遮阳帘动作(可选)", "open", "close", "half"))
                            .put("trunk", propEnum("电动尾门(仅停车时允许，可选)", "open", "close"))
                            .put("brightness", propInt("屏幕亮度0-100，0为息屏(可选)"))
                            .put("ambient_brightness", propInt("氛围灯亮度0-100(可选)"))
                            .put("ambient_color", propInt("氛围灯颜色编号0-64(可选)"))));

            // 8. Live Vehicle & Engine Telemetry
            tools.put(makeTool("get_vehicle_status",
                    "读取当前实时引擎与车辆状态：引擎转速(RPM)、冷却液水温(℃)、引擎运行状态、当前车速、档位、电量SOC、纯电/综合续航、总里程、当前12V蓄电池电压、本次油耗/电耗、动力模式、驾驶风格、空调与车内外温度。",
                    obj()
                            .put("focus", propEnum("查询侧重(可选，默认all)", "all", "engine"))));

            // 9. Launch App
            tools.put(makeTool("launch_app",
                    "按中文名、英文名或包名打开车机已安装的任何应用（如高德地图、QQ音乐、网易云音乐、抖音、B站、行车记录仪、工厂模式、EVS调试、系统设置等）。",
                    obj()
                            .put("app_name", propStr("应用名称或包名")),
                    "app_name"));

            // 10. Bluetooth Phone
            tools.put(makeTool("phone_call",
                    "打开蓝牙电话拨号或搜索联系人。",
                    obj()
                            .put("target", propStr("联系人姓名或电话号码(可选)"))));

            // 11. Universal UI Agent: inspect_screen
            tools.put(makeTool("inspect_screen",
                    "读取当前车机屏幕上所有可见可交互控件（编号index、文字、描述、坐标、是否可点击/可输入）。当需要操作第三方App内部页面（如音乐App内搜歌点播放、切换榜单、点确认弹窗等）时先调用此工具查看界面。",
                    obj()));

            // 12. Universal UI Agent: click_node
            tools.put(makeTool("click_node",
                    "点击屏幕上指定控件（按 inspect_screen 返回的 index 编号，或按按钮文字/ID）。",
                    obj()
                            .put("index", propInt("inspect_screen返回的节点index(优先使用)"))
                            .put("text", propStr("按钮文字或ID关键词(无index时使用)"))));

            // 13. Universal UI Agent: tap_xy
            tools.put(makeTool("tap_xy",
                    "点击屏幕指定坐标(x, y)。",
                    obj()
                            .put("x", propInt("横坐标X"))
                            .put("y", propInt("纵坐标Y")),
                    "x", "y"));

            // 14. Universal UI Agent: input_text (supports auto-submit search!)
            tools.put(makeTool("input_text",
                    "向当前页面输入框填入文字。搜索歌曲/内容时将 submit 设为 true 会自动触发搜索提交并返回搜索结果界面。",
                    obj()
                            .put("text", propStr("要输入的文字"))
                            .put("index", propInt("输入框节点index(可选)"))
                            .put("submit", propBool("填完文字后是否自动提交搜索/回车(搜索歌曲时设为true)")),
                    "text"));

            // 15. Universal UI Agent: scroll_screen / press_back / go_home / batch sequence / learned map
            tools.put(makeTool("scroll_screen",
                    "滑动当前屏幕（up向上滑看下方内容、down向下滑、left向左滑、right向右滑），执行后自动返回新界面。",
                    obj()
                            .put("direction", propEnum("滑动方向", "up", "down", "left", "right")),
                    "direction"));
            tools.put(makeTool("press_back", "模拟点击系统返回键并返回新界面。", obj()));
            tools.put(makeTool("go_home", "回到车机桌面主页。", obj()));
            tools.put(makeTool("get_learned_app_map",
                    "查询本机已学习保存的某个第三方应用界面图谱、包名与直达能力（如网易云音乐、QQ音乐、B站等）。",
                    obj().put("app_name", propStr("应用名称或包名")),
                    "app_name"));
            tools.put(makeTool("run_action_sequence",
                    "一次性在本地连续执行多个界面操作步骤（适合已明确目标路径，如进入网易云->点我的->点我喜欢的音乐->播放全部），大幅提速并自动返回最终界面。",
                    obj()
                            .put("app_name", propStr("先打开的应用名或包名(可选)"))
                            .put("steps", new JSONObject()
                                    .put("type", "array")
                                    .put("description", "动作步骤列表，每项为对象：{op:'click'|'tap'|'input'|'scroll'|'wait'|'back', text:'按钮文字或viewId', x:0, y:0, value:'输入文字', submit:true, direction:'up', ms:600}")
                                    .put("items", new JSONObject().put("type", "object"))),
                    "steps"));
        } catch (Throwable ignored) {
        }
        return tools;
    }

    // =========================================================================
    // Tool Dispatcher
    // =========================================================================

    public String executeTool(String toolName, String argsJson) {
        JSONObject args;
        try {
            args = (argsJson == null || argsJson.trim().isEmpty())
                    ? new JSONObject() : new JSONObject(argsJson);
        } catch (Throwable t) {
            args = new JSONObject();
        }
        return executeTool(toolName, args);
    }

    public String executeTool(String toolName, JSONObject args) {
        if (toolName == null) return "FAIL:未知工具";
        if (args == null) args = new JSONObject();

        try {
            switch (toolName) {
                case "set_drive_mode":
                    return handleSetDriveMode(args);
                case "set_energy_mode":
                    return handleSetEnergyMode(args);
                case "control_ac":
                    return handleControlAc(args);
                case "control_360_camera":
                    return handleControl360(args);
                case "control_navigation":
                    return handleControlNavigation(args);
                case "control_media":
                    return handleControlMedia(args);
                case "control_vehicle_body":
                    return handleControlVehicleBody(args);
                case "get_vehicle_status":
                    return "OK:" + vhal.readFocusedTelemetrySummary(args.optString("focus", "all"));
                case "launch_app":
                    return handleLaunchApp(args.optString("app_name", ""));
                case "phone_call":
                    return handlePhoneCall(args.optString("target", ""));
                case "inspect_screen":
                    return handleInspectScreen();
                case "click_node":
                    return handleClickNode(args);
                case "tap_xy":
                    return handleTapXy(args);
                case "input_text":
                    return handleInputText(args);
                case "scroll_screen":
                    return handleScrollScreen(args.optString("direction", "up"));
                case "press_back":
                    return handleGlobalBack();
                case "go_home":
                    return handleGlobalHome();
                case "get_learned_app_map":
                    return CarSkillRepository.getInstance(appContext).getLearnedAppMapJson(args.optString("app_name", ""));
                case "run_action_sequence":
                    return handleRunActionSequence(args);
                default:
                    return "FAIL:未注册工具 " + toolName;
            }
        } catch (Throwable t) {
            return "FAIL:执行 " + toolName + " 异常: " + t.getMessage();
        }
    }

    // ---- Individual Tool Handlers ----

    private String handleSetDriveMode(JSONObject args) {
        String mode = args.optString("mode", "sport");
        String res = vhal.setDriveMode(mode);
        if (res.startsWith("OK:")) {
            return res;
        }
        // Fallback: open WT_IncallVehicleSetting so UI agent or user can tap immediately
        launchPackageDirect(PKG_VEH_SETTING, "com.incall.apps.vehiclesetting.ui.activity.VehicleActivity");
        return res + "（已尝试打开车辆设置页面兜底）";
    }

    private String handleSetEnergyMode(JSONObject args) {
        StringBuilder sb = new StringBuilder();
        boolean anyOk = false;

        String energyMode = args.optString("energy_mode", "").trim();
        Integer targetSoc = args.has("target_soc") && !args.isNull("target_soc")
                ? Integer.valueOf(args.optInt("target_soc")) : null;
        if (!energyMode.isEmpty() || targetSoc != null) {
            String r = vhal.setEnergyMode(energyMode, targetSoc);
            anyOk |= r.startsWith("OK:");
            appendResult(sb, stripPrefix(r));
        }

        String recovery = args.optString("recovery", "").trim();
        if (!recovery.isEmpty()) {
            String r = vhal.setEnergyRecovery(recovery);
            anyOk |= r.startsWith("OK:");
            appendResult(sb, stripPrefix(r));
        }

        String steering = args.optString("steering", "").trim();
        if (!steering.isEmpty()) {
            String r = vhal.setSteeringMode(steering);
            anyOk |= r.startsWith("OK:");
            appendResult(sb, stripPrefix(r));
        }

        if (sb.length() == 0) {
            return "FAIL:未指定动力模式或回收参数";
        }
        return (anyOk ? "OK:" : "FAIL:") + sb.toString();
    }

    private String handleControlAc(JSONObject args) {
        StringBuilder sb = new StringBuilder();
        boolean anyOk = false;
        String zone = args.optString("zone", "both");

        if (args.has("power") && !args.isNull("power")) {
            String p = args.optString("power", "");
            boolean on = "on".equalsIgnoreCase(p) || "开".equals(p);
            String r = vhal.setAcPower(on);
            anyOk |= r.startsWith("OK:");
            appendResult(sb, stripPrefix(r));
        }
        if (args.has("temperature") && !args.isNull("temperature")) {
            float t = (float) args.optDouble("temperature", 24.0);
            String r = vhal.setAcTemperature(t, zone);
            anyOk |= r.startsWith("OK:");
            appendResult(sb, stripPrefix(r));
        } else if (args.has("temp_delta") && !args.isNull("temp_delta")) {
            float d = (float) args.optDouble("temp_delta", 0.0);
            if (Math.abs(d) > 0.01f) {
                String r = vhal.adjustAcTemperature(d, zone);
                anyOk |= r.startsWith("OK:");
                appendResult(sb, stripPrefix(r));
            }
        }
        if (args.has("fan_speed") && !args.isNull("fan_speed")) {
            int lv = args.optInt("fan_speed", 3);
            String r = vhal.setAcFanSpeed(lv);
            anyOk |= r.startsWith("OK:");
            appendResult(sb, stripPrefix(r));
        } else if (args.has("fan_delta") && !args.isNull("fan_delta")) {
            int d = args.optInt("fan_delta", 0);
            if (d != 0) {
                String r = vhal.adjustAcFanSpeed(d);
                anyOk |= r.startsWith("OK:");
                appendResult(sb, stripPrefix(r));
            }
        }
        if (args.has("circulation") && !args.isNull("circulation")) {
            String c = args.optString("circulation", "inner");
            String r = vhal.setAcCirculation(c);
            anyOk |= r.startsWith("OK:");
            appendResult(sb, stripPrefix(r));
        }
        if (args.has("ac") && !args.isNull("ac")) {
            boolean on = "on".equalsIgnoreCase(args.optString("ac", "on"));
            String r = vhal.setAcCompressor(on);
            anyOk |= r.startsWith("OK:");
            appendResult(sb, stripPrefix(r));
        }
        if (args.has("auto_mode") && !args.isNull("auto_mode")) {
            boolean on = "on".equalsIgnoreCase(args.optString("auto_mode", "on"));
            String r = vhal.setAcAuto(on);
            anyOk |= r.startsWith("OK:");
            appendResult(sb, stripPrefix(r));
        }
        if (args.has("max_ac") && !args.isNull("max_ac")) {
            boolean on = "on".equalsIgnoreCase(args.optString("max_ac", "on"));
            String r = vhal.setAcMax(on);
            anyOk |= r.startsWith("OK:");
            appendResult(sb, stripPrefix(r));
        }
        if (args.has("front_defrost") && !args.isNull("front_defrost")) {
            boolean on = "on".equalsIgnoreCase(args.optString("front_defrost", "on"));
            String r = vhal.setDefrost(true, on);
            anyOk |= r.startsWith("OK:");
            appendResult(sb, stripPrefix(r));
        }
        if (args.has("rear_defrost") && !args.isNull("rear_defrost")) {
            boolean on = "on".equalsIgnoreCase(args.optString("rear_defrost", "on"));
            String r = vhal.setDefrost(false, on);
            anyOk |= r.startsWith("OK:");
            appendResult(sb, stripPrefix(r));
        }
        if (args.has("fan_direction") && !args.isNull("fan_direction")) {
            String r = vhal.setFanDirection(args.optString("fan_direction", "face"));
            anyOk |= r.startsWith("OK:");
            appendResult(sb, stripPrefix(r));
        }
        if (args.has("seat_heat_level") && !args.isNull("seat_heat_level")) {
            String seat = args.optString("seat", "driver");
            String r = vhal.setSeatClimate(true, seat, args.optInt("seat_heat_level", 0));
            anyOk |= r.startsWith("OK:");
            appendResult(sb, stripPrefix(r));
        }
        if (args.has("seat_vent_level") && !args.isNull("seat_vent_level")) {
            String seat = args.optString("seat", "driver");
            String r = vhal.setSeatClimate(false, seat, args.optInt("seat_vent_level", 0));
            anyOk |= r.startsWith("OK:");
            appendResult(sb, stripPrefix(r));
        }
        if (args.has("ionizer") && !args.isNull("ionizer")) {
            boolean on = "on".equalsIgnoreCase(args.optString("ionizer", "on"));
            String r = vhal.setIonizer(on);
            anyOk |= r.startsWith("OK:");
            appendResult(sb, stripPrefix(r));
        }

        if (sb.length() == 0) {
            return "FAIL:未提供空调控制参数";
        }
        return (anyOk ? "OK:" : "FAIL:") + sb.toString();
    }

    private String handleControl360(JSONObject args) {
        String action = args.optString("action", "open");
        String res = vhal.control360Avm(action);
        if (res.startsWith("OK:")) {
            return res;
        }
        // Fallback: open CarCamera activity or press back to close
        String a = action.toLowerCase(Locale.ROOT);
        if (a.contains("close") || a.contains("off")) {
            ToolboxAccessibilityService svc = ToolboxAccessibilityService.getInstance();
            if (svc != null && svc.performBackSync()) {
                return "OK:已尝试退出360全景影像";
            }
        } else {
            if (launchPackageDirect(PKG_CAMERA_360, "com.incall.apps.carcamera.MainActivity")) {
                return "OK:已打开360全景应用";
            }
        }
        return res;
    }

    private String handleControlNavigation(JSONObject args) {
        String action = args.optString("action", "open_map").trim().toLowerCase(Locale.ROOT);
        String dest = args.optString("destination", "").trim();

        switch (action) {
            case "go_home": {
                // Both AutoNavi standard broadcast (10040) and AutoWidgetReceiver (verified in AutoNavi manifest)
                Intent std = new Intent(ACTION_AUTONAVI_RECV);
                std.setPackage(PKG_AUTONAVI);
                std.putExtra("KEY_TYPE", 10040);
                std.putExtra("DEST", 0);
                std.putExtra("IS_START_NAVI", 0);
                std.putExtra("SOURCE_APP", "启源魔方");
                appContext.sendBroadcast(std);

                Intent w = new Intent("com.autonavi.amapauto.AUTO_WIDGET_GO_HOME");
                w.setPackage(PKG_AUTONAVI);
                appContext.sendBroadcast(w);
                return "OK:已发送高德导航回家指令";
            }
            case "go_company": {
                Intent std = new Intent(ACTION_AUTONAVI_RECV);
                std.setPackage(PKG_AUTONAVI);
                std.putExtra("KEY_TYPE", 10040);
                std.putExtra("DEST", 1);
                std.putExtra("IS_START_NAVI", 0);
                std.putExtra("SOURCE_APP", "启源魔方");
                appContext.sendBroadcast(std);

                Intent w = new Intent("com.autonavi.amapauto.AUTO_WIDGET_GO_COMPANY");
                w.setPackage(PKG_AUTONAVI);
                appContext.sendBroadcast(w);
                return "OK:已发送高德导航去公司指令";
            }
            case "navigate": {
                if (dest.isEmpty()) {
                    launchPackageByName(PKG_AUTONAVI);
                    return "OK:已打开高德地图";
                }
                // Bring AutoNavi to foreground + send standard keyword search/navigate broadcast (10023 / 10036)
                Intent i = new Intent(ACTION_AUTONAVI_RECV);
                i.setPackage(PKG_AUTONAVI);
                i.putExtra("KEY_TYPE", 10023);
                i.putExtra("KEYWORDS", dest);
                i.putExtra("SOURCE_APP", "启源魔方");
                appContext.sendBroadcast(i);

                // Also try Android AutoNavi URI scheme fallback
                try {
                    Intent uriIntent = new Intent(Intent.ACTION_VIEW,
                            Uri.parse("androidauto://poi?sourceApplication=qiyuancube&keywords=" + Uri.encode(dest) + "&dev=0"));
                    uriIntent.setPackage(PKG_AUTONAVI);
                    uriIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    appContext.startActivity(uriIntent);
                } catch (Throwable ignored) {
                }
                return "OK:已向高德地图发送导航搜索「" + dest + "」";
            }
            case "search_along": {
                String kw = dest.isEmpty() ? "充电站" : dest;
                int searchType = 1; // 1=加油站, 2=维修站, 3=洗手间, 4=服务区, 5=充电站
                if (kw.contains("充")) searchType = 5;
                else if (kw.contains("厕所") || kw.contains("洗手间") || kw.contains("卫生间")) searchType = 3;
                else if (kw.contains("服务区")) searchType = 4;
                else if (kw.contains("修") || kw.contains("4s")) searchType = 2;

                Intent i = new Intent(ACTION_AUTONAVI_RECV);
                i.setPackage(PKG_AUTONAVI);
                i.putExtra("KEY_TYPE", 10057);
                i.putExtra("EXTRA_SEARCH_ALONG_THE_WAY_TYPE", searchType);
                i.putExtra("KEYWORDS", kw);
                i.putExtra("SOURCE_APP", "启源魔方");
                appContext.sendBroadcast(i);
                return "OK:已沿途搜索「" + kw + "」";
            }
            case "exit": {
                Intent i = new Intent(ACTION_AUTONAVI_RECV);
                i.setPackage(PKG_AUTONAVI);
                i.putExtra("KEY_TYPE", 10010);
                i.putExtra("SOURCE_APP", "启源魔方");
                appContext.sendBroadcast(i);
                return "OK:已退出当前导航";
            }
            case "mute":
            case "unmute": {
                boolean mute = "mute".equals(action);
                Intent i = new Intent(ACTION_AUTONAVI_RECV);
                i.setPackage(PKG_AUTONAVI);
                i.putExtra("KEY_TYPE", 10047);
                i.putExtra("EXTRA_MUTE", mute ? 1 : 0);
                i.putExtra("SOURCE_APP", "启源魔方");
                appContext.sendBroadcast(i);
                return "OK:高德导航语音已" + (mute ? "静音" : "取消静音");
            }
            case "zoom_in":
            case "zoom_out": {
                boolean zoomIn = "zoom_in".equals(action);
                Intent i = new Intent(zoomIn
                        ? "com.autonavi.amapauto.AUTO_WIDGET_ZOOM_IN"
                        : "com.autonavi.amapauto.AUTO_WIDGET_ZOOM_OUT");
                i.setPackage(PKG_AUTONAVI);
                appContext.sendBroadcast(i);
                return "OK:地图已" + (zoomIn ? "放大" : "缩小");
            }
            default: {
                launchPackageByName(PKG_AUTONAVI);
                return "OK:已打开高德地图";
            }
        }
    }

    private String handleControlMedia(JSONObject args) {
        String action = args.optString("action", "").trim().toLowerCase(Locale.ROOT);
        AudioManager am = (AudioManager) appContext.getSystemService(Context.AUDIO_SERVICE);

        switch (action) {
            case "play":
                if (controlActiveMediaSession("play")) return "OK:已通过媒体会话恢复播放";
                sendMediaKey(am, KeyEvent.KEYCODE_MEDIA_PLAY);
                return "OK:已继续播放音乐";
            case "pause":
                if (controlActiveMediaSession("pause")) return "OK:已通过媒体会话暂停播放";
                sendMediaKey(am, KeyEvent.KEYCODE_MEDIA_PAUSE);
                return "OK:已暂停播放";
            case "next":
                if (controlActiveMediaSession("next")) return "OK:已切换下一首";
                sendMediaKey(am, KeyEvent.KEYCODE_MEDIA_NEXT);
                return "OK:已切换下一首";
            case "previous":
                if (controlActiveMediaSession("previous")) return "OK:已切换上一首";
                sendMediaKey(am, KeyEvent.KEYCODE_MEDIA_PREVIOUS);
                return "OK:已切换上一首";
            case "volume_up":
                if (am != null) {
                    int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                    int step = Math.max(1, max / 10);
                    int next = Math.min(max, cur + step);
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, next, AudioManager.FLAG_SHOW_UI);
                    return "OK:媒体音量已调大至 " + next + "/" + max;
                }
                return "FAIL:无法访问音频管理器";
            case "volume_down":
                if (am != null) {
                    int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                    int step = Math.max(1, max / 10);
                    int next = Math.max(0, cur - step);
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, next, AudioManager.FLAG_SHOW_UI);
                    return "OK:媒体音量已调小至 " + next + "/" + max;
                }
                return "FAIL:无法访问音频管理器";
            case "volume_set":
                if (am != null) {
                    int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    int lv = args.optInt("level", 50);
                    int target = lv > max ? Math.round(max * (Math.min(100, lv) / 100f)) : Math.max(0, Math.min(max, lv));
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI);
                    return "OK:媒体音量已设为 " + target + "/" + max;
                }
                return "FAIL:无法访问音频管理器";
            case "mute":
                if (am != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI);
                    } else {
                        am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, AudioManager.FLAG_SHOW_UI);
                    }
                    return "OK:媒体已静音";
                }
                return "FAIL:无法静音";
            case "unmute":
                if (am != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI);
                    }
                    return "OK:已取消媒体静音";
                }
                return "FAIL:无法取消静音";
            case "play_song": {
                String song = args.optString("song", "").trim();
                String singer = args.optString("singer", "").trim();
                try {
                    Intent i = new Intent("com.iflytek.autofly.ACTION_NLP");
                    i.setPackage(PKG_MEDIA);
                    if (!song.isEmpty()) i.putExtra("nlp_songname", song);
                    if (!singer.isEmpty()) i.putExtra("nlp_singername", singer);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    appContext.startActivity(i);
                    return "OK:已尝试播放 " + singer + " " + song;
                } catch (Throwable ignored) {
                    launchPackageByName(PKG_MEDIA);
                    return "OK:已打开车机音乐应用（可配合屏幕识别继续点播）";
                }
            }
            case "recover_renaco": {
                ToolboxAccessibilityService svc = ToolboxAccessibilityService.getInstance();
                if (svc != null) {
                    svc.triggerManualRenaco("AI语音恢复音效");
                    return "OK:已触发 Renaco 3D 音效重发恢复";
                }
                return "FAIL:无障碍服务未开启，无法触发 Renaco 恢复";
            }
            default:
                return "FAIL:不支持的媒体操作 " + action;
        }
    }

    private String handleControlVehicleBody(JSONObject args) {
        StringBuilder sb = new StringBuilder();
        boolean anyOk = false;

        if (args.has("window_target") || args.has("window_percent")) {
            String target = args.optString("window_target", "all");
            int pct = args.optInt("window_percent", 0);
            String r = vhal.controlWindow(target, pct);
            anyOk |= r.startsWith("OK:");
            appendResult(sb, stripPrefix(r));
        }
        if (args.has("sunroof") && !args.isNull("sunroof")) {
            String r = vhal.controlSunroof(args.optString("sunroof", "open"));
            anyOk |= r.startsWith("OK:");
            appendResult(sb, stripPrefix(r));
        }
        if (args.has("sunshade") && !args.isNull("sunshade")) {
            String r = vhal.controlSunshade(args.optString("sunshade", "open"));
            anyOk |= r.startsWith("OK:");
            appendResult(sb, stripPrefix(r));
        }
        if (args.has("trunk") && !args.isNull("trunk")) {
            boolean open = "open".equalsIgnoreCase(args.optString("trunk", "open"));
            String r = vhal.controlTrunk(open);
            anyOk |= r.startsWith("OK:");
            appendResult(sb, stripPrefix(r));
        }
        if (args.has("brightness") && !args.isNull("brightness")) {
            String r = vhal.setScreenBrightness(args.optInt("brightness", 60));
            anyOk |= r.startsWith("OK:");
            appendResult(sb, stripPrefix(r));
        }
        if (args.has("ambient_brightness") || args.has("ambient_color")) {
            Integer ab = args.has("ambient_brightness") && !args.isNull("ambient_brightness")
                    ? Integer.valueOf(args.optInt("ambient_brightness")) : null;
            Integer ac = args.has("ambient_color") && !args.isNull("ambient_color")
                    ? Integer.valueOf(args.optInt("ambient_color")) : null;
            String r = vhal.setAmbientLight(ab, ac);
            anyOk |= r.startsWith("OK:");
            appendResult(sb, stripPrefix(r));
        }
        if (sb.length() == 0) {
            return "FAIL:未提供车身控制参数";
        }
        return (anyOk ? "OK:" : "FAIL:") + sb.toString();
    }

    private String handleLaunchApp(String query) {
        String q = query == null ? "" : query.trim();
        if (q.isEmpty()) return "FAIL:未指定要打开的应用名称";
        String lower = q.toLowerCase(Locale.ROOT);

        // 0. Check learned app inventory first (matches actual installed package on this headunit!)
        String learnedPkg = CarSkillRepository.getInstance(appContext).resolvePackageByLabel(q);
        if (learnedPkg != null && launchPackageByName(learnedPkg)) {
            return appendPostActionScreen("OK:已打开「" + q + "」(" + learnedPkg + ")", 900L, learnedPkg);
        }

        // 1. Direct alias lookup
        String mappedPkg = APP_ALIASES.get(lower);
        if (mappedPkg != null) {
            if (PKG_AC.equals(mappedPkg)) {
                try {
                    Intent i = new Intent();
                    i.setComponent(new ComponentName(PKG_AC, "com.incall.apps.airconditioner.MainActivity"));
                    i.putExtra("formApp", "launcher");
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                    appContext.startActivity(i);
                    return "OK:已打开空调界面";
                } catch (Throwable ignored) {
                }
            }
            if (launchPackageByName(mappedPkg)) {
                return appendPostActionScreen("OK:已打开「" + q + "」(" + mappedPkg + ")", 900L, mappedPkg);
            }
        }

        // 2. Direct package name
        if (q.contains(".") && launchPackageByName(q)) {
            return appendPostActionScreen("OK:已打开应用 " + q, 900L, q);
        }

        // 3. Fuzzy search all launchable apps on headunit
        try {
            PackageManager pm = appContext.getPackageManager();
            Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
            mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> apps = pm.queryIntentActivities(mainIntent, 0);
            String bestPkg = null;
            String bestLabel = null;
            for (ResolveInfo ri : apps) {
                CharSequence cs = ri.loadLabel(pm);
                String label = cs == null ? "" : cs.toString();
                String pkg = ri.activityInfo != null ? ri.activityInfo.packageName : "";
                String labelLow = label.toLowerCase(Locale.ROOT);
                String pkgLow = pkg.toLowerCase(Locale.ROOT);
                if (labelLow.equals(lower) || pkgLow.equals(lower)) {
                    bestPkg = pkg;
                    bestLabel = label;
                    break;
                }
                if (bestPkg == null && (labelLow.contains(lower) || lower.contains(labelLow) && labelLow.length() >= 2 || pkgLow.contains(lower))) {
                    bestPkg = pkg;
                    bestLabel = label;
                }
            }
            if (bestPkg != null && launchPackageByName(bestPkg)) {
                return appendPostActionScreen("OK:已打开「" + bestLabel + "」(" + bestPkg + ")", 900L, bestPkg);
            }

            // Secondary scan across all installed applications (some car apps don't have LAUNCHER category)
            List<ApplicationInfo> all = pm.getInstalledApplications(0);
            for (ApplicationInfo ai : all) {
                CharSequence cs = pm.getApplicationLabel(ai);
                String label = cs == null ? "" : cs.toString();
                if (label.toLowerCase(Locale.ROOT).contains(lower)) {
                    if (launchPackageByName(ai.packageName)) {
                        return appendPostActionScreen("OK:已打开「" + label + "」(" + ai.packageName + ")", 900L, ai.packageName);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return "FAIL:未在车机上找到应用「" + q + "」";
    }

    private String handlePhoneCall(String target) {
        String t = target == null ? "" : target.trim();
        try {
            if (t.matches("[0-9+\\- ]{3,}")) {
                Intent i = new Intent("com.incall.apps.btphone.action.jump_dial");
                i.setPackage(PKG_PHONE);
                i.putExtra("number", t.replace(" ", ""));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                appContext.startActivity(i);
                return "OK:已打开蓝牙拨号页面(" + t + ")";
            } else if (!t.isEmpty()) {
                Intent i = new Intent("com.incall.apps.btphone.voiceSearchContact");
                i.setPackage(PKG_PHONE);
                i.putExtra("name", t);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                appContext.startActivity(i);
                return "OK:已打开蓝牙电话搜索联系人「" + t + "」";
            } else {
                launchPackageByName(PKG_PHONE);
                return "OK:已打开蓝牙电话";
            }
        } catch (Throwable ignored) {
            if (launchPackageByName(PKG_PHONE)) {
                return "OK:已打开蓝牙电话";
            }
            return "FAIL:打开蓝牙电话失败";
        }
    }

    // ---- Universal Third-Party App Accessibility UI Agent Handlers ----

    private String handleInspectScreen() {
        ToolboxAccessibilityService svc = ToolboxAccessibilityService.getInstance();
        if (svc == null) {
            return "FAIL:无障碍服务未开启，无法读取屏幕控件";
        }
        return svc.dumpCompactUiTreeJson();
    }

    private String handleClickNode(JSONObject args) {
        ToolboxAccessibilityService svc = ToolboxAccessibilityService.getInstance();
        if (svc == null) {
            return "FAIL:无障碍服务未开启";
        }
        String res = null;
        if (args.has("index") && !args.isNull("index")) {
            int idx = args.optInt("index", -1);
            if (idx >= 0) {
                res = svc.clickCachedNodeByIndexSync(idx);
            }
        }
        if (res == null) {
            String text = args.optString("text", "").trim();
            if (!text.isEmpty()) {
                res = svc.clickNodeByQuerySync(text);
            }
        }
        if (res == null) return "FAIL:请提供要点击的 index 或 text";
        return res.startsWith("OK:") ? appendPostActionScreen(res, 580L, null) : res;
    }

    private String handleTapXy(JSONObject args) {
        ToolboxAccessibilityService svc = ToolboxAccessibilityService.getInstance();
        if (svc == null) {
            return "FAIL:无障碍服务未开启";
        }
        int x = args.optInt("x", -1);
        int y = args.optInt("y", -1);
        if (x < 0 || y < 0) return "FAIL:无效坐标";
        boolean ok = svc.tapScreenSync(x, y);
        return ok ? appendPostActionScreen("OK:已点击坐标(" + x + "," + y + ")", 550L, null) : "FAIL:点击坐标失败";
    }

    private String handleInputText(JSONObject args) {
        ToolboxAccessibilityService svc = ToolboxAccessibilityService.getInstance();
        if (svc == null) {
            return "FAIL:无障碍服务未开启";
        }
        String text = args.optString("text", "");
        Integer idx = (args.has("index") && !args.isNull("index"))
                ? Integer.valueOf(args.optInt("index")) : null;
        boolean submit = args.optBoolean("submit", false);
        String res = svc.inputTextSync(text, idx, submit);
        return res.startsWith("OK:") ? appendPostActionScreen(res, submit ? 900L : 450L, null) : res;
    }

    private String handleScrollScreen(String direction) {
        ToolboxAccessibilityService svc = ToolboxAccessibilityService.getInstance();
        if (svc == null) {
            return "FAIL:无障碍服务未开启";
        }
        boolean ok = svc.scrollScreenSync(direction);
        return ok ? appendPostActionScreen("OK:已向" + direction + "滑动屏幕", 500L, null) : "FAIL:滑动失败";
    }

    private String handleGlobalBack() {
        ToolboxAccessibilityService svc = ToolboxAccessibilityService.getInstance();
        if (svc == null) return "FAIL:无障碍服务未开启";
        return svc.performBackSync() ? appendPostActionScreen("OK:已返回上一页", 500L, null) : "FAIL:返回失败";
    }

    private String handleRunActionSequence(JSONObject args) {
        ToolboxAccessibilityService svc = ToolboxAccessibilityService.getInstance();
        if (svc == null) return "FAIL:无障碍服务未开启";
        String appName = args.optString("app_name", "").trim();
        String targetPkg = null;
        StringBuilder log = new StringBuilder();
        if (!appName.isEmpty()) {
            String launchRes = handleLaunchApp(appName);
            if (!launchRes.startsWith("OK:")) return launchRes;
            log.append("打开").append(appName);
            targetPkg = CarSkillRepository.getInstance(appContext).resolvePackageByLabel(appName);
            sleepQuiet(600L);
        }
        JSONArray steps = args.optJSONArray("steps");
        if (steps == null || steps.length() == 0) {
            return "FAIL:缺少操作步骤";
        }
        int done = 0;
        for (int i = 0; i < steps.length() && i < 10; i++) {
            JSONObject st = steps.optJSONObject(i);
            if (st == null) continue;
            String op = st.optString("op", "").trim().toLowerCase(Locale.ROOT);
            String stepRes = "OK";
            if ("click".equals(op)) {
                String q = st.optString("text", st.optString("target", "")).trim();
                stepRes = !q.isEmpty() ? svc.clickNodeByQuerySync(q)
                        : (st.has("x") && st.has("y") && svc.tapScreenSync(st.optInt("x"), st.optInt("y")) ? "OK:点击坐标" : "FAIL:缺少点击目标");
            } else if ("tap".equals(op)) {
                stepRes = svc.tapScreenSync(st.optInt("x", -1), st.optInt("y", -1)) ? "OK:点击坐标" : "FAIL:点击坐标失败";
            } else if ("input".equals(op)) {
                String val = st.optString("value", st.optString("text", ""));
                boolean sub = st.optBoolean("submit", true);
                stepRes = svc.inputTextSync(val, null, sub);
            } else if ("scroll".equals(op)) {
                stepRes = svc.scrollScreenSync(st.optString("direction", "up")) ? "OK:滑动" : "FAIL:滑动失败";
            } else if ("back".equals(op)) {
                stepRes = svc.performBackSync() ? "OK:返回" : "FAIL:返回失败";
            } else if ("wait".equals(op)) {
                sleepQuiet(Math.max(150L, Math.min(3000L, st.optLong("ms", 600L))));
                continue;
            }
            if (!stepRes.startsWith("OK")) {
                return appendPostActionScreen("FAIL:第" + (i + 1) + "步失败(" + stripPrefix(stepRes) + ")", 350L, targetPkg);
            }
            done++;
            if (log.length() > 0) log.append("->");
            log.append(op);
            sleepQuiet(Math.max(350L, Math.min(2000L, st.optLong("ms", 650L))));
        }
        return appendPostActionScreen("OK:连续完成" + done + "步(" + log + ")", 450L, targetPkg);
    }

    private String appendPostActionScreen(String actionMsg, long settleMs, String preferredPkg) {
        ToolboxAccessibilityService svc = ToolboxAccessibilityService.getInstance();
        if (svc == null) return actionMsg;
        sleepQuiet(settleMs);
        String screen = svc.dumpCompactUiTreeJson(preferredPkg);
        return actionMsg + "\n[最新屏幕]\n" + screen;
    }

    private boolean controlActiveMediaSession(String action) {
        try {
            MediaSessionManager msm = (MediaSessionManager) appContext.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (msm == null) return false;
            List<MediaController> list = msm.getActiveSessions(ClusterMediaNotificationListener.componentName(appContext));
            if (list == null || list.isEmpty()) return false;
            MediaController chosen = list.get(0);
            for (MediaController mc : list) {
                if (mc != null && mc.getPlaybackState() != null
                        && mc.getPlaybackState().getState() == android.media.session.PlaybackState.STATE_PLAYING) {
                    chosen = mc;
                    break;
                }
            }
            if (chosen == null || chosen.getTransportControls() == null) return false;
            if ("play".equals(action)) chosen.getTransportControls().play();
            else if ("pause".equals(action)) chosen.getTransportControls().pause();
            else if ("next".equals(action)) chosen.getTransportControls().skipToNext();
            else if ("previous".equals(action)) chosen.getTransportControls().skipToPrevious();
            else return false;
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
    }

    private String handleGlobalHome() {
        ToolboxAccessibilityService svc = ToolboxAccessibilityService.getInstance();
        if (svc == null) return "FAIL:无障碍服务未开启";
        return svc.performHomeSync() ? "OK:已回到车机桌面" : "FAIL:回桌面失败";
    }

    // ---- Helpers ----

    private boolean launchPackageByName(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        try {
            Intent launch = appContext.getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                appContext.startActivity(launch);
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private boolean launchPackageDirect(String pkg, String cls) {
        try {
            Intent i = new Intent();
            i.setComponent(new ComponentName(pkg, cls));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            appContext.startActivity(i);
            return true;
        } catch (Throwable ignored) {
            return launchPackageByName(pkg);
        }
    }

    private void sendMediaKey(AudioManager am, int keyCode) {
        if (am == null) return;
        long now = SystemClock.uptimeMillis();
        am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
        am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0));
    }

    private static void appendResult(StringBuilder sb, String part) {
        if (part == null || part.isEmpty()) return;
        if (sb.length() > 0) sb.append("；");
        sb.append(part);
    }

    private static String stripPrefix(String res) {
        if (res == null) return "";
        if (res.startsWith("OK:")) return res.substring(3);
        if (res.startsWith("FAIL:")) return res.substring(5);
        return res;
    }

    private static JSONObject makeTool(String name, String desc, JSONObject props, String... required) throws Exception {
        JSONObject params = new JSONObject();
        params.put("type", "object");
        params.put("properties", props);
        if (required != null && required.length > 0) {
            JSONArray reqArr = new JSONArray();
            for (String r : required) reqArr.put(r);
            params.put("required", reqArr);
        }
        JSONObject fn = new JSONObject();
        fn.put("name", name);
        fn.put("description", desc);
        fn.put("parameters", params);

        JSONObject tool = new JSONObject();
        tool.put("type", "function");
        tool.put("function", fn);
        return tool;
    }

    private static JSONObject obj() {
        return new JSONObject();
    }

    private static JSONObject propStr(String desc) throws Exception {
        return new JSONObject().put("type", "string").put("description", desc);
    }

    private static JSONObject propInt(String desc) throws Exception {
        return new JSONObject().put("type", "integer").put("description", desc);
    }

    private static JSONObject propBool(String desc) throws Exception {
        return new JSONObject().put("type", "boolean").put("description", desc);
    }

    private static JSONObject propNumber(String desc) throws Exception {
        return new JSONObject().put("type", "number").put("description", desc);
    }

    private static JSONObject propEnum(String desc, String... values) throws Exception {
        JSONArray arr = new JSONArray();
        for (String v : values) arr.put(v);
        return new JSONObject().put("type", "string").put("description", desc).put("enum", arr);
    }
}
