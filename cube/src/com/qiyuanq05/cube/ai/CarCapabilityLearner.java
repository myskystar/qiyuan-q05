package com.qiyuanq05.cube.ai;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;

import com.qiyuanq05.cube.MainActivity;
import com.qiyuanq05.cube.ToolboxAccessibilityService;
import com.qiyuanq05.cube.ToolboxPrefs;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Automated headunit capability & third-party app UI landmark learner for 「智慧启源」.
 * - Mode 1 (Full Fast Scan): inventories all launchable apps, DeepLink schemes, media-search Intents,
 *   and VHAL capabilities in ~2 seconds with zero screen interruption.
 * - Mode 2 (App UI Screen Learning): opens a target app (e.g. NetEase Cloud Music), captures its
 *   structured Accessibility UI tree across primary tabs ("我的", "搜索", "发现", etc.), stores
 *   viewId/text/desc/coords landmarks in CarSkillRepository, and cleanly returns to 启源魔方.
 */
public final class CarCapabilityLearner {

    public interface LearnCallback {
        void onProgress(String message);
        void onFinished(boolean ok, String summary);
    }

    public static final class LearnableApp {
        public final String pkg;
        public final String label;
        public final boolean thirdParty;

        public LearnableApp(String pkg, String label, boolean thirdParty) {
            this.pkg = pkg;
            this.label = label;
            this.thirdParty = thirdParty;
        }
    }

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final AtomicBoolean BUSY = new AtomicBoolean(false);

    private static final String[] KNOWN_SCHEMES = new String[] {
            "orpheus://", "qqmusic://", "kwmusic://", "kugou://",
            "luna://", "snssdk1128://", "bilibili://", "androidauto://"
    };

    private static final String[] LANDMARK_TAB_KEYWORDS = new String[] {
            "我的", "搜索", "搜歌", "收藏", "我喜欢", "音乐馆", "歌单"
    };

    private CarCapabilityLearner() {
    }

    public static boolean isLearning() {
        return BUSY.get();
    }

