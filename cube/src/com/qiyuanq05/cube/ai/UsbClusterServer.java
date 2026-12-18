package com.qiyuanq05.cube.ai;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.FileReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Standalone Q05 OEM USB0 Dual-Screen TCP Protocol Server & Diagnostics.
 * Implements exact WT_CaDoubleInteractiveService framing (192.168.2.99:10001 data / 10002 file
 * <-> 192.168.2.100 Instrument Panel) without touching FD01.
 */
public final class UsbClusterServer {

    public static final int HEAD_MAGIC = 0xFF5AFFA5;
    public static final int END_MAGIC = 0xFFA5FF5A;
    public static final int HEADER_LEN = 21;
    public static final int MIN_FRAME_LEN = 25;

    public static final String OEM_SERVER_IP = "192.168.2.99";
    public static final String OEM_CLUSTER_IP = "192.168.2.100";
    public static final String OEM_HUD_IP = "192.168.2.110";
    public static final int PORT_DATA = 10001;
    public static final int PORT_FILE = 10002;

    // OEM ProtocolType constants (verified from WT_CaDoubleInteractiveService)
    public static final int TYPE_HEART_REPLY = 0;
    public static final int TYPE_PHONE = 2;
    public static final int TYPE_MEDIA = 3;
    public static final int TYPE_NAVI = 7;
    public static final int TYPE_EVENT = 10;
    public static final int TYPE_RESPONSE = 11;
    public static final int TYPE_SMART = 13;
    public static final int TYPE_VOICE = 14;
    public static final int TYPE_FILE = 15;

    // Incoming IP -> HU types
    public static final int IP_TYPE_HEART = 16;
    public static final int IP_TYPE_TEL = 18;
    public static final int IP_TYPE_MEDIA = 19;
    public static final int IP_TYPE_NAVIGATE = 23;
    public static final int IP_TYPE_REQUEST = 27;
    public static final int IP_TYPE_SMART = 29;
    public static final int IP_TYPE_VOICE = 30;
    public static final int IP_TYPE_FILE = 31;

    public static final int SUB_HEARTBEAT = 2;
    public static final int SUB_VERSION = 3;
    public static final int SUB_PHONE_INFO = 2;
    public static final int SUB_PHONE_HEAD = 9;
    public static final int SUB_MEDIA_TIME = 3;
    public static final int SUB_MEDIA_INFO = 6;
    public static final int SUB_MEDIA_ALBUM = 7;
    public static final int SUB_MEDIA_LYRIC = 8;
    public static final int SUB_NAVI_TBT = 1;
    public static final int SUB_NAVI_REMAIN = 3;
    public static final int SUB_NAVI_LANE = 4;
    public static final int SUB_NAVI_ROAD = 6;
    public static final int SUB_NAVI_CAMERA = 7;
    public static final int SUB_NAVI_STATUS = 23;
    public static final int SUB_NAVI_CROSS = 24;
    public static final int SUB_NAVI_PERCENT = 25;
    public static final int SUB_EVENT_SLIDING = 2;
    public static final int SUB_EVENT_CONTRA_NAVI = 7;
    public static final int SUB_EVENT_360 = 14;
    public static final int SUB_EVENT_CUSTOM_KEY = 15;
    public static final int SUB_EVENT_LOG_GET = 16;
    public static final int SUB_EVENT_LVDS_DONE = 17;
    public static final int SUB_RESP_LVDS = 5;
    public static final int SUB_RESP_LOG_FILE = 6;
    public static final int SUB_RESP_SCREEN_FILE = 7;
    public static final int SUB_FILE_DATA = 1;
    public static final int SUB_FILE_NEXT = 2;
    public static final int SUB_FILE_RECEIVE_RESULT = 3;
    public static final int SUB_SMART_CONTENT = 1;
    public static final int SUB_SMART_STATUS = 2;
    public static final int SUB_SMART_EFFECT = 3;
    public static final int SUB_VOICE_STATUS = 1;
    public static final int SUB_VOICE_CONTENT = 2;
    public static final int SUB_VOICE_DEST_LIST = 3;
    public static final int SUB_VOICE_CONTACT_LIST = 4;
    public static final int OEM_MAX_JPEG_BYTES = 40960; // 0xA000 verified in DoubleMediaManager

    public static final class ParsedFrame {
        public final int type;
        public final int subType;
        public final int reserved;
        public final byte[] payload;
        public final boolean checksumOk;

        public ParsedFrame(int type, int subType, int reserved, byte[] payload, boolean checksumOk) {
            this.type = type;
            this.subType = subType;
            this.reserved = reserved;
            this.payload = payload;
            this.checksumOk = checksumOk;
        }
    }

    public interface StatusListener {
        void onStatusChanged();
    }

    public interface SmartCardEventListener {
        void onSmartDisplayStatus(int status);
        void onSmartOptionSelected(int optionIndex);
    }

    public static final int SMART_STATUS_SHOWING = 1;
    public static final int SMART_STATUS_CLOSED = 2;
    public static final int SMART_STATUS_PHONE_CONFLICT = 6;
    public static final int SMART_STATUS_MEDIA_CONFLICT = 7;
    public static final int OEM_DEFAULT_ANIM_ID = 6;
    public static final int OEM_DEFAULT_ANIM_TYPE = 0;

    private static volatile boolean sRunning = false;
    private static volatile ServerSocket sDataServer = null;
    private static volatile ServerSocket sFileServer = null;
    private static volatile Socket sDataClient = null;
    private static volatile Socket sFileClient = null;
    private static volatile String sDataPeer = "";
    private static volatile String sFilePeer = "";
    private static volatile String sBindDiag = "未启动";
    private static final AtomicInteger sHeartbeatCount = new AtomicInteger(0);
    private static final AtomicInteger sRxFrameCount = new AtomicInteger(0);
    private static final AtomicInteger sTxFrameCount = new AtomicInteger(0);
    private static volatile String sLastRxSummary = "无";
    private static volatile String sPendingFileName = "";
    private static final CopyOnWriteArrayList<StatusListener> LISTENERS =
            new CopyOnWriteArrayList<StatusListener>();
    private static final CopyOnWriteArrayList<SmartCardEventListener> SMART_LISTENERS =
            new CopyOnWriteArrayList<SmartCardEventListener>();
    private static final Object TX_LOCK = new Object();
    private static final ExecutorService IO_EXEC = Executors.newCachedThreadPool();
    private static volatile Handler sMainHandler = null;

    private UsbClusterServer() {
    }

    private static Handler mainHandler() {
        Handler h = sMainHandler;
        if (h == null) {
            h = new Handler(Looper.getMainLooper());
            sMainHandler = h;
        }
        return h;
    }

    public static void addStatusListener(StatusListener l) {
        if (l != null && !LISTENERS.contains(l)) LISTENERS.add(l);
    }

    public static void removeStatusListener(StatusListener l) {
        if (l != null) LISTENERS.remove(l);
    }

    public static void addSmartCardEventListener(SmartCardEventListener l) {
        if (l != null && !SMART_LISTENERS.contains(l)) SMART_LISTENERS.add(l);
    }

    public static void removeSmartCardEventListener(SmartCardEventListener l) {
        if (l != null) SMART_LISTENERS.remove(l);
    }

    private static void dispatchSmartCardEvent(int subType, int value) {
        if (SMART_LISTENERS.isEmpty()) return;
        for (SmartCardEventListener l : SMART_LISTENERS) {
            try {
                if (subType == 1) l.onSmartDisplayStatus(value);
                else if (subType == 2) l.onSmartOptionSelected(value);
            } catch (Throwable ignore) {
            }
        }
    }

    private static void notifyStatus() {
        if (LISTENERS.isEmpty()) return;
        try {
            mainHandler().post(new Runnable() {
                @Override
                public void run() {
                    for (StatusListener l : LISTENERS) {
                        try { l.onStatusChanged(); } catch (Throwable ignore) {}
                    }
                }
            });
        } catch (Throwable ignore) {
        }
    }

    // ---- Pure Static OEM Framing & Encoders (100% unit-testable) ----

    /** Exact DataUtils.addBytes + (256 - sum) & 0xFF header checksum over bytes[offset..offset+len). */
    public static int computeHeaderChecksum(byte[] buf, int offset, int len) {
        if (buf == null || offset < 0 || len <= 0 || offset + len > buf.length) return 0;
        int sum = 0;
        for (int i = 0; i < len; i++) {
            sum += (buf[offset + i] & 0xFF);
        }
        return (256 - sum) & 0xFF;
    }

    /** Exact AbsDataTransfer.transToProtocalData(type, subType, payload): 25 + payload.length bytes LE. */
    public static byte[] buildFrame(int type, int subType, byte[] payload) {
        byte[] data = payload != null ? payload : new byte[0];
        ByteBuffer bb = ByteBuffer.allocate(MIN_FRAME_LEN + data.length).order(ByteOrder.LITTLE_ENDIAN);
        bb.putInt(HEAD_MAGIC);
        bb.putInt(type);
        bb.putInt(subType);
        bb.putInt(0);
        bb.putInt(data.length);
        byte[] arr = bb.array();
        arr[20] = (byte) computeHeaderChecksum(arr, 4, 16);
        bb.position(21);
        bb.put(data);
        bb.putInt(END_MAGIC);
        return arr;
    }

    /** Parses a complete OEM frame and verifies HEAD, END, length, and header checksum. */
    public static ParsedFrame parseFrame(byte[] raw) {
        if (raw == null || raw.length < MIN_FRAME_LEN) return null;
        ByteBuffer bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        int head = bb.getInt(0);
        if (head != HEAD_MAGIC) return null;
        int type = bb.getInt(4);
        int subType = bb.getInt(8);
        int reserved = bb.getInt(12);
        int dataLen = bb.getInt(16);
        if (dataLen < 0 || raw.length != MIN_FRAME_LEN + dataLen) return null;
        int end = bb.getInt(21 + dataLen);
        if (end != END_MAGIC) return null;
        int rxSum = raw[20] & 0xFF;
        int calcSum = computeHeaderChecksum(raw, 4, 16);
        byte[] payload = new byte[dataLen];
        if (dataLen > 0) System.arraycopy(raw, 21, payload, 0, dataLen);
        return new ParsedFrame(type, subType, reserved, payload, rxSum == calcSum);
    }

    public static byte[] leInt(int v) {
        return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array();
    }

    /** Exact IODataHandler heartbeat response: type=0, subType=2, payload=LE int(rxSeq + 1). */
    public static byte[] buildHeartbeatReply(int rxSeq) {
        return buildFrame(TYPE_HEART_REPLY, SUB_HEARTBEAT, leInt(rxSeq + 1));
    }

    private static void putUtf8At(ByteBuffer bb, int pos, int maxBytes, String text) {
        bb.position(pos);
        if (text == null || text.isEmpty()) return;
        byte[] utf8 = ClusterProjectionTester.toUtf8Bounded(text.trim(), maxBytes);
        if (utf8.length > 0) bb.put(utf8, 0, utf8.length);
    }

    /** IPDataTransfer.sendNavigateStatus: 6B [status, 0, 0, 0, 0, backStatus]. */
    public static byte[] encodeUsbNaviStatus(int status, int backStatus) {
        byte[] b = new byte[6];
        b[0] = (byte) status;
        b[5] = (byte) backStatus;
        return b;
    }

