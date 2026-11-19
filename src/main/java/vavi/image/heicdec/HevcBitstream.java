/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * HevcBitstream.
 * <p>
 * Port of hevc_bitstream.c — NAL parse and bit reader.
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-19 nsano initial version <br>
 */
public class HevcBitstream {

    public static final int NAL_TRAIL_N = 0;
    public static final int NAL_TRAIL_R = 1;
    public static final int NAL_TSA_N = 2;
    public static final int NAL_TSA_R = 3;
    public static final int NAL_STSA_N = 4;
    public static final int NAL_STSA_R = 5;
    public static final int NAL_RADL_N = 6;
    public static final int NAL_RADL_R = 7;
    public static final int NAL_RASL_N = 8;
    public static final int NAL_RASL_R = 9;
    public static final int NAL_BLA_W_LP = 16;
    public static final int NAL_BLA_W_RADL = 17;
    public static final int NAL_BLA_N_LP = 18;
    public static final int NAL_IDR_W_RADL = 19;
    public static final int NAL_IDR_N_LP = 20;
    public static final int NAL_CRA = 21;
    public static final int NAL_VPS = 32;
    public static final int NAL_SPS = 33;
    public static final int NAL_PPS = 34;
    public static final int NAL_AUD = 35;
    public static final int NAL_EOS = 36;
    public static final int NAL_EOB = 37;
    public static final int NAL_FD = 38;
    public static final int NAL_PREFIX_SEI = 39;
    public static final int NAL_SUFFIX_SEI = 40;
    public static final int NAL_UNKNOWN = 255;

    public static class Nal {
        public int type;
        public int nuhLayerId;
        public int temporalId;
        public byte[] payload;
        public int payloadLen;
        public int[] epPositions;
        public int nEpPositions;
    }

    public static boolean nalIsSlice(int t) {
        return (t >= 0 && t <= NAL_RASL_R) || (t >= NAL_BLA_W_LP && t <= NAL_CRA);
    }

    private static int nalTypeFromU8(int v) {
        if ((v >= 0 && v <= 21) || (v >= 32 && v <= 40)) return v;
        return NAL_UNKNOWN;
    }

    private static boolean rbspHasEpb(byte[] src, int off, int len) {
        if (len < 3) return false;
        for (int i = 0; i + 2 < len; ) {
            if (src[off + i] != 0) {
                i++;
                continue;
            }
            if (src[off + i + 1] != 0) {
                i += 2;
                continue;
            }
            if (src[off + i + 2] == 3) return true;
            i++;
        }
        return false;
    }

    private static int rbspUnescape(HeicContext ctx, byte[] src, int off, int len, Nal out) {
        if (ctx != null && ctx.memoryWouldExceed(len)) return -1;
        byte[] dst = new byte[Math.max(len, 1)];
        int[] eps = new int[8];
        int ne = 0;
        int j = 0;
        for (int i = 0; i < len; i++) {
            if (i + 2 < len && src[off + i] == 0 && src[off + i + 1] == 0 && src[off + i + 2] == 3) {
                dst[j++] = 0;
                dst[j++] = 0;
                if (ne >= eps.length) {
                    eps = Arrays.copyOf(eps, eps.length * 2);
                }
                eps[ne++] = i + 2;
                i += 2;
                continue;
            }
            dst[j++] = src[off + i];
        }
        out.payload = dst;
        out.payloadLen = j;
        out.epPositions = ne > 0 ? Arrays.copyOf(eps, ne) : null;
        out.nEpPositions = ne;
        return 0;
    }

