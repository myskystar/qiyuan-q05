package com.qiyuanq05.cube.ai;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * Persistent on-device knowledge repository for 「智慧启源」 AI Agent.
 * Stores:
 *   1. All installed apps (name, packageName, third-party flag, DeepLink schemes, search capabilities)
 *   2. Learned per-app UI screen maps (pages -> clickable/editable landmarks with viewId, text, desc, coords)
 *   3. Verified runtime action macros (auto-recorded when multi-step third-party app operations succeed)
 */
public final class CarSkillRepository {

    private static final String FILE_NAME = "learned_car_knowledge.json";
    private static final int MAX_MACROS = 40;
    private static volatile CarSkillRepository sInstance;

    private final Context appContext;
    private final Object lock = new Object();
    private JSONObject root;

    private CarSkillRepository(Context context) {
        this.appContext = context.getApplicationContext();
        this.root = loadFromDisk();
    }

    public static CarSkillRepository getInstance(Context context) {
        if (sInstance == null) {
            synchronized (CarSkillRepository.class) {
                if (sInstance == null) {
                    sInstance = new CarSkillRepository(context);
                }
            }
        }
        return sInstance;
    }

    private File getStoreFile() {
        return new File(appContext.getFilesDir(), FILE_NAME);
    }

    private JSONObject loadFromDisk() {
        File f = getStoreFile();
        if (f.exists() && f.length() > 0 && f.length() < 2 * 1024 * 1024) {
            try (FileInputStream fis = new FileInputStream(f)) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = fis.read(buf)) > 0) bos.write(buf, 0, n);
                JSONObject j = new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
                ensureSchema(j);
                return j;
            } catch (Throwable ignored) {
            }
        }
        JSONObject fresh = new JSONObject();
        ensureSchema(fresh);
        return fresh;
    }

    private static void ensureSchema(JSONObject j) {
        try {
            if (!j.has("apps") || j.optJSONObject("apps") == null) j.put("apps", new JSONObject());
            if (!j.has("macros") || j.optJSONArray("macros") == null) j.put("macros", new JSONArray());
            if (!j.has("vhal_caps") || j.optJSONArray("vhal_caps") == null) j.put("vhal_caps", new JSONArray());
        } catch (Throwable ignored) {}
    }

    private void saveToDiskLocked() {
        try {
            File f = getStoreFile();
            File tmp = new File(appContext.getFilesDir(), FILE_NAME + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp, false)) {
                fos.write(root.toString().getBytes(StandardCharsets.UTF_8));
                fos.flush();
            }
            if (f.exists()) f.delete();
            tmp.renameTo(f);
        } catch (Throwable ignored) {
        }
    }

    public void updateScannedAppsAndVhal(JSONObject appsMap, JSONArray vhalCaps) {
        synchronized (lock) {
            try {
                JSONObject existingApps = root.optJSONObject("apps");
                if (existingApps == null) existingApps = new JSONObject();
                Iterator<String> keys = appsMap.keys();
                while (keys.hasNext()) {
                    String pkg = keys.next();
                    JSONObject scanned = appsMap.optJSONObject(pkg);
                    if (scanned == null) continue;
                    // Preserve any previously learned UI screen maps for this package
                    JSONObject prev = existingApps.optJSONObject(pkg);
                    if (prev != null && prev.has("pages") && !scanned.has("pages")) {
                        scanned.put("pages", prev.optJSONObject("pages"));
                    }
                    existingApps.put(pkg, scanned);
                }
                root.put("apps", existingApps);
                if (vhalCaps != null) root.put("vhal_caps", vhalCaps);
                root.put("last_scan_time", nowStr());
                saveToDiskLocked();
            } catch (Throwable ignored) {}
        }
    }

    public void saveLearnedAppPages(String pkg, String label, JSONObject pagesObj) {
        if (pkg == null || pkg.isEmpty() || pagesObj == null) return;
        synchronized (lock) {
            try {
                JSONObject apps = root.optJSONObject("apps");
                if (apps == null) {
                    apps = new JSONObject();
                    root.put("apps", apps);
                }
                JSONObject entry = apps.optJSONObject(pkg);
                if (entry == null) {
                    entry = new JSONObject();
                    entry.put("pkg", pkg);
                    entry.put("label", label == null ? pkg : label);
                    entry.put("third_party", true);
                }
                entry.put("pages", pagesObj);
                entry.put("learned_at", nowStr());
                apps.put(pkg, entry);
                root.put("last_learn_time", nowStr());
                saveToDiskLocked();
            } catch (Throwable ignored) {}
        }
    }

    /** Records a verified multi-step action sequence so future similar commands execute rapidly. */
    public void recordVerifiedMacro(String intentPhrase, String pkg, JSONArray steps) {
        if (intentPhrase == null || intentPhrase.trim().isEmpty() || steps == null || steps.length() == 0) return;
        synchronized (lock) {
            try {
                JSONArray macros = root.optJSONArray("macros");
                if (macros == null) {
                    macros = new JSONArray();
                    root.put("macros", macros);
                }
                String norm = intentPhrase.trim().toLowerCase(Locale.ROOT);
                JSONArray next = new JSONArray();
                JSONObject entry = new JSONObject();
                entry.put("intent", intentPhrase.trim());
                entry.put("pkg", pkg == null ? "" : pkg);
                entry.put("steps", steps);
                entry.put("updated_at", nowStr());
                next.put(entry);
                for (int i = 0; i < macros.length() && next.length() < MAX_MACROS; i++) {
                    JSONObject old = macros.optJSONObject(i);
                    if (old == null) continue;
                    String oldIntent = old.optString("intent", "").trim().toLowerCase(Locale.ROOT);
                    if (!oldIntent.equals(norm)) {
                        next.put(old);
                    }
                }
                root.put("macros", next);
                saveToDiskLocked();
            } catch (Throwable ignored) {}
        }
    }

    public String getLearnedAppMapJson(String appQuery) {
        synchronized (lock) {
            JSONObject apps = root.optJSONObject("apps");
            if (apps == null) return "{\"error\":\"尚未学习车机应用，请先在智慧启源页面点击学习\"}";
            String q = appQuery == null ? "" : appQuery.trim().toLowerCase(Locale.ROOT);
            Iterator<String> it = apps.keys();
            while (it.hasNext()) {
                String pkg = it.next();
                JSONObject a = apps.optJSONObject(pkg);
                if (a == null) continue;
                String lbl = a.optString("label", "").toLowerCase(Locale.ROOT);
                if (pkg.toLowerCase(Locale.ROOT).equals(q)
                        || lbl.equals(q)
                        || (!q.isEmpty() && (lbl.contains(q) || pkg.toLowerCase(Locale.ROOT).contains(q)))) {
                    return a.toString();
                }
            }
            return "{\"error\":\"未在已学习知识库中找到匹配应用：" + q + "\"}";
        }
    }

    /** Finds best installed package name by app label or fuzzy keyword from learned inventory. */
    public String resolvePackageByLabel(String query) {
        if (query == null || query.trim().isEmpty()) return null;
        String q = query.trim().toLowerCase(Locale.ROOT);
        synchronized (lock) {
            JSONObject apps = root.optJSONObject("apps");
            if (apps == null) return null;
            String partial = null;
            Iterator<String> it = apps.keys();
            while (it.hasNext()) {
                String pkg = it.next();
                JSONObject a = apps.optJSONObject(pkg);
                if (a == null) continue;
                String lbl = a.optString("label", "").toLowerCase(Locale.ROOT);
                if (lbl.equals(q) || pkg.toLowerCase(Locale.ROOT).equals(q)) return pkg;
                if (partial == null && (lbl.contains(q) || (lbl.length() >= 2 && q.contains(lbl)))) {
                    partial = pkg;
                }
            }
            return partial;
        }
    }

    /** Builds a compact, query-relevant context block injected into DeepSeek system prompt. */
    public String buildCompactPromptContext(String userQuery) {
        synchronized (lock) {
            JSONObject apps = root.optJSONObject("apps");
            if (apps == null || apps.length() == 0) return "";
            String qLow = userQuery == null ? "" : userQuery.toLowerCase(Locale.ROOT);

            StringBuilder sb = new StringBuilder();
            StringBuilder thirdPartyList = new StringBuilder();
            List<JSONObject> matchedDetailed = new ArrayList<JSONObject>();

            Iterator<String> it = apps.keys();
            int tpCount = 0;
            while (it.hasNext()) {
                String pkg = it.next();
                JSONObject a = apps.optJSONObject(pkg);
                if (a == null) continue;
                String lbl = a.optString("label", "");
                boolean tp = a.optBoolean("third_party", false);
                if (tp && tpCount < 30 && !lbl.isEmpty()) {
                    if (thirdPartyList.length() > 0) thirdPartyList.append("、");
                    thirdPartyList.append(lbl).append("(").append(pkg).append(")");
                    tpCount++;
                }
                boolean relevant = !qLow.isEmpty() && (
                        (!lbl.isEmpty() && qLow.contains(lbl.toLowerCase(Locale.ROOT)))
                                || (lbl.contains("网易") && (qLow.contains("网易") || qLow.contains("云音乐")))
                                || (lbl.contains("QQ音乐") && qLow.contains("qq"))
                                || (lbl.contains("音乐") && (qLow.contains("歌") || qLow.contains("音乐") || qLow.contains("收藏") || qLow.contains("播放")))
                                || (lbl.contains("哔哩") && (qLow.contains("b站") || qLow.contains("哔哩")))
                );
                if (relevant && a.has("pages") && matchedDetailed.size() < 2) {
                    matchedDetailed.add(a);
                }
            }
            if (thirdPartyList.length() > 0) {
                sb.append("车机已学习第三方应用：").append(thirdPartyList).append("\n");
            }
            for (JSONObject a : matchedDetailed) {
                sb.append("已学习界面图谱[").append(a.optString("label"))
                        .append("/").append(a.optString("pkg")).append("]：")
                        .append(trimJson(a.optJSONObject("pages"), 1400)).append("\n");
            }
            // Include matching learned macros
            JSONArray macros = root.optJSONArray("macros");
            if (macros != null && macros.length() > 0) {
                int added = 0;
                for (int i = 0; i < macros.length() && added < 3; i++) {
                    JSONObject m = macros.optJSONObject(i);
                    if (m == null) continue;
                    String intent = m.optString("intent", "");
                    if (isRoughlyRelated(qLow, intent.toLowerCase(Locale.ROOT))) {
                        if (added == 0) sb.append("已记住成功操作路径（可直接复用 run_action_sequence）：\n");
                        sb.append("- 「").append(intent).append("」(").append(m.optString("pkg"))
                                .append("): ").append(m.optJSONArray("steps")).append("\n");
                        added++;
                    }
                }
            }
            return sb.toString();
        }
    }

    public String getStatsSummary() {
        synchronized (lock) {
            JSONObject apps = root.optJSONObject("apps");
            JSONArray macros = root.optJSONArray("macros");
            int appCount = apps == null ? 0 : apps.length();
            int learnedUiCount = 0;
            if (apps != null) {
                Iterator<String> it = apps.keys();
                while (it.hasNext()) {
                    JSONObject a = apps.optJSONObject(it.next());
                    if (a != null && a.has("pages") && a.optJSONObject("pages") != null
                            && a.optJSONObject("pages").length() > 0) {
                        learnedUiCount++;
                    }
                }
            }
            int macroCount = macros == null ? 0 : macros.length();
            if (appCount == 0 && learnedUiCount == 0 && macroCount == 0) {
                return "尚未学习 · 点击下方按钮扫描车机应用与界面结构";
            }
            return "已记忆 " + appCount + " 个应用 · " + learnedUiCount + " 个界面图谱 · " + macroCount + " 条快捷路径";
        }
    }

    private static boolean isRoughlyRelated(String q, String intent) {
        if (q.isEmpty() || intent.isEmpty()) return false;
        if (q.contains(intent) || intent.contains(q)) return true;
        int overlap = 0;
        for (int i = 0; i < intent.length(); i++) {
            char c = intent.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF && q.indexOf(c) >= 0) overlap++;
        }
        return overlap >= 3;
    }

    private static String trimJson(JSONObject obj, int maxLen) {
        if (obj == null) return "{}";
        String s = obj.toString();
        return s.length() > maxLen ? s.substring(0, maxLen) + "...}" : s;
    }

    private static String nowStr() {
        return new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date());
    }
}
