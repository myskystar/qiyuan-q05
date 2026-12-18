package com.qiyuanq05.cube;

import android.graphics.Bitmap;
import android.graphics.Color;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Pure zero-dependency ISO/IEC 18004 QR Code encoder (Byte mode, ECC Level L, Versions 1-10).
 * Produces pixel-crisp bitmaps for P2P / LAN APK push handshakes up to 270 UTF-8 bytes.
 */
public final class QrCodeGenerator {

    // ECC Level L parameters for Versions 1..10: {dataBytes, ecPerBlock, g1Blocks, g1Data, g2Blocks, g2Data}
    private static final int[][] VER_SPEC_L = {
            null,
            { 19,  7, 1,  19, 0,  0 }, // V1 (21x21)
            { 34, 10, 1,  34, 0,  0 }, // V2 (25x25)
            { 55, 15, 1,  55, 0,  0 }, // V3 (29x29)
            { 80, 20, 1,  80, 0,  0 }, // V4 (33x33)
            {108, 26, 1, 108, 0,  0 }, // V5 (37x37)
            {136, 18, 2,  68, 0,  0 }, // V6 (41x41)
            {156, 20, 2,  78, 0,  0 }, // V7 (45x45)
            {194, 24, 2,  97, 0,  0 }, // V8 (49x49)
            {232, 30, 2, 116, 0,  0 }, // V9 (53x53)
            {274, 18, 2,  68, 2, 69 }  // V10 (57x57)
    };

    private static final int[][] ALIGN_POS = {
            null,
            {},
            {6, 18},
            {6, 22},
            {6, 26},
            {6, 30},
            {6, 34},
            {6, 22, 38},
            {6, 24, 42},
            {6, 26, 46},
            {6, 28, 50}
    };

    private QrCodeGenerator() {
    }

