package com.qiyuanq05.cube;

import android.os.Environment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Unified, clutter-free audio asset folder manager for 启源魔方.
 *
 * Root directory on car internal storage: `/sdcard/音效/`
 * Clean 4-branch top-level layout (zero stray folders):
 *   - `/sdcard/音效/行人提醒/`
 *   - `/sdcard/音效/倒车提示/`
 *   - `/sdcard/音效/车外喊话/`
 *   - `/sdcard/音效/智能播报/<26项清晰中文分类>/`
 *
 * Automatically creates all directories on app launch, migrates any legacy files from the old
 * `QiyuanExteriorAudio` folder into `音效/行人提醒` and deletes the empty old folder.
 */
public final class SoundLibraryManager {

    public static final String ROOT_FOLDER_NAME = "音效";
    private static final String LEGACY_EXT_FOLDER = "QiyuanExteriorAudio";

    public static final String CAT_AVAS = "avas";
    public static final String CAT_REVERSE = "reverse";
    public static final String CAT_MEGAPHONE = "megaphone";

    public static final class CategorySpec {
        public final String id;
        public final String group;
        public final String title;
        public final String relPath; // relative to /sdcard/音效/

        public CategorySpec(String id, String group, String title, String relPath) {
            this.id = id;
            this.group = group;
            this.title = title;
            this.relPath = relPath;
        }
    }

    public static final CategorySpec[] CATEGORIES = new CategorySpec[] {
            // Exterior Sound (灵犀随行)
            new CategorySpec(CAT_AVAS, "车外声音", "行人提醒", "行人提醒"),
            new CategorySpec(CAT_REVERSE, "车外声音", "倒车提示", "倒车提示"),
            new CategorySpec(CAT_MEGAPHONE, "车外声音", "车外喊话", "车外喊话"),

            // Smart Broadcast — 车门与安全
            new CategorySpec("door_fl", "车门与安全", "主驾车门", "智能播报/主驾车门"),
            new CategorySpec("door_fr", "车门与安全", "副驾车门", "智能播报/副驾车门"),
            new CategorySpec("door_rear", "车门与安全", "后排车门", "智能播报/后排车门"),
            new CategorySpec("trunk", "车门与安全", "后备箱尾门", "智能播报/后备箱尾门"),
            new CategorySpec("door_lock", "车门与安全", "车门落锁解锁", "智能播报/车门落锁解锁"),
            new CategorySpec("seatbelt", "车门与安全", "安全带", "智能播报/安全带"),
            new CategorySpec("window_open", "车门与安全", "未关车窗", "智能播报/未关车窗"),

            // Smart Broadcast — 智能辅助驾驶
            new CategorySpec("adas_l2", "智能辅助驾驶", "L2 辅助驾驶", "智能播报/L2辅助驾驶"),
            new CategorySpec("adas_acc", "智能辅助驾驶", "ACC 自适应巡航", "智能播报/ACC自适应巡航"),
            new CategorySpec("lane_depart", "智能辅助驾驶", "压线偏离报警", "智能播报/压线偏离报警"),
            new CategorySpec("lane_ready", "智能辅助驾驶", "L2 准许激活", "智能播报/L2准许激活"),
            new CategorySpec("hands_on", "智能辅助驾驶", "脱手接管方向盘", "智能播报/脱手接管方向盘"),
            new CategorySpec("front_start", "智能辅助驾驶", "前车起步", "智能播报/前车起步"),
            new CategorySpec("fcw_aeb", "智能辅助驾驶", "碰撞预警与急刹", "智能播报/碰撞预警与急刹"),
            new CategorySpec("hdc_esc", "智能辅助驾驶", "陡坡缓降与ESC", "智能播报/陡坡缓降与ESC"),

            // Smart Broadcast — 挡位与动力
            new CategorySpec("gear_shift", "挡位与动力", "换挡提醒", "智能播报/换挡提醒"),
            new CategorySpec("epb", "挡位与动力", "电子手刹", "智能播报/电子手刹"),
            new CategorySpec("auto_hold", "挡位与动力", "自动驻车", "智能播报/自动驻车"),
            new CategorySpec("engine_state", "挡位与动力", "发动机启停", "智能播报/发动机启停"),
            new CategorySpec("drive_mode", "挡位与动力", "动力模式", "智能播报/动力模式"),
            new CategorySpec("ignition", "挡位与动力", "车辆上下电", "智能播报/车辆上下电"),
            new CategorySpec("low_power", "挡位与动力", "低续航与低压", "智能播报/低续航与低压"),

            // Smart Broadcast — 灯光空调与告警
            new CategorySpec("hazard", "灯光空调与告警", "双闪警示灯", "智能播报/双闪警示灯"),
            new CategorySpec("lights", "灯光空调与告警", "远近光与夜间", "智能播报/远近光与夜间"),
            new CategorySpec("hvac_recirc", "灯光空调与告警", "空调内外循环", "智能播报/空调内外循环"),
            new CategorySpec("veh_warning", "灯光空调与告警", "车辆综合告警", "智能播报/车辆综合告警")
    };