    /** Returns launchable apps sorted with third-party apps first (for user selection in UI learning). */
    public static List<LearnableApp> listLearnableApps(Context ctx) {
        List<LearnableApp> out = new ArrayList<LearnableApp>();
        try {
            PackageManager pm = ctx.getPackageManager();
            String selfPkg = ctx.getPackageName();
            Intent main = new Intent(Intent.ACTION_MAIN, null);
            main.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> ris = pm.queryIntentActivities(main, 0);
            Map<String, LearnableApp> dedup = new LinkedHashMap<String, LearnableApp>();
            for (ResolveInfo ri : ris) {
                if (ri == null || ri.activityInfo == null) continue;
                String pkg = ri.activityInfo.packageName;
                if (pkg == null || pkg.equals(selfPkg) || dedup.containsKey(pkg)) continue;
                CharSequence cs = ri.loadLabel(pm);
                String label = cs == null ? pkg : cs.toString().trim();
                ApplicationInfo ai = ri.activityInfo.applicationInfo;
                boolean sys = ai != null && (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                        && (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
                dedup.put(pkg, new LearnableApp(pkg, label, !sys));
            }
            out.addAll(dedup.values());
            Collections.sort(out, new Comparator<LearnableApp>() {
                @Override
                public int compare(LearnableApp a, LearnableApp b) {
                    if (a.thirdParty != b.thirdParty) return a.thirdParty ? -1 : 1;
                    return a.label.compareToIgnoreCase(b.label);
                }
            });
        } catch (Throwable ignored) {}
        return out;
    }

    /** Fast non-intrusive full headunit scan (~2s). */
    public static void startFastFullLearn(final Context ctx, final LearnCallback cb) {
        if (!BUSY.compareAndSet(false, true)) {
            postFinish(cb, false, "正在执行学习任务，请稍候");
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        EXEC.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    postProgress(cb, "正在扫描车机已安装应用与直达协议…");
                    PackageManager pm = appCtx.getPackageManager();
                    JSONObject appsMap = new JSONObject();
                    List<LearnableApp> apps = listLearnableApps(appCtx);

                    int thirdPartyCount = 0;
                    int schemeCount = 0;
                    for (LearnableApp app : apps) {
                        if (app.thirdParty) thirdPartyCount++;
                        JSONObject item = new JSONObject();
                        item.put("pkg", app.pkg);
                        item.put("label", app.label);
                        item.put("third_party", app.thirdParty);

                        // Probe MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH support
                        Intent mps = new Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH);
                        mps.setPackage(app.pkg);
                        boolean hasMediaSearch = !pm.queryIntentActivities(mps, 0).isEmpty();
                        if (hasMediaSearch) item.put("media_search", true);

                        Intent actSearch = new Intent(Intent.ACTION_SEARCH);
                        actSearch.setPackage(app.pkg);
                        if (!pm.queryIntentActivities(actSearch, 0).isEmpty()) {
                            item.put("action_search", true);
                        }

                        // Probe common DeepLink schemes handled by this package
                        JSONArray schemes = new JSONArray();
                        for (String sc : KNOWN_SCHEMES) {
                            Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(sc + "home"));
                            view.setPackage(app.pkg);
                            if (!pm.queryIntentActivities(view, 0).isEmpty()) {
                                schemes.put(sc);
                                schemeCount++;
                            }
                        }
                        if (schemes.length() > 0) item.put("schemes", schemes);
                        appsMap.put(app.pkg, item);
                    }

                    postProgress(cb, "正在检测原厂 VHAL 车控接口…");
                    Q05VhalBridge vhal = Q05VhalBridge.getInstance(appCtx);
                    boolean vhalOk = vhal.ensureConnected();
                    JSONArray vhalCaps = new JSONArray();
                    if (vhalOk) {
                        vhalCaps.put("drive_mode");
                        vhalCaps.put("phev_energy_mode");
                        vhalCaps.put("hvac_ac_circulation_seats");
                        vhalCaps.put("avm_360");
                        vhalCaps.put("windows_sunroof_trunk");
                        vhalCaps.put("brightness_ambient");
                        vhalCaps.put("live_telemetry");
                    }

                    CarSkillRepository.getInstance(appCtx).updateScannedAppsAndVhal(appsMap, vhalCaps);
                    String msg = "全车学习完成：记忆 " + apps.size() + " 个应用（第三方 " + thirdPartyCount
                            + " 个，直达协议 " + schemeCount + " 项）" + (vhalOk ? " · VHAL 车控已就绪" : "");
                    new ToolboxPrefs(appCtx).addLog("[智慧启源] " + msg);
                    postFinish(cb, true, msg);
                } catch (Throwable t) {
                    postFinish(cb, false, "学习失败：" + t.getMessage());
                } finally {
                    BUSY.set(false);
                }
            }
        });
    }

    /** Deep Accessibility screen-inspection learning for a selected 3rd-party app (e.g. NetEase Cloud Music). */
    public static void startAppScreenLearn(final Context ctx, final String pkg, final String label,
                                           final LearnCallback cb) {
        final ToolboxAccessibilityService svc = ToolboxAccessibilityService.getInstance();
        if (svc == null) {
            postFinish(cb, false, "请先在系统设置中开启无障碍服务，再进行应用识屏学习");
            return;
        }
        if (!BUSY.compareAndSet(false, true)) {
            postFinish(cb, false, "正在执行学习任务，请稍候");
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        EXEC.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    postProgress(cb, "正在打开「" + label + "」并识别首页结构…");
                    Intent launch = appCtx.getPackageManager().getLaunchIntentForPackage(pkg);
                    if (launch == null) {
                        postFinish(cb, false, "无法启动「" + label + "」");
                        return;
                    }
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    appCtx.startActivity(launch);
                    sleepQuiet(2_000L);

                    JSONObject pages = new JSONObject();
                    String homeRaw = svc.dumpCompactUiTreeJson(pkg);
                    JSONObject homeTree = new JSONObject(homeRaw);
                    JSONArray homeNodes = homeTree.optJSONArray("nodes");
                    JSONArray homeLandmarks = extractImportantLandmarks(homeNodes);
                    pages.put("home", new JSONObject()
                            .put("activity", homeTree.optString("activity", ""))
                            .put("landmarks", homeLandmarks));

                    // Probe up to 2 key tabs ("我的" / "搜索") to map deep sub-pages automatically
                    List<JSONObject> tabsToProbe = findTabsToProbe(homeNodes);
                    int probed = 0;
                    for (JSONObject tab : tabsToProbe) {
                        if (probed >= 2) break;
                        String tabName = tab.optString("t", tab.optString("d", "")).trim();
                        if (tabName.isEmpty()) continue;
                        postProgress(cb, "正在学习「" + label + "」页面：" + tabName + "…");
                        int tx = tab.optInt("x", -1);
                        int ty = tab.optInt("y", -1);
                        if (tx > 0 && ty > 0 && svc.tapScreenSync(tx, ty)) {
                            sleepQuiet(1_200L);
                            String subRaw = svc.dumpCompactUiTreeJson(pkg);
                            JSONObject subTree = new JSONObject(subRaw);
                            JSONArray subLandmarks = extractImportantLandmarks(subTree.optJSONArray("nodes"));
                            pages.put(tabName, new JSONObject()
                                    .put("activity", subTree.optString("activity", ""))
                                    .put("landmarks", subLandmarks));
                            probed++;
                            // If we entered a search overlay page, step back once before next tab
                            if (tabName.contains("搜")) {
                                svc.performBackSync();
                                sleepQuiet(700L);
                            }
                        }
                    }

                    CarSkillRepository.getInstance(appCtx).saveLearnedAppPages(pkg, label, pages);

                    // Return smoothly to 启源魔方
                    try {
                        Intent backCube = new Intent(appCtx, MainActivity.class);
                        backCube.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                        appCtx.startActivity(backCube);
                    } catch (Throwable ignored) {}

                    String msg = "已完成「" + label + "」识屏学习，记住 " + pages.length()
                            + " 个核心页面（共 " + countAllLandmarks(pages) + " 个可交互控件）";
                    new ToolboxPrefs(appCtx).addLog("[智慧启源] " + msg);
                    postFinish(cb, true, msg);
                } catch (Throwable t) {
                    postFinish(cb, false, "识屏学习异常：" + t.getMessage());
                } finally {
                    BUSY.set(false);
                }
            }
        });
    }

    private static JSONArray extractImportantLandmarks(JSONArray nodes) {
        JSONArray out = new JSONArray();
        if (nodes == null) return out;
        for (int i = 0; i < nodes.length() && out.length() < 36; i++) {
            JSONObject n = nodes.optJSONObject(i);
            if (n == null) continue;
            String t = n.optString("t", "");
            String d = n.optString("d", "");
            String id = n.optString("id", "");
            boolean interesting = !t.isEmpty() || !d.isEmpty() || n.optInt("e", 0) == 1
                    || (!id.isEmpty() && n.optInt("c", 0) == 1);
            if (!interesting) continue;
            try {
                JSONObject lm = new JSONObject();
                if (!t.isEmpty()) lm.put("t", t);
                if (!d.isEmpty()) lm.put("d", d);
                if (!id.isEmpty()) lm.put("id", id);
                if (n.optInt("e", 0) == 1) lm.put("e", 1);
                lm.put("x", n.optInt("x"));
                lm.put("y", n.optInt("y"));
                out.put(lm);
            } catch (Throwable ignored) {}
        }
        return out;
    }

    private static List<JSONObject> findTabsToProbe(JSONArray nodes) {
        List<JSONObject> found = new ArrayList<JSONObject>();
        if (nodes == null) return found;
        List<String> seen = new ArrayList<String>();
        for (String kw : LANDMARK_TAB_KEYWORDS) {
            for (int i = 0; i < nodes.length(); i++) {
                JSONObject n = nodes.optJSONObject(i);
                if (n == null) continue;
                String t = n.optString("t", "").trim();
                String d = n.optString("d", "").trim();
                String lbl = !t.isEmpty() ? t : d;
                if (lbl.isEmpty() || lbl.length() > 10) continue;
                if ((lbl.equals(kw) || lbl.contains(kw)) && !seen.contains(lbl)) {
                    seen.add(lbl);
                    found.add(n);
                    break;
                }
            }
        }
        return found;
    }

    private static int countAllLandmarks(JSONObject pages) {
        int total = 0;
        java.util.Iterator<String> it = pages.keys();
        while (it.hasNext()) {
            JSONObject p = pages.optJSONObject(it.next());
            if (p != null && p.optJSONArray("landmarks") != null) {
                total += p.optJSONArray("landmarks").length();
            }
        }
        return total;
    }

    private static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
    }

    private static void postProgress(final LearnCallback cb, final String msg) {
        if (cb == null) return;
        UI.post(new Runnable() {
            @Override public void run() { cb.onProgress(msg); }
        });
    }

    private static void postFinish(final LearnCallback cb, final boolean ok, final String msg) {
        if (cb == null) return;
        UI.post(new Runnable() {
            @Override public void run() { cb.onFinished(ok, msg); }
        });
    }
}
