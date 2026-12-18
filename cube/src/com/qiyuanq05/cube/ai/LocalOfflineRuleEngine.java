package com.qiyuanq05.cube.ai;

import org.json.JSONObject;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Zero-latency local offline rule matcher for safety-critical & high-frequency car commands.
 * Works completely offline (tunnels, underground garages, weak signal) AND accelerates
 * urgent commands (especially switching to Sport Mode when low battery reduces power).
 *
 * Returns null for complex/multi-step/conversational/fuzzy requests so DeepSeek handles them.
 */
public final class LocalOfflineRuleEngine {

    public static final class MatchResult {
        public final String toolName;
        public final JSONObject arguments;
        public final String quickReplyPrefix;

        public MatchResult(String toolName, JSONObject arguments, String quickReplyPrefix) {
            this.toolName = toolName;
            this.arguments = arguments;
            this.quickReplyPrefix = quickReplyPrefix;
        }
    }

    private static final Pattern TEMP_SET_PATTERN = Pattern.compile("(?:空调|温度).*?(\\d{2}(?:\\.5)?)\\s*(?:度|℃)?");
    private static final Pattern FAN_SET_PATTERN = Pattern.compile("(?:风量|风速).*?([1-8一二三四五六七八])\\s*档?");
    private static final Pattern SOC_SET_PATTERN = Pattern.compile("保电.*?(\\d{2})\\s*%?");
    private static final Pattern NAVI_TO_PATTERN = Pattern.compile("^(?:请|帮我)?(?:打开)?导航(?:去|到)(.+)$");
    private static final Pattern OPEN_APP_PATTERN = Pattern.compile("^(?:请|帮我)?打开(.{1,12})$");
    private static final Pattern VOL_SET_PATTERN = Pattern.compile("音量(?:调到|设为|设到|调至)?(\\d{1,2})");

    private LocalOfflineRuleEngine() {
    }

