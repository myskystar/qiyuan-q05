package com.qiyuanq05.cube;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Lightweight read-only ContentProvider exposing real car app Chinese labels and 84x84 PNG icons
 * to 启源助手 via `adb shell content read`:
 *   - `content://com.qiyuanq05.cube.appmeta/list` -> UTF-8 JSON mapping `pkg -> localized label`
 *   - `content://com.qiyuanq05.cube.appmeta/icons_b64?pkgs=p1,p2,...` -> lines of `pkg=<base64_png>`
 */
public final class CarAppMetaProvider extends ContentProvider {

    private static final int ICON_PX = 84;
    private static final int MAX_ICONS_PER_BATCH = 28;

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(final Uri uri, String mode) throws FileNotFoundException {
        final Context ctx = getContext();
        if (ctx == null || uri == null) {
            throw new FileNotFoundException("invalid_context_or_uri");
        }
        final String path = uri.getPath() == null ? "" : uri.getPath();
        try {
            final ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
            final ParcelFileDescriptor readEnd = pipe[0];
            final ParcelFileDescriptor writeEnd = pipe[1];
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    OutputStream os = null;
                    try {
                        os = new FileOutputStream(writeEnd.getFileDescriptor());
                        if ("/list".equals(path)) {
                            writeAppLabelsJson(ctx, os);
                        } else if ("/icons_b64".equals(path)) {
                            String pkgsParam = uri.getQueryParameter("pkgs");
                            writeIconsBase64(ctx, pkgsParam, os);
                        } else {
                            os.write("{}".getBytes(StandardCharsets.UTF_8));
                        }
                        os.flush();
                    } catch (Throwable ignored) {
                    } finally {
                        if (os != null) try { os.close(); } catch (Throwable ignored) {}
                        try { writeEnd.close(); } catch (Throwable ignored) {}
                    }
                }
            }, "catool-appmeta");
            t.setDaemon(true);
            t.start();
            return readEnd;
        } catch (Throwable t) {
            throw new FileNotFoundException(t.getMessage());
        }
    }

    private static void writeAppLabelsJson(Context ctx, OutputStream os) throws Exception {
        PackageManager pm = ctx.getPackageManager();
        JSONObject map = new JSONObject();
        List<PackageInfo> pkgs = pm.getInstalledPackages(PackageManager.MATCH_DISABLED_COMPONENTS
                | PackageManager.MATCH_UNINSTALLED_PACKAGES);
        if (pkgs != null) {
            for (PackageInfo pi : pkgs) {
                if (pi == null || pi.packageName == null || pi.applicationInfo == null) continue;
                try {
                    CharSequence cs = pm.getApplicationLabel(pi.applicationInfo);
                    String label = cs == null ? "" : cs.toString().trim();
                    if (!label.isEmpty() && !label.equals(pi.packageName)) {
                        map.put(pi.packageName, label);
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        os.write(map.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void writeIconsBase64(Context ctx, String pkgsCsv, OutputStream os) throws Exception {
        if (pkgsCsv == null || pkgsCsv.trim().isEmpty()) return;
        PackageManager pm = ctx.getPackageManager();
        String[] pkgs = pkgsCsv.split(",");
        int count = 0;
        for (String raw : pkgs) {
            if (count >= MAX_ICONS_PER_BATCH) break;
            String pkg = raw == null ? "" : raw.trim();
            if (pkg.isEmpty()) continue;
            count++;
            try {
                ApplicationInfo ai = pm.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES);
                Drawable d = pm.getApplicationIcon(ai);
                byte[] png = drawableToPngBytes(d);
                if (png != null && png.length > 0) {
                    String b64 = Base64.encodeToString(png, Base64.NO_WRAP);
                    os.write((pkg + "=" + b64 + "\n").getBytes(StandardCharsets.US_ASCII));
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static byte[] drawableToPngBytes(Drawable d) {
        if (d == null) return null;
        Bitmap bmp = null;
        boolean ownsBmp = true;
        try {
            if (d instanceof BitmapDrawable) {
                Bitmap src = ((BitmapDrawable) d).getBitmap();
                if (src != null && !src.isRecycled()) {
                    if (src.getWidth() == ICON_PX && src.getHeight() == ICON_PX) {
                        bmp = src;
                        ownsBmp = false;
                    } else {
                        bmp = Bitmap.createScaledBitmap(src, ICON_PX, ICON_PX, true);
                    }
                }
            }
            if (bmp == null) {
                bmp = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(bmp);
                d.setBounds(0, 0, ICON_PX, ICON_PX);
                d.draw(canvas);
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream(4096);
            bmp.compress(Bitmap.CompressFormat.PNG, 90, bos);
            return bos.toByteArray();
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (ownsBmp && bmp != null && !bmp.isRecycled()) {
                try { bmp.recycle(); } catch (Throwable ignored) {}
            }
        }
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return "application/octet-stream";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
