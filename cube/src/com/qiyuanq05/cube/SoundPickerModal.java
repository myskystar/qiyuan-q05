package com.qiyuanq05.cube;

import android.app.Activity;
import android.app.Dialog;
import android.content.DialogInterface;
import android.content.res.AssetFileDescriptor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Unified In-Cabin Audio Selector Modal for 启源魔方 (AVAS, Reverse, and all 26 Smart Broadcast rules).
 *
 * Behavior strictly matching user UX spec:
 * 1. Auto-scans the category's dedicated subfolder under `/sdcard/音效/` and lists Built-in default(s)
 *    + all scanned user audio files.
 * 2. Tapping an audio row selects it as the pending choice AND plays an IN-CABIN preview (`USAGE_MEDIA`):
 *    - Tap a playing row -> immediately stops preview (play/stop toggle!).
 *    - Tap again -> replays preview; tap another row -> switches preview immediately.
 *    - Does NOT close the modal or commit the setting until the user taps「确定」!
 * 3. Every non-built-in user file shows a right-side「删除」button that physically deletes the file
 *    from `/sdcard/音效/...` and refreshes the list (falling back to built-in default if deleted).
 * 4. Supports both single-slot pickers (e.g. 行人提醒) and multi-slot rules (e.g. 主驾门打开 / 主驾门关闭).
 */
final class SoundPickerModal {

    static final class BuiltinOption {
        final String key;       // e.g. "" for default built-in, or "builtin:chime"
        final String title;
        final String subtitle;
        final String assetPath; // asset path under assets/

        BuiltinOption(String key, String title, String subtitle, String assetPath) {
            this.key = key == null ? "" : key;
            this.title = title;
            this.subtitle = subtitle == null ? "" : subtitle;
            this.assetPath = assetPath;
        }
    }

    static final class SlotSpec {
        final String slotId;
        final String slotLabel;
        final String initialSelection; // "" or builtin key, or absolute file path
        final List<BuiltinOption> builtins;

        SlotSpec(String slotId, String slotLabel, String initialSelection, List<BuiltinOption> builtins) {
            this.slotId = slotId;
            this.slotLabel = slotLabel;
            this.initialSelection = initialSelection == null ? "" : initialSelection;
            this.builtins = builtins;
        }
    }

    interface ConfirmCallback {
        /** Called ONLY when user taps「确定」. Map: slotId -> selected key (builtin key or absolute file path). */
        void onConfirm(Map<String, String> selections);
    }

    interface FileDeletedCallback {
        void onFileDeleted(File deletedFile);
    }

    private SoundPickerModal() {
    }

    /** Convenience launcher for single-slot categories (e.g. 行人提醒, 倒车提示). */
    static void showSingle(Activity act, CubeUiKit.CubeTheme t, String title, String categoryId,
                           List<BuiltinOption> builtins, String currentSelection,
                           final ConfirmCallback onConfirm, FileDeletedCallback onFileDeleted) {
        List<SlotSpec> slots = new ArrayList<SlotSpec>();
        slots.add(new SlotSpec("single", title, currentSelection, builtins));
        showMulti(act, t, title, categoryId, slots, onConfirm, onFileDeleted);
    }

    /** Full launcher supporting 1..N sub-event slots sharing one category folder (e.g. 开门/关门). */
    static void showMulti(final Activity act, final CubeUiKit.CubeTheme t, String title,
                          final String categoryId, final List<SlotSpec> slots,
                          final ConfirmCallback onConfirm, final FileDeletedCallback onFileDeleted) {
        if (act == null || act.isFinishing() || slots == null || slots.isEmpty()) return;

        final MediaPlayer[] previewPlayer = new MediaPlayer[1];
        final String[] playingKey = new String[] { null };
        final int[] activeSlotIdx = new int[] { 0 };
        final Map<String, String> pendingSelections = new LinkedHashMap<String, String>();
        for (SlotSpec s : slots) {
            String init = s.initialSelection;
            if (!isBuiltinKey(s, init) && (init.isEmpty() || !new File(init).isFile())) {
                init = s.builtins.isEmpty() ? "" : s.builtins.get(0).key;
            }
            pendingSelections.put(s.slotId, init);
        }

        final Runnable stopPreview = new Runnable() {
            @Override
            public void run() {
                playingKey[0] = null;
                MediaPlayer mp = previewPlayer[0];
                previewPlayer[0] = null;
                if (mp != null) {
                    try { mp.setVolume(0f, 0f); } catch (Throwable ignored) {}
                    try { if (mp.isPlaying()) mp.pause(); } catch (Throwable ignored) {}
                    try { mp.stop(); } catch (Throwable ignored) {}
                    try { mp.reset(); } catch (Throwable ignored) {}
                    try { mp.release(); } catch (Throwable ignored) {}
                }
            }
        };

        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(act, 18), dp(act, 10), dp(act, 18), dp(act, 10));