    public static int parseSingleNal(HeicContext ctx, byte[] data, int off, int len, Nal out) {
        if (data == null || len < 2) return -1;
        if (len >= 4 && data[off] == 0 && data[off + 1] == 0 && data[off + 2] == 0 && data[off + 3] == 1) {
            off += 4;
            len -= 4;
        } else if (len >= 3 && data[off] == 0 && data[off + 1] == 0 && data[off + 2] == 1) {
            off += 3;
            len -= 3;
        }
        if (len < 2) return -1;
        int nalHdr0 = data[off] & 0xFF;
        int nalHdr1 = data[off + 1] & 0xFF;
        if ((nalHdr0 & 0x80) != 0) return -1;
        int nalUnitType = (nalHdr0 >> 1) & 0x3F;
        out.type = nalTypeFromU8(nalUnitType);
        out.nuhLayerId = ((nalHdr0 & 1) << 5) | (nalHdr1 >> 3);
        out.temporalId = nalHdr1 & 7;
        if (out.temporalId == 0) return -1;
        out.temporalId -= 1;
        int payloadOff = off + 2;
        int payloadLen = len - 2;
        if (!rbspHasEpb(data, payloadOff, payloadLen)) {
            if (payloadOff == 0 && payloadLen == data.length) {
                out.payload = data;
            } else {
                out.payload = Arrays.copyOfRange(data, payloadOff, payloadOff + payloadLen);
            }
            out.payloadLen = payloadLen;
            out.epPositions = null;
            out.nEpPositions = 0;
            return 0;
        }
        return rbspUnescape(ctx, data, payloadOff, payloadLen, out);
    }

    public static int parseSingleNal(HeicContext ctx, byte[] data, int len, Nal out) {
        return parseSingleNal(ctx, data, 0, len, out);
    }

    public static Nal[] parseLengthPrefixed(HeicContext ctx, byte[] data, int off, int len, int lengthSize) {
        if (data == null || lengthSize < 1 || lengthSize > 4) return null;
        int pos = 0;
        List<Nal> nals = new ArrayList<>();
        while (pos + lengthSize <= len) {
            long naluLen = 0;
            for (int k = 0; k < lengthSize; k++) {
                naluLen = (naluLen << 8) | (data[off + pos + k] & 0xFF);
            }
            pos += lengthSize;
            if (naluLen < 0 || naluLen > len - pos || naluLen > Heic.MAX_NAL_UNIT_SIZE) break;
            Nal nal = new Nal();
            if (parseSingleNal(ctx, data, off + pos, (int) naluLen, nal) != 0) {
                pos += (int) naluLen;
                continue;
            }
            pos += (int) naluLen;
            nals.add(nal);
        }
        return nals.toArray(new Nal[0]);
    }

    public static Nal[] parseLengthPrefixed(HeicContext ctx, byte[] data, int len, int lengthSize) {
        return parseLengthPrefixed(ctx, data, 0, len, lengthSize);
    }

    public static class Bs {
        public byte[] data;
        public int len;
        public int bytePos;
        public int bitPos; // 0..7, MSB-first
        public boolean error;

        public Bs() {}

        public Bs(byte[] data, int len) {
            init(data, len);
        }

        public void init(byte[] data, int len) {
            this.data = data;
            this.len = len;
            this.bytePos = 0;
            this.bitPos = 0;
            this.error = false;
        }

        public int bit() {
            if (error || bytePos >= len) {
                error = true;
                return 0;
            }
            int b = ((data[bytePos] & 0xFF) >> (7 - bitPos)) & 1;
            bitPos++;
            if (bitPos == 8) {
                bitPos = 0;
                bytePos++;
            }
            return b;
        }

        public int bits(int n) {
            int v = 0;
            for (int i = 0; i < n; i++) {
                v = (v << 1) | bit();
            }
            return v;
        }

        public long bitsLong(int n) {
            long v = 0;
            for (int i = 0; i < n; i++) {
                v = (v << 1) | bit();
            }
            return v;
        }

        public int ue() {
            int leading = 0;
            while (bit() == 0) {
                leading++;
                if (leading > 31 || error) {
                    error = true;
                    return 0;
                }
            }
            if (leading == 0) return 0;
            long suffix = bitsLong(leading);
            long res = ((1L << leading) - 1L) + suffix;
            if (res > 0xFFFFFFFFL) {
                error = true;
                return 0;
            }
            return (int) res;
        }

        public int se() {
            long code = ue() & 0xFFFFFFFFL;
            if (code == 0) return 0;
            if ((code & 1L) != 0) return (int) ((code + 1L) >>> 1);
            return -(int) (code >>> 1);
        }

        public boolean byteAligned() {
            return bitPos == 0;
        }

        public void byteAlign() {
            if (bitPos != 0) {
                bitPos = 0;
                bytePos++;
            }
        }

        public int bitsLeft() {
            if (bytePos >= len) return 0;
            return (len - bytePos) * 8 - bitPos;
        }
    }
}