    private SoundLibraryManager() {
    }

    public static CategorySpec findCategory(String categoryId) {
        if (categoryId == null) return null;
        for (CategorySpec spec : CATEGORIES) {
            if (spec.id.equals(categoryId)) return spec;
        }
        return null;
    }

    public static File getRootDir() {
        try {
            File ext = Environment.getExternalStorageDirectory();
            if (ext != null) {
                return new File(ext, ROOT_FOLDER_NAME);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public static File getCategoryDir(String categoryId) {
        File root = getRootDir();
        if (root == null) return null;
        CategorySpec spec = findCategory(categoryId);
        if (spec == null) return null;
        return new File(root, spec.relPath);
    }

    public static String getDisplayFolderPath(String categoryId) {
        CategorySpec spec = findCategory(categoryId);
        if (spec == null) return "/" + ROOT_FOLDER_NAME;
        return "/" + ROOT_FOLDER_NAME + "/" + spec.relPath;
    }

    /** Creates `/sdcard/音效/` and all categorized subfolders cleanly, migrating & pruning legacy folder. */
    public static void ensureAllDirectories() {
        try {
            File root = getRootDir();
            if (root == null) return;
            if (!root.exists()) {
                //noinspection ResultOfMethodCallIgnored
                root.mkdirs();
            }
            for (CategorySpec spec : CATEGORIES) {
                File sub = new File(root, spec.relPath);
                if (!sub.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    sub.mkdirs();
                }
            }
            migrateAndCleanLegacyFolder(root);
        } catch (Throwable ignored) {
        }
    }

    public static void ensureAllDirectoriesAsync() {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                ensureAllDirectories();
            }
        }, "catool-sound-dirs");
        t.setDaemon(true);
        t.start();
    }

