package com.qiyuanq05.cube.ai;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Pure-Java official DeepSeek Speech-to-Text client (POST https://api.deepseek.com/v1/tools/asr).
 * Uses the single unified DeepSeek API Key; sends 16-bit PCM WAV via multipart/form-data (`file` field)
 * and parses the returned JSON transcript (`{"request_id": "...", "text": "...", "duration_ms": ...}`).
 */
public final class AiAsrClient {

    public static final String OFFICIAL_ASR_URL = "https://api.deepseek.com/v1/tools/asr";
    private static final int CONNECT_TIMEOUT_MS = 8_000;
    private static final int READ_TIMEOUT_MS = 18_000;

    public static final class AsrResult {
        public final boolean ok;
        public final String text;
        public final String error;

        public AsrResult(boolean ok, String text, String error) {
            this.ok = ok;
            this.text = text == null ? "" : text;
            this.error = error == null ? "" : error;
        }
    }

    private AiAsrClient() {
    }

    public static AsrResult transcribeWav(String deepSeekApiKey, byte[] wavBytes) {
        String key = deepSeekApiKey == null ? "" : deepSeekApiKey.trim();
        if (key.isEmpty()) {
            return new AsrResult(false, "", "未配置 DeepSeek API 密钥，请先在「智慧启源」中填写");
        }
        if (wavBytes == null || wavBytes.length <= 44) {
            return new AsrResult(false, "", "音频数据为空");
        }

        HttpURLConnection conn = null;
        try {
            String boundary = "----QiyuanCubeBoundary" + System.currentTimeMillis();
            URL url = new URL(OFFICIAL_ASR_URL);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setDoInput(true);
            conn.setUseCaches(false);
            conn.setRequestProperty("Authorization", "Bearer " + key);
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            conn.setRequestProperty("Accept", "application/json");

            byte[] body = buildMultipartBody(boundary, wavBytes);
            conn.setFixedLengthStreamingMode(body.length);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(body);
                os.flush();
            }

            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            String respText = readAllUtf8(is);

            if (code == 401 || code == 403) {
                return new AsrResult(false, "", "DeepSeek API 密钥无效或无权限（HTTP " + code + "）");
            }
            if (code < 200 || code >= 300) {
                return new AsrResult(false, "", "DeepSeek 语音识别异常 HTTP " + code + ": " + trimErr(respText));
            }

            String text = parseTranscript(respText);
            if (text.isEmpty()) {
                return new AsrResult(false, "", "未识别到清晰语音，请再说一次");
            }
            return new AsrResult(true, text, "");
        } catch (Throwable t) {
            return new AsrResult(false, "", "语音识别网络异常: " + t.getMessage());
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    public static byte[] buildMultipartBody(String boundary, byte[] wavBytes) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream(wavBytes.length + 512);
        String crlf = "\r\n";

        // Official DeepSeek /v1/tools/asr multipart `file` field (auto-detects 16-bit PCM WAV & language)
        out.write(("--" + boundary + crlf).getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"" + crlf).getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Type: audio/wav" + crlf + crlf).getBytes(StandardCharsets.UTF_8));
        out.write(wavBytes);
        out.write(crlf.getBytes(StandardCharsets.UTF_8));

        // Closing boundary
        out.write(("--" + boundary + "--" + crlf).getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }

    public static String parseTranscript(String respText) {
        if (respText == null) return "";
        String trimmed = respText.trim();
        if (trimmed.isEmpty()) return "";
        try {
            JSONObject obj = new JSONObject(trimmed);
            String t = obj.optString("text", "").trim();
            // Strip occasional SenseVoice emotion/language tags like <|zh|><|NEUTRAL|>
            t = t.replaceAll("<\\|[^|]+\\|>", "").trim();
            return t;
        } catch (Throwable ignored) {
            return trimmed.replaceAll("<\\|[^|]+\\|>", "").trim();
        }
    }

    private static String readAllUtf8(InputStream is) throws Exception {
        if (is == null) return "";
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) > 0) {
            baos.write(buf, 0, n);
        }
        return new String(baos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String trimErr(String s) {
        if (s == null) return "";
        s = s.replace('\n', ' ').replace('\r', ' ').trim();
        return s.length() > 160 ? s.substring(0, 160) + "..." : s;
    }
}
