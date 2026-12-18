package com.qiyuanq05.cube;

import android.app.Activity;
import android.app.Dialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Software Manager ("软件管理") pane + on-demand P2P/LAN QR Push modal for 启源魔方.
 * Enforces strict use-and-release teardown of Wi-Fi P2P group when the push sheet closes.
 */
final class AppManagerPaneBuilder {

    private static final ExecutorService LOADER = Executors.newSingleThreadExecutor();
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static volatile WeakReference<Dialog> sActivePushDialog = new WeakReference<Dialog>(null);

    private static final class AppEntry {
        final String label;
        final String pkg;
        final String version;
        final long apkBytes;
        final boolean isSystem;
        final Drawable icon;

        AppEntry(String label, String pkg, String version, long apkBytes, boolean isSystem, Drawable icon) {
            this.label = label;
            this.pkg = pkg;
            this.version = version;
            this.apkBytes = apkBytes;
            this.isSystem = isSystem;
            this.icon = icon;
        }
    }

    private AppManagerPaneBuilder() {
    }

    static void dismissActivePushDialogIfAny() {
        Dialog d = sActivePushDialog.get();
        if (d != null && d.isShowing()) {
            try { d.dismiss(); } catch (Throwable ignored) {}
        }
        sActivePushDialog = new WeakReference<Dialog>(null);
        P2pPushSessionManager.getInstance().stopSession();
    }

    static View build(final Activity act, final CubeUiKit.CubeTheme t) {
        final LinearLayout page = new LinearLayout(act);
        page.setOrientation(LinearLayout.VERTICAL);

        final boolean[] showAll = new boolean[] { false };

        // ---- Top Action Card ----
        LinearLayout topCard = CubeUiKit.makeGroupedCard(act, t);
        topCard.setPadding(dp(act, 16), dp(act, 14), dp(act, 16), dp(act, 14));

        LinearLayout bar = new LinearLayout(act);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);

        final Button btnThird = CubeUiKit.makeActionButton(act, t, "第三方应用", true);
        final Button btnAll = CubeUiKit.makeActionButton(act, t, "全部应用", false);
        final Button btnRefresh = CubeUiKit.makeActionButton(act, t, "刷新", false);
        final Button btnPush = CubeUiKit.makeActionButton(act, t, "手机推送", true);

