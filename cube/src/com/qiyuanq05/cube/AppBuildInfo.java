package com.qiyuanq05.cube;

import android.os.Build;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 应用版本与车型标识工具（纯本地，不包含任何网络/上报逻辑）。
 */
public final class AppBuildInfo {

    public static final String APP_VERSION = "2.3.2";

    private static final Pattern MODEL_CODE_RE = Pattern.compile(
            "(S\\d{3}[A-Z0-9_]*|C\\d{3}[A-Z0-9_]*|A\\d{2}[A-Z0-9_]*|Q\\d{2}[A-Z0-9_]*)");

    private AppBuildInfo() {
    }

    public static String detectCarModel() {
        String rawModel = safeStr(Build.MODEL);
        String rawDisplay = safeStr(Build.DISPLAY);
        String rawProduct = safeStr(Build.PRODUCT);

        String platformTag = extractQiyuanTag(rawDisplay);
        if (platformTag.isEmpty()) {
            platformTag = extractQiyuanTag(rawProduct);
        }

        String combined;
        if (!platformTag.isEmpty() && !rawModel.isEmpty() && !rawModel.contains(platformTag)) {
            combined = platformTag + "_" + rawModel;
        } else if (!platformTag.isEmpty()) {
            combined = platformTag;
        } else if (!rawModel.isEmpty()) {
            combined = rawModel;
        } else if (!rawProduct.isEmpty()) {
            combined = rawProduct;
        } else {
            combined = "UNKNOWN_CAR";
        }
        return sanitizeModel(combined);
    }

    private static String extractQiyuanTag(String text) {
        if (text == null || text.isEmpty()) return "";
        Matcher m = MODEL_CODE_RE.matcher(text.toUpperCase(Locale.US));
        if (m.find()) return m.group(1);
        return "";
    }

    private static String sanitizeModel(String s) {
        String cleaned = s == null ? "" : s.replaceAll("[^A-Za-z0-9._-]+", "_").replaceAll("^[_.-]+|[_.-]+$", "");
        if (cleaned.length() > 48) cleaned = cleaned.substring(0, 48);
        return cleaned.isEmpty() ? "UNKNOWN_CAR" : cleaned;
    }

    private static String safeStr(String s) {
        return s == null ? "" : s.trim();
    }
}