    private static void migrateAndCleanLegacyFolder(File soundRoot) {
        try {
            File ext = Environment.getExternalStorageDirectory();
            if (ext == null) return;
            File legacy = new File(ext, LEGACY_EXT_FOLDER);
            if (!legacy.exists() || !legacy.isDirectory()) return;
            File[] items = legacy.listFiles();
            if (items != null && items.length > 0) {
                File avasDir = new File(soundRoot, "行人提醒");
                if (!avasDir.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    avasDir.mkdirs();
                }
                for (File f : items) {
                    if (f != null && f.isFile() && isSupportedAudioFile(f.getName())) {
                        File dst = new File(avasDir, f.getName());
                        if (!dst.exists()) {
                            if (!f.renameTo(dst)) {
                                copyFileQuietly(f, dst);
                                if (dst.isFile() && dst.length() == f.length()) {
                                    //noinspection ResultOfMethodCallIgnored
                                    f.delete();
                                }
                            }
                        }
                    }
                }
            }
            File[] remain = legacy.listFiles();
            if (remain == null || remain.length == 0) {
                //noinspection ResultOfMethodCallIgnored
                legacy.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    private static void copyFileQuietly(File src, File dst) {
        FileInputStream fis = null;
        FileOutputStream fos = null;
        try {
            fis = new FileInputStream(src);
            fos = new FileOutputStream(dst);
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = fis.read(buf)) > 0) {
                fos.write(buf, 0, n);
            }
            fos.flush();
        } catch (Throwable ignored) {
        } finally {
            if (fis != null) try { fis.close(); } catch (Throwable ignored) {}
            if (fos != null) try { fos.close(); } catch (Throwable ignored) {}
        }
    }

    /** Automatically scans ONLY the target category subfolder for supported user audio files. */
    public static List<File> scanCategoryFiles(String categoryId) {
        List<File> out = new ArrayList<File>();
        File dir = getCategoryDir(categoryId);
        if (dir == null) return out;
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            return out;
        }
        File[] files = dir.listFiles();
        if (files == null) return out;
        for (File f : files) {
            if (f == null || !f.isFile()) continue;
            String name = f.getName();
            if (name.startsWith(".")) continue;
            if (f.length() > 128 && isSupportedAudioFile(name)) {
                out.add(f);
            }
        }
        Collections.sort(out, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        return out;
    }

    /** Safely deletes a user audio file ONLY if it lives inside `/sdcard/音效/`. */
    public static boolean deleteUserAudioFile(File file) {
        if (file == null || !file.isFile()) return false;
        try {
            File root = getRootDir();
            if (root == null) return false;
            String rootCanon = root.getCanonicalPath();
            String fileCanon = file.getCanonicalPath();
            if (!fileCanon.startsWith(rootCanon + File.separator)) {
                return false;
            }
            return file.delete();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Saves an incoming audio stream pushed from 启源助手 directly into the category subfolder. */
    public static File saveIncomingAudio(String categoryId, String rawFileName, InputStream in,
                                         long expectedBytes, ProgressCallback cb) throws IOException {
        CategorySpec spec = findCategory(categoryId);
        if (spec == null) {
            throw new IOException("unknown_audio_category:" + categoryId);
        }
        File dir = getCategoryDir(categoryId);
        if (dir == null) {
            throw new IOException("storage_unavailable");
        }
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("mkdir_failed:" + dir.getAbsolutePath());
        }
        String safeName = sanitizeAudioFileName(rawFileName);
        if (!isSupportedAudioFile(safeName)) {
            throw new IOException("unsupported_audio_ext:" + safeName);
        }
        File tmp = new File(dir, ".tmp_" + System.currentTimeMillis() + "_" + safeName);
        File dst = new File(dir, safeName);
        long received = 0L;
        long lastNotify = 0L;
        FileOutputStream fos = new FileOutputStream(tmp, false);
        try {
            byte[] buf = new byte[32 * 1024];
            while (received < expectedBytes) {
                int want = (int) Math.min((long) buf.length, expectedBytes - received);
                int n = in.read(buf, 0, want);
                if (n <= 0) break;
                fos.write(buf, 0, n);
                received += n;
                long now = System.currentTimeMillis();
                if (cb != null && (now - lastNotify >= 80L || received == expectedBytes)) {
                    lastNotify = now;
                    cb.onProgress(received, expectedBytes);
                }
            }
            fos.flush();
            if (received != expectedBytes) {
                throw new IOException("incomplete_audio_upload");
            }
        } catch (IOException e) {
            try { fos.close(); } catch (Throwable ignored) {}
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw e;
        }
        fos.close();
        if (dst.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dst.delete();
        }
        if (!tmp.renameTo(dst)) {
            copyFileQuietly(tmp, dst);
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
        return dst;
    }

    public interface ProgressCallback {
        void onProgress(long received, long total);
    }

    public static String sanitizeAudioFileName(String raw) {
        String name = (raw == null) ? "" : raw.trim();
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) name = name.substring(slash + 1);
        name = name.replaceAll("[^A-Za-z0-9._\\-()\\[\\]\\u4e00-\\u9fa5]+", "_");
        while (name.startsWith(".")) name = name.substring(1);
        if (name.isEmpty()) name = "custom_" + System.currentTimeMillis() + ".mp3";
        return name;
    }

    public static boolean isSupportedAudioFile(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.US);
        return lower.endsWith(".mp3") || lower.endsWith(".wav") || lower.endsWith(".ogg")
                || lower.endsWith(".flac") || lower.endsWith(".m4a") || lower.endsWith(".aac");
    }

    public static String stripExtension(String fileName) {
        if (fileName == null) return "";
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }

    public static String formatFileSize(long bytes) {
        if (bytes >= 1024L * 1024L) {
            return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        }
        return String.format(Locale.US, "%.0f KB", Math.max(1.0, bytes / 1024.0));
    }

    /** Serializes all categories to JSON for 启源助手 wireless audio push. */
    public static String toCategoriesJson() {
        try {
            JSONArray arr = new JSONArray();
            for (CategorySpec spec : CATEGORIES) {
                JSONObject o = new JSONObject();
                o.put("id", spec.id);
                o.put("group", spec.group);
                o.put("title", spec.title);
                o.put("rel_path", spec.relPath);
                o.put("file_count", scanCategoryFiles(spec.id).size());
                arr.put(o);
            }
            JSONObject root = new JSONObject();
            root.put("ok", true);
            root.put("root_folder", ROOT_FOLDER_NAME);
            root.put("categories", arr);
            return root.toString();
        } catch (Throwable t) {
            return "{\"ok\":false,\"error\":\"" + t.getMessage() + "\"}";
        }
    }
}
