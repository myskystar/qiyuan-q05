package com.qiyuanq05.cube;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Local privacy & sensitive-data sanitizer executed BEFORE persisting or uploading car logs.
 * Strips IMEI/MEID/IMSI/ICCID, hardware serial numbers (ro.serialno / SN / T-Box SN),
 * VIN, MAC/BSSID, Chinese license plates, GPS coordinates, ID cards, mobile numbers,
 * personal emails, auth tokens/cookies/passwords, and ADB debug passwords.
 */
public final class LogSanitizer {

    private static final Pattern BEARER_PATTERN = Pattern.compile(
            "\\b(Bearer|Basic)\\s+[A-Za-z0-9\\-._~+/]+=*",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern API_SK_KEY_PATTERN = Pattern.compile(
            "\\bsk-[A-Za-z0-9_\\-]{16,}\\b"
    );

    private static final Pattern KEYED_SENSITIVE_PATTERN = Pattern.compile(
            "((?:\"|\\b)(?:password|passwd|pwd|passcode|secret|token|access_?token|refresh_?token|id_?token|"
                    + "api_?key|apikey|authorization|cookie|set-cookie|session_?id|private_?key|wifi_?psk|preSharedKey|"
                    + "imei\\d?|meid|imsi|iccid|esn|sim_?serial|subscriber_?id|device_?sn|serial_?no|serialno|"
                    + "ro\\.serialno|ro\\.boot\\.serialno|persist\\.sys\\.sn|tbox_?sn|ecu_?sn|sn_?code|android_?id|"
                    + "vin|vin_?code|car_?vin|frame_?no|chassis_?no|plate_?no|license_?plate|"
                    + "mac_?addr|bt_?mac|wifi_?mac|bssid)(?:\"|\\b)\\s*[:=]\\s*\"?)([^\\s\"',;&}\\]]+)",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern KEYED_GPS_PATTERN = Pattern.compile(
            "((?:\"|\\b)(?:lat|latitude|lon|lng|longitude)(?:\"|\\b)\\s*[:=：]\\s*\"?)(-?\\d{1,3}\\.\\d{3,})",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern LOCATION_BRACKET_GPS_PATTERN = Pattern.compile(
            "(Location\\[[A-Za-z]+\\s+)(-?\\d{1,3}\\.\\d{3,}\\s*,\\s*-?\\d{1,3}\\.\\d{3,})"
    );

    private static final Pattern AMAP_ADDR_PATTERN = Pattern.compile(
            "((?:province|city|district|street|streetNum|aoiName|poiName|address)\\s*[:=：]\\s*)([^#\\s,;\"'}\\]]+)",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern NMEA_GPS_PATTERN = Pattern.compile(
            "\\$(?:GN|GP|GL|BD)(?:GGA|RMC|GLL|VTG)[^\\r\\n]*"
    );


    private static final Pattern VIN_PATTERN = Pattern.compile(
            "\\bL[A-HJ-NPR-Z][A-HJ-NPR-Z0-9]{15}\\b"
    );

    private static final Pattern ICCID_PATTERN = Pattern.compile(
            "(?<!\\d)8986\\d{15,16}(?!\\d)"
    );

    private static final Pattern IMSI_PATTERN = Pattern.compile(
            "(?<!\\d)460(?:0[0-9]|1[0-5]|20)\\d{10}(?!\\d)"
    );

    private static final Pattern IMEI_PATTERN = Pattern.compile(
            "(?<!\\d)(?:86|35)\\d{13}(?!\\d)"
    );

    private static final Pattern MAC_PATTERN = Pattern.compile(
            "\\b(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}\\b"
    );

    private static final Pattern IDCARD_PATTERN = Pattern.compile(
            "(?<!\\d)[1-9]\\d{5}(?:19|20)\\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01])\\d{3}[\\dXx](?!\\d)"
    );

    private static final Pattern PLATE_PATTERN = Pattern.compile(
            "[京津沪渝冀豫云辽黑湘皖鲁新苏浙赣鄂桂甘晋蒙陕吉闽贵粤青藏川宁琼][A-Z][A-HJ-NP-Z0-9]{5,6}"
    );

    private static final Pattern MOBILE_PATTERN = Pattern.compile(
            "(?<!\\d)(1[3-9]\\d)\\d{4}(\\d{4})(?!\\d)"
    );

    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "\\b([A-Za-z0-9._%+-]{1,64})@([A-Za-z0-9.-]+\\.[A-Za-z]{2,})\\b"
    );

    private LogSanitizer() {
    }

    public static String sanitizeLine(String line) {
        if (line == null || line.isEmpty()) return "";
        String s = line;
        s = BEARER_PATTERN.matcher(s).replaceAll("$1 [REDACTED]");
        s = API_SK_KEY_PATTERN.matcher(s).replaceAll("[REDACTED_API_KEY]");
        s = KEYED_SENSITIVE_PATTERN.matcher(s).replaceAll("$1[REDACTED]");
        s = KEYED_GPS_PATTERN.matcher(s).replaceAll("$1[REDACTED_GPS]");
        if (s.contains("Location[")) {
            s = LOCATION_BRACKET_GPS_PATTERN.matcher(s).replaceAll("$1[REDACTED_GPS]");
        }
        if (s.contains("province") || s.contains("city") || s.contains("district") || s.contains("address")) {
            s = AMAP_ADDR_PATTERN.matcher(s).replaceAll("$1[REDACTED_ADDR]");
        }
        if (s.indexOf('$') >= 0) {
            s = NMEA_GPS_PATTERN.matcher(s).replaceAll("[REDACTED_NMEA]");
        }
        s = VIN_PATTERN.matcher(s).replaceAll("[REDACTED_VIN]");
        s = ICCID_PATTERN.matcher(s).replaceAll("8986***[REDACTED_ICCID]");
        s = IMSI_PATTERN.matcher(s).replaceAll("460***[REDACTED_IMSI]");
        s = IMEI_PATTERN.matcher(s).replaceAll("[REDACTED_IMEI]");
        s = redactMacs(s);
        s = IDCARD_PATTERN.matcher(s).replaceAll("[REDACTED_IDCARD]");
        s = PLATE_PATTERN.matcher(s).replaceAll("[REDACTED_PLATE]");
        s = MOBILE_PATTERN.matcher(s).replaceAll("$1****$2");
        s = redactEmails(s);
        return s;
    }

    public static String sanitizeMultiline(String text) {
        if (text == null || text.isEmpty()) return "";
        String[] lines = text.split("\\r?\\n", -1);
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) sb.append('\n');
            sb.append(sanitizeLine(lines[i]));
        }
        return sb.toString();
    }

    private static String redactMacs(String input) {
        if (input.indexOf(':') < 0) return input;
        Matcher m = MAC_PATTERN.matcher(input);
        StringBuffer sb = new StringBuffer();
        boolean found = false;
        while (m.find()) {
            found = true;
            String val = m.group();
            if ("00:00:00:00:00:00".equals(val) || "02:00:00:00:00:00".equals(val)) {
                m.appendReplacement(sb, Matcher.quoteReplacement(val));
            } else {
                m.appendReplacement(sb, "[REDACTED_MAC]");
            }
        }
        if (!found) return input;
        m.appendTail(sb);
        return sb.toString();
    }

    private static String redactEmails(String input) {
        if (input.indexOf('@') < 0) return input;
        Matcher m = EMAIL_PATTERN.matcher(input);
        StringBuffer sb = new StringBuffer();
        boolean found = false;
        while (m.find()) {
            found = true;
            String full = m.group();
            if ("auto_release@auto-pai.com".equalsIgnoreCase(full)) {
                m.appendReplacement(sb, Matcher.quoteReplacement(full));
            } else {
                String user = m.group(1);
                String domain = m.group(2);
                String masked = user.charAt(0) + "***@" + domain;
                m.appendReplacement(sb, Matcher.quoteReplacement(masked));
            }
        }
        if (!found) return input;
        m.appendTail(sb);
        return sb.toString();
    }
}
