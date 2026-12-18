package com.qiyuanq05.cube;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.SparseArray;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Zero-touch BLE broadcast clipboard receiver for 启源魔方.
 * Listens strictly to Qiyuan Helper's chunked, XOR-obfuscated, CRC16-verified Manufacturer Data (0x5159).
 *
 * Strict "use-and-release" lifecycle:
 *   - Scanning starts ONLY while MainActivity is in the foreground (onResume).
 *   - Scanning stops IMMEDIATELY on MainActivity.onPause / onDestroy — zero background BT occupation.
 */
public final class BleClipboardReceiver {

    public static final int MANUFACTURER_ID = 0x5159; // "QY"
    public static final byte PROTOCOL_MAGIC = (byte) 0xA1;
    public static final int MAX_CHUNKS = 32;
    public static final int CHUNK_PAYLOAD_BYTES = 18;
    private static final String MASK_SALT = "QiyuanClipV1:";

    public interface ClipboardListener {
        void onClipboardSynced(String text, String source);
    }

    private static final BleClipboardReceiver INSTANCE = new BleClipboardReceiver();

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean scanning = new AtomicBoolean(false);
    private final CopyOnWriteArrayList<ClipboardListener> listeners = new CopyOnWriteArrayList<ClipboardListener>();

    private volatile Context appContext;
    private volatile BluetoothLeScanner scanner;
    private volatile String lastSyncedText = "";
    private volatile long lastSyncedAtMs = 0L;
    private volatile String lastSyncedSource = "";

