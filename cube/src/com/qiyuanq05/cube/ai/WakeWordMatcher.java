package com.qiyuanq05.cube.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java custom wake-word matcher with Chinese homophone normalization,
 * safe edit-distance tolerance (for >=4 char wake words), and One-Shot command extraction.
 *
 * Examples (wake words = "你好启源 小魔方"):
 *   - "你好启源"             -> matched=true, wakeWord="你好启源", trailingCommand="" (Two-Step)
 *   - "你好起源切运动模式"   -> matched=true, wakeWord="你好启源", trailingCommand="切运动模式" (One-Shot)
 *   - "小魔方，空调23度"     -> matched=true, wakeWord="小魔方",   trailingCommand="空调23度" (One-Shot)
 *   - "今天天气真不错"       -> matched=false
 */
public final class WakeWordMatcher {

    public static final class MatchResult {
        public final boolean matched;
        public final String matchedWakeWord;
        public final String trailingCommand;

        public MatchResult(boolean matched, String matchedWakeWord, String trailingCommand) {
            this.matched = matched;
            this.matchedWakeWord = matchedWakeWord == null ? "" : matchedWakeWord;
            this.trailingCommand = trailingCommand == null ? "" : trailingCommand;
        }
    }

    private WakeWordMatcher() {
    }

    public static List<String> parseWakeWordList(String rawConfig) {
        List<String> list = new ArrayList<String>();
        if (rawConfig == null || rawConfig.trim().isEmpty()) {
            return list;
        }
        String[] parts = rawConfig.trim().split("[\\s,，、;；|\\r\\n]+");
        for (String p : parts) {
            String clean = stripPunctuation(p);
            if (clean.length() >= 2 && !list.contains(clean)) {
                list.add(clean);
            }
        }
        return list;
    }

    public static String formatWakeWordsSpaceSeparated(String rawConfig) {
        List<String> words = parseWakeWordList(rawConfig);
        if (words.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < words.size(); i++) {
            if (i > 0) sb.append(' ');
            sb.append(words.get(i));
        }
        return sb.toString();
    }

    public static MatchResult match(String transcript, String rawWakeWordsConfig) {
        if (transcript == null || transcript.trim().isEmpty()) {
            return new MatchResult(false, "", "");
        }
        List<String> wakeWords = parseWakeWordList(rawWakeWordsConfig);
        if (wakeWords.isEmpty()) {
            return new MatchResult(false, "", "");
        }

        String rawClean = stripPunctuation(transcript);
        if (rawClean.length() < 2) {
            return new MatchResult(false, "", "");
        }
        String normText = normalizeHomophones(rawClean);

        for (String wake : wakeWords) {
            String normWake = normalizeHomophones(wake);
            int wLen = normWake.length();
            if (wLen < 2) continue;

            // 1. Exact or homophone-normalized substring match (allow leading filler up to 4 chars)
            int idx = normText.indexOf(normWake);
            if (idx >= 0 && idx <= 4) {
                String tail = extractTrailing(rawClean, idx + wake.length());
                return new MatchResult(true, wake, tail);
            }

            // 2. Safe Levenshtein <= 1 window match ONLY for >=4-char wake words (avoids 2-char false triggers)
            if (wLen >= 4 && normText.length() >= wLen - 1) {
                int maxStart = Math.min(3, Math.max(0, normText.length() - wLen + 1));
                for (int start = 0; start <= maxStart; start++) {
                    for (int span = wLen; span >= wLen - 1 && span <= wLen; span--) {
                        if (start + span > normText.length()) continue;
                        String window = normText.substring(start, start + span);
                        if (editDistance(window, normWake) <= 1) {
                            String tail = extractTrailing(rawClean, start + span);
                            return new MatchResult(true, wake, tail);
                        }
                    }
                }
            }
        }
        return new MatchResult(false, "", "");
    }

    private static String extractTrailing(String rawClean, int afterIdx) {
        if (afterIdx >= rawClean.length()) return "";
        String tail = rawClean.substring(afterIdx).trim();
        // Strip leading conversational fillers like "啊/呀/吧/请/帮我" only if tiny leftover
        if (tail.matches("^[啊呀呢哦嗯喂哈啦]+$")) {
            return "";
        }
        tail = tail.replaceAll("^[啊呀呢哦嗯喂哈啦]+", "").trim();
        return tail.length() >= 2 ? tail : "";
    }

    static String stripPunctuation(String s) {
        if (s == null) return "";
        return s.trim()
                .replaceAll("[\\s\\p{Punct}，。！？、；：“”‘’（）【】《》—…·~]+", "")
                .toLowerCase(Locale.ROOT);
    }

    /**
     * Normalizes frequent ASR homophones for automotive Chinese wake words without
     * changing string length (1-to-1 character mapping keeps substring indices exact).
     */
    static String normalizeHomophones(String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                // 启 / 起 / 奇 / 企 / 气 / 器 -> 启
                case '起': case '奇': case '企': case '期': case '棋': sb.append('启'); break;
                // 源 / 原 / 元 / 园 / 圆 / 缘 / 远 -> 源
                case '原': case '元': case '园': case '圆': case '缘': case '援': sb.append('源'); break;
                // 魔 / 模 / 磨 / 摩 / 墨 -> 魔
                case '模': case '磨': case '摩': case '墨': case '莫': sb.append('魔'); break;
                // 方 / 坊 / 房 / 防 / 仿 -> 方
                case '坊': case '房': case '防': case '仿': case '芳': sb.append('方'); break;
                // 晓 / 筱 / 肖 -> 小
                case '晓': case '筱': case '肖': sb.append('小'); break;
                // 妳 / 尼 -> 你
                case '妳': case '尼': sb.append('你'); break;
                // 豪 / 浩 / 号 -> 好
                case '豪': case '浩': case '号': sb.append('好'); break;
                // 氨 / 按 / 暗 -> 安
                case '氨': case '按': case '暗': sb.append('安'); break;
                default: sb.append(c); break;
            }
        }
        return sb.toString();
    }

    static int editDistance(String a, String b) {
        int m = a.length();
        int n = b.length();
        int[] prev = new int[n + 1];
        int[] curr = new int[n + 1];
        for (int j = 0; j <= n; j++) prev[j] = j;
        for (int i = 1; i <= m; i++) {
            curr[0] = i;
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= n; j++) {
                int cost = (ca == b.charAt(j - 1)) ? 0 : 1;
                curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev;
            prev = curr;
            curr = tmp;
        }
        return prev[n];
    }
}
