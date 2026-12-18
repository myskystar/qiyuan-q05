package com.qiyuanq05.helper.logging

/**
 * Local privacy & sensitive-data sanitizer executed BEFORE buffering or uploading logs.
 * Strips IMEI/MEID/IMSI/ICCID, hardware/ADB/USB serial numbers, VIN, MAC/BSSID,
 * Chinese license plates, GPS coordinates, ID cards, mobile numbers, personal emails,
 * and auth tokens/cookies/passwords.
 */
object LogSanitizer {

    private val BEARER_RE = Regex(
        """\b(Bearer|Basic)\s+[A-Za-z0-9\-._~+/]+=*""",
        RegexOption.IGNORE_CASE
    )
    private val API_SK_KEY_RE = Regex("""\bsk-[A-Za-z0-9_\-]{16,}\b""")

    private val KEYED_SENSITIVE_RE = Regex(
        """(("|\b)(?:password|passwd|pwd|passcode|secret|token|access_?token|refresh_?token|id_?token|""" +
            """api_?key|apikey|authorization|cookie|set-cookie|session_?id|private_?key|wifi_?psk|preSharedKey|""" +
            """imei\d?|meid|imsi|iccid|esn|sim_?serial|subscriber_?id|device_?sn|device_?serial|usb_?serial|""" +
            """serial_?no|serialno|ro\.serialno|ro\.boot\.serialno|persist\.sys\.sn|tbox_?sn|ecu_?sn|sn_?code|""" +
            """android_?id|vin|vin_?code|car_?vin|frame_?no|chassis_?no|plate_?no|license_?plate|""" +
            """mac_?addr|bt_?mac|wifi_?mac|bssid)("|\b)\s*[:=]\s*"?)([^\s"',;&}\]]+)""",
        RegexOption.IGNORE_CASE
    )

    private val KEYED_GPS_RE = Regex(
        """(("|\b)(?:lat|latitude|lon|lng|longitude)("|\b)\s*[:=]\s*"?)(-?\d{1,3}\.\d{3,})""",
        RegexOption.IGNORE_CASE
    )

    private val VIN_RE = Regex("""\bL[A-HJ-NPR-Z][A-HJ-NPR-Z0-9]{15}\b""")
    private val ICCID_RE = Regex("""(?<!\d)8986\d{15,16}(?!\d)""")
    private val IMSI_RE = Regex("""(?<!\d)460(?:0[0-9]|1[0-5]|20)\d{10}(?!\d)""")
    private val IMEI_RE = Regex("""(?<!\d)(?:86|35)\d{13}(?!\d)""")
    private val MAC_RE = Regex("""\b(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}\b""")
    private val IDCARD_RE = Regex("""(?<!\d)[1-9]\d{5}(?:19|20)\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\d|3[01])\d{3}[\dXx](?!\d)""")
    private val PLATE_RE = Regex("""[京津沪渝冀豫云辽黑湘皖鲁新苏浙赣鄂桂甘晋蒙陕吉闽贵粤青藏川宁琼][A-Z][A-HJ-NP-Z0-9]{5,6}""")
    private val MOBILE_RE = Regex("""(?<!\d)(1[3-9]\d)\d{4}(\d{4})(?!\d)""")
    private val EMAIL_RE = Regex("""\b([A-Za-z0-9._%+-]{1,64})@([A-Za-z0-9.-]+\.[A-Za-z]{2,})\b""")

    fun sanitizeLine(line: String): String {
        if (line.isEmpty()) return ""
        var s = line
        s = BEARER_RE.replace(s, "$1 [REDACTED]")
        s = API_SK_KEY_RE.replace(s, "[REDACTED_API_KEY]")
        s = KEYED_SENSITIVE_RE.replace(s, "$1[REDACTED]")
        s = KEYED_GPS_RE.replace(s, "$1[REDACTED_GPS]")
        s = VIN_RE.replace(s, "[REDACTED_VIN]")
        s = ICCID_RE.replace(s, "8986***[REDACTED_ICCID]")
        s = IMSI_RE.replace(s, "460***[REDACTED_IMSI]")
        s = IMEI_RE.replace(s, "[REDACTED_IMEI]")
        if (':' in s) {
            s = MAC_RE.replace(s) { m ->
                if (m.value == "00:00:00:00:00:00" || m.value == "02:00:00:00:00:00") m.value else "[REDACTED_MAC]"
            }
        }
        s = IDCARD_RE.replace(s, "[REDACTED_IDCARD]")
        s = PLATE_RE.replace(s, "[REDACTED_PLATE]")
        s = MOBILE_RE.replace(s, "$1****$2")
        if ('@' in s) {
            s = EMAIL_RE.replace(s) { m ->
                if (m.value.equals("auto_release@auto-pai.com", ignoreCase = true)) {
                    m.value
                } else {
                    "${m.groupValues[1].first()}***@${m.groupValues[2]}"
                }
            }
        }
        return s
    }
}