    // Chunk reassembly buffer (accessed under lock)
    private final Object rxLock = new Object();
    private int curSessionId = -1;
    private int curTotalChunks = 0;
    private int curExpectedCrc = 0;
    private final SparseArray<byte[]> curChunks = new SparseArray<byte[]>();
    private int lastCompletedSessionId = -1;
    private int lastCompletedCrc = -1;

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            if (result == null) return;
            ScanRecord rec = result.getScanRecord();
            if (rec == null) return;
            byte[] data = rec.getManufacturerSpecificData(MANUFACTURER_ID);
            if (data != null && data.length >= 7) {
                handlePacket(data);
            }
        }

        @Override
        public void onBatchScanResults(List<ScanResult> results) {
            if (results == null) return;
            for (ScanResult r : results) {
                onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, r);
            }
        }
    };

    private BleClipboardReceiver() {
    }

    public static BleClipboardReceiver getInstance() {
        return INSTANCE;
    }

    public boolean isScanning() {
        return scanning.get();
    }

    public String getLastSyncedText() {
        return lastSyncedText;
    }

    public long getLastSyncedAtMs() {
        return lastSyncedAtMs;
    }

    public String getLastSyncedSource() {
        return lastSyncedSource;
    }

    public void addListener(ClipboardListener l) {
        if (l != null) listeners.addIfAbsent(l);
    }

    public void removeListener(ClipboardListener l) {
        if (l != null) listeners.remove(l);
    }

    /** Starts foreground-only BLE scan filtered in hardware to 0x5159 / 0xA1. */
    public synchronized void startScanning(Context context) {
        if (context == null) return;
        this.appContext = context.getApplicationContext();
        if (scanning.get()) return;
        try {
            BluetoothManager bm = (BluetoothManager) appContext.getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter adapter = (bm != null) ? bm.getAdapter() : BluetoothAdapter.getDefaultAdapter();
            if (adapter == null || !adapter.isEnabled()) return;
            BluetoothLeScanner sc = adapter.getBluetoothLeScanner();
            if (sc == null) return;

            ScanFilter filter = new ScanFilter.Builder()
                    .setManufacturerData(MANUFACTURER_ID, new byte[] { PROTOCOL_MAGIC }, new byte[] { (byte) 0xFF })
                    .build();
            ScanSettings settings = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .setReportDelay(0L)
                    .build();
            sc.startScan(Collections.singletonList(filter), settings, scanCallback);
            scanner = sc;
            scanning.set(true);
        } catch (Throwable ignored) {
            scanning.set(false);
        }
    }

    /** Immediately stops BLE scanning and frees BT radio. */
    public synchronized void stopScanning() {
        boolean was = scanning.getAndSet(false);
        BluetoothLeScanner sc = scanner;
        scanner = null;
        if (was && sc != null) {
            try {
                sc.stopScan(scanCallback);
            } catch (Throwable ignored) {
            }
        }
    }

    private void handlePacket(byte[] pkt) {
        if (pkt[0] != PROTOCOL_MAGIC) return;
        int sid = pkt[1] & 0xFF;
        int idx = pkt[2] & 0xFF;
        int total = pkt[3] & 0xFF;
        int crc = ((pkt[4] & 0xFF) << 8) | (pkt[5] & 0xFF);
        if (sid == 0 || total < 1 || total > MAX_CHUNKS || idx >= total) return;

        int payloadLen = pkt.length - 6;
        if (payloadLen <= 0 || payloadLen > CHUNK_PAYLOAD_BYTES) return;
        byte[] chunk = new byte[payloadLen];
        System.arraycopy(pkt, 6, chunk, 0, payloadLen);

        String decoded = null;
        synchronized (rxLock) {
            if (sid == lastCompletedSessionId && crc == lastCompletedCrc) {
                return;
            }
            if (sid != curSessionId || total != curTotalChunks || crc != curExpectedCrc) {
                curSessionId = sid;
                curTotalChunks = total;
                curExpectedCrc = crc;
                curChunks.clear();
            }
            if (curChunks.get(idx) == null) {
                curChunks.put(idx, chunk);
            }
            if (curChunks.size() == curTotalChunks) {
                int fullLen = 0;
                for (int i = 0; i < curTotalChunks; i++) {
                    byte[] c = curChunks.get(i);
                    if (c == null) return;
                    fullLen += c.length;
                }
                byte[] masked = new byte[fullLen];
                int pos = 0;
                for (int i = 0; i < curTotalChunks; i++) {
                    byte[] c = curChunks.get(i);
                    System.arraycopy(c, 0, masked, pos, c.length);
                    pos += c.length;
                }
                byte[] plain = xorMask(masked, sid);
                if (crc16Ccitt(plain) == curExpectedCrc) {
                    decoded = new String(plain, StandardCharsets.UTF_8);
                    lastCompletedSessionId = sid;
                    lastCompletedCrc = crc;
                    curChunks.clear();
                } else {
                    curChunks.clear();
                }
            }
        }

        if (decoded != null && !decoded.isEmpty()) {
            applyIncomingClipboard(appContext, decoded, "蓝牙广播");
        }
    }

    /** Writes synced text into system ClipboardManager and notifies active UI listeners. */
    public void applyIncomingClipboard(Context ctx, final String text, final String source) {
        if (ctx == null || text == null || text.isEmpty()) return;
        final Context c = ctx.getApplicationContext();
        final String clean = text;
        long now = System.currentTimeMillis();
        if (clean.equals(lastSyncedText) && (now - lastSyncedAtMs) < 3_000L) {
            return;
        }
        lastSyncedText = clean;
        lastSyncedAtMs = now;
        lastSyncedSource = source == null ? "手机同步" : source;

        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("qiyuan_phone_clip", clean));
                    }
                } catch (Throwable ignored) {
                }
                for (ClipboardListener l : listeners) {
                    try {
                        l.onClipboardSynced(clean, lastSyncedSource);
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
    }

    public static byte[] xorMask(byte[] input, int sessionId) {
        byte[] key = deriveMaskKey(sessionId);
        byte[] out = new byte[input.length];
        for (int i = 0; i < input.length; i++) {
            out[i] = (byte) (input[i] ^ key[i % key.length]);
        }
        return out;
    }

    private static byte[] deriveMaskKey(int sessionId) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return md.digest((MASK_SALT + (sessionId & 0xFF)).getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
            return new byte[] { 0x51, 0x59, (byte) sessionId, 0x37 };
        }
    }

    public static int crc16Ccitt(byte[] data) {
        int crc = 0xFFFF;
        for (byte b : data) {
            crc ^= (b & 0xFF) << 8;
            for (int i = 0; i < 8; i++) {
                if ((crc & 0x8000) != 0) {
                    crc = ((crc << 1) ^ 0x1021) & 0xFFFF;
                } else {
                    crc = (crc << 1) & 0xFFFF;
                }
            }
        }
        return crc & 0xFFFF;
    }
}