    /**
     * Attempts to match simple, unambiguous single-intent commands locally.
     * Any multi-clause sentence (e.g., "打开空调23度并且导航回家") returns null so DeepSeek handles all tools!
     */
    public static MatchResult match(String rawInput) {
        if (rawInput == null) return null;
        String text = rawInput.trim()
                .replace("，", "").replace("。", "").replace("！", "").replace("？", "")
                .replace(",", "").replace("!", "").replace("?", "")
                .replaceAll("(?<!\\d)\\.(?!\\d)", "")
                .trim();
        if (text.isEmpty()) return null;

        // Multi-intent sentences should go straight to DeepSeek for parallel multi-tool planning
        if (text.contains("并且") || text.contains("然后") || text.contains("顺便")
                || text.contains("再帮我") || text.contains("同时") || text.contains("还有")
                || text.length() > 26) {
            return null;
        }

        // Normalize common Chinese polite/urgent prefixes for crisp single-intent matching
        String norm = text.toLowerCase(Locale.ROOT)
                .replaceAll("^(?:请问|请|帮我把|帮我|给我把|给我|把|我要|我想|立即|马上|赶紧|赶快|快点|快)+", "")
                .trim();
        if (norm.isEmpty()) return null;

        try {
            // 1. TOP PRIORITY: Driving Mode (Sport / Eco / Normal / Custom)
            if (norm.matches("(?:(?:切|切换|换|调|改|打开|开启|开|进入)(?:到|成|为)?)?运动(?:模式|挡|档)?")) {
                JSONObject a = new JSONObject();
                a.put("mode", "sport");
                return new MatchResult("set_drive_mode", a, "");
            }
            if (norm.matches("(?:(?:切|切换|换|调|改|打开|开启|开|进入)(?:到|成|为)?)?(?:经济|节能|eco)(?:模式)?")) {
                JSONObject a = new JSONObject();
                a.put("mode", "eco");
                return new MatchResult("set_drive_mode", a, "");
            }
            if (norm.matches("(?:(?:切|切换|换|调|改|打开|开启|开|进入)(?:到|成|为)?)?(?:舒适|标准|普通|日常)(?:模式)?")) {
                JSONObject a = new JSONObject();
                a.put("mode", "normal");
                return new MatchResult("set_drive_mode", a, "");
            }
            if (norm.matches("(?:(?:切|切换|换|调|改|打开|开启|开|进入)(?:到|成|为)?)?(?:自定义|个性化)(?:模式)?")) {
                JSONObject a = new JSONObject();
                a.put("mode", "custom");
                return new MatchResult("set_drive_mode", a, "");
            }

            // 2. PHEV Energy Mode & Recovery
            if (norm.matches("(?:打开|开启|开|切|切换(?:到|成)?)?强制纯电(?:模式)?")) {
                JSONObject a = new JSONObject();
                a.put("energy_mode", "force_pure");
                return new MatchResult("set_energy_mode", a, "");
            }
            if (norm.matches("(?:关闭|关掉|关|取消|退出)强制纯电(?:模式)?")) {
                JSONObject a = new JSONObject();
                a.put("energy_mode", "cancel_force_pure");
                return new MatchResult("set_energy_mode", a, "");
            }
            if (norm.matches("(?:(?:切|切换|换|打开|开启|开)(?:到|成|为)?)?(?:纯电|纯电优先|ev)(?:模式)?")) {
                JSONObject a = new JSONObject();
                a.put("energy_mode", "ev");
                return new MatchResult("set_energy_mode", a, "");
            }
            if (norm.matches("(?:(?:切|切换|换|打开|开启|开)(?:到|成|为)?)?(?:混动|油电混合|hev)(?:模式)?")) {
                JSONObject a = new JSONObject();
                a.put("energy_mode", "hev");
                return new MatchResult("set_energy_mode", a, "");
            }
            if (norm.matches("(?:(?:切|切换|换|打开|开启|开)(?:到|成|为)?)?(?:智能|智能保电|智电|iem)(?:模式)?")) {
                JSONObject a = new JSONObject();
                a.put("energy_mode", "smart");
                return new MatchResult("set_energy_mode", a, "");
            }
            if (norm.matches("(?:(?:切|切换|换|打开|开启|开)(?:到|成|为)?)?(?:增程|增程混动|erev)(?:模式)?")) {
                JSONObject a = new JSONObject();
                a.put("energy_mode", "phev");
                return new MatchResult("set_energy_mode", a, "");
            }
            if (norm.matches("(?:(?:切|切换|换|打开|开启|开)(?:到|成|为)?)?(?:强制保电|保电)(?:模式)?")) {
                JSONObject a = new JSONObject();
                a.put("energy_mode", "force_save");
                return new MatchResult("set_energy_mode", a, "");
            }
            Matcher mSoc = SOC_SET_PATTERN.matcher(norm);
            if (mSoc.find()) {
                JSONObject a = new JSONObject();
                a.put("energy_mode", "force_save");
                a.put("target_soc", Integer.parseInt(mSoc.group(1)));
                return new MatchResult("set_energy_mode", a, "");
            }
            if (matchesAny(norm, "能量回收强", "强回收", "强能量回收", "能量回收调强", "能量回收调高")) {
                JSONObject a = new JSONObject();
                a.put("recovery", "strong");
                return new MatchResult("set_energy_mode", a, "");
            }
            if (matchesAny(norm, "能量回收标准", "标准回收", "中回收", "能量回收中")) {
                JSONObject a = new JSONObject();
                a.put("recovery", "standard");
                return new MatchResult("set_energy_mode", a, "");
            }
            if (matchesAny(norm, "能量回收弱", "弱回收", "低回收", "能量回收低", "能量回收调弱")) {
                JSONObject a = new JSONObject();
                a.put("recovery", "weak");
                return new MatchResult("set_energy_mode", a, "");
            }

            // 3. Air Conditioning (incl. Inner/Outer Circulation)
            if (norm.matches("(?:(?:打开|开启|开|切|切换|换)(?:到|成|为)?)?(?:空调)?内循环(?:模式)?")) {
                JSONObject a = new JSONObject();
                a.put("circulation", "inner");
                return new MatchResult("control_ac", a, "");
            }
            if (norm.matches("(?:(?:打开|开启|开|切|切换|换)(?:到|成|为)?)?(?:空调)?外循环(?:模式)?")) {
                JSONObject a = new JSONObject();
                a.put("circulation", "outer");
                return new MatchResult("control_ac", a, "");
            }
            if (matchesAny(norm, "打开空调", "开空调", "开启空调")) {
                JSONObject a = new JSONObject();
                a.put("power", "on");
                return new MatchResult("control_ac", a, "");
            }
            if (matchesAny(norm, "关闭空调", "关空调", "关掉空调")) {
                JSONObject a = new JSONObject();
                a.put("power", "off");
                return new MatchResult("control_ac", a, "");
            }
            if (matchesAny(norm, "打开ac", "开ac", "开启制冷", "打开制冷")) {
                JSONObject a = new JSONObject();
                a.put("ac", "on");
                return new MatchResult("control_ac", a, "");
            }
            if (matchesAny(norm, "关闭ac", "关ac", "关闭制冷")) {
                JSONObject a = new JSONObject();
                a.put("ac", "off");
                return new MatchResult("control_ac", a, "");
            }
            if (matchesAny(norm, "自动空调", "打开自动空调", "开启自动空调", "打开auto")) {
                JSONObject a = new JSONObject();
                a.put("auto_mode", "on");
                return new MatchResult("control_ac", a, "");
            }
            if (matchesAny(norm, "前除雾", "打开前除雾", "开启前除雾", "前挡风除雾", "前窗除雾")) {
                JSONObject a = new JSONObject();
                a.put("front_defrost", "on");
                return new MatchResult("control_ac", a, "");
            }
            if (matchesAny(norm, "关闭前除雾", "关前除雾")) {
                JSONObject a = new JSONObject();
                a.put("front_defrost", "off");
                return new MatchResult("control_ac", a, "");
            }
            if (matchesAny(norm, "后除雾", "打开后除雾", "后除霜", "打开后除霜", "后视镜加热")) {
                JSONObject a = new JSONObject();
                a.put("rear_defrost", "on");
                return new MatchResult("control_ac", a, "");
            }
            if (matchesAny(norm, "关闭后除雾", "关后除雾", "关闭后除霜")) {
                JSONObject a = new JSONObject();
                a.put("rear_defrost", "off");
                return new MatchResult("control_ac", a, "");
            }
            Matcher mTemp = TEMP_SET_PATTERN.matcher(norm);
            if (mTemp.find()) {
                JSONObject a = new JSONObject();
                a.put("temperature", Double.parseDouble(mTemp.group(1)));
                if (norm.contains("主驾")) a.put("zone", "driver");
                else if (norm.contains("副驾")) a.put("zone", "passenger");
                return new MatchResult("control_ac", a, "");
            }
            if (matchesAny(norm, "温度调高", "调高温度", "热一点", "太冷了", "空调调高", "升温")) {
                JSONObject a = new JSONObject();
                a.put("temp_delta", 2.0);
                return new MatchResult("control_ac", a, "");
            }
            if (matchesAny(norm, "温度调低", "调低温度", "冷一点", "凉快一点", "太热了", "空调调低", "降温")) {
                JSONObject a = new JSONObject();
                a.put("temp_delta", -2.0);
                return new MatchResult("control_ac", a, "");
            }
            Matcher mFan = FAN_SET_PATTERN.matcher(norm);
            if (mFan.find()) {
                int lv = parseCnDigit(mFan.group(1));
                if (lv >= 1 && lv <= 8) {
                    JSONObject a = new JSONObject();
                    a.put("fan_speed", lv);
                    return new MatchResult("control_ac", a, "");
                }
            }
            if (matchesAny(norm, "风量调大", "风速调大", "风大一点", "风量加大")) {
                JSONObject a = new JSONObject();
                a.put("fan_delta", 2);
                return new MatchResult("control_ac", a, "");
            }
            if (matchesAny(norm, "风量调小", "风速调小", "风小一点", "风量减小")) {
                JSONObject a = new JSONObject();
                a.put("fan_delta", -2);
                return new MatchResult("control_ac", a, "");
            }

            // 4. 360 AVM Camera
            if (matchesAny(norm, "打开360", "开360", "打开全景", "打开全景影像", "打开360全景", "打开360影像", "看360")) {
                JSONObject a = new JSONObject();
                a.put("action", "open");
                return new MatchResult("control_360_camera", a, "");
            }
            if (matchesAny(norm, "关闭360", "关360", "退出360", "关闭全景", "关闭全景影像", "关闭360全景")) {
                JSONObject a = new JSONObject();
                a.put("action", "close");
                return new MatchResult("control_360_camera", a, "");
            }
            if (matchesAny(norm, "打开透明底盘", "开启透明底盘", "透明底盘")) {
                JSONObject a = new JSONObject();
                a.put("action", "transparent_on");
                return new MatchResult("control_360_camera", a, "");
            }

            // 5. Navigation
            if (matchesAny(norm, "导航回家", "回家", "带我回家")) {
                JSONObject a = new JSONObject();
                a.put("action", "go_home");
                return new MatchResult("control_navigation", a, "");
            }
            if (matchesAny(norm, "导航去公司", "去公司", "回公司", "去上班")) {
                JSONObject a = new JSONObject();
                a.put("action", "go_company");
                return new MatchResult("control_navigation", a, "");
            }
            if (matchesAny(norm, "退出导航", "结束导航", "取消导航", "停止导航", "关闭导航")) {
                JSONObject a = new JSONObject();
                a.put("action", "exit");
                return new MatchResult("control_navigation", a, "");
            }
            if (matchesAny(norm, "导航静音", "关闭导航语音", "关闭导航播报")) {
                JSONObject a = new JSONObject();
                a.put("action", "mute");
                return new MatchResult("control_navigation", a, "");
            }
            if (matchesAny(norm, "取消导航静音", "打开导航语音", "开启导航播报")) {
                JSONObject a = new JSONObject();
                a.put("action", "unmute");
                return new MatchResult("control_navigation", a, "");
            }
            Matcher mNavi = NAVI_TO_PATTERN.matcher(norm);
            if (mNavi.matches()) {
                String dest = mNavi.group(1).trim();
                if (!dest.isEmpty() && dest.length() <= 20) {
                    JSONObject a = new JSONObject();
                    a.put("action", "navigate");
                    a.put("destination", dest);
                    return new MatchResult("control_navigation", a, "");
                }
            }

            // 6. Media & Volume & Renaco
            if (matchesAny(norm, "下一首", "切歌", "换一首歌", "下一曲")) {
                JSONObject a = new JSONObject();
                a.put("action", "next");
                return new MatchResult("control_media", a, "");
            }
            if (matchesAny(norm, "上一首", "上一曲")) {
                JSONObject a = new JSONObject();
                a.put("action", "previous");
                return new MatchResult("control_media", a, "");
            }
            if (matchesAny(norm, "暂停音乐", "暂停播放", "暂停", "停止播放")) {
                JSONObject a = new JSONObject();
                a.put("action", "pause");
                return new MatchResult("control_media", a, "");
            }
            if (matchesAny(norm, "继续播放", "播放音乐", "恢复播放")) {
                JSONObject a = new JSONObject();
                a.put("action", "play");
                return new MatchResult("control_media", a, "");
            }
            if (matchesAny(norm, "静音", "媒体静音", "关闭声音")) {
                JSONObject a = new JSONObject();
                a.put("action", "mute");
                return new MatchResult("control_media", a, "");
            }
            if (matchesAny(norm, "取消静音", "恢复声音", "打开声音")) {
                JSONObject a = new JSONObject();
                a.put("action", "unmute");
                return new MatchResult("control_media", a, "");
            }
            if (matchesAny(norm, "声音大一点", "音量调大", "大声点", "声音大点", "音量加")) {
                JSONObject a = new JSONObject();
                a.put("action", "volume_up");
                return new MatchResult("control_media", a, "");
            }
            if (matchesAny(norm, "声音小一点", "音量调小", "小声点", "声音小点", "音量减")) {
                JSONObject a = new JSONObject();
                a.put("action", "volume_down");
                return new MatchResult("control_media", a, "");
            }
            Matcher mVol = VOL_SET_PATTERN.matcher(norm);
            if (mVol.find()) {
                JSONObject a = new JSONObject();
                a.put("action", "volume_set");
                a.put("level", Integer.parseInt(mVol.group(1)));
                return new MatchResult("control_media", a, "");
            }
            if (matchesAny(norm, "恢复音效", "修复音效", "重发音效")) {
                JSONObject a = new JSONObject();
                a.put("action", "recover_renaco");
                return new MatchResult("control_media", a, "");
            }

            // 7. Windows / Sunroof / Sunshade / System
            if (matchesAny(norm, "打开主驾车窗", "降下主驾车窗", "开主驾窗")) {
                JSONObject a = new JSONObject();
                a.put("window_target", "driver");
                a.put("window_percent", 100);
                return new MatchResult("control_vehicle_body", a, "");
            }
            if (matchesAny(norm, "关闭主驾车窗", "升起主驾车窗", "关主驾窗")) {
                JSONObject a = new JSONObject();
                a.put("window_target", "driver");
                a.put("window_percent", 0);
                return new MatchResult("control_vehicle_body", a, "");
            }
            if (matchesAny(norm, "关闭全部车窗", "关闭所有车窗", "关窗", "关车窗", "升起所有车窗")) {
                JSONObject a = new JSONObject();
                a.put("window_target", "all");
                a.put("window_percent", 0);
                return new MatchResult("control_vehicle_body", a, "");
            }
            if (matchesAny(norm, "打开全部车窗", "打开所有车窗", "开窗", "开车窗")) {
                JSONObject a = new JSONObject();
                a.put("window_target", "all");
                a.put("window_percent", 100);
                return new MatchResult("control_vehicle_body", a, "");
            }
            if (matchesAny(norm, "打开天窗", "开天窗")) {
                JSONObject a = new JSONObject();
                a.put("sunroof", "open");
                return new MatchResult("control_vehicle_body", a, "");
            }
            if (matchesAny(norm, "关闭天窗", "关天窗")) {
                JSONObject a = new JSONObject();
                a.put("sunroof", "close");
                return new MatchResult("control_vehicle_body", a, "");
            }
            if (matchesAny(norm, "天窗翘起", "天窗通风")) {
                JSONObject a = new JSONObject();
                a.put("sunroof", "tilt");
                return new MatchResult("control_vehicle_body", a, "");
            }
            if (matchesAny(norm, "打开遮阳帘", "开遮阳帘")) {
                JSONObject a = new JSONObject();
                a.put("sunshade", "open");
                return new MatchResult("control_vehicle_body", a, "");
            }
            if (matchesAny(norm, "关闭遮阳帘", "关遮阳帘")) {
                JSONObject a = new JSONObject();
                a.put("sunshade", "close");
                return new MatchResult("control_vehicle_body", a, "");
            }
            if (matchesAny(norm, "回到桌面", "回桌面", "返回桌面", "回主页")) {
                JSONObject a = new JSONObject();
                return new MatchResult("go_home", a, "");
            }
            if (matchesAny(norm, "返回上一页", "返回")) {
                JSONObject a = new JSONObject();
                return new MatchResult("press_back", a, "");
            }

            // 8. Live Engine & Vehicle Telemetry Queries (RPM / Coolant Temp / Battery / Range / Odometer)
            if (matchesAny(norm, "发动机转速", "引擎转速", "转速多少", "当前转速", "现在转速多少", "看转速",
                    "水温", "水温多少", "当前水温", "现在水温多少", "发动机水温", "引擎水温", "冷却液温度",
                    "发动机状态", "发动机信息", "发动机开了吗", "发动机启动了吗", "看发动机",
                    "当前电压", "电瓶电压", "蓄电池电压", "12v电压")
                    || norm.matches(".*(?:转速|水温|冷却液温度).*(?:多少|几度|正常吗|看看|查一下)?")
                    && norm.length() <= 14) {
                JSONObject a = new JSONObject();
                a.put("focus", "engine");
                return new MatchResult("get_vehicle_status", a, "");
            }
            if (matchesAny(norm, "查车况", "看车况", "当前车况", "车辆状态", "车况如何",
                    "电量多少", "还有多少电", "剩余电量", "续航多少", "还能跑多远", "纯电续航",
                    "总里程", "总里程多少", "跑了多少公里", "油耗多少", "电耗多少",
                    "车内温度", "车外温度", "车里多少度", "外面多少度")) {
                JSONObject a = new JSONObject();
                a.put("focus", "all");
                return new MatchResult("get_vehicle_status", a, "");
            }

            // 9. Simple App Launch (exclude car hardware words so DeepSeek handles nuanced hardware requests)
            Matcher mApp = OPEN_APP_PATTERN.matcher(norm);
            if (mApp.matches()) {
                String appName = mApp.group(1).trim();
                if (!appName.isEmpty() && isKnownAppAlias(appName)) {
                    JSONObject a = new JSONObject();
                    a.put("app_name", appName);
                    return new MatchResult("launch_app", a, "");
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static boolean matchesAny(String text, String... candidates) {
        String lower = text.toLowerCase(Locale.ROOT);
        for (String c : candidates) {
            if (lower.equals(c) || lower.equals("帮我" + c) || lower.equals("请" + c) || lower.equals("给我" + c)) {
                return true;
            }
        }
        return false;
    }

    private static int parseCnDigit(String s) {
        if (s == null || s.isEmpty()) return -1;
        switch (s) {
            case "1": case "一": return 1;
            case "2": case "二": return 2;
            case "3": case "三": return 3;
            case "4": case "四": return 4;
            case "5": case "五": return 5;
            case "6": case "六": return 6;
            case "7": case "七": return 7;
            case "8": case "八": return 8;
            default: return -1;
        }
    }

    private static boolean isKnownAppAlias(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        String[] aliases = new String[] {
                "高德", "高德地图", "地图", "音乐", "酷我", "qq音乐", "网易云", "网易云音乐", "汽水音乐",
                "收音机", "喜马拉雅", "抖音", "哔哩哔哩", "b站", "爱奇艺", "腾讯视频", "电话", "蓝牙电话",
                "车辆设置", "车控", "系统设置", "设置", "工厂模式", "工程模式", "行车记录仪", "记录仪",
                "微信", "浏览器", "启源魔方", "魔方"
        };
        for (String a : aliases) {
            if (n.equals(a)) return true;
        }
        return false;
    }
}