        int btnH = dp(act, 42);
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, btnH);
        lp1.rightMargin = dp(act, 8);
        bar.addView(btnThird, lp1);

        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, btnH);
        lp2.rightMargin = dp(act, 8);
        bar.addView(btnAll, lp2);

        bar.addView(new View(act), new LinearLayout.LayoutParams(0, 1, 1f));

        LinearLayout.LayoutParams lp3 = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, btnH);
        lp3.rightMargin = dp(act, 10);
        bar.addView(btnRefresh, lp3);

        bar.addView(btnPush, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, btnH));
        topCard.addView(bar);

        final TextView tvCount = new TextView(act);
        tvCount.setText("正在加载应用列表…");
        tvCount.setTextColor(t.textTertiary);
        CubeUiKit.setSp(tvCount, 12.5f);
        tvCount.setPadding(dp(act, 2), dp(act, 10), dp(act, 2), 0);
        topCard.addView(tvCount);
        page.addView(topCard);

        // Optional unknown-sources install permission hint (only if not yet allowed)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !canInstallUnknown(act)) {
            LinearLayout permCard = CubeUiKit.makeGroupedCard(act, t);
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            pLp.topMargin = dp(act, 12);
            permCard.setLayoutParams(pLp);
            CubeUiKit.addNavRow(act, t, permCard, "未知来源应用安装权限", "待开启", false,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            openUnknownSourceSettings(act);
                        }
                    });
            page.addView(permCard);
        }

        page.addView(CubeUiKit.makeSectionHeader(act, t, "已安装应用", 14));
        final LinearLayout listCard = CubeUiKit.makeGroupedCard(act, t);
        page.addView(listCard);

        final Runnable reload = new Runnable() {
            @Override
            public void run() {
                styleFilterButtons(act, t, btnThird, btnAll, showAll[0]);
                tvCount.setText("正在扫描车机应用…");
                loadAppsAsync(act, showAll[0], new AppsCallback() {
                    @Override
                    public void onLoaded(List<AppEntry> apps) {
                        if (act.isFinishing()) return;
                        tvCount.setText((showAll[0] ? "全部应用" : "第三方应用") + " · 共 " + apps.size() + " 项");
                        renderAppList(act, t, listCard, apps);
                    }
                });
            }
        };

        btnThird.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showAll[0] = false;
                reload.run();
            }
        });
        btnAll.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showAll[0] = true;
                reload.run();
            }
        });
        btnRefresh.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                reload.run();
            }
        });
        btnPush.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showPhonePushSheet(act, t, reload);
            }
        });

        reload.run();
        return page;
    }

    private interface AppsCallback {
        void onLoaded(List<AppEntry> apps);
    }

    private static void styleFilterButtons(Activity act, CubeUiKit.CubeTheme t, Button bThird, Button bAll, boolean showAll) {
        bThird.setTextColor(!showAll ? Color.WHITE : t.textPrimary);
        bThird.setBackground(!showAll
                ? CubeUiKit.roundedRect(t.primaryBtnBg, 0, 0, dp(act, 12))
                : CubeUiKit.makeSurfaceDrawable(act, t.btnTop, t.btnBottom, t.cardRimTop, t.btnStroke, 12));
        bAll.setTextColor(showAll ? Color.WHITE : t.textPrimary);
        bAll.setBackground(showAll
                ? CubeUiKit.roundedRect(t.primaryBtnBg, 0, 0, dp(act, 12))
                : CubeUiKit.makeSurfaceDrawable(act, t.btnTop, t.btnBottom, t.cardRimTop, t.btnStroke, 12));
    }

    private static void loadAppsAsync(final Activity act, final boolean includeSystem, final AppsCallback cb) {
        final PackageManager pm = act.getPackageManager();
        final String selfPkg = act.getPackageName();
        LOADER.execute(new Runnable() {
            @Override
            public void run() {
                final List<AppEntry> out = new ArrayList<AppEntry>();
                try {
                    List<PackageInfo> pkgs = pm.getInstalledPackages(0);
                    if (pkgs != null) {
                        for (PackageInfo pi : pkgs) {
                            if (pi == null || pi.applicationInfo == null) continue;
                            ApplicationInfo ai = pi.applicationInfo;
                            boolean sys = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                                    && (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
                            if (!includeSystem && sys) continue;
                            if (!includeSystem && selfPkg.equals(pi.packageName)) continue;
                            if (includeSystem && pm.getLaunchIntentForPackage(pi.packageName) == null && sys) {
                                continue; // Hide pure headless system services to keep list clean
                            }
                            CharSequence cs = pm.getApplicationLabel(ai);
                            String label = cs == null ? pi.packageName : cs.toString().trim();
                            String ver = pi.versionName == null ? "" : pi.versionName;
                            long size = 0L;
                            try {
                                if (ai.sourceDir != null) size = new File(ai.sourceDir).length();
                            } catch (Throwable ignored) {}
                            Drawable icon = null;
                            try { icon = pm.getApplicationIcon(ai); } catch (Throwable ignored) {}
                            out.add(new AppEntry(label, pi.packageName, ver, size, sys, icon));
                        }
                    }
                    Collections.sort(out, new Comparator<AppEntry>() {
                        @Override
                        public int compare(AppEntry a, AppEntry b) {
                            if (a.isSystem != b.isSystem) return a.isSystem ? 1 : -1;
                            return a.label.compareToIgnoreCase(b.label);
                        }
                    });
                } catch (Throwable ignored) {
                }
                UI.post(new Runnable() {
                    @Override public void run() { cb.onLoaded(out); }
                });
            }
        });
    }

    private static void renderAppList(final Activity act, final CubeUiKit.CubeTheme t,
                                      LinearLayout card, List<AppEntry> apps) {
        card.removeAllViews();
        if (apps.isEmpty()) {
            TextView empty = new TextView(act);
            empty.setText("暂无第三方应用，点击右上角「手机推送」即可免线安装");
            empty.setTextColor(t.textSecondary);
            CubeUiKit.setSp(empty, 14f);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(act, 20), dp(act, 36), dp(act, 20), dp(act, 36));
            card.addView(empty);
            return;
        }
        for (int i = 0; i < apps.size(); i++) {
            final AppEntry app = apps.get(i);
            if (i > 0) card.addView(CubeUiKit.makeInsetDivider(act, t));

            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(act, 16), dp(act, 12), dp(act, 16), dp(act, 12));

            ImageView iv = new ImageView(act);
            if (app.icon != null) iv.setImageDrawable(app.icon);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(dp(act, 38), dp(act, 38));
            icLp.rightMargin = dp(act, 14);
            row.addView(iv, icLp);

            LinearLayout col = new LinearLayout(act);
            col.setOrientation(LinearLayout.VERTICAL);

            TextView tvName = new TextView(act);
            tvName.setText(app.label);
            tvName.setTextColor(t.textPrimary);
            CubeUiKit.setSp(tvName, 15f);
            tvName.setTypeface(null, Typeface.BOLD);
            tvName.setSingleLine(true);
            tvName.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(tvName);

            String sub = (app.version.isEmpty() ? "" : ("v" + app.version + " · "))
                    + formatSize(app.apkBytes) + " · " + app.pkg;
            TextView tvSub = new TextView(act);
            tvSub.setText(sub);
            tvSub.setTextColor(t.textTertiary);
            CubeUiKit.setSp(tvSub, 11.5f);
            tvSub.setSingleLine(true);
            tvSub.setEllipsize(TextUtils.TruncateAt.END);
            tvSub.setPadding(0, dp(act, 2), 0, 0);
            col.addView(tvSub);

            LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            colLp.rightMargin = dp(act, 10);
            row.addView(col, colLp);

            Button btnOpen = CubeUiKit.makeActionButton(act, t, "打开", false);
            btnOpen.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { launchApp(act, app.pkg); }
            });
            LinearLayout.LayoutParams oLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(act, 36));
            oLp.rightMargin = dp(act, 8);
            row.addView(btnOpen, oLp);

            if (!app.isSystem) {
                Button btnDel = CubeUiKit.makeActionButton(act, t, "卸载", false);
                btnDel.setTextColor(t.statusRed);
                btnDel.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { requestUninstall(act, app.pkg); }
                });
                row.addView(btnDel, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(act, 36)));
            } else {
                Button btnInfo = CubeUiKit.makeActionButton(act, t, "详情", false);
                btnInfo.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { openAppDetails(act, app.pkg); }
                });
                row.addView(btnInfo, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(act, 36)));
            }
            card.addView(row);
        }
    }

    /** Opens the on-demand P2P + LAN QR code push sheet; strictly tears down P2P immediately on dismiss. */
    static void showPhonePushSheet(final Activity act, final CubeUiKit.CubeTheme t, final Runnable onAppChanged) {
        dismissActivePushDialogIfAny();

        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setGravity(Gravity.CENTER_VERTICAL);
        body.setPadding(dp(act, 20), dp(act, 16), dp(act, 20), dp(act, 16));

        // Left: Crisp White QR Frame
        LinearLayout qrBox = new LinearLayout(act);
        qrBox.setOrientation(LinearLayout.VERTICAL);
        qrBox.setGravity(Gravity.CENTER);
        qrBox.setBackground(CubeUiKit.roundedRect(Color.WHITE, t.cardRimBottom, CubeUiKit.hairlinePx(act), dp(act, 16)));
        qrBox.setPadding(dp(act, 10), dp(act, 10), dp(act, 10), dp(act, 10));

        final int qrPx = dp(act, 204);
        final ImageView ivQr = new ImageView(act);
        ivQr.setScaleType(ImageView.ScaleType.FIT_CENTER);
        qrBox.addView(ivQr, new LinearLayout.LayoutParams(qrPx, qrPx));

        LinearLayout.LayoutParams qrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        qrLp.rightMargin = dp(act, 20);
        body.addView(qrBox, qrLp);

        // Right: Live Connection Status + Transfer Progress
        LinearLayout infoCol = new LinearLayout(act);
        infoCol.setOrientation(LinearLayout.VERTICAL);

        final TextView tvBadge = CubeUiKit.makeStatusBadge(act, "正在建立直连通道…", t.accent, t.accentSoftTop);
        infoCol.addView(tvBadge, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        final TextView tvStatus = new TextView(act);
        tvStatus.setText("请使用手机「启源助手」扫描左侧二维码推送应用或音效");
        tvStatus.setTextColor(t.textPrimary);
        CubeUiKit.setSp(tvStatus, 15f);
        tvStatus.setTypeface(null, Typeface.BOLD);
        tvStatus.setPadding(0, dp(act, 12), 0, dp(act, 8));
        infoCol.addView(tvStatus);

        final TextView tvNetInfo = new TextView(act);
        tvNetInfo.setText("同局域网免切网直连 · 无局域网自动走 P2P 通道");
        tvNetInfo.setTextColor(t.textSecondary);
        CubeUiKit.setSp(tvNetInfo, 12.5f);
        infoCol.addView(tvNetInfo);

        final ProgressBar pb = new ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setProgress(0);
        pb.setVisibility(View.GONE);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(act, 10));
        pbLp.topMargin = dp(act, 12);
        infoCol.addView(pb, pbLp);

        final TextView tvTransfer = new TextView(act);
        tvTransfer.setTextColor(t.textSecondary);
        CubeUiKit.setSp(tvTransfer, 12.5f);
        tvTransfer.setPadding(0, dp(act, 6), 0, 0);
        tvTransfer.setVisibility(View.GONE);
        infoCol.addView(tvTransfer);

        TextView tvNote = new TextView(act);
        tvNote.setText("支持推送 APK 安装包及分类音效 · 关闭本窗口立即释放通道");
        tvNote.setTextColor(t.textTertiary);
        CubeUiKit.setSp(tvNote, 11.5f);
        tvNote.setPadding(0, dp(act, 14), 0, 0);
        infoCol.addView(tvNote);

        body.addView(infoCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final Dialog dlg = CubeModalKit.showModal(act, t, "手机无线推送（应用 / 音效）", body,
                null, null, null, null, "关闭并断开");
        if (dlg == null) return;
        sActivePushDialog = new WeakReference<Dialog>(dlg);

        dlg.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dialog) {
                P2pPushSessionManager.getInstance().stopSession();
                sActivePushDialog = new WeakReference<Dialog>(null);
            }
        });

        P2pPushSessionManager.getInstance().startSession(act, new P2pPushSessionManager.SessionListener() {
            @Override
            public void onSessionUpdated(P2pPushSessionManager.SessionSnapshot snap) {
                if (!dlg.isShowing() || act.isFinishing()) return;
                if (snap.p2pReady) {
                    tvBadge.setText("P2P 直连已就绪");
                    tvBadge.setTextColor(t.statusGreen);
                    tvStatus.setText("请用「启源助手」扫码推送应用或音效");
                    String detail = "直连热点：" + snap.p2pSsid
                            + (snap.lanIp.isEmpty() ? "" : ("\n局域网：" + snap.lanIp + ":" + CubeLanServer.PORT));
                    tvNetInfo.setText(detail);
                } else if (snap.p2pBusyOrUnavailable) {
                    tvBadge.setText(snap.lanIp.isEmpty() ? "等待局域网连接" : "局域网通道就绪");
                    tvBadge.setTextColor(snap.lanIp.isEmpty() ? t.statusAmber : t.statusGreen);
                    tvStatus.setText(snap.statusText);
                    tvNetInfo.setText(snap.lanIp.isEmpty()
                            ? "请将车机与手机连入同一 Wi-Fi 或热点"
                            : ("局域网地址：" + snap.lanIp + ":" + CubeLanServer.PORT + "（同网免切网）"));
                } else {
                    tvBadge.setText("建立直连通道中…");
                    tvStatus.setText(snap.statusText);
                }
                if (!snap.qrPayload.isEmpty()) {
                    Bitmap bmp = QrCodeGenerator.generateBitmap(snap.qrPayload, qrPx);
                    if (bmp != null) ivQr.setImageBitmap(bmp);
                }
            }

            @Override
            public void onTransferProgress(String fileName, long receivedBytes, long totalBytes, String phase) {
                if (!dlg.isShowing() || act.isFinishing()) return;
                int pct = totalBytes > 0 ? (int) Math.min(100L, (receivedBytes * 100L) / totalBytes) : 0;
                pb.setVisibility(View.VISIBLE);
                pb.setProgress(pct);
                tvTransfer.setVisibility(View.VISIBLE);
                if ("committing".equals(phase)) {
                    tvBadge.setText("正在校验安装包…");
                    tvBadge.setTextColor(t.accent);
                    tvTransfer.setText(fileName + " · 即将弹出系统安装确认窗");
                } else if ("receiving_audio".equals(phase)) {
                    tvBadge.setText("正在接收音效 " + pct + "%");
                    tvBadge.setTextColor(t.accent);
                    tvTransfer.setText(fileName + " · " + formatSize(receivedBytes) + " / " + formatSize(totalBytes));
                } else {
                    tvBadge.setText("正在高速接收 " + pct + "%");
                    tvBadge.setTextColor(t.accent);
                    tvTransfer.setText(fileName + " · " + formatSize(receivedBytes) + " / " + formatSize(totalBytes));
                }
            }

            @Override
            public void onInstallOutcome(boolean success, boolean aborted, String packageName, String message) {
                if (!dlg.isShowing() || act.isFinishing()) return;
                pb.setVisibility(View.GONE);
                tvTransfer.setVisibility(View.VISIBLE);
                tvTransfer.setText(message);
                boolean isAudio = packageName != null && packageName.startsWith("audio:");
                if (success) {
                    tvBadge.setText(isAudio ? "音效已保存 · 随时可选用" : "安装完成 · 残留已清理");
                    tvBadge.setTextColor(t.statusGreen);
                    if (onAppChanged != null) onAppChanged.run();
                } else if (aborted) {
                    tvBadge.setText("已取消 · 残留已清理");
                    tvBadge.setTextColor(t.statusAmber);
                } else {
                    tvBadge.setText(isAudio ? "音效保存失败" : "安装未完成");
                    tvBadge.setTextColor(t.statusRed);
                }
            }
        });
    }

    private static boolean canInstallUnknown(Activity act) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true;
        try {
            return act.getPackageManager().canRequestPackageInstalls();
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static void openUnknownSourceSettings(Activity act) {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + act.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(act, "请通过启源助手执行一键授权", Toast.LENGTH_LONG).show();
        }
    }

    private static void launchApp(Activity act, String pkg) {
        try {
            Intent i = act.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                act.startActivity(i);
                return;
            }
            Toast.makeText(act, "该应用无可启动主界面", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(act, "启动失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private static void requestUninstall(Activity act, String pkg) {
        try {
            Intent i = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(act, "无法调起卸载：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private static void openAppDetails(Activity act, String pkg) {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
        } catch (Throwable ignored) {
        }
    }

    private static String formatSize(long bytes) {
        if (bytes >= 1024L * 1024L) {
            return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        }
        return String.format(Locale.US, "%.0f KB", Math.max(1.0, bytes / 1024.0));
    }

    private static int dp(Activity act, int v) {
        return CubeUiKit.dp(act, v);
    }
}