        // Folder hint & interaction cue
        TextView tvHint = new TextView(act);
        tvHint.setText("点击任意音效在车内试听（再点即停），点击右下角「确定」后正式生效 · 扫描目录："
                + SoundLibraryManager.getDisplayFolderPath(categoryId));
        tvHint.setTextColor(t.textSecondary);
        CubeUiKit.setSp(tvHint, 12f);
        tvHint.setPadding(dp(act, 2), 0, dp(act, 2), dp(act, 10));
        root.addView(tvHint);

        // Optional sub-event selector pills (for rules like 主驾门打开 / 主驾门关闭)
        final LinearLayout slotPillRow = new LinearLayout(act);
        slotPillRow.setOrientation(LinearLayout.HORIZONTAL);
        slotPillRow.setGravity(Gravity.CENTER_VERTICAL);
        if (slots.size() > 1) {
            HorizontalScrollView hsv = new HorizontalScrollView(act);
            hsv.setHorizontalScrollBarEnabled(false);
            hsv.addView(slotPillRow);
            LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            hLp.bottomMargin = dp(act, 10);
            root.addView(hsv, hLp);
        }

        // Scrollable audio list container
        ScrollView sv = new ScrollView(act);
        sv.setVerticalScrollBarEnabled(true);
        final LinearLayout listHost = new LinearLayout(act);
        listHost.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listHost);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(act, 300));
        root.addView(sv, svLp);

        final Runnable[] renderAllRef = new Runnable[1];

        final Runnable renderAll = new Runnable() {
            @Override
            public void run() {
                final SlotSpec curSlot = slots.get(activeSlotIdx[0]);
                final String selectedVal = pendingSelections.get(curSlot.slotId);

                // Render slot tabs if multi-slot
                if (slots.size() > 1) {
                    slotPillRow.removeAllViews();
                    for (int i = 0; i < slots.size(); i++) {
                        final int idx = i;
                        SlotSpec sp = slots.get(i);
                        boolean active = (i == activeSlotIdx[0]);
                        String curVal = pendingSelections.get(sp.slotId);
                        boolean customized = curVal != null && !curVal.isEmpty() && !isBuiltinKey(sp, curVal);
                        Button b = CubeUiKit.makeActionButton(
                                act, t,
                                sp.slotLabel + (customized ? " · 自定义" : ""),
                                active);
                        CubeUiKit.setSp(b, 12.5f);
                        b.setPadding(dp(act, 14), 0, dp(act, 14), 0);
                        b.setOnClickListener(new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                if (activeSlotIdx[0] != idx) {
                                    stopPreview.run();
                                    activeSlotIdx[0] = idx;
                                    renderAllRef[0].run();
                                }
                            }
                        });
                        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT, dp(act, 36));
                        if (i > 0) lp.leftMargin = dp(act, 8);
                        slotPillRow.addView(b, lp);
                    }
                }

                listHost.removeAllViews();
                List<File> scannedFiles = SoundLibraryManager.scanCategoryFiles(categoryId);

                // 1. Built-in default option(s)
                for (final BuiltinOption bo : curSlot.builtins) {
                    final String itemKey = "builtin:" + curSlot.slotId + ":" + bo.key;
                    boolean isSel = bo.key.equals(selectedVal);
                    boolean isPlay = itemKey.equals(playingKey[0]);
                    listHost.addView(buildAudioRow(
                            act, t,
                            bo.title,
                            bo.subtitle.isEmpty() ? "软件自带默认音效" : bo.subtitle,
                            true, isSel, isPlay,
                            new View.OnClickListener() {
                                @Override
                                public void onClick(View v) {
                                    pendingSelections.put(curSlot.slotId, bo.key);
                                    if (itemKey.equals(playingKey[0])) {
                                        stopPreview.run();
                                    } else {
                                        playInCabinAsset(act, bo.assetPath, itemKey, previewPlayer, playingKey,
                                                stopPreview, renderAllRef[0]);
                                    }
                                    renderAllRef[0].run();
                                }
                            },
                            null));
                }

                // 2. Auto-scanned custom files in category folder
                if (scannedFiles.isEmpty()) {
                    TextView tvEmpty = new TextView(act);
                    tvEmpty.setText("当前分类文件夹暂无自定义音效。\n可通过「启源助手 → 无线推送 → 推送音效」直传，或将音频放入 "
                            + SoundLibraryManager.getDisplayFolderPath(categoryId));
                    tvEmpty.setTextColor(t.textTertiary);
                    CubeUiKit.setSp(tvEmpty, 12.5f);
                    tvEmpty.setGravity(Gravity.CENTER);
                    tvEmpty.setPadding(dp(act, 14), dp(act, 20), dp(act, 14), dp(act, 20));
                    listHost.addView(tvEmpty);
                } else {
                    for (final File f : scannedFiles) {
                        final String absPath = f.getAbsolutePath();
                        final String itemKey = "file:" + absPath;
                        boolean isSel = absPath.equals(selectedVal);
                        boolean isPlay = itemKey.equals(playingKey[0]);
                        String sub = SoundLibraryManager.formatFileSize(f.length()) + " · 自定义音效";
                        listHost.addView(buildAudioRow(
                                act, t,
                                SoundLibraryManager.stripExtension(f.getName()),
                                sub,
                                false, isSel, isPlay,
                                new View.OnClickListener() {
                                    @Override
                                    public void onClick(View v) {
                                        pendingSelections.put(curSlot.slotId, absPath);
                                        if (itemKey.equals(playingKey[0])) {
                                            stopPreview.run();
                                        } else {
                                            playInCabinFile(act, f, itemKey, previewPlayer, playingKey,
                                                    stopPreview, renderAllRef[0]);
                                        }
                                        renderAllRef[0].run();
                                    }
                                },
                                new View.OnClickListener() {
                                    @Override
                                    public void onClick(View v) {
                                        if (itemKey.equals(playingKey[0])) {
                                            stopPreview.run();
                                        }
                                        boolean ok = SoundLibraryManager.deleteUserAudioFile(f);
                                        if (ok) {
                                            // Reset any slot referencing this deleted file back to built-in default
                                            for (SlotSpec sp : slots) {
                                                if (absPath.equals(pendingSelections.get(sp.slotId))) {
                                                    String defKey = sp.builtins.isEmpty() ? "" : sp.builtins.get(0).key;
                                                    pendingSelections.put(sp.slotId, defKey);
                                                }
                                            }
                                            if (onFileDeleted != null) onFileDeleted.onFileDeleted(f);
                                            Toast.makeText(act, "已删除音效：" + f.getName(), Toast.LENGTH_SHORT).show();
                                            renderAllRef[0].run();
                                        } else {
                                            Toast.makeText(act, "删除失败，请检查存储权限", Toast.LENGTH_SHORT).show();
                                        }
                                    }
                                }));
                    }
                }
            }
        };
        renderAllRef[0] = renderAll;
        renderAll.run();

        Dialog dlg = CubeModalKit.showModal(
                act, t, title, root,
                "确定",
                new CubeModalKit.DialogAction() {
                    @Override
                    public void onClick(Dialog dialog) {
                        stopPreview.run();
                        dialog.dismiss();
                        if (onConfirm != null) {
                            onConfirm.onConfirm(new LinkedHashMap<String, String>(pendingSelections));
                        }
                    }
                },
                null, null,
                "取消");
        if (dlg != null) {
            dlg.setOnDismissListener(new DialogInterface.OnDismissListener() {
                @Override
                public void onDismiss(DialogInterface dialog) {
                    stopPreview.run();
                }
            });
        }
    }

    private static View buildAudioRow(Activity act, CubeUiKit.CubeTheme t,
                                      String title, String subtitle,
                                      boolean isBuiltin, boolean selected, boolean playing,
                                      View.OnClickListener onRowClick,
                                      View.OnClickListener onDeleteClick) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(act, 14), dp(act, 10), dp(act, 12), dp(act, 10));
        row.setBackground(CubeUiKit.roundedRect(
                selected ? t.accentSoftTop : t.btnTop,
                selected ? t.accent : t.btnStroke,
                selected ? dp(act, 2) : CubeUiKit.hairlinePx(act),
                dp(act, 12)));
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rLp.bottomMargin = dp(act, 8);
        row.setLayoutParams(rLp);
        row.setOnClickListener(onRowClick);

        // Selection indicator
        TextView tvCheck = new TextView(act);
        tvCheck.setText(selected ? "●" : "○");
        tvCheck.setTextColor(selected ? t.accent : t.textTertiary);
        CubeUiKit.setSp(tvCheck, 16f);
        tvCheck.setPadding(0, 0, dp(act, 10), 0);
        row.addView(tvCheck);

        // Title + Subtitle
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);

        LinearLayout titleLine = new LinearLayout(act);
        titleLine.setOrientation(LinearLayout.HORIZONTAL);
        titleLine.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvT = new TextView(act);
        tvT.setText(title);
        tvT.setTextColor(selected ? t.accent : t.textPrimary);
        CubeUiKit.setSp(tvT, 14.5f);
        tvT.setTypeface(null, Typeface.BOLD);
        tvT.setSingleLine(true);
        tvT.setEllipsize(TextUtils.TruncateAt.END);
        titleLine.addView(tvT, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        if (isBuiltin) {
            TextView tag = CubeUiKit.makeStatusBadge(act, "自带", t.accent, t.accentSoftTop);
            CubeUiKit.setSp(tag, 10.5f);
            LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tagLp.leftMargin = dp(act, 8);
            titleLine.addView(tag, tagLp);
        }
        col.addView(titleLine);

        TextView tvSub = new TextView(act);
        tvSub.setText(subtitle);
        tvSub.setTextColor(t.textSecondary);
        CubeUiKit.setSp(tvSub, 11.5f);
        tvSub.setSingleLine(true);
        tvSub.setEllipsize(TextUtils.TruncateAt.END);
        tvSub.setPadding(0, dp(act, 2), 0, 0);
        col.addView(tvSub);

        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        colLp.rightMargin = dp(act, 8);
        row.addView(col, colLp);

        // Play / Stop status pill
        TextView tvPlay = new TextView(act);
        tvPlay.setText(playing ? "■ 停止" : "▶ 试听");
        tvPlay.setTextColor(playing ? Color.WHITE : t.accent);
        CubeUiKit.setSp(tvPlay, 12f);
        tvPlay.setTypeface(null, Typeface.BOLD);
        tvPlay.setPadding(dp(act, 10), dp(act, 5), dp(act, 10), dp(act, 5));
        tvPlay.setBackground(CubeUiKit.roundedRect(
                playing ? t.accent : t.accentSoftTop,
                0, 0, dp(act, 10)));
        row.addView(tvPlay);

        // Delete button ONLY for non-built-in user audio files
        if (!isBuiltin && onDeleteClick != null) {
            Button btnDel = CubeUiKit.makeActionButton(act, t, "删除", false);
            btnDel.setTextColor(t.statusRed);
            CubeUiKit.setSp(btnDel, 12f);
            btnDel.setPadding(dp(act, 10), 0, dp(act, 10), 0);
            btnDel.setOnClickListener(onDeleteClick);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(act, 34));
            dLp.leftMargin = dp(act, 8);
            row.addView(btnDel, dLp);
        }

        return row;
    }

    private static boolean isBuiltinKey(SlotSpec slot, String key) {
        if (key == null) return false;
        for (BuiltinOption bo : slot.builtins) {
            if (bo.key.equals(key)) return true;
        }
        return false;
    }

    /** Plays an asset IN-CABIN (`USAGE_MEDIA`) so previewing sounds never blasts outside the car. */
    private static void playInCabinAsset(final Activity act, String assetPath, final String itemKey,
                                         final MediaPlayer[] holder, final String[] playingKey,
                                         final Runnable stopPreview, final Runnable onUiRefresh) {
        stopPreview.run();
        if (assetPath == null || assetPath.isEmpty()) return;
        AssetFileDescriptor afd = null;
        try {
            afd = act.getAssets().openFd(assetPath);
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            afd.close();
            afd = null;
            mp.setLooping(false);
            mp.prepare();
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer p) {
                    if (itemKey.equals(playingKey[0])) {
                        stopPreview.run();
                        if (!act.isFinishing() && onUiRefresh != null) onUiRefresh.run();
                    }
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer p, int what, int extra) {
                    stopPreview.run();
                    if (!act.isFinishing() && onUiRefresh != null) onUiRefresh.run();
                    return true;
                }
            });
            holder[0] = mp;
            playingKey[0] = itemKey;
            mp.start();
        } catch (Throwable t) {
            stopPreview.run();
            Toast.makeText(act, "试听失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        } finally {
            if (afd != null) try { afd.close(); } catch (Throwable ignored) {}
        }
    }

    /** Plays a user file IN-CABIN (`USAGE_MEDIA`) for preview. */
    private static void playInCabinFile(final Activity act, File file, final String itemKey,
                                        final MediaPlayer[] holder, final String[] playingKey,
                                        final Runnable stopPreview, final Runnable onUiRefresh) {
        stopPreview.run();
        if (file == null || !file.isFile()) return;
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            mp.setDataSource(file.getAbsolutePath());
            mp.setLooping(false);
            mp.prepare();
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer p) {
                    if (itemKey.equals(playingKey[0])) {
                        stopPreview.run();
                        if (!act.isFinishing() && onUiRefresh != null) onUiRefresh.run();
                    }
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer p, int what, int extra) {
                    stopPreview.run();
                    if (!act.isFinishing() && onUiRefresh != null) onUiRefresh.run();
                    return true;
                }
            });
            holder[0] = mp;
            playingKey[0] = itemKey;
            mp.start();
        } catch (Throwable t) {
            stopPreview.run();
            Toast.makeText(act, "试听失败（音频格式可能不受支持）：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private static int dp(Activity act, int v) {
        return CubeUiKit.dp(act, v);
    }
}