    /** IPDataTransfer.sendNavigateTurnInfo: 20B LE (turnIcon @ 0, distMeters @ 16). */
    public static byte[] encodeUsbNaviTurn(int turnIcon, int distMeters) {
        ByteBuffer bb = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN);
        bb.putInt(0, turnIcon);
        bb.putInt(16, Math.max(0, distMeters));
        return bb.array();
    }

    /** IPDataTransfer.sendNavigateRoadInfo: 256B (curRoad @ 0..127, nextRoad @ 128..255). */
    public static byte[] encodeUsbNaviRoad(String curRoad, String nextRoad) {
        ByteBuffer bb = ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN);
        putUtf8At(bb, 0, 128, curRoad);
        putUtf8At(bb, 128, 128, nextRoad);
        return bb.array();
    }

    /** IPDataTransfer.sendNavigateRemainInfo: 8B LE (remainDistMeters, remainTimeSec). */
    public static byte[] encodeUsbNaviRemain(int remainDistMeters, int remainTimeSec) {
        return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(Math.max(0, remainDistMeters))
                .putInt(Math.max(0, remainTimeSec))
                .array();
    }

    /** CaMediaBean.encoder(): 390B LE. */
    public static byte[] encodeUsbMediaInfo(
            int sourceType, String song, String singer, String program, int sourceId, int playStatus) {
        ByteBuffer bb = ByteBuffer.allocate(390).order(ByteOrder.LITTLE_ENDIAN);
        bb.put(0, (byte) sourceType);
        putUtf8At(bb, 1, 128, song);
        putUtf8At(bb, 129, 128, singer);
        putUtf8At(bb, 257, 128, program);
        bb.position(385);
        bb.putInt(sourceId);
        bb.put((byte) playStatus);
        return bb.array();
    }

    /** IPDataTransfer.sendMediaPlayTime: 12B LE (sourceId, playTimeSec, totalTimeSec). */
    public static byte[] encodeUsbMediaTime(int sourceId, int playTimeSec, int totalTimeSec) {
        return ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(sourceId)
                .putInt(Math.max(0, playTimeSec))
                .putInt(Math.max(0, totalTimeSec))
                .array();
    }

    /** CaCallBean.encoder(): 180B LE. */
    public static byte[] encodeUsbCallInfo(
            int contactId, String name, String number, int lineStatus, int handFree, int micMute, int callTimeMs) {
        ByteBuffer bb = ByteBuffer.allocate(180).order(ByteOrder.LITTLE_ENDIAN);
        bb.putInt(0, contactId);
        putUtf8At(bb, 4, 128, name);
        putUtf8At(bb, 132, 32, number);
        bb.position(164);
        bb.putInt(lineStatus);
        bb.putInt(handFree);
        bb.putInt(micMute);
        bb.putInt(Math.max(0, callTimeMs));
        return bb.array();
    }

    /** CaSmartResultBean.encode(): 174B LE (clean Opt=0 OEM smart card, animId=6, animType=0). */
    public static byte[] encodeUsbSmartCard(String line1, String line2, int maxSec, int iconId) {
        return encodeUsbSmartCardFull(line1, line2, null, null, 0, maxSec, iconId,
                OEM_DEFAULT_ANIM_ID, OEM_DEFAULT_ANIM_TYPE);
    }

    /** CaSmartResultBean.encode(): 174B LE with 0/1/2 options using OEM defaults (animId=6, animType=0). */
    public static byte[] encodeUsbSmartCardWithOptions(
            String line1, String line2, String opt1, String opt2, int cursorIndex, int maxSec, int iconId) {
        return encodeUsbSmartCardFull(line1, line2, opt1, opt2, cursorIndex, maxSec, iconId,
                OEM_DEFAULT_ANIM_ID, OEM_DEFAULT_ANIM_TYPE);
    }

    /**
     * Exact OEM DashBoardExecutor + CaSmartResultBean.encode() 174B LE layout:
     *  [0] animID (OEM default 6), [1..64] textContent, [65] isOptions (button count 0/1/2),
     *  [66..85] optionText1, [86..105] optionText2, [106] cursorIndex (1-based when options > 0),
     *  [107] animType (OEM 0), [108] maxDisplayTime (1..60s), [109] iconID, [110..173] textContent2.
     */
    public static byte[] encodeUsbSmartCardFull(
            String line1, String line2, String opt1, String opt2,
            int cursorIndex, int maxSec, int iconId, int animId, int animType) {
        ByteBuffer bb = ByteBuffer.allocate(174).order(ByteOrder.LITTLE_ENDIAN);
        bb.put(0, (byte) (animId & 0xFF));
        putUtf8At(bb, 1, 64, line1);
        String o1 = opt1 == null ? "" : opt1.trim();
        String o2 = opt2 == null ? "" : opt2.trim();
        int optCount;
        if (!o1.isEmpty() && !o2.isEmpty()) {
            optCount = 2;
        } else if (!o1.isEmpty() || !o2.isEmpty()) {
            optCount = 1;
            if (o1.isEmpty()) {
                o1 = o2;
                o2 = "";
            }
        } else {
            optCount = 0;
        }
        bb.put(65, (byte) optCount);
        if (optCount >= 1) putUtf8At(bb, 66, 20, o1);
        if (optCount >= 2) putUtf8At(bb, 86, 20, o2);
        int cursor = (optCount == 0) ? 0 : Math.max(1, Math.min(optCount, cursorIndex <= 0 ? 1 : cursorIndex));
        bb.put(106, (byte) cursor);
        bb.put(107, (byte) (animType & 0xFF));
        bb.put(108, (byte) Math.max(1, Math.min(60, maxSec)));
        bb.put(109, (byte) (iconId & 0xFF));
        putUtf8At(bb, 110, 64, line2);
        return bb.array();
    }

    /** CaCallHeadBean (0x209): 136 + jpegLen bytes LE (contactId@0, fileName@4..131, len@132, jpeg@136). */
    public static byte[] encodeUsbCallHead(int contactId, String fileName, byte[] jpegBytes) {
        int imgLen = jpegBytes != null ? jpegBytes.length : 0;
        ByteBuffer bb = ByteBuffer.allocate(136 + imgLen).order(ByteOrder.LITTLE_ENDIAN);
        bb.putInt(0, contactId);
        putUtf8At(bb, 4, 128, fileName);
        bb.putInt(132, imgLen);
        if (imgLen > 0) {
            bb.position(136);
            bb.put(jpegBytes);
        }
        return bb.array();
    }

    /** CaMediaLyric (0x308): 261B LE (sourceId@0, status@4, curLyric@5..132, nextLyric@133..260). */
    public static byte[] encodeUsbMediaLyric(int sourceId, int lyricStatus, String curLyric, String nextLyric) {
        ByteBuffer bb = ByteBuffer.allocate(261).order(ByteOrder.LITTLE_ENDIAN);
        bb.putInt(0, sourceId);
        bb.put(4, (byte) lyricStatus);
        putUtf8At(bb, 5, 128, curLyric);
        putUtf8At(bb, 133, 128, nextLyric);
        return bb.array();
    }

    /** CaLaneBean (0x704): 36B LE (lane1..lane8, laneNum). */
    public static byte[] encodeUsbNaviLane(int laneNum, int[] lanes) {
        ByteBuffer bb = ByteBuffer.allocate(36).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 8; i++) {
            bb.putInt(i * 4, (lanes != null && i < lanes.length) ? lanes[i] : 0);
        }
        bb.putInt(32, Math.max(0, Math.min(8, laneNum)));
        return bb.array();
    }

    /** CaCameraBean (0x707): 20B LE (nearestDistance, type, cameraSpeed, nextNum, currLimitSpeed). */
    public static byte[] encodeUsbNaviCamera(int distMeters, int type, int cameraSpeed, int nextNum, int limitSpeed) {
        return ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(Math.max(0, distMeters))
                .putInt(type)
                .putInt(Math.max(0, cameraSpeed))
                .putInt(Math.max(0, nextNum))
                .putInt(Math.max(0, limitSpeed))
                .array();
    }

    /** CaVoiceStatusBean.encoder(): 3B [voiceStatus, animID, animType]. */
    public static byte[] encodeUsbVoiceStatus(int voiceStatus, int animId, int animType) {
        return new byte[] { (byte) voiceStatus, (byte) animId, (byte) animType };
    }

    /** CaVoiceResultBean.encoder(): 260B LE (Voice Q&A text on cluster!). */
    public static byte[] encodeUsbVoiceResult(String answer, String input) {
        return encodeUsbVoiceResult(answer, input, false);
    }

    /** CaVoiceResultBean.encoder(): 260B LE with explicit listExisted flag. */
    public static byte[] encodeUsbVoiceResult(String answer, String input, boolean listExisted) {
        ByteBuffer bb = ByteBuffer.allocate(260).order(ByteOrder.LITTLE_ENDIAN);
        bb.put(0, (byte) 1); // voiceType
        bb.put(1, (byte) ((answer != null && !answer.isEmpty()) ? 1 : 0));
        putUtf8At(bb, 2, 128, answer);
        bb.put(130, (byte) ((input != null && !input.isEmpty()) ? 1 : 0));
        putUtf8At(bb, 131, 128, input);
        bb.put(259, (byte) (listExisted ? 1 : 0));
        return bb.array();
    }

    /** CaDestinationListBean.encoder() (0x0E/0x03): 3 + N * 262 bytes LE. */
    public static byte[] encodeUsbVoiceDestList(
            int voiceType, int cursorIndex, String[] names, String[] addrs, int[] dists) {
        int count = names != null ? Math.min(8, names.length) : 0;
        ByteBuffer bb = ByteBuffer.allocate(3 + count * 262).order(ByteOrder.LITTLE_ENDIAN);
        bb.put(0, (byte) voiceType);
        bb.put(1, (byte) count);
        bb.put(2, (byte) Math.max(0, cursorIndex));
        for (int i = 0; i < count; i++) {
            int base = 3 + i * 262;
            bb.put(base, (byte) (i + 1));
            bb.put(base + 1, (byte) (i + 1));
            putUtf8At(bb, base + 2, 128, names[i]);
            String addr = (addrs != null && i < addrs.length) ? addrs[i] : "";
            putUtf8At(bb, base + 130, 128, addr);
            int dist = (dists != null && i < dists.length) ? Math.max(0, dists[i]) : 0;
            bb.putInt(base + 258, dist);
        }
        return bb.array();
    }

    /** CaContractListBean.encoder() (0x0E/0x04): 3 + N * 258 bytes LE. */
    public static byte[] encodeUsbVoiceContactList(
            int voiceType, int cursorIndex, String[] names, String[] tels) {
        int count = names != null ? Math.min(8, names.length) : 0;
        ByteBuffer bb = ByteBuffer.allocate(3 + count * 258).order(ByteOrder.LITTLE_ENDIAN);
        bb.put(0, (byte) voiceType);
        bb.put(1, (byte) count);
        bb.put(2, (byte) Math.max(0, cursorIndex));
        for (int i = 0; i < count; i++) {
            int base = 3 + i * 258;
            bb.put(base, (byte) (i + 1));
            bb.put(base + 1, (byte) (i + 1));
            putUtf8At(bb, base + 2, 128, names[i]);
            String tel = (tels != null && i < tels.length) ? tels[i] : "";
            putUtf8At(bb, base + 130, 128, tel);
        }
        return bb.array();
    }

    /** IPDataTransfer.sendContextualModel (0x0D/0x03): 1B mode. */
    public static byte[] encodeUsbContextualModel(int mode) {
        return new byte[] { (byte) mode };
    }

    /** IPDataTransfer.sendCustomKeyEvent (0x0A/0x0F): 2B [keyStatus, keyType]. */
    public static byte[] encodeUsbCustomKey(int keyStatus, int keyType) {
        return new byte[] { (byte) keyStatus, (byte) keyType };
    }

    /** IPDataTransfer.sendNavigateCrossRoad (0x07/0x18): 1B status flag. */
    public static byte[] encodeUsbNaviCrossRoad(int crossStatus) {
        return new byte[] { (byte) crossStatus };
    }

    /** IPDataTransfer.replyFileReceiveResult (0x0F/0x03): 130B [utf8[128] fileName, byte result, byte errCode]. */
    public static byte[] encodeUsbFileReceiveResult(String fileName, int result, int errCode) {
        ByteBuffer bb = ByteBuffer.allocate(130).order(ByteOrder.LITTLE_ENDIAN);
        putUtf8At(bb, 0, 128, fileName);
        bb.put(128, (byte) result);
        bb.put(129, (byte) errCode);
        return bb.array();
    }

    /** IPDataTransfer.sendMediaAlbum: 136 + jpegLen bytes LE (sourceId@0, song@4..131, len@132, jpeg@136). */
    public static byte[] encodeUsbMediaAlbum(int sourceId, String songName, byte[] jpegBytes) {
        int imgLen = jpegBytes != null ? jpegBytes.length : 0;
        ByteBuffer bb = ByteBuffer.allocate(136 + imgLen).order(ByteOrder.LITTLE_ENDIAN);
        bb.putInt(0, sourceId);
        putUtf8At(bb, 4, 128, songName);
        bb.putInt(132, imgLen);
        if (imgLen > 0) {
            bb.position(136);
            bb.put(jpegBytes);
        }
        return bb.array();
    }

    /** IPDataTransfer.sendSlidingEvent: 8B LE (pkgType: 1=Navi/3=Media, dir: 0=toCluster/1=back). */
    public static byte[] encodeUsbSlidingEvent(int pkgType, int direction) {
        return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(pkgType).putInt(direction).array();
    }

    // ---- Pure /proc/net Parsers (unit-testable) ----

    public static List<String> parseProcNetArp(String content) {
        List<String> out = new ArrayList<String>();
        if (content == null || content.isEmpty()) return out;
        String[] lines = content.split("\n");
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) continue;
            String[] cols = line.split("\\s+");
            if (cols.length >= 6) {
                out.add(cols[0] + "(mac=" + cols[3] + ",flags=" + cols[2] + ",dev=" + cols[5] + ")");
            }
        }
        return out;
    }

    /** Formats Linux /proc/net/tcp hex IP:port (little-endian IPv4) to dotted IP:port. */
    public static String decodeProcHexAddr(String hexIpPort) {
        if (hexIpPort == null || !hexIpPort.contains(":")) return String.valueOf(hexIpPort);
        String[] p = hexIpPort.split(":");
        if (p.length != 2 || p[0].length() != 8) return hexIpPort;
        try {
            long ip = Long.parseLong(p[0], 16);
            int port = Integer.parseInt(p[1], 16);
            return (ip & 0xFF) + "." + ((ip >> 8) & 0xFF) + "."
                    + ((ip >> 16) & 0xFF) + "." + ((ip >> 24) & 0xFF) + ":" + port;
        } catch (Throwable t) {
            return hexIpPort;
        }
    }

    /** Extracts sockets listening on 10001/10002 or involving 192.168.2.x from /proc/net/tcp. */
    public static List<String> parseProcNetTcpInteresting(String content) {
        List<String> out = new ArrayList<String>();
        if (content == null || content.isEmpty()) return out;
        String[] lines = content.split("\n");
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) continue;
            String[] cols = line.split("\\s+");
            if (cols.length < 4) continue;
            String loc = decodeProcHexAddr(cols[1]);
            String rem = decodeProcHexAddr(cols[2]);
            String st = cols[3];
            if (loc.endsWith(":10001") || loc.endsWith(":10002")
                    || rem.endsWith(":10001") || rem.endsWith(":10002")
                    || loc.startsWith("192.168.2.") || rem.startsWith("192.168.2.")) {
                out.add(loc + "->" + rem + "(st=0x" + st + ")");
            }
        }
        return out;
    }

    private static String readSmallFile(String path) {
        BufferedReader br = null;
        try {
            br = new BufferedReader(new FileReader(path));
            StringBuilder sb = new StringBuilder();
            String line;
            int count = 0;
            while ((line = br.readLine()) != null && count < 200) {
                sb.append(line).append('\n');
                count++;
            }
            return sb.toString();
        } catch (Throwable t) {
            return "ERR:" + t.getClass().getSimpleName();
        } finally {
            if (br != null) { try { br.close(); } catch (Throwable ignore) {} }
        }
    }

    private static String runPingOnce(String ip, String iface) {
        Process p = null;
        try {
            List<String> cmd = new ArrayList<String>();
            cmd.add("/system/bin/ping");
            cmd.add("-c"); cmd.add("1");
            cmd.add("-W"); cmd.add("1");
            if (iface != null && !iface.isEmpty()) {
                cmd.add("-I"); cmd.add(iface);
            }
            cmd.add(ip);
            p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                if (line.contains("bytes from") || line.contains("transmitted") || line.contains("rtt")) {
                    if (sb.length() > 0) sb.append(" ; ");
                    sb.append(line.trim());
                }
            }
            int rc = p.waitFor();
            return (rc == 0 ? "PING_OK(" : "PING_FAIL(rc=" + rc + ",") + sb.toString() + ")";
        } catch (Throwable t) {
            return "PING_ERR(" + t.getClass().getSimpleName() + ")";
        } finally {
            if (p != null) { try { p.destroy(); } catch (Throwable ignore) {} }
        }
    }

    private static String probeTcpPort(String ip, int port, int timeoutMs) {
        Socket s = null;
        try {
            s = new Socket();
            s.connect(new InetSocketAddress(ip, port), timeoutMs);
            return "OPEN";
        } catch (Throwable t) {
            String msg = t.getMessage();
            if (msg != null && msg.toLowerCase(Locale.US).contains("refused")) return "REFUSED";
            if (msg != null && msg.toLowerCase(Locale.US).contains("timed out")) return "TIMEOUT";
            return t.getClass().getSimpleName();
        } finally {
            if (s != null) { try { s.close(); } catch (Throwable ignore) {} }
        }
    }

    /** Runs deep USB0 network, ARP, /proc/net/tcp, ping, and port scan forensics. */
    public static String probeUsb0Deep(final Context ctx) {
        StringBuilder netSb = new StringBuilder();
        String usb0Ip = "";
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                String name = ni.getName();
                if ("lo".equals(name)) continue;
                boolean up = false;
                try { up = ni.isUp(); } catch (Throwable ignore) {}
                String ip = "none";
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a instanceof Inet4Address) {
                        ip = a.getHostAddress();
                        if ("usb0".equals(name)) usb0Ip = ip;
                        break;
                    }
                }
                String mac = "none";
                try {
                    byte[] hw = ni.getHardwareAddress();
                    if (hw != null && hw.length > 0) {
                        StringBuilder ms = new StringBuilder();
                        for (int i = 0; i < hw.length; i++) {
                            if (i > 0) ms.append(':');
                            ms.append(String.format(Locale.US, "%02X", hw[i] & 0xFF));
                        }
                        mac = ms.toString();
                    }
                } catch (Throwable ignore) {}
                if ("usb0".equals(name) || up || !"none".equals(ip)) {
                    if (netSb.length() > 0) netSb.append(" | ");
                    netSb.append(name).append("(up=").append(up).append(",ip=").append(ip)
                            .append(",mac=").append(mac).append(",mtu=").append(ni.getMTU()).append(')');
                }
            }
        } catch (Throwable t) {
            netSb.append("err=").append(t.getMessage());
        }
        ClusterProjectionTester.recordExternalProbe(ctx, "USB0_IFACE", netSb.toString());

        String arpRaw = readSmallFile("/proc/net/arp");
        List<String> arpList = parseProcNetArp(arpRaw);
        ClusterProjectionTester.recordExternalProbe(ctx, "USB0_ARP",
                arpList.isEmpty() ? "empty" : arpList.toString());

        String tcpRaw = readSmallFile("/proc/net/tcp");
        String tcp6Raw = readSmallFile("/proc/net/tcp6");
        List<String> tcpHits = parseProcNetTcpInteresting(tcpRaw);
        ClusterProjectionTester.recordExternalProbe(ctx, "USB0_TCP",
                "tcp=" + (tcpHits.isEmpty() ? "none" : tcpHits.toString())
                        + " | tcp6_10001=" + tcp6Raw.contains(":2711")
                        + " | tcp6_10002=" + tcp6Raw.contains(":2712"));

        // Candidate peers on 192.168.2.0/24 (OEM cluster 100, ARHUD 110, plus common RNDIS peers)
        Set<String> targets = new LinkedHashSet<String>();
        targets.add(OEM_CLUSTER_IP);
        targets.add(OEM_HUD_IP);
        targets.add("192.168.2.1");
        targets.add("192.168.2.2");
        targets.add("192.168.2.10");
        targets.add("192.168.2.98");
        targets.add("192.168.2.101");
        targets.add("192.168.2.200");
        for (String entry : arpList) {
            int p = entry.indexOf('(');
            if (p > 0) {
                String aip = entry.substring(0, p);
                if (aip.startsWith("192.168.2.") && !aip.equals(usb0Ip)) targets.add(aip);
            }
        }
        String ifaceArg = usb0Ip.isEmpty() ? null : "usb0";
        StringBuilder pingSb = new StringBuilder();
        List<String> alivePeers = new ArrayList<String>();
        for (String tip : targets) {
            String res = runPingOnce(tip, ifaceArg);
            if (res.startsWith("PING_OK") || tip.equals(OEM_CLUSTER_IP) || tip.equals("192.168.2.1")) {
                if (pingSb.length() > 0) pingSb.append(" | ");
                pingSb.append(tip).append('=').append(res);
            }
            if (res.startsWith("PING_OK")) alivePeers.add(tip);
        }
        // Re-read ARP after ping sweep! (ARP often populates even when ICMP is filtered!)
        List<String> arpAfter = parseProcNetArp(readSmallFile("/proc/net/arp"));
        ClusterProjectionTester.recordExternalProbe(ctx, "USB0_PING",
                pingSb.toString() + " | arpAfter=" + arpAfter);

        // TCP port probe on 192.168.2.100 and any alive peer
        Set<String> portTargets = new LinkedHashSet<String>();
        portTargets.add(OEM_CLUSTER_IP);
        portTargets.addAll(alivePeers);
        int[] ports = new int[] { PORT_DATA, PORT_FILE, 80, 22, 5000, 5555, 8080, 9000 };
        StringBuilder portSb = new StringBuilder();
        for (String pt : portTargets) {
            portSb.append(pt).append('[');
            for (int i = 0; i < ports.length; i++) {
                if (i > 0) portSb.append(',');
                portSb.append(ports[i]).append(':').append(probeTcpPort(pt, ports[i], 350));
            }
            portSb.append("] ");
        }
        ClusterProjectionTester.recordExternalProbe(ctx, "USB0_PORTS", portSb.toString().trim());

        // Also inspect Linux framebuffer / route / EVS Binder for LVDS video path clues
        StringBuilder hwSb = new StringBuilder();
        try {
            java.io.File gfx = new java.io.File("/sys/class/graphics");
            String[] gList = gfx.list();
            hwSb.append("fb=").append(gList == null ? "none" : java.util.Arrays.toString(gList));
        } catch (Throwable t) {
            hwSb.append("fb=err");
        }
        try {
            java.io.File drm = new java.io.File("/sys/class/drm");
            String[] dList = drm.list();
            hwSb.append(" | drm=").append(dList == null ? "none" : java.util.Arrays.toString(dList));
        } catch (Throwable t) {
            hwSb.append(" | drm=err");
        }
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            java.lang.reflect.Method gm = sm.getMethod("getService", String.class);
            Object evs = gm.invoke(null, "ca.car.evs");
            Object meter = gm.invoke(null, "meterdisplay");
            hwSb.append(" | ca.car.evs=").append(evs != null).append(" | meterdisplay=").append(meter != null);
        } catch (Throwable t) {
            hwSb.append(" | sm=err");
        }
        String routeRaw = readSmallFile("/proc/net/route");
        StringBuilder usbRoute = new StringBuilder();
        for (String rl : routeRaw.split("\n")) {
            if (rl.startsWith("usb0")) {
                if (usbRoute.length() > 0) usbRoute.append(';');
                usbRoute.append(rl.trim().replaceAll("\\s+", ","));
            }
        }
        hwSb.append(" | usb0Route=").append(usbRoute.length() > 0 ? usbRoute.toString() : "none");
        ClusterProjectionTester.recordExternalProbe(ctx, "USB0_HW_VIDEO", hwSb.toString());

        return "usb0=" + (usb0Ip.isEmpty() ? "未分配" : usb0Ip)
                + " · 在线对端=" + (alivePeers.isEmpty() ? "无ICMP回复(已记ARP/TCP/路由)" : alivePeers.toString());
    }

    // ---- Dual-Port OEM TCP Server (10001 Data + 10002 File) ----

    public static synchronized boolean startServer(final Context ctx) {
        return startServerOnPorts(ctx, PORT_DATA, PORT_FILE);
    }

    /** Starts dual-port server (parameterized ports so JVM unit tests can test on ephemeral ports). */
    public static synchronized boolean startServerOnPorts(final Context ctx, final int dataPort, final int filePort) {
        if (sRunning) return true;
        sHeartbeatCount.set(0);
        sRxFrameCount.set(0);
        sTxFrameCount.set(0);
        sDataPeer = "";
        sFilePeer = "";
        sLastRxSummary = "等待仪表握手";

        String dataBind;
        try {
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(dataPort));
            sDataServer = ss;
            dataBind = "OK:" + ss.getLocalPort();
        } catch (Throwable t) {
            dataBind = "FAIL(" + t.getClass().getSimpleName() + ":" + t.getMessage() + ")";
        }

        String fileBind;
        try {
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(filePort));
            sFileServer = ss;
            fileBind = "OK:" + ss.getLocalPort();
        } catch (Throwable t) {
            fileBind = "FAIL(" + t.getClass().getSimpleName() + ":" + t.getMessage() + ")";
        }

        sRunning = (sDataServer != null || sFileServer != null);
        sBindDiag = "10001=" + dataBind + " | 10002=" + fileBind;
        if (ctx != null) {
            ClusterProjectionTester.recordExternalProbe(ctx, "USB0_SERVER_START", sBindDiag);
        }
        if (sDataServer != null) {
            final ServerSocket srv = sDataServer;
            IO_EXEC.execute(new Runnable() {
                @Override public void run() { acceptLoop(ctx, srv, true); }
            });
        }
        if (sFileServer != null) {
            final ServerSocket srv = sFileServer;
            IO_EXEC.execute(new Runnable() {
                @Override public void run() { acceptLoop(ctx, srv, false); }
            });
        }
        notifyStatus();
        return sRunning;
    }

    public static synchronized void stopServer(final Context ctx) {
        sRunning = false;
        closeQuietly(sDataClient); sDataClient = null;
        closeQuietly(sFileClient); sFileClient = null;
        closeQuietly(sDataServer); sDataServer = null;
        closeQuietly(sFileServer); sFileServer = null;
        sDataPeer = "";
        sFilePeer = "";
        sBindDiag = "已停止";
        if (ctx != null) {
            ClusterProjectionTester.recordExternalProbe(ctx, "USB0_SERVER_STOP",
                    "hb=" + sHeartbeatCount.get() + " rx=" + sRxFrameCount.get() + " tx=" + sTxFrameCount.get());
        }
        notifyStatus();
    }

    private static void acceptLoop(final Context ctx, final ServerSocket srv, final boolean isDataPort) {
        final String portTag = isDataPort ? "DATA(" + srv.getLocalPort() + ")" : "FILE(" + srv.getLocalPort() + ")";
        while (sRunning && !srv.isClosed()) {
            try {
                final Socket sock = srv.accept();
                try { sock.setTcpNoDelay(true); } catch (Throwable ignore) {}
                String remoteIp = sock.getInetAddress() != null ? sock.getInetAddress().getHostAddress() : "unknown";
                String peerLabel = remoteIp + ":" + sock.getPort();
                if (isDataPort) {
                    closeQuietly(sDataClient);
                    sDataClient = sock;
                    sDataPeer = peerLabel;
                } else {
                    closeQuietly(sFileClient);
                    sFileClient = sock;
                    sFilePeer = peerLabel;
                }
                if (ctx != null) {
                    ClusterProjectionTester.recordExternalProbe(ctx, "USB0_ACCEPT",
                            portTag + " <- " + peerLabel);
                }
                notifyStatus();
                IO_EXEC.execute(new Runnable() {
                    @Override public void run() { readerLoop(ctx, sock, isDataPort, peerLabel); }
                });
            } catch (Throwable t) {
                if (sRunning && ctx != null) {
                    ClusterProjectionTester.recordExternalProbe(ctx, "USB0_ACCEPT_ERR",
                            portTag + " " + t.getClass().getSimpleName() + ":" + t.getMessage());
                }
                break;
            }
        }
    }

    private static void readerLoop(final Context ctx, final Socket sock, final boolean isDataPort, final String peer) {
        final String portTag = isDataPort ? "DATA" : "FILE";
        try {
            InputStream rawIn = new BufferedInputStream(sock.getInputStream());
            byte[] headBuf = new byte[HEADER_LEN];
            while (sRunning && !sock.isClosed()) {
                // Sync to OEM HEAD_MAGIC (LE: A5 FF 5A FF)
                int b0 = rawIn.read();
                if (b0 < 0) break;
                if (b0 != 0xA5) {
                    // Capture unexpected non-OEM protocol bytes for forensic inspection!
                    byte[] sample = new byte[32];
                    sample[0] = (byte) b0;
                    int avail = Math.min(31, rawIn.available());
                    int got = 1;
                    if (avail > 0) {
                        int n = rawIn.read(sample, 1, avail);
                        if (n > 0) got += n;
                    }
                    if (ctx != null) {
                        ClusterProjectionTester.recordExternalProbe(ctx, "USB0_RAW_RX",
                                portTag + " from=" + peer + " len=" + got + " hex=" + hexSlice(sample, got));
                    }
                    continue;
                }
                int b1 = rawIn.read();
                int b2 = rawIn.read();
                int b3 = rawIn.read();
                if (b1 < 0 || b2 < 0 || b3 < 0) break;
                if (b1 != 0xFF || b2 != 0x5A || b3 != 0xFF) continue;

                headBuf[0] = (byte) 0xA5; headBuf[1] = (byte) 0xFF;
                headBuf[2] = (byte) 0x5A; headBuf[3] = (byte) 0xFF;
                if (!readExact(rawIn, headBuf, 4, HEADER_LEN - 4)) break;

                ByteBuffer hbb = ByteBuffer.wrap(headBuf).order(ByteOrder.LITTLE_ENDIAN);
                int type = hbb.getInt(4);
                int subType = hbb.getInt(8);
                int dataLen = hbb.getInt(16);
                int rxSum = headBuf[20] & 0xFF;
                int calcSum = computeHeaderChecksum(headBuf, 4, 16);
                if (dataLen < 0 || dataLen > 256 * 1024) {
                    if (ctx != null) {
                        ClusterProjectionTester.recordExternalProbe(ctx, "USB0_BAD_LEN",
                                portTag + " type=0x" + Integer.toHexString(type) + " len=" + dataLen);
                    }
                    continue;
                }
                byte[] payload = new byte[dataLen];
                if (dataLen > 0 && !readExact(rawIn, payload, 0, dataLen)) break;
                byte[] tail = new byte[4];
                if (!readExact(rawIn, tail, 0, 4)) break;
                int endMagic = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN).getInt(0);
                int rxIdx = sRxFrameCount.incrementAndGet();

                if (rxSum != calcSum || endMagic != END_MAGIC) {
                    if (ctx != null) {
                        ClusterProjectionTester.recordExternalProbe(ctx, "USB0_RX_CHK_ERR",
                                portTag + " type=" + type + " sub=" + subType + " rxSum=" + rxSum
                                        + " calc=" + calcSum + " end=0x" + Integer.toHexString(endMagic));
                    }
                    continue;
                }

                // Exact OEM IODataHandler heartbeat auto-reply
                if (type == IP_TYPE_HEART && subType == SUB_HEARTBEAT && dataLen >= 4) {
                    int seq = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN).getInt(0);
                    int hb = sHeartbeatCount.incrementAndGet();
                    sendRawFrame(sock, buildHeartbeatReply(seq));
                    sLastRxSummary = "心跳 #" + hb + " (seq=" + seq + ")";
                    if (ctx != null && (hb <= 3 || hb % 15 == 0)) {
                        ClusterProjectionTester.recordExternalProbe(ctx, "USB0_HEARTBEAT",
                                portTag + " peer=" + peer + " seq=" + seq + " -> reply=" + (seq + 1) + " total=" + hb);
                    }
                    notifyStatus();
                    continue;
                }

                String decoded = decodeKnownRxNote(type, subType, payload);
                String summary = String.format(Locale.US, "%s cmd=0x%X/0x%X len=%d%s hex=%s",
                        portTag, type, subType, dataLen, decoded, hexSlice(payload, Math.min(dataLen, 24)));
                sLastRxSummary = summary;
                if (ctx != null) {
                    ClusterProjectionTester.recordExternalProbe(ctx, "USB0_RX",
                            "#" + rxIdx + " peer=" + peer + " " + summary);
                }
                if (type == IP_TYPE_SMART && isDataPort && dataLen >= 1 && (subType == 1 || subType == 2)) {
                    dispatchSmartCardEvent(subType, payload[0] & 0xFF);
                }
                // Auto-ACK LVDS (27/5), Log file request (27/6), Screen file request (27/7)
                if (type == IP_TYPE_REQUEST && isDataPort) {
                    if (subType == SUB_RESP_LVDS) {
                        sendRawFrame(sock, buildFrame(TYPE_RESPONSE, SUB_RESP_LVDS, new byte[] { 1, 0 }));
                    } else if (subType == SUB_RESP_LOG_FILE || subType == SUB_RESP_SCREEN_FILE) {
                        if (dataLen >= 165) {
                            sPendingFileName = printableAsciiSample(payload, 37, 128);
                        }
                        sendRawFrame(sock, buildFrame(TYPE_RESPONSE, subType, new byte[] { 1, 0 }));
                    }
                } else if (!isDataPort && type == IP_TYPE_FILE && subType == SUB_FILE_DATA) {
                    int flag = (dataLen >= 6)
                            ? ((payload[4] & 0xFF) | ((payload[5] & 0xFF) << 8)) : 1;
                    if (ctx != null && dataLen > 6) {
                        String fullText = printableAsciiPreserveNewlines(payload, 6, dataLen - 6);
                        List<String> parts = splitIpLogChunks(fullText, 850);
                        int total = parts.size();
                        for (int pi = 0; pi < total; pi++) {
                            ClusterProjectionTester.recordExternalProbe(ctx, "USB0_IP_LOG_PART",
                                    "file=" + sPendingFileName + " flag=" + flag + " bytes=" + (dataLen - 6)
                                            + " part=" + (pi + 1) + "/" + total + " | " + parts.get(pi));
                        }
                    }
                    if (flag == 0) {
                        sendRawFrame(sock, buildFrame(TYPE_FILE, SUB_FILE_RECEIVE_RESULT,
                                encodeUsbFileReceiveResult(sPendingFileName, 0, 0)));
                    } else {
                        sendRawFrame(sock, buildFrame(TYPE_FILE, SUB_FILE_NEXT, new byte[] { 0 }));
                    }
                }
                notifyStatus();
            }
        } catch (Throwable t) {
            if (sRunning && ctx != null) {
                ClusterProjectionTester.recordExternalProbe(ctx, "USB0_DISCONN",
                        portTag + " peer=" + peer + " " + t.getClass().getSimpleName());
            }
        } finally {
            closeQuietly(sock);
            if (isDataPort && sDataClient == sock) { sDataClient = null; sDataPeer = ""; }
            if (!isDataPort && sFileClient == sock) { sFileClient = null; sFilePeer = ""; }
            notifyStatus();
        }
    }

    private static boolean readExact(InputStream in, byte[] buf, int off, int len) throws Exception {
        int got = 0;
        while (got < len) {
            int n = in.read(buf, off + got, len - got);
            if (n < 0) return false;
            got += n;
        }
        return true;
    }

    /** Matches OEM ServerWriter.write(): chunks payloads > 256B in 100-byte flushed segments. */
    private static boolean sendRawFrame(Socket sock, byte[] frame) {
        if (sock == null || sock.isClosed() || frame == null) return false;
        synchronized (TX_LOCK) {
            try {
                OutputStream os = sock.getOutputStream();
                if (frame.length <= 256) {
                    os.write(frame);
                    os.flush();
                } else {
                    int off = 0;
                    while (off < frame.length) {
                        int n = Math.min(100, frame.length - off);
                        os.write(frame, off, n);
                        os.flush();
                        off += n;
                    }
                }
                sTxFrameCount.incrementAndGet();
                return true;
            } catch (Throwable t) {
                return false;
            }
        }
    }

    public static boolean sendDataCommand(Context ctx, int type, int subType, byte[] payload, String label) {
        Socket client = sDataClient;
        if (client == null || client.isClosed()) {
            if (ctx != null) {
                ClusterProjectionTester.recordExternalProbe(ctx, "USB0_TX_NO_CLIENT",
                        label + " (cmd=0x" + Integer.toHexString(type) + "/0x" + Integer.toHexString(subType)
                                + ", 10001暂无已连接仪表)");
            }
            return false;
        }
        byte[] frame = buildFrame(type, subType, payload);
        boolean ok = sendRawFrame(client, frame);
        if (ctx != null) {
            ClusterProjectionTester.recordExternalProbe(ctx, "USB0_TX",
                    label + " -> " + sDataPeer + " cmd=0x" + Integer.toHexString(type)
                            + "/0x" + Integer.toHexString(subType)
                            + " len=" + (payload == null ? 0 : payload.length)
                            + " ok=" + ok);
        }
        notifyStatus();
        return ok;
    }

    public static String sendTestNavi(Context ctx, String roadText) {
        String road = (roadText == null || roadText.trim().isEmpty()) ? "启源魔方USB投屏测试" : roadText.trim();
        clearTestAiCard(ctx);
        boolean r1 = sendDataCommand(ctx, TYPE_NAVI, SUB_NAVI_STATUS, encodeUsbNaviStatus(2, 0), "NAVI_STATUS(2)");
        sendDataCommand(ctx, TYPE_NAVI, SUB_NAVI_TBT, encodeUsbNaviTurn(3, 120), "NAVI_TBT(3,120m)");
        boolean r3 = sendDataCommand(ctx, TYPE_NAVI, SUB_NAVI_ROAD, encodeUsbNaviRoad(road, "前方120米右转"), "NAVI_ROAD");
        sendDataCommand(ctx, TYPE_NAVI, SUB_NAVI_REMAIN, encodeUsbNaviRemain(1200, 180), "NAVI_REMAIN");
        sendDataCommand(ctx, TYPE_NAVI, SUB_NAVI_LANE,
                encodeUsbNaviLane(3, new int[] { 1, 0, 2, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF }), "NAVI_LANE(3)");
        sendDataCommand(ctx, TYPE_NAVI, SUB_NAVI_CAMERA, encodeUsbNaviCamera(250, 0, 80, 1, 80), "NAVI_CAM(80)");
        sendDataCommand(ctx, TYPE_NAVI, SUB_NAVI_CROSS, encodeUsbNaviCrossRoad(1), "NAVI_CROSS(1)");
        sendDataCommand(ctx, TYPE_NAVI, SUB_NAVI_PERCENT, leInt(50), "NAVI_PERCENT(50)");
        sendDataCommand(ctx, TYPE_EVENT, SUB_EVENT_SLIDING, encodeUsbSlidingEvent(1, 0), "SLIDE_NAVI_TO_IP");
        return (r1 && r3) ? "已经 USB0(10001) 下发完整 8 项导航指令（TBT/路名/剩余/车道/限速/路口/进度：" + road + "）"
                : "USB0 10001 暂无已连接仪表，请先等待顶部变绿握手";
    }

    public static String clearTestNavi(Context ctx) {
        boolean r1 = sendDataCommand(ctx, TYPE_NAVI, SUB_NAVI_STATUS, encodeUsbNaviStatus(0, 0), "NAVI_STATUS(0)");
        sendDataCommand(ctx, TYPE_EVENT, SUB_EVENT_CONTRA_NAVI, leInt(2), "CONTRA_NAVI_CLOSE(2)");
        sendDataCommand(ctx, TYPE_EVENT, SUB_EVENT_SLIDING, encodeUsbSlidingEvent(1, 1), "SLIDE_NAVI_BACK");
        return r1 ? "已发送 USB0 清除导航与拉回指令" : "USB0 10001 暂无已连接仪表";
    }

    public static String sendTestMedia(Context ctx, int sourceType, String song, String singer) {
        String s = (song == null || song.trim().isEmpty()) ? "启源魔方USB音乐测试" : song.trim();
        String a = (singer == null || singer.trim().isEmpty()) ? "启源Q05" : singer.trim();
        clearTestAiCard(ctx);
        boolean r1 = sendDataCommand(ctx, TYPE_MEDIA, SUB_MEDIA_INFO,
                encodeUsbMediaInfo(sourceType, s, a, "启源魔方", 101, 1), "MEDIA_INFO(src=" + sourceType + ")");
        sendDataCommand(ctx, TYPE_MEDIA, SUB_MEDIA_TIME, encodeUsbMediaTime(101, 45, 240), "MEDIA_TIME");
        sendDataCommand(ctx, TYPE_MEDIA, SUB_MEDIA_LYRIC,
                encodeUsbMediaLyric(101, 1, "启源魔方歌词直显测试", "下一句：双屏通道就绪"), "MEDIA_LYRIC");
        sendDataCommand(ctx, TYPE_EVENT, SUB_EVENT_SLIDING, encodeUsbSlidingEvent(3, 0), "SLIDE_MEDIA_TO_IP");
        return r1 ? "已经 USB0(10001) 下发媒体/歌词与飞屏（src=" + sourceType + "，" + s + "）"
                : "USB0 10001 暂无已连接仪表";
    }

    /** Generates OEM-exact 150x150 JPEG test card and pushes it via 0x307 (sendMediaAlbum). */
    public static String sendTestAlbumImage(Context ctx, String title) {
        String label = (title == null || title.trim().isEmpty()) ? "启源魔方图片测试" : title.trim();
        clearTestAiCard(ctx);
        byte[] jpeg = buildTestCardJpeg(label, 150, 1);
        sendDataCommand(ctx, TYPE_MEDIA, SUB_MEDIA_INFO,
                encodeUsbMediaInfo(ClusterProjectionTester.MEDIA_SRC_NET_MUSIC, label, "专辑图 150x150", "启源魔方", 102, 1),
                "MEDIA_FOR_ALBUM");
        boolean ok = sendDataCommand(ctx, TYPE_MEDIA, SUB_MEDIA_ALBUM,
                encodeUsbMediaAlbum(102, label, jpeg), "MEDIA_ALBUM_150(" + jpeg.length + "B)");
        sendDataCommand(ctx, TYPE_EVENT, SUB_EVENT_SLIDING, encodeUsbSlidingEvent(3, 0), "SLIDE_ALBUM_TO_IP");
        return ok ? ("已经 USB0(10001) 推送原厂规格 150×150 专辑图（" + jpeg.length + " 字节）")
                : "USB0 10001 暂无已连接仪表";
    }

    private static byte[] buildTestCardJpeg(String label, int sizePx, int frameNo) {
        return buildCustomResJpeg(label, sizePx, sizePx, 90, frameNo);
    }

    /** Generates a black-top 4-quadrant W x H calibration JPEG (prevents white-title overlap & reveals cropping). */
    public static byte[] buildCustomResJpeg(String label, int widthPx, int heightPx, int quality, int frameNo) {
        try {
            int w = Math.max(64, Math.min(800, widthPx));
            int h = Math.max(64, Math.min(600, heightPx));
            int q = Math.max(30, Math.min(100, quality));
            int minDim = Math.min(w, h);
            android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(
                    w, h, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas c = new android.graphics.Canvas(bmp);
            // Pure black top 26% safe-zone so cluster white song-title text NEVER collides with bright pixels
            c.drawColor(0xFF000000);
            int topSafe = h * 26 / 100;
            int midY = topSafe + (h - topSafe) / 2;
            int midX = w / 2;
            android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            // 4 vivid high-contrast quadrants (pulsing border reveals motion even if corner is masked)
            p.setColor(0xFFDC2626); c.drawRect(0, topSafe, midX, midY, p);       // 1 Top-Left Red
            p.setColor(0xFF16A34A); c.drawRect(midX, topSafe, w, midY, p);       // 2 Top-Right Green
            p.setColor(0xFF2563EB); c.drawRect(0, midY, midX, h, p);             // 3 Bottom-Left Blue
            p.setColor(0xFFD97706); c.drawRect(midX, midY, w, h, p);             // 4 Bottom-Right Amber
            // Crisp white outer border + crosshair
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(2f, minDim * 0.025f));
            p.setColor((frameNo % 2 == 0) ? 0xFFFFFFFF : 0xFFFACC15);
            c.drawRect(2, 2, w - 2, h - 2, p);
            c.drawLine(midX, topSafe, midX, h, p);
            c.drawLine(0, midY, w, midY, p);
            p.setStyle(android.graphics.Paint.Style.FILL);
            // Quadrant corner markers
            p.setTextAlign(android.graphics.Paint.Align.CENTER);
            p.setFakeBoldText(true);
            p.setColor(0xFFFFFFFF);
            p.setTextSize(minDim * 0.14f);
            c.drawText("1红", midX * 0.5f, topSafe + (midY - topSafe) * 0.62f, p);
            c.drawText("2绿", midX * 1.5f, topSafe + (midY - topSafe) * 0.62f, p);
            c.drawText("3蓝", midX * 0.5f, midY + (h - midY) * 0.62f, p);
            c.drawText("4黄", midX * 1.5f, midY + (h - midY) * 0.62f, p);
            // Center dark badge with resolution & frame number
            float bw = w * 0.72f, bh = minDim * 0.24f;
            float bx = (w - bw) * 0.5f, by = midY - bh * 0.5f;
            p.setColor(0xDD000000);
            c.drawRect(bx, by, bx + bw, by + bh, p);
            p.setColor(0xFF38BDF8);
            p.setTextSize(minDim * 0.13f);
            c.drawText(w + "x" + h + " #" + frameNo, w * 0.5f, midY + minDim * 0.05f, p);
            // Sweeping motion dot in top black safe-zone (unmistakable motion without interfering with text)
            float dotX = (w * 0.12f) + ((Math.abs(frameNo) % 10) / 9.0f) * (w * 0.76f);
            p.setColor(0xFF34D399);
            c.drawCircle(dotX, topSafe * 0.72f, minDim * 0.05f, p);

            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, q, baos);
            bmp.recycle();
            return baos.toByteArray();
        } catch (Throwable t) {
            return new byte[0];
        }
    }

    /**
     * Exact OEM DashBoardExecutor send order:
     *  1) 0x0D/0x01 content payload (174B LE) FIRST
     *  2) 0x0D/0x02 status=1 (SHOW) SECOND (optional when refreshing an already-showing card)
     * Never sends unused 0x0D/0x03.
     */
    public static boolean pushSmartCardOem(
            Context ctx, String line1, String line2, String opt1, String opt2,
            int maxSec, int iconId, int animId, int animType, boolean sendShowStatus, String label) {
        if (!isClusterConnected()) return false;
        byte[] payload = encodeUsbSmartCardFull(line1, line2, opt1, opt2, 1, maxSec, iconId, animId, animType);
        String tag = (label == null || label.isEmpty()) ? "AI_SMART_OEM" : label;
        boolean rContent = sendDataCommand(ctx, TYPE_SMART, SUB_SMART_CONTENT, payload, tag + "_0xD01");
        boolean rShow = true;
        if (sendShowStatus) {
            rShow = sendDataCommand(ctx, TYPE_SMART, SUB_SMART_STATUS, new byte[] { 1 }, tag + "_SHOW");
        }
        return rContent && rShow;
    }

    /** Sends exact OEM 0x0D/0x02 status=2 (END) to dismiss active AI Smart Card cleanly. */
    public static boolean dismissSmartCardOem(Context ctx, String label) {
        if (!isClusterConnected()) return false;
        String tag = (label == null || label.isEmpty()) ? "AI_SMART_END" : label;
        return sendDataCommand(ctx, TYPE_SMART, SUB_SMART_STATUS, new byte[] { 2 }, tag + "(2)");
    }

    /** Pure AI Smart Card (0xD01) using corrected OEM Opt=2 / cursor=1 / animId=6 / animType=0 / Content->SHOW. */
    public static String sendTestAiCard(Context ctx, String line1, String line2) {
        String t1 = (line1 == null || line1.trim().isEmpty()) ? "启源魔方AI自定义弹窗" : line1.trim();
        String t2 = (line2 == null || line2.trim().isEmpty()) ? "请按方向盘确认键测试回传" : line2.trim();
        boolean ok = pushSmartCardOem(ctx, t1, t2, "确认", "关闭", 15, 7,
                OEM_DEFAULT_ANIM_ID, OEM_DEFAULT_ANIM_TYPE, true, "AI_CARD_OEM_OPT2");
        return ok ? "已按原厂顺序推送 0xD01 双胶囊卡片（Opt=2 · Icon=7 · Ani=6/0）" : "USB0 10001 暂无已连接仪表";
    }

    /** Tests clean Opt=0 card (no gray button bar) + textContent2 + animId comparison. */
    public static String sendTestAiCardCleanOpt0(Context ctx, String line1, String line2, int iconId, int animId) {
        String t1 = (line1 == null || line1.trim().isEmpty()) ? "纯净无灰条导航测试" : line1.trim();
        String t2 = (line2 == null || line2.trim().isEmpty()) ? "第二行人民大道 剩4.2km" : line2.trim();
        boolean ok = pushSmartCardOem(ctx, t1, t2, null, null, 15, iconId, animId,
                OEM_DEFAULT_ANIM_TYPE, true, "AI_OPT0_I" + iconId + "_A" + animId);
        return ok ? ("已推 Opt=0 纯净卡（Icon=" + iconId + " · Ani=" + animId + " · 无底部灰条）")
                : "USB0 10001 暂无已连接仪表";
    }

    /** Tests Opt=2 high-contrast dual dark pills (daytime readable) + wheel callback 0x1D/0x02. */
    public static String sendTestAiCardDualPillOpt2(
            Context ctx, String line1, String line2, String pill1, String pill2, int iconId, int animId) {
        boolean ok = pushSmartCardOem(ctx, line1, line2, pill1, pill2, 15, iconId, animId,
                OEM_DEFAULT_ANIM_TYPE, true, "AI_OPT2_I" + iconId);
        return ok ? ("已推 Opt=2 双深灰胶囊（" + pill1 + " / " + pill2 + " · Icon=" + iconId + "）")
                : "USB0 10001 暂无已连接仪表";
    }

    /** Tests live seamless 0xD01 text updates (180m -> 120m -> 60m) to check flicker behavior. */
    public static String sendTestAiCardRefreshFlicker(Context ctx, int iconId) {
        if (!isClusterConnected()) return "USB0 10001 暂无已连接仪表";
        String[][] frames = new String[][] {
                { "前方180米右转进入人民大道", "剩余4.2公里 约6分钟", "右转 180米", "人民大道" },
                { "前方120米右转进入人民大道", "剩余4.1公里 约6分钟", "右转 120米", "人民大道" },
                { "前方60米右转进入人民大道", "剩余4.0公里 约5分钟", "右转 60米", "准备变道" }
        };
        for (int i = 0; i < frames.length; i++) {
            // Frame 0 sends Content+SHOW; Frame 1 tests Content-only; Frame 2 tests Content+SHOW
            boolean sendShow = (i != 1);
            pushSmartCardOem(ctx, frames[i][0], frames[i][1], frames[i][2], frames[i][3],
                    15, iconId, OEM_DEFAULT_ANIM_ID, OEM_DEFAULT_ANIM_TYPE, sendShow, "AI_REFRESH_F" + (i + 1));
            if (i < frames.length - 1) {
                try { Thread.sleep(2400L); } catch (InterruptedException ignored) { break; }
            }
        }
        return "已完成 3 连帧动态刷新（180m→仅内容120m→重发SHOW 60m，间隔2.4秒）";
    }

    /** Sweeps all 20 OEM built-in icon IDs (0, 1..10, 12..21) + probe 22..25 with daytime-readable ID labels. */
    public static String runIconGallerySweep(Context ctx, java.util.concurrent.atomic.AtomicBoolean cancelled) {
        if (!isClusterConnected()) return "USB0 10001 暂无已连接仪表";
        int[] ids = new int[] {
                0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10,
                12, 13, 14, 15, 16, 17, 18, 19, 20, 21,
                22, 23, 24, 25
        };
        int shown = 0;
        for (int id : ids) {
            if ((cancelled != null && cancelled.get()) || !isClusterConnected()) break;
            String tag = "图标 ID #" + id;
            String desc = iconLabel(id);
            pushSmartCardOem(ctx, tag + " · " + desc, desc, tag, desc,
                    8, id, OEM_DEFAULT_ANIM_ID, OEM_DEFAULT_ANIM_TYPE, true, "ICON_SWEEP_" + id);
            shown++;
            try { Thread.sleep(2200L); } catch (InterruptedException ignored) { break; }
        }
        dismissSmartCardOem(ctx, "ICON_SWEEP_END");
        return "已完成 " + shown + "/" + ids.length + " 个内置图标巡览（0, 1..10, 12..25）";
    }

    public static String iconLabel(int id) {
        switch (id) {
            case 0: return "无图标";
            case 1: return "疲劳提神";
            case 2: return "疲劳提醒";
            case 3: return "自动泊车";
            case 4: return "ACC巡航";
            case 5: return "IACC智驾";
            case 6: return "智驾协议";
            case 7: return "堵车听歌";
            case 8: return "下班放松";
            case 9: return "下班提醒";
            case 10: return "语音提醒";
            case 12: return "模拟来电";
            case 13: return "开启提神";
            case 14: return "关闭提神";
            case 15: return "电话提醒";
            case 16: return "长话提醒";
            case 17: return "主驾换气";
            case 18: return "关主换气";
            case 19: return "副驾换气";
            case 20: return "关副换气";
            case 21: return "服务区导航";
            default: return "扩展探测";
        }
    }

    /** Immediately dismisses active AI Smart Card & Voice overlay so subsequent cards are never blocked. */
    public static void clearTestAiCard(Context ctx) {
        if (!isClusterConnected()) return;
        sendDataCommand(ctx, TYPE_SMART, SUB_SMART_STATUS, new byte[] { 2 }, "AI_SMART_END(2)");
        sendDataCommand(ctx, TYPE_VOICE, SUB_VOICE_STATUS, encodeUsbVoiceStatus(0, 0, 0), "VOICE_END(0)");
    }

    public static void clearContextualModel(Context ctx) {
        if (!isClusterConnected()) return;
        sendDataCommand(ctx, TYPE_SMART, SUB_SMART_EFFECT, encodeUsbContextualModel(2), "AI_CONTEXT_MODEL(2)");
    }

    /** Tests Voice Q&A (0xE02) + Multi-row Destination List (0xE03) + Contact List (0xE04). */
    public static String sendTestVoiceLists(Context ctx, String title) {
        if (!isClusterConnected()) return "USB0 10001 暂无已连接仪表";
        clearTestAiCard(ctx);
        String t = (title == null || title.trim().isEmpty()) ? "启源魔方多行仪表列表" : title.trim();
        sendDataCommand(ctx, TYPE_VOICE, SUB_VOICE_STATUS, encodeUsbVoiceStatus(1, 1, 1), "VOICE_LIST_LISTEN(1)");
        sendDataCommand(ctx, TYPE_VOICE, SUB_VOICE_CONTENT,
                encodeUsbVoiceResult(t + " · 列表测试", "查看车机自定义监控项", true), "VOICE_LIST_RESULT");
        byte[] destList = encodeUsbVoiceDestList(1, 0,
                new String[] { "① 12V小电瓶 14.9V", "② 引擎水温 86℃", "③ 纯电续航 92km" },
                new String[] { "启源魔方自定义行1", "启源魔方自定义行2", "启源魔方自定义行3" },
                new int[] { 120, 450, 880 });
        boolean rDest = sendDataCommand(ctx, TYPE_VOICE, SUB_VOICE_DEST_LIST, destList, "VOICE_DEST_LIST_0xE03");
        try { Thread.sleep(1600L); } catch (InterruptedException ignored) {}
        byte[] contactList = encodeUsbVoiceContactList(1, 0,
                new String[] { "启源魔方状态总览", "L2智驾/限速就绪", "双屏直连已握手" },
                new String[] { "14.9V · 86℃", "限速80km/h", "hu_ip_v6.4" });
        boolean rCon = sendDataCommand(ctx, TYPE_VOICE, SUB_VOICE_CONTACT_LIST, contactList, "VOICE_CONTACT_LIST_0xE04");
        sendDataCommand(ctx, TYPE_VOICE, SUB_VOICE_STATUS, encodeUsbVoiceStatus(2, 1, 1), "VOICE_LIST_FINISH(2)");
        return (rDest || rCon) ? "已依次推送 0xE02 问答 + 0xE03 目的地3行列表 + 0xE04 联系人3行列表"
                : "USB0 10001 暂无已连接仪表";
    }

    /** Pure Voice Q&A Card (0xE01/0xE02), separated from AI Smart Card. */
    public static String sendTestVoiceCard(Context ctx, String answer, String input) {
        clearTestAiCard(ctx);
        String a = (answer == null || answer.trim().isEmpty()) ? "启源魔方语音直显测试成功" : answer.trim();
        String q = (input == null || input.trim().isEmpty()) ? "打开仪表语音卡片" : input.trim();
        boolean r1 = sendDataCommand(ctx, TYPE_VOICE, SUB_VOICE_STATUS, encodeUsbVoiceStatus(1, 1, 1), "VOICE_LISTEN(1)");
        boolean r2 = sendDataCommand(ctx, TYPE_VOICE, SUB_VOICE_CONTENT, encodeUsbVoiceResult(a, q), "VOICE_RESULT");
        sendDataCommand(ctx, TYPE_VOICE, SUB_VOICE_STATUS, encodeUsbVoiceStatus(2, 1, 1), "VOICE_FINISH(2)");
        return (r1 || r2) ? "已经 USB0(10001) 推送独立语音问答卡片" : "USB0 10001 暂无已连接仪表";
    }

    private static final AtomicInteger sActiveCallId = new AtomicInteger(1);
    private static volatile Runnable sPendingCallClear;

    /** Pushes Phone Incoming (0x202, status=1) + <4KB 128x128 4-quadrant avatar JPEG (0x209). */
    public static String sendTestCall(final Context ctx, String name, String number) {
        cancelPendingCallClear();
        clearTestAiCard(ctx);
        sActiveCallId.set(1);
        final String n = (name == null || name.trim().isEmpty()) ? "启源魔方来电头像测试" : name.trim();
        final String p = (number == null || number.trim().isEmpty()) ? "13800138000" : number.trim();
        byte[] avatarJpeg = buildCustomResJpeg("来电头像", 128, 128, 65, 1);
        boolean r1 = sendDataCommand(ctx, TYPE_PHONE, SUB_PHONE_INFO,
                encodeUsbCallInfo(1, n, p, 1, 0, 0, 0), "PHONE_INCOMING");
        try { Thread.sleep(220L); } catch (InterruptedException ignored) {}
        boolean r2 = sendDataCommand(ctx, TYPE_PHONE, SUB_PHONE_HEAD,
                encodeUsbCallHead(1, "avatar_1.jpg", avatarJpeg), "PHONE_AVATAR_128(" + avatarJpeg.length + "B)");
        if (r1) {
            Runnable task = new Runnable() {
                @Override public void run() {
                    IO_EXEC.execute(new Runnable() {
                        @Override public void run() { clearTestCall(ctx); }
                    });
                }
            };
            sPendingCallClear = task;
            mainHandler().postDelayed(task, 11000L);
        }
        return r1 ? ("已发来电(status=1) + 128×128 四象限头像（" + avatarJpeg.length + "B，100B分包，r2=" + r2 + "）")
                : "USB0 10001 暂无已连接仪表";
    }

    private static void cancelPendingCallClear() {
        Runnable prev = sPendingCallClear;
        sPendingCallClear = null;
        if (prev != null) {
            try { mainHandler().removeCallbacks(prev); } catch (Throwable ignore) {}
        }
    }

    public static void clearTestCall(Context ctx) {
        cancelPendingCallClear();
        if (!isClusterConnected()) return;
        int cid = sActiveCallId.get();
        sendDataCommand(ctx, TYPE_PHONE, SUB_PHONE_INFO,
                encodeUsbCallInfo(cid, "", "", 4, 0, 0, 0), "PHONE_FINISH(4,id=" + cid + ")");
        sendDataCommand(ctx, TYPE_PHONE, SUB_PHONE_INFO,
                encodeUsbCallInfo(cid, "", "", 0, 0, 0, 0), "PHONE_IDLE(0,id=" + cid + ")");
    }

    /** Sweeps 4 calibrated sizes (96/128/150 <4KB + 150 Q92 ~8.5KB) with unique sourceId & 100B chunking. */
    public static String sendTestImageResSweep(Context ctx, boolean usePhoneAvatar, String label) {
        if (!isClusterConnected()) return "USB0 10001 暂无已连接仪表";
        cancelPendingCallClear();
        clearTestAiCard(ctx);
        String lbl = (label == null || label.trim().isEmpty()) ? "四象限校准" : label.trim();
        int[][] tiers = new int[][] { { 96, 96, 65 }, { 128, 128, 65 }, { 150, 150, 55 }, { 150, 150, 92 } };
        if (usePhoneAvatar) {
            sActiveCallId.set(98);
            sendDataCommand(ctx, TYPE_PHONE, SUB_PHONE_INFO,
                    encodeUsbCallInfo(98, lbl + " · 头像", "96/128/150", 1, 0, 0, 0),
                    "RES_SWEEP_PHONE_COMING(1)");
            try { Thread.sleep(250L); } catch (InterruptedException ignored) {}
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < tiers.length; i++) {
            int w = tiers[i][0], h = tiers[i][1], q = tiers[i][2];
            int sid = 301 + i;
            byte[] jpg = buildCustomResJpeg(w + "x" + h, w, h, q, i + 1);
            if (!usePhoneAvatar) {
                sendDataCommand(ctx, TYPE_MEDIA, SUB_MEDIA_INFO,
                        encodeUsbMediaInfo(ClusterProjectionTester.MEDIA_SRC_NET_MUSIC,
                                lbl + " " + w + "x" + h, String.format(Locale.US, "%.1fKB Q%d", jpg.length / 1024.0, q),
                                "启源魔方", sid, 1),
                        "SWEEP_MEDIA_INFO_" + sid);
            }
            String tag = (usePhoneAvatar ? "SWEEP_0x209_" : "SWEEP_0x307_") + w + "x" + h + "_Q" + q
                    + "(" + jpg.length + "B)";
            boolean ok = usePhoneAvatar
                    ? sendDataCommand(ctx, TYPE_PHONE, SUB_PHONE_HEAD,
                            encodeUsbCallHead(98, "sw_" + i + "_" + w + ".jpg", jpg), tag)
                    : sendDataCommand(ctx, TYPE_MEDIA, SUB_MEDIA_ALBUM,
                            encodeUsbMediaAlbum(sid, "cal_" + i + "_" + w, jpg), tag);
            if (i > 0) sb.append(" → ");
            sb.append(w).append('x').append(h).append('(').append(String.format(Locale.US, "%.1fKB", jpg.length / 1024.0))
                    .append(ok ? "" : ":ERR").append(')');
            if (i < tiers.length - 1) {
                try { Thread.sleep(2000L); } catch (InterruptedException ignored) { break; }
            }
        }
        return (usePhoneAvatar ? "0x209 头像" : "0x307 封面") + " 四象限4档校准完成：" + sb.toString();
    }

    /** Streams animated 150x150 JPEG frames at ~2 FPS to test live dynamic image/video throughput! */
    public static String streamJpegFrames(Context ctx, boolean usePhoneAvatar, int frameCount, int intervalMs) {
        return streamJpegFrames(ctx, usePhoneAvatar, 150, 150, 90, frameCount, intervalMs);
    }

    /** Full parameterized JPEG motion stream tester (supports arbitrary WxH, quality, frameCount, intervalMs). */
    public static String streamJpegFrames(
            Context ctx, boolean usePhoneAvatar, int widthPx, int heightPx, int quality, int frameCount, int intervalMs) {
        if (!isClusterConnected()) return "USB0 10001 暂无已连接仪表，请先等待顶部变绿握手";
        cancelPendingCallClear();
        clearTestAiCard(ctx);
        int count = Math.max(2, Math.min(30, frameCount));
        int delay = Math.max(80, Math.min(1000, intervalMs));
        if (usePhoneAvatar) {
            sActiveCallId.set(99);
            sendDataCommand(ctx, TYPE_PHONE, SUB_PHONE_INFO,
                    encodeUsbCallInfo(99, "启源魔方动态推流试验", widthPx + "x" + heightPx + " 连续帧", 1, 0, 0, 0),
                    "STREAM_PHONE_COMING(1)");
            try { Thread.sleep(250L); } catch (InterruptedException ignored) {}
        } else {
            sendDataCommand(ctx, TYPE_MEDIA, SUB_MEDIA_INFO,
                    encodeUsbMediaInfo(ClusterProjectionTester.MEDIA_SRC_NET_MUSIC,
                            "启源魔方动态推流", widthPx + "x" + heightPx + " 连续JPEG帧", "启源魔方", 400, 1),
                    "STREAM_MEDIA_OPEN");
        }
        long t0 = System.currentTimeMillis();
        long totalBytes = 0;
        int sent = 0;
        for (int f = 1; f <= count; f++) {
            byte[] jpeg = buildCustomResJpeg(usePhoneAvatar ? "头像推流" : "专辑推流", widthPx, heightPx, quality, f);
            boolean ok;
            if (usePhoneAvatar) {
                ok = sendDataCommand(ctx, TYPE_PHONE, SUB_PHONE_HEAD,
                        encodeUsbCallHead(99, "f_" + f + ".jpg", jpeg), "STREAM_0x209_F" + f);
            } else {
                ok = sendDataCommand(ctx, TYPE_MEDIA, SUB_MEDIA_ALBUM,
                        encodeUsbMediaAlbum(400, "stream_f" + f, jpeg), "STREAM_0x307_F" + f);
            }
            if (!ok) break;
            sent++;
            totalBytes += jpeg.length;
            if (f < count) {
                try { Thread.sleep(delay); } catch (InterruptedException ignored) { break; }
            }
        }
        long elapsedMs = Math.max(1L, System.currentTimeMillis() - t0);
        double fps = (sent * 1000.0) / elapsedMs;
        String ch = usePhoneAvatar ? "0x209 来电头像" : "0x307 专辑封面";
        return String.format(Locale.US, "%s 连续推送 %d/%d 帧(%dx%d · 共%.1fKB · 实测%.1fFPS)",
                ch, sent, count, widthPx, heightPx, totalBytes / 1024.0, fps);
    }

    /** Two-phase <4KB motion test: 5 frames @2FPS (450ms) then 7 frames @5FPS (200ms) at 128x128 Q62! */
    public static String sendTestMotionSweep(Context ctx, boolean usePhoneAvatar) {
        String p1 = streamJpegFrames(ctx, usePhoneAvatar, 128, 128, 62, 5, 450);
        if (!isClusterConnected()) return p1;
        String p2 = streamJpegFrames(ctx, usePhoneAvatar, 128, 128, 60, 7, 200);
        return "阶段1(2FPS)：" + p1 + "\n阶段2(5FPS)：" + p2;
    }

    public static String sendTestSliding(Context ctx, int pkgType, int direction) {
        boolean r = sendDataCommand(ctx, TYPE_EVENT, SUB_EVENT_SLIDING,
                encodeUsbSlidingEvent(pkgType, direction), "SLIDE(pkg=" + pkgType + ",dir=" + direction + ")");
        return r ? ("已发送三指飞屏事件(pkg=" + pkgType + ",dir=" + direction + ")") : "USB0 10001 暂无已连接仪表";
    }

    public static String sendTestGetLog(Context ctx) {
        boolean r = sendDataCommand(ctx, TYPE_EVENT, SUB_EVENT_LOG_GET, new byte[] { 1 }, "REQ_IP_LOG(0xA10)");
        return r ? "已向仪表发送生成内部日志指令(0xA10)，若仪表通过 10002 回传将自动采集"
                : "USB0 10001 暂无已连接仪表";
    }

    public static String sendTestLvdsSwitch(Context ctx, int enable) {
        boolean r1 = sendDataCommand(ctx, TYPE_RESPONSE, SUB_RESP_LVDS,
                new byte[] { (byte) enable, 0 }, "LVDS_ACK(" + enable + ")");
        boolean r2 = sendDataCommand(ctx, TYPE_EVENT, SUB_EVENT_LVDS_DONE,
                new byte[] { (byte) enable }, "LVDS_DONE(" + enable + ")");
        sendDataCommand(ctx, TYPE_EVENT, SUB_EVENT_360, new byte[] { (byte) enable }, "EVT_360(" + enable + ")");
        return (r1 || r2) ? "已发送 USB0 LVDS 与 360 切屏信令(" + enable + ")" : "USB0 10001 暂无已连接仪表";
    }

    /** Full LVDS / Fullscreen Map / AR / 360 / CustomKey signaling sweep (0xA02/A07/A0E/A0F/A11/B05). */
    public static String sendTestAllLvdsAnd360(Context ctx) {
        if (!isClusterConnected()) return "USB0 10001 暂无已连接仪表";
        clearTestAiCard(ctx);
        sendDataCommand(ctx, TYPE_EVENT, SUB_EVENT_SLIDING, encodeUsbSlidingEvent(1, 0), "LVDS_SLIDE_MAP");
        sendDataCommand(ctx, TYPE_EVENT, SUB_EVENT_CONTRA_NAVI, leInt(1), "LVDS_OPEN_FULLMAP(1)");
        sendDataCommand(ctx, TYPE_RESPONSE, SUB_RESP_LVDS, new byte[] { 3, 0 }, "LVDS_ACK_FULLMAP(3,0)");
        sendDataCommand(ctx, TYPE_EVENT, SUB_EVENT_LVDS_DONE, new byte[] { 1 }, "LVDS_DONE(1)");
        try { Thread.sleep(1000L); } catch (InterruptedException ignored) {}
        sendDataCommand(ctx, TYPE_EVENT, SUB_EVENT_CONTRA_NAVI, leInt(3), "LVDS_OPEN_AR(3)");
        sendDataCommand(ctx, TYPE_EVENT, SUB_EVENT_360, new byte[] { 1 }, "LVDS_OPEN_360(1)");
        sendDataCommand(ctx, TYPE_EVENT, SUB_EVENT_CUSTOM_KEY, encodeUsbCustomKey(1, 1), "CUSTOM_KEY(1,1)");
        return "已依次发送 0xA02 飞屏 + 0xA07 全屏/AR + 0xA0E 360 + 0xA0F 自定义键 + 0xB05/A11 LVDS 切屏信令";
    }

    public static void clearTestLvdsAnd360(Context ctx) {
        if (!isClusterConnected()) return;
        sendDataCommand(ctx, TYPE_EVENT, SUB_EVENT_360, new byte[] { 0 }, "LVDS_CLOSE_360(0)");
        sendDataCommand(ctx, TYPE_EVENT, SUB_EVENT_CONTRA_NAVI, leInt(2), "LVDS_CLOSE_FULLMAP(2)");
        sendDataCommand(ctx, TYPE_EVENT, SUB_EVENT_CONTRA_NAVI, leInt(4), "LVDS_CLOSE_AR(4)");
        sendDataCommand(ctx, TYPE_RESPONSE, SUB_RESP_LVDS, new byte[] { 0, 0 }, "LVDS_ACK_CLOSE(0,0)");
        sendDataCommand(ctx, TYPE_EVENT, SUB_EVENT_LVDS_DONE, new byte[] { 0 }, "LVDS_DONE(0)");
        sendDataCommand(ctx, TYPE_EVENT, SUB_EVENT_SLIDING, encodeUsbSlidingEvent(1, 1), "LVDS_SLIDE_BACK");
    }

    /** Fast non-blocking check whether usb0 RNDIS interface is currently UP (false during ADB mode). */
    public static boolean isUsb0InterfaceUp() {
        try {
            NetworkInterface ni = NetworkInterface.getByName("usb0");
            return ni != null && ni.isUp();
        } catch (Throwable ignore) {
            return false;
        }
    }

    public static boolean isRunning() { return sRunning; }
    public static boolean isClusterConnected() { return sDataClient != null && !sDataClient.isClosed(); }
    public static int getHeartbeatCount() { return sHeartbeatCount.get(); }
    public static int getRxFrameCount() { return sRxFrameCount.get(); }
    public static int getTxFrameCount() { return sTxFrameCount.get(); }
    public static int getBoundDataPort() { return sDataServer != null ? sDataServer.getLocalPort() : -1; }
    public static int getBoundFilePort() { return sFileServer != null ? sFileServer.getLocalPort() : -1; }

    public static String getLiveStatusSummary() {
        if (!sRunning) return "未启动（点击「启动 10001/10002 服务」监听仪表握手）";
        if (isClusterConnected()) {
            return "已握手仪表 " + sDataPeer
                    + (sFilePeer.isEmpty() ? "" : " · 文件口 " + sFilePeer)
                    + " · 心跳 " + sHeartbeatCount.get()
                    + " · 收 " + sRxFrameCount.get() + " / 发 " + sTxFrameCount.get()
                    + " · 最近: " + sLastRxSummary;
        }
        if (!isUsb0InterfaceUp()) {
            return "监听中（" + sBindDiag + "）· 检测到 usb0 暂未上线（若刚用完 ADB 请切回 U 盘模式并拔掉 OTG 线，3 秒内自动握手）";
        }
        return "监听中（" + sBindDiag + "）· usb0 已在线，正在等待 192.168.2.100 仪表主动连接...";
    }

    /** Pure helper: decodes known OEM cluster RX frames into readable notes for logs/UI. */
    public static String decodeKnownRxNote(int type, int subType, byte[] payload) {
        int b0 = (payload != null && payload.length > 0) ? (payload[0] & 0xFF) : -1;
        if (type == IP_TYPE_HEART && subType == SUB_VERSION && payload != null && payload.length > 0) {
            return " [VER=" + printableAsciiSample(payload, 0, payload.length) + "]";
        }
        if (type == IP_TYPE_SMART && subType == 1) {
            String st;
            if (b0 == 1) st = "SHOWING";
            else if (b0 == 2) st = "CLOSED";
            else if (b0 == 6) st = "PHONE_CONFLICT";
            else if (b0 == 7) st = "MEDIA_CONFLICT";
            else st = String.valueOf(b0);
            return " [AI_DISPLAY=" + st + "]";
        }
        if (type == IP_TYPE_SMART && subType == 2) {
            return " [AI_WHEEL_SELECT=" + b0 + "]";
        }
        if (type == IP_TYPE_SMART && subType == 3) {
            return " [AI_SMART_DISPLAY=" + b0 + "]";
        }
        if (type == IP_TYPE_VOICE && subType == 1) {
            return " [VOICE_IP_STATUS=" + b0 + "]";
        }
        if (type == IP_TYPE_TEL && subType == 11) {
            return " [PHONE_IP_STATUS=" + b0 + "]";
        }
        if (type == IP_TYPE_TEL && subType == 12) {
            return " [PHONE_WHEEL_OP=" + b0 + "]";
        }
        if (type == IP_TYPE_MEDIA && subType == 11) {
            return " [MEDIA_IP_STATUS=" + b0 + "]";
        }
        if (type == IP_TYPE_NAVIGATE && subType == 9) {
            return " [NAVI_IP_STATUS=" + b0 + "]";
        }
        if (type == IP_TYPE_REQUEST && subType == SUB_RESP_LVDS) {
            return " [IP_REQ_LVDS=" + b0 + "]";
        }
        if (type == IP_TYPE_REQUEST && subType == SUB_RESP_LOG_FILE) {
            String fn = (payload != null && payload.length >= 165) ? printableAsciiSample(payload, 37, 128) : "";
            return " [IP_LOG_READY" + (fn.isEmpty() ? "" : "=" + fn) + "]";
        }
        if (type == IP_TYPE_REQUEST && subType == SUB_RESP_SCREEN_FILE) {
            String fn = (payload != null && payload.length >= 165) ? printableAsciiSample(payload, 37, 128) : "";
            return " [IP_SCREENSHOT_READY" + (fn.isEmpty() ? "" : "=" + fn) + "]";
        }
        return "";
    }

    public static String printableAsciiPreserveNewlines(byte[] b, int off, int len) {
        if (b == null || off < 0 || len <= 0 || off >= b.length) return "";
        int end = Math.min(b.length, off + len);
        StringBuilder sb = new StringBuilder(Math.min(end - off, 32768));
        for (int i = off; i < end; i++) {
            int c = b[i] & 0xFF;
            if (c >= 0x20 && c <= 0x7E) sb.append((char) c);
            else if (c == '\n') sb.append('\n');
            else if (c == '\t') sb.append(' ');
        }
        return sb.toString().trim();
    }

    /** Splits full cluster log_export text cleanly into <=maxChars chunks (capped at 40 chunks = ~34KB). */
    public static List<String> splitIpLogChunks(String text, int maxCharsPerChunk) {
        List<String> out = new ArrayList<String>();
        if (text == null || text.isEmpty()) return out;
        int cap = Math.max(120, maxCharsPerChunk);
        String[] lines = text.split("\n");
        StringBuilder cur = new StringBuilder();
        for (String raw : lines) {
            String ln = raw.trim();
            if (ln.isEmpty()) continue;
            if (cur.length() > 0 && cur.length() + ln.length() + 3 > cap) {
                out.add(cur.toString());
                cur.setLength(0);
                if (out.size() >= 40) break;
            }
            if (cur.length() > 0) cur.append(" // ");
            cur.append(ln.length() > cap ? ln.substring(0, cap) : ln);
        }
        if (cur.length() > 0 && out.size() < 40) {
            out.add(cur.toString());
        }
        return out;
    }

    public static String printableAsciiSample(byte[] b, int off, int len) {
        if (b == null || off < 0 || len <= 0 || off >= b.length) return "";
        int end = Math.min(b.length, off + len);
        StringBuilder sb = new StringBuilder();
        for (int i = off; i < end; i++) {
            int c = b[i] & 0xFF;
            if (c >= 0x20 && c <= 0x7E) sb.append((char) c);
            else if (c == '\n' || c == '\r' || c == '\t') sb.append(' ');
        }
        return sb.toString().trim();
    }

    private static String hexSlice(byte[] b, int len) {
        if (b == null || len <= 0) return "";
        int n = Math.min(b.length, len);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append(' ');
            sb.append(String.format(Locale.US, "%02X", b[i] & 0xFF));
        }
        return sb.toString();
    }

    private static void closeQuietly(Socket s) {
        if (s != null) { try { s.close(); } catch (Throwable ignore) {} }
    }

    private static void closeQuietly(ServerSocket s) {
        if (s != null) { try { s.close(); } catch (Throwable ignore) {} }
    }
}