    public static Bitmap generateBitmap(String content, int targetSizePx, int darkColor, int lightColor) {
        boolean[][] matrix = encodeMatrix(content);
        if (matrix == null) return null;
        int n = matrix.length;
        int quiet = 3;
        int totalMods = n + quiet * 2;
        int scale = Math.max(2, targetSizePx / totalMods);
        int imgSize = totalMods * scale;
        int[] pixels = new int[imgSize * imgSize];
        Arrays.fill(pixels, lightColor);
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (!matrix[y][x]) continue;
                int px0 = (x + quiet) * scale;
                int py0 = (y + quiet) * scale;
                for (int dy = 0; dy < scale; dy++) {
                    int rowOff = (py0 + dy) * imgSize + px0;
                    for (int dx = 0; dx < scale; dx++) {
                        pixels[rowOff + dx] = darkColor;
                    }
                }
            }
        }
        Bitmap bmp = Bitmap.createBitmap(imgSize, imgSize, Bitmap.Config.ARGB_8888);
        bmp.setPixels(pixels, 0, imgSize, 0, 0, imgSize, imgSize);
        return bmp;
    }

    public static Bitmap generateBitmap(String content, int targetSizePx) {
        return generateBitmap(content, targetSizePx, Color.BLACK, Color.WHITE);
    }

    public static boolean[][] encodeMatrix(String text) {
        if (text == null) return null;
        byte[] payload = text.getBytes(StandardCharsets.UTF_8);
        int ver = chooseVersion(payload.length);
        if (ver < 1) return null;

        int[] spec = VER_SPEC_L[ver];
        byte[] codewords = buildCodewords(payload, ver, spec);
        int size = 17 + ver * 4;
        boolean[][] modules = new boolean[size][size];
        boolean[][] isFunc = new boolean[size][size];

        drawFunctionPatterns(modules, isFunc, ver);
        placeDataBits(modules, isFunc, codewords);

        int bestMask = 0;
        int bestPenalty = Integer.MAX_VALUE;
        for (int mask = 0; mask < 8; mask++) {
            applyMask(modules, isFunc, mask);
            drawFormatBits(modules, mask);
            int p = computePenalty(modules);
            if (p < bestPenalty) {
                bestPenalty = p;
                bestMask = mask;
            }
            applyMask(modules, isFunc, mask); // undo
        }
        applyMask(modules, isFunc, bestMask);
        drawFormatBits(modules, bestMask);
        return modules;
    }

    private static int chooseVersion(int byteLen) {
        for (int v = 1; v < VER_SPEC_L.length; v++) {
            int countBits = (v <= 9) ? 8 : 16;
            int totalBitsNeeded = 4 + countBits + byteLen * 8;
            if (totalBitsNeeded <= VER_SPEC_L[v][0] * 8) return v;
        }
        return -1;
    }

    private static byte[] buildCodewords(byte[] payload, int ver, int[] spec) {
        int dataBytes = spec[0];
        int ecLen = spec[1];
        int g1Blocks = spec[2];
        int g1Data = spec[3];
        int g2Blocks = spec[4];
        int g2Data = spec[5];

        // Pack byte-mode bit stream: 0100 + length (8 or 16 bits) + payload + terminator + pad bytes
        byte[] raw = new byte[dataBytes];
        int bitPos = 0;
        bitPos = writeBits(raw, bitPos, 0b0100, 4);
        bitPos = writeBits(raw, bitPos, payload.length, (ver <= 9) ? 8 : 16);
        for (byte b : payload) {
            bitPos = writeBits(raw, bitPos, b & 0xFF, 8);
        }
        int totalDataBits = dataBytes * 8;
        int term = Math.min(4, totalDataBits - bitPos);
        bitPos = writeBits(raw, bitPos, 0, term);
        if ((bitPos & 7) != 0) {
            bitPos = writeBits(raw, bitPos, 0, 8 - (bitPos & 7));
        }
        int padIdx = 0;
        while (bitPos < totalDataBits) {
            bitPos = writeBits(raw, bitPos, (padIdx++ & 1) == 0 ? 0xEC : 0x11, 8);
        }

        int totalBlocks = g1Blocks + g2Blocks;
        byte[][] dataBlocks = new byte[totalBlocks][];
        byte[][] ecBlocks = new byte[totalBlocks][];
        byte[] rsDiv = rsComputeDivisor(ecLen);

        int offset = 0;
        int maxData = Math.max(g1Data, g2Data);
        for (int b = 0; b < totalBlocks; b++) {
            int len = (b < g1Blocks) ? g1Data : g2Data;
            byte[] block = Arrays.copyOfRange(raw, offset, offset + len);
            offset += len;
            dataBlocks[b] = block;
            ecBlocks[b] = rsComputeRemainder(block, rsDiv);
        }

        byte[] result = new byte[dataBytes + totalBlocks * ecLen];
        int out = 0;
        for (int i = 0; i < maxData; i++) {
            for (int b = 0; b < totalBlocks; b++) {
                if (i < dataBlocks[b].length) {
                    result[out++] = dataBlocks[b][i];
                }
            }
        }
        for (int i = 0; i < ecLen; i++) {
            for (int b = 0; b < totalBlocks; b++) {
                result[out++] = ecBlocks[b][i];
            }
        }
        return result;
    }

    private static int writeBits(byte[] buf, int bitPos, int val, int count) {
        for (int i = count - 1; i >= 0; i--) {
            if (((val >>> i) & 1) != 0) {
                buf[bitPos >>> 3] |= (byte) (1 << (7 - (bitPos & 7)));
            }
            bitPos++;
        }
        return bitPos;
    }

    private static byte[] rsComputeDivisor(int degree) {
        byte[] res = new byte[degree];
        res[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < degree; j++) {
                res[j] = (byte) gfMul(res[j] & 0xFF, root);
                if (j + 1 < degree) {
                    res[j] ^= res[j + 1];
                }
            }
            root = gfMul(root, 0x02);
        }
        return res;
    }

    private static byte[] rsComputeRemainder(byte[] data, byte[] divisor) {
        byte[] res = new byte[divisor.length];
        for (byte b : data) {
            int factor = (b ^ res[0]) & 0xFF;
            System.arraycopy(res, 1, res, 0, res.length - 1);
            res[res.length - 1] = 0;
            for (int i = 0; i < res.length; i++) {
                res[i] ^= (byte) gfMul(divisor[i] & 0xFF, factor);
            }
        }
        return res;
    }

    private static int gfMul(int x, int y) {
        int z = 0;
        for (int i = 7; i >= 0; i--) {
            z = (z << 1) ^ ((z >>> 7) * 0x11D);
            z ^= ((y >>> i) & 1) * x;
        }
        return z;
    }

    private static void drawFunctionPatterns(boolean[][] m, boolean[][] f, int ver) {
        int n = m.length;
        // Timing patterns
        for (int i = 0; i < n; i++) {
            setFunc(m, f, 6, i, (i & 1) == 0);
            setFunc(m, f, i, 6, (i & 1) == 0);
        }
        // Finder patterns + separators
        drawFinder(m, f, 3, 3);
        drawFinder(m, f, n - 4, 3);
        drawFinder(m, f, 3, n - 4);
        // Alignment patterns
        int[] ap = ALIGN_POS[ver];
        for (int i = 0; i < ap.length; i++) {
            for (int j = 0; j < ap.length; j++) {
                if ((i == 0 && j == 0) || (i == 0 && j == ap.length - 1) || (i == ap.length - 1 && j == 0)) {
                    continue;
                }
                drawAlignment(m, f, ap[i], ap[j]);
            }
        }
        // Reserve format info modules
        drawFormatBits(m, 0);
        for (int i = 0; i <= 5; i++) { f[i][8] = true; f[8][i] = true; }
        f[7][8] = true; f[8][8] = true; f[8][7] = true;
        for (int i = 0; i < 8; i++) { f[8][n - 1 - i] = true; }
        for (int i = 0; i < 7; i++) { f[n - 1 - i][8] = true; }
        setFunc(m, f, 8, n - 8, true); // dark module

        // Version info (ver >= 7)
        if (ver >= 7) {
            int rem = ver;
            for (int i = 0; i < 12; i++) {
                rem = (rem << 1) ^ ((rem >>> 11) * 0x1F25);
            }
            int bits = (ver << 12) | rem;
            for (int i = 0; i < 18; i++) {
                boolean dark = ((bits >>> i) & 1) != 0;
                int a = n - 11 + (i % 3);
                int b = i / 3;
                setFunc(m, f, b, a, dark);
                setFunc(m, f, a, b, dark);
            }
        }
    }

    private static void drawFinder(boolean[][] m, boolean[][] f, int cx, int cy) {
        int n = m.length;
        for (int dy = -4; dy <= 4; dy++) {
            for (int dx = -4; dx <= 4; dx++) {
                int x = cx + dx, y = cy + dy;
                if (x < 0 || x >= n || y < 0 || y >= n) continue;
                int dist = Math.max(Math.abs(dx), Math.abs(dy));
                setFunc(m, f, x, y, dist != 2 && dist != 4);
            }
        }
    }

    private static void drawAlignment(boolean[][] m, boolean[][] f, int cx, int cy) {
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                int dist = Math.max(Math.abs(dx), Math.abs(dy));
                setFunc(m, f, cx + dx, cy + dy, dist != 1);
            }
        }
    }

    private static void setFunc(boolean[][] m, boolean[][] f, int x, int y, boolean dark) {
        m[y][x] = dark;
        f[y][x] = true;
    }

    private static void drawFormatBits(boolean[][] m, int mask) {
        int n = m.length;
        int data = (0b01 << 3) | mask; // ECC Level L = 01
        int rem = data;
        for (int i = 0; i < 10; i++) {
            rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
        }
        int bits = ((data << 10) | rem) ^ 0x5412;

        for (int i = 0; i <= 5; i++) m[i][8] = ((bits >>> i) & 1) != 0;
        m[7][8] = ((bits >>> 6) & 1) != 0;
        m[8][8] = ((bits >>> 7) & 1) != 0;
        m[8][7] = ((bits >>> 8) & 1) != 0;
        for (int i = 9; i < 15; i++) m[8][14 - i] = ((bits >>> i) & 1) != 0;

        for (int i = 0; i < 8; i++) m[8][n - 1 - i] = ((bits >>> i) & 1) != 0;
        for (int i = 8; i < 15; i++) m[n - 15 + i][8] = ((bits >>> i) & 1) != 0;
        m[n - 8][8] = true;
    }

    private static void placeDataBits(boolean[][] m, boolean[][] f, byte[] data) {
        int n = m.length;
        int bitIdx = 0;
        int totalBits = data.length * 8;
        for (int right = n - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            boolean upward = (((right + 1) & 2) == 0);
            for (int vert = 0; vert < n; vert++) {
                int y = upward ? (n - 1 - vert) : vert;
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    if (!f[y][x]) {
                        boolean dark = false;
                        if (bitIdx < totalBits) {
                            dark = (((data[bitIdx >>> 3] & 0xFF) >>> (7 - (bitIdx & 7))) & 1) != 0;
                        }
                        m[y][x] = dark;
                        bitIdx++;
                    }
                }
            }
        }
    }

    private static void applyMask(boolean[][] m, boolean[][] f, int mask) {
        int n = m.length;
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (f[y][x]) continue;
                boolean inv;
                switch (mask) {
                    case 0: inv = ((x + y) % 2) == 0; break;
                    case 1: inv = (y % 2) == 0; break;
                    case 2: inv = (x % 3) == 0; break;
                    case 3: inv = ((x + y) % 3) == 0; break;
                    case 4: inv = (((x / 3) + (y / 2)) % 2) == 0; break;
                    case 5: inv = ((x * y) % 2 + (x * y) % 3) == 0; break;
                    case 6: inv = ((((x * y) % 2 + (x * y) % 3) % 2) == 0); break;
                    default: inv = ((((x + y) % 2 + (x * y) % 3) % 2) == 0); break;
                }
                if (inv) m[y][x] = !m[y][x];
            }
        }
    }

    private static int computePenalty(boolean[][] m) {
        int n = m.length;
        int pen = 0;
        for (int y = 0; y < n; y++) {
            int run = 1;
            for (int x = 1; x < n; x++) {
                if (m[y][x] == m[y][x - 1]) {
                    run++;
                } else {
                    if (run >= 5) pen += run - 2;
                    run = 1;
                }
            }
            if (run >= 5) pen += run - 2;
        }
        for (int x = 0; x < n; x++) {
            int run = 1;
            for (int y = 1; y < n; y++) {
                if (m[y][x] == m[y - 1][x]) {
                    run++;
                } else {
                    if (run >= 5) pen += run - 2;
                    run = 1;
                }
            }
            if (run >= 5) pen += run - 2;
        }
        for (int y = 0; y < n - 1; y++) {
            for (int x = 0; x < n - 1; x++) {
                boolean c = m[y][x];
                if (c == m[y][x + 1] && c == m[y + 1][x] && c == m[y + 1][x + 1]) pen += 3;
            }
        }
        return pen;
    }
}
