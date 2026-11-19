/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec;

import java.util.Arrays;

/**
 * HevcTransform.
 * <p>
 * Port of hevc_transform.c — inverse transform (IDST4, IDCT4/8/16/32) and dequantization.
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-19 nsano initial version <br>
 */
public class HevcTransform {

    private static final ThreadLocal<int[]> IDCT_SCRATCH = ThreadLocal.withInitial(() -> new int[1024]);
    private static final ThreadLocal<Integer> TRANSFORM_CLIP_BITS = ThreadLocal.withInitial(() -> 15);

    public static int[] idctScratchBuf() {
        return IDCT_SCRATCH.get();
    }

    private static final short[][] DST4 = {
        {29, 55, 74, 84},
        {74, 74, 0, -74},
        {84, -29, -74, 55},
        {55, -84, 74, -29},
    };

    private static final short[][] DCT4 = {
        {64, 64, 64, 64},
        {83, 36, -36, -83},
        {64, -64, -64, 64},
        {36, -83, 83, -36},
    };

    private static final int[] LEVEL_SCALE = {40, 45, 51, 57, 64, 72};

    private static int htxClipRange(long v, int bits) {
        int minV = bits >= 31 ? Integer.MIN_VALUE : -(1 << bits);
        int maxV = bits >= 31 ? Integer.MAX_VALUE : (1 << bits) - 1;
        if (v < minV) return minV;
        if (v > maxV) return maxV;
        return (int) v;
    }

    private static int htxClip16(long v) {
        return htxClipRange(v, TRANSFORM_CLIP_BITS.get());
    }

    private static boolean htxOnlyDc(short[] coeffs, int n) {
        int nn = n * n;
        for (int i = 1; i < nn; i++) {
            if (coeffs[i] != 0) return false;
        }
        return true;
    }

    private static void htxIdctDcFill(short[] output, int n, short dc, int bitDepth) {
        int shift1 = 7, shift2 = 20 - bitDepth;
        int add1 = 1 << (shift1 - 1), add2 = 1 << (shift2 - 1);
        int v1 = htxClip16((64L * dc + add1) >> shift1);
        short v = (short) htxClip16((64L * v1 + add2) >> shift2);
        Arrays.fill(output, 0, n * n, v);
    }

    private static boolean htxColZero(short[] coeffs, int n, int col) {
        for (int k = 0; k < n; k++) {
            if (coeffs[k * n + col] != 0) return false;
        }
        return true;
    }

    public static void idst4(short[] coeffs, short[] output, int bitDepth) {
        int shift1 = 7, shift2 = 20 - bitDepth;
        int add1 = 1 << (shift1 - 1), add2 = 1 << (shift2 - 1);
        int[] tmp = new int[16];
        for (int i = 0; i < 4; i++) {
            for (int j = 0; j < 4; j++) {
                int sum = 0;
                for (int k = 0; k < 4; k++) {
                    sum += DST4[k][j] * coeffs[k * 4 + i];
                }
                tmp[j * 4 + i] = htxClip16((sum + add1) >> shift1);
            }
        }
        for (int i = 0; i < 4; i++) {
            for (int j = 0; j < 4; j++) {
                int sum = 0;
                for (int k = 0; k < 4; k++) {
                    sum += DST4[k][j] * tmp[i * 4 + k];
                }
                output[i * 4 + j] = (short) ((sum + add2) >> shift2);
            }
        }
    }

    public static void idct4(short[] coeffs, short[] output, int bitDepth) {
        int shift1 = 7, shift2 = 20 - bitDepth;
        int add1 = 1 << (shift1 - 1), add2 = 1 << (shift2 - 1);
        int[] tmp = new int[16];
        for (int i = 0; i < 4; i++) {
            for (int j = 0; j < 4; j++) {
                int sum = 0;
                for (int k = 0; k < 4; k++) {
                    sum += DCT4[k][j] * coeffs[k * 4 + i];
                }
                tmp[j * 4 + i] = htxClip16((sum + add1) >> shift1);
            }
        }
        for (int i = 0; i < 4; i++) {
            for (int j = 0; j < 4; j++) {
                int sum = 0;
                for (int k = 0; k < 4; k++) {
                    sum += DCT4[k][j] * tmp[i * 4 + k];
                }
                output[i * 4 + j] = (short) ((sum + add2) >> shift2);
            }
        }
    }

    private static void htxIdct8_1d(int[] src, int[] dst, int shift) {
        long add = 1L << (shift - 1);
        long o0 = 89L * src[1] + 75L * src[3] + 50L * src[5] + 18L * src[7];
        long o1 = 75L * src[1] - 18L * src[3] - 89L * src[5] - 50L * src[7];
        long o2 = 50L * src[1] - 89L * src[3] + 18L * src[5] + 75L * src[7];
        long o3 = 18L * src[1] - 50L * src[3] + 75L * src[5] - 89L * src[7];
        long ee0 = 64L * src[0] + 64L * src[4];
        long ee1 = 64L * src[0] - 64L * src[4];
        long eo0 = 83L * src[2] + 36L * src[6];
        long eo1 = 36L * src[2] - 83L * src[6];
        long e0 = ee0 + eo0, e1 = ee1 + eo1;
        long e2 = ee1 - eo1, e3 = ee0 - eo0;
        dst[0] = htxClip16((e0 + o0 + add) >> shift);
        dst[1] = htxClip16((e1 + o1 + add) >> shift);
        dst[2] = htxClip16((e2 + o2 + add) >> shift);
        dst[3] = htxClip16((e3 + o3 + add) >> shift);
        dst[4] = htxClip16((e3 - o3 + add) >> shift);
        dst[5] = htxClip16((e2 - o2 + add) >> shift);
        dst[6] = htxClip16((e1 - o1 + add) >> shift);
        dst[7] = htxClip16((e0 - o0 + add) >> shift);
    }

    public static void idct8(short[] coeffs, short[] output, int bitDepth) {
        if (HevcSimd.idct8(coeffs, output, bitDepth)) return;
        if (htxOnlyDc(coeffs, 8)) {
            htxIdctDcFill(output, 8, coeffs[0], bitDepth);
            return;
        }
        int shift1 = 7, shift2 = 20 - bitDepth;
        int[] tmp = new int[64];
        int[] src = new int[8], d = new int[8];
        for (int col = 0; col < 8; col++) {
            if (htxColZero(coeffs, 8, col)) {
                for (int row = 0; row < 8; row++) tmp[row * 8 + col] = 0;
                continue;
            }
            for (int k = 0; k < 8; k++) src[k] = coeffs[k * 8 + col];
            htxIdct8_1d(src, d, shift1);
            for (int row = 0; row < 8; row++) tmp[row * 8 + col] = d[row];
        }
        for (int row = 0; row < 8; row++) {
            int base = row * 8;
            for (int col2 = 0; col2 < 8; col2++) src[col2] = tmp[base + col2];
            htxIdct8_1d(src, d, shift2);
            for (int col2 = 0; col2 < 8; col2++) output[base + col2] = (short) d[col2];
        }
    }

    private static void htxIdct16_1d(int[] src, int[] dst, int shift) {
        long add = 1L << (shift - 1);
        long s1 = src[1], s3 = src[3], s5 = src[5], s7 = src[7];
        long s9 = src[9], s11 = src[11], s13 = src[13], s15 = src[15];
        long o0 = 90*s1 + 87*s3 + 80*s5 + 70*s7 + 57*s9 + 43*s11 + 25*s13 + 9*s15;
        long o1 = 87*s1 + 57*s3 + 9*s5 - 43*s7 - 80*s9 - 90*s11 - 70*s13 - 25*s15;
        long o2 = 80*s1 + 9*s3 - 70*s5 - 87*s7 - 25*s9 + 57*s11 + 90*s13 + 43*s15;
        long o3 = 70*s1 - 43*s3 - 87*s5 + 9*s7 + 90*s9 + 25*s11 - 80*s13 - 57*s15;
        long o4 = 57*s1 - 80*s3 - 25*s5 + 90*s7 - 9*s9 - 87*s11 + 43*s13 + 70*s15;
        long o5 = 43*s1 - 90*s3 + 57*s5 + 25*s7 - 87*s9 + 70*s11 + 9*s13 - 80*s15;
        long o6 = 25*s1 - 70*s3 + 90*s5 - 80*s7 + 43*s9 + 9*s11 - 57*s13 + 87*s15;
        long o7 = 9*s1 - 25*s3 + 43*s5 - 57*s7 + 70*s9 - 80*s11 + 87*s13 - 90*s15;
        long s0 = src[0], s2 = src[2], s4 = src[4], s6 = src[6];
        long s8 = src[8], s10 = src[10], s12 = src[12], s14 = src[14];
        long eo0 = 89*s2 + 75*s6 + 50*s10 + 18*s14;
        long eo1 = 75*s2 - 18*s6 - 89*s10 - 50*s14;
        long eo2 = 50*s2 - 89*s6 + 18*s10 + 75*s14;
        long eo3 = 18*s2 - 50*s6 + 75*s10 - 89*s14;
        long eee0 = 64*s0 + 64*s8, eee1 = 64*s0 - 64*s8;
        long eeo0 = 83*s4 + 36*s12, eeo1 = 36*s4 - 83*s12;
        long ee0 = eee0 + eeo0, ee1 = eee1 + eeo1;
        long ee2 = eee1 - eeo1, ee3 = eee0 - eeo0;
        long e0 = ee0 + eo0, e1 = ee1 + eo1, e2 = ee2 + eo2, e3 = ee3 + eo3;
        long e4 = ee3 - eo3, e5 = ee2 - eo2, e6 = ee1 - eo1, e7 = ee0 - eo0;
        dst[0] = htxClip16((e0 + o0 + add) >> shift);
        dst[1] = htxClip16((e1 + o1 + add) >> shift);
        dst[2] = htxClip16((e2 + o2 + add) >> shift);
        dst[3] = htxClip16((e3 + o3 + add) >> shift);
        dst[4] = htxClip16((e4 + o4 + add) >> shift);
        dst[5] = htxClip16((e5 + o5 + add) >> shift);
        dst[6] = htxClip16((e6 + o6 + add) >> shift);
        dst[7] = htxClip16((e7 + o7 + add) >> shift);
        dst[8] = htxClip16((e7 - o7 + add) >> shift);
        dst[9] = htxClip16((e6 - o6 + add) >> shift);
        dst[10] = htxClip16((e5 - o5 + add) >> shift);
        dst[11] = htxClip16((e4 - o4 + add) >> shift);
        dst[12] = htxClip16((e3 - o3 + add) >> shift);
        dst[13] = htxClip16((e2 - o2 + add) >> shift);
        dst[14] = htxClip16((e1 - o1 + add) >> shift);
        dst[15] = htxClip16((e0 - o0 + add) >> shift);
    }

    public static void idct16(short[] coeffs, short[] output, int bitDepth) {
        if (HevcSimd.idct16(coeffs, output, bitDepth)) return;
        if (htxOnlyDc(coeffs, 16)) {
            htxIdctDcFill(output, 16, coeffs[0], bitDepth);
            return;
        }
        int shift1 = 7, shift2 = 20 - bitDepth;
        int[] tmp = idctScratchBuf();
        int lastCol = 15;
        while (lastCol > 0 && htxColZero(coeffs, 16, lastCol)) lastCol--;
        Arrays.fill(tmp, 0, 256, 0);
        int[] src = new int[16], d = new int[16];
        for (int col = 0; col <= lastCol; col++) {
            if (htxColZero(coeffs, 16, col)) continue;
            for (int k = 0; k < 16; k++) src[k] = coeffs[k * 16 + col];
            htxIdct16_1d(src, d, shift1);
            for (int row = 0; row < 16; row++) tmp[row * 16 + col] = d[row];
        }
        for (int row = 0; row < 16; row++) {
            int base = row * 16;
            for (int k = 0; k < 16; k++) src[k] = tmp[base + k];
            htxIdct16_1d(src, d, shift2);
            for (int k = 0; k < 16; k++) output[base + k] = (short) d[k];
        }
    }

    private static void htxIdct32_1d(int[] src, int[] dst, int shift) {
        long add = 1L << (shift - 1);
        long s1 = src[1], s3 = src[3], s5 = src[5], s7 = src[7];
        long s9 = src[9], s11 = src[11], s13 = src[13], s15 = src[15];
        long s17 = src[17], s19 = src[19], s21 = src[21], s23 = src[23];
        long s25 = src[25], s27 = src[27], s29 = src[29], s31 = src[31];
        long o0 = 90*s1+90*s3+88*s5+85*s7+82*s9+78*s11+73*s13+67*s15
                +61*s17+54*s19+46*s21+38*s23+31*s25+22*s27+13*s29+4*s31;
        long o1 = 90*s1+82*s3+67*s5+46*s7+22*s9-4*s11-31*s13-54*s15
                -73*s17-85*s19-90*s21-88*s23-78*s25-61*s27-38*s29-13*s31;
        long o2 = 88*s1+67*s3+31*s5-13*s7-54*s9-82*s11-90*s13-78*s15
                -46*s17-4*s19+38*s21+73*s23+90*s25+85*s27+61*s29+22*s31;
        long o3 = 85*s1+46*s3-13*s5-67*s7-90*s9-73*s11-22*s13+38*s15
                +82*s17+88*s19+54*s21-4*s23-61*s25-90*s27-78*s29-31*s31;
        long o4 = 82*s1+22*s3-54*s5-90*s7-61*s9+13*s11+78*s13+85*s15+31*s17
                -46*s19-90*s21-67*s23+4*s25+73*s27+88*s29+38*s31;
        long o5 = 78*s1-4*s3-82*s5-73*s7+13*s9+85*s11+67*s13-22*s15
                -88*s17-61*s19+31*s21+90*s23+54*s25-38*s27-90*s29-46*s31;
        long o6 = 73*s1-31*s3-90*s5-22*s7+78*s9+67*s11-38*s13-90*s15-13*s17
                +82*s19+61*s21-46*s23-88*s25-4*s27+85*s29+54*s31;
        long o7 = 67*s1-54*s3-78*s5+38*s7+85*s9-22*s11-90*s13+4*s15
                +90*s17+13*s19-88*s21-31*s23+82*s25+46*s27-73*s29-61*s31;
        long o8 = 61*s1-73*s3-46*s5+82*s7+31*s9-88*s11-13*s13+90*s15
                -4*s17-90*s19+22*s21+85*s23-38*s25-78*s27+54*s29+67*s31;
        long o9 = 54*s1-85*s3-4*s5+88*s7-46*s9-61*s11+82*s13+13*s15
                -90*s17+38*s19+67*s21-78*s23-22*s25+90*s27-31*s29-73*s31;
        long o10 = 46*s1-90*s3+38*s5+54*s7-90*s9+31*s11+61*s13-88*s15
                 +22*s17+67*s19-85*s21+13*s23+73*s25-82*s27+4*s29+78*s31;
        long o11 = 38*s1-88*s3+73*s5-4*s7-67*s9+90*s11-46*s13-31*s15
                 +85*s17-78*s19+13*s21+61*s23-90*s25+54*s27+22*s29-82*s31;
        long o12 = 31*s1-78*s3+90*s5-61*s7+4*s9+54*s11-88*s13+82*s15
                 -38*s17-22*s19+73*s21-90*s23+67*s25-13*s27-46*s29+85*s31;
        long o13 = 22*s1-61*s3+85*s5-90*s7+73*s9-38*s11-4*s13+46*s15
                 -78*s17+90*s19-82*s21+54*s23-13*s25-31*s27+67*s29-88*s31;
        long o14 = 13*s1-38*s3+61*s5-78*s7+88*s9-90*s11+85*s13-73*s15
                 +54*s17-31*s19+4*s21+22*s23-46*s25+67*s27-82*s29+90*s31;
        long o15 = 4*s1-13*s3+22*s5-31*s7+38*s9-46*s11+54*s13-61*s15
                 +67*s17-73*s19+78*s21-82*s23+85*s25-88*s27+90*s29-90*s31;
        long s0 = src[0], s2 = src[2], s4 = src[4], s6 = src[6];
        long s8 = src[8], s10 = src[10], s12 = src[12], s14 = src[14];
        long s16 = src[16], s18 = src[18], s20 = src[20], s22 = src[22];
        long s24 = src[24], s26 = src[26], s28 = src[28], s30 = src[30];
        long eo0 = 90*s2+87*s6+80*s10+70*s14+57*s18+43*s22+25*s26+9*s30;
        long eo1 = 87*s2+57*s6+9*s10-43*s14-80*s18-90*s22-70*s26-25*s30;
        long eo2 = 80*s2+9*s6-70*s10-87*s14-25*s18+57*s22+90*s26+43*s30;
        long eo3 = 70*s2-43*s6-87*s10+9*s14+90*s18+25*s22-80*s26-57*s30;
        long eo4 = 57*s2-80*s6-25*s10+90*s14-9*s18-87*s22+43*s26+70*s30;
        long eo5 = 43*s2-90*s6+57*s10+25*s14-87*s18+70*s22+9*s26-80*s30;
        long eo6 = 25*s2-70*s6+90*s10-80*s14+43*s18+9*s22-57*s26+87*s30;
        long eo7 = 9*s2-25*s6+43*s10-57*s14+70*s18-80*s22+87*s26-90*s30;
        long eeo0 = 89*s4+75*s12+50*s20+18*s28;
        long eeo1 = 75*s4-18*s12-89*s20-50*s28;
        long eeo2 = 50*s4-89*s12+18*s20+75*s28;
        long eeo3 = 18*s4-50*s12+75*s20-89*s28;
        long eeee0 = 64*s0+64*s16, eeee1 = 64*s0-64*s16;
        long eeeo0 = 83*s8+36*s24, eeeo1 = 36*s8-83*s24;
        long eee0 = eeee0+eeeo0, eee1 = eeee1+eeeo1;
        long eee2 = eeee1-eeeo1, eee3 = eeee0-eeeo0;
        long ee0 = eee0+eeo0, ee1 = eee1+eeo1, ee2 = eee2+eeo2, ee3 = eee3+eeo3;
        long ee4 = eee3-eeo3, ee5 = eee2-eeo2, ee6 = eee1-eeo1, ee7 = eee0-eeo0;
        long e0 = ee0+eo0, e1 = ee1+eo1, e2 = ee2+eo2, e3 = ee3+eo3;
        long e4 = ee4+eo4, e5 = ee5+eo5, e6 = ee6+eo6, e7 = ee7+eo7;
        long e8 = ee7-eo7, e9 = ee6-eo6, e10 = ee5-eo5, e11 = ee4-eo4;
        long e12 = ee3-eo3, e13 = ee2-eo2, e14 = ee1-eo1, e15 = ee0-eo0;
        dst[0] = htxClip16((e0 + o0 + add) >> shift);
        dst[1] = htxClip16((e1 + o1 + add) >> shift);
        dst[2] = htxClip16((e2 + o2 + add) >> shift);
        dst[3] = htxClip16((e3 + o3 + add) >> shift);
        dst[4] = htxClip16((e4 + o4 + add) >> shift);
        dst[5] = htxClip16((e5 + o5 + add) >> shift);
        dst[6] = htxClip16((e6 + o6 + add) >> shift);
        dst[7] = htxClip16((e7 + o7 + add) >> shift);
        dst[8] = htxClip16((e8 + o8 + add) >> shift);
        dst[9] = htxClip16((e9 + o9 + add) >> shift);
        dst[10] = htxClip16((e10 + o10 + add) >> shift);
        dst[11] = htxClip16((e11 + o11 + add) >> shift);
        dst[12] = htxClip16((e12 + o12 + add) >> shift);
        dst[13] = htxClip16((e13 + o13 + add) >> shift);
        dst[14] = htxClip16((e14 + o14 + add) >> shift);
        dst[15] = htxClip16((e15 + o15 + add) >> shift);
        dst[16] = htxClip16((e15 - o15 + add) >> shift);
        dst[17] = htxClip16((e14 - o14 + add) >> shift);
        dst[18] = htxClip16((e13 - o13 + add) >> shift);
        dst[19] = htxClip16((e12 - o12 + add) >> shift);
        dst[20] = htxClip16((e11 - o11 + add) >> shift);
        dst[21] = htxClip16((e10 - o10 + add) >> shift);
        dst[22] = htxClip16((e9 - o9 + add) >> shift);
        dst[23] = htxClip16((e8 - o8 + add) >> shift);
        dst[24] = htxClip16((e7 - o7 + add) >> shift);
        dst[25] = htxClip16((e6 - o6 + add) >> shift);
        dst[26] = htxClip16((e5 - o5 + add) >> shift);
        dst[27] = htxClip16((e4 - o4 + add) >> shift);
        dst[28] = htxClip16((e3 - o3 + add) >> shift);
        dst[29] = htxClip16((e2 - o2 + add) >> shift);
        dst[30] = htxClip16((e1 - o1 + add) >> shift);
        dst[31] = htxClip16((e0 - o0 + add) >> shift);
    }

    public static void idct32(short[] coeffs, short[] output, int bitDepth) {
        if (HevcSimd.idct32(coeffs, output, bitDepth)) return;
        if (htxOnlyDc(coeffs, 32)) {
            htxIdctDcFill(output, 32, coeffs[0], bitDepth);
            return;
        }
        int shift1 = 7, shift2 = 20 - bitDepth;
        int[] tmp = idctScratchBuf();
        int lastCol = 31;
        while (lastCol > 0 && htxColZero(coeffs, 32, lastCol)) lastCol--;
        Arrays.fill(tmp, 0, 1024, 0);
        int[] src = new int[32], d = new int[32];
        for (int col = 0; col <= lastCol; col++) {
            if (htxColZero(coeffs, 32, col)) continue;
            for (int k = 0; k < 32; k++) src[k] = coeffs[k * 32 + col];
            htxIdct32_1d(src, d, shift1);
            for (int row = 0; row < 32; row++) tmp[row * 32 + col] = d[row];
        }
        for (int row = 0; row < 32; row++) {
            int base = row * 32;
            boolean allz = true;
            for (int k = 0; k <= lastCol; k++) {
                if (tmp[base + k] != 0) {
                    allz = false;
                    break;
                }
            }
            if (allz) {
                Arrays.fill(output, base, base + 32, (short) 0);
                continue;
            }
            for (int k = 0; k < 32; k++) src[k] = tmp[base + k];
            htxIdct32_1d(src, d, shift2);
            for (int k = 0; k < 32; k++) output[base + k] = (short) d[k];
        }
    }

    public static void dequantize(short[] coeffs, int n, int qp, int bitDepth, int log2TrSize) {
        int qpClamped = Math.min(qp, 180);
        int qpPer = qpClamped / 6;
        int qpRem = qpClamped % 6;
        long combined = ((long) LEVEL_SCALE[qpRem]) << qpPer;
        int shift = bitDepth - 9 + log2TrSize;
        if (shift >= 0) {
            long add = shift > 0 ? (1L << (shift - 1)) : 0;
            if (combined <= 65536 && shift < 31) {
                int c32 = (int) combined;
                int add32 = (int) add;
                if (HevcSimd.dequant(coeffs, n, c32, shift)) return;
                for (int i = 0; i < n; i++) {
                    int c = coeffs[i];
                    if (c == 0) continue;
                    int v = (c * c32 + add32) >> shift;
                    if (v < -32768) v = -32768;
                    if (v > 32767) v = 32767;
                    coeffs[i] = (short) v;
                }
            } else {
                for (int i = 0; i < n; i++) {
                    int c = coeffs[i];
                    if (c == 0) continue;
                    long v = ((long) c * combined + add) >> shift;
                    if (v < -32768) v = -32768;
                    if (v > 32767) v = 32767;
                    coeffs[i] = (short) v;
                }
            }
        } else {
            int neg = -shift;
            for (int i = 0; i < n; i++) {
                int c = coeffs[i];
                if (c == 0) continue;
                long v = ((long) c * combined) << neg;
                if (v < -32768) v = -32768;
                if (v > 32767) v = 32767;
                coeffs[i] = (short) v;
            }
        }
    }

    public static void dequantizeScaled(short[] coeffs, int n, int qp, int bitDepth,
                                        int log2TrSize, HevcParams.ScalingList list, int matrixId) {
        int size = 1 << log2TrSize;
        int sizeId = log2TrSize - 2;
        int qpClamped = Math.min(qp, 180);
        int qpPer = qpClamped / 6;
        int qpRem = qpClamped % 6;
        int shift = bitDepth + log2TrSize - 5;
        long qpScale = 1L << qpPer;
        long add = shift > 0 ? 1L << (shift - 1) : 0;

        if (list == null || sizeId < 0 || sizeId > 3 || matrixId > 5) {
            dequantize(coeffs, n, qp, bitDepth, log2TrSize);
            return;
        }
        int level = LEVEL_SCALE[qpRem];
        int x = 0, y = 0;
        for (int i = 0; i < n; i++) {
            int c = coeffs[i];
            if (c == 0) {
                if (++x == size) { x = 0; y++; }
                continue;
            }
            int scale;
            if (sizeId == 0) scale = list.factor4[matrixId][y][x] & 0xFF;
            else if (sizeId == 1) scale = list.factor8[matrixId][y][x] & 0xFF;
            else if (sizeId == 2) scale = list.factor16[matrixId][y][x] & 0xFF;
            else scale = list.factor32[matrixId][y][x] & 0xFF;
            long value = (long) c * scale * level * qpScale;
            if (shift >= 0) value = (value + add) >> shift;
            else value <<= -shift;
            if (value < -32768) value = -32768;
            if (value > 32767) value = 32767;
            coeffs[i] = (short) value;
            if (++x == size) { x = 0; y++; }
        }
    }

    public static void dequantizeExtended(int[] coeffs, int n, int qp, int bitDepth,
                                          int log2TrSize, int maxTransformRange) {
        int qpClamped = Math.min(qp, 180);
        int qpPer = qpClamped / 6;
        int qpRem = qpClamped % 6;
        long combined = ((long) LEVEL_SCALE[qpRem]) << qpPer;
        int shift = bitDepth + log2TrSize + 6 - maxTransformRange;
        if (shift >= 0) {
            long add = shift > 0 ? (1L << (shift - 1)) : 0;
            for (int i = 0; i < n; i++) {
                long value = ((long) coeffs[i] * combined + add) >> shift;
                coeffs[i] = htxClipRange(value, maxTransformRange);
            }
        } else {
            for (int i = 0; i < n; i++) {
                long value = ((long) coeffs[i] * combined) << -shift;
                coeffs[i] = htxClipRange(value, maxTransformRange);
            }
        }
    }

    public static void dequantizeScaledExtended(int[] coeffs, int n, int qp, int bitDepth,
                                                int log2TrSize, int maxTransformRange,
                                                HevcParams.ScalingList list, int matrixId) {
        int size = 1 << log2TrSize;
        int sizeId = log2TrSize - 2;
        int qpClamped = Math.min(qp, 180);
        int qpPer = qpClamped / 6;
        int qpRem = qpClamped % 6;
        int shift = bitDepth + log2TrSize + 10 - maxTransformRange;
        long qpScale = 1L << qpPer;
        long add = shift > 0 ? 1L << (shift - 1) : 0;

        if (list == null || sizeId < 0 || sizeId > 3 || matrixId > 5) {
            dequantizeExtended(coeffs, n, qp, bitDepth, log2TrSize, maxTransformRange);
            return;
        }
        for (int i = 0; i < n; i++) {
            int x = i % size, y = i / size;
            int scale;
            if (sizeId == 0) scale = list.factor4[matrixId][y][x] & 0xFF;
            else if (sizeId == 1) scale = list.factor8[matrixId][y][x] & 0xFF;
            else if (sizeId == 2) scale = list.factor16[matrixId][y][x] & 0xFF;
            else scale = list.factor32[matrixId][y][x] & 0xFF;
            long value = (long) coeffs[i] * scale * LEVEL_SCALE[qpRem] * qpScale;
            if (shift >= 0) value = (value + add) >> shift;
            else value <<= -shift;
            coeffs[i] = htxClipRange(value, maxTransformRange);
        }
    }

    private static boolean htxColZero32(int[] coeffs, int n, int col) {
        for (int k = 0; k < n; k++) {
            if (coeffs[k * n + col] != 0) return false;
        }
        return true;
    }

    private static void htxTransform4Extended(int[] coeffs, int[] output, short[][] matrix,
                                              int shift1, int shift2, int maxTransformRange) {
        int[] tmp = new int[16];
        TRANSFORM_CLIP_BITS.set(maxTransformRange);
        for (int i = 0; i < 4; i++) {
            for (int j = 0; j < 4; j++) {
                long sum = 0;
                for (int k = 0; k < 4; k++) {
                    sum += (long) matrix[k][j] * coeffs[k * 4 + i];
                }
                tmp[j * 4 + i] = htxClip16((sum + (1L << (shift1 - 1))) >> shift1);
            }
        }
        TRANSFORM_CLIP_BITS.set(31);
        for (int i = 0; i < 4; i++) {
            for (int j = 0; j < 4; j++) {
                long sum = 0;
                for (int k = 0; k < 4; k++) {
                    sum += (long) matrix[k][j] * tmp[i * 4 + k];
                }
                output[i * 4 + j] = htxClip16((sum + (1L << (shift2 - 1))) >> shift2);
            }
        }
    }

    public static void inverseTransformExtended(int[] coeffs, int[] output, int size, int bitDepth,
                                                int maxTransformRange, boolean isIntra4x4Luma) {
        int shift1 = 7;
        int shift2 = maxTransformRange + 5 - bitDepth;
        int[] tmp = idctScratchBuf();
        if (size == 4) {
            htxTransform4Extended(coeffs, output, isIntra4x4Luma ? DST4 : DCT4, shift1, shift2, maxTransformRange);
            TRANSFORM_CLIP_BITS.set(15);
            return;
        }
        Arrays.fill(tmp, 0, size * size, 0);
        TRANSFORM_CLIP_BITS.set(maxTransformRange);
        int[] src = new int[32], dst = new int[32];
        for (int col = 0; col < size; col++) {
            if (htxColZero32(coeffs, size, col)) continue;
            for (int k = 0; k < size; k++) src[k] = coeffs[k * size + col];
            if (size == 8) htxIdct8_1d(src, dst, shift1);
            else if (size == 16) htxIdct16_1d(src, dst, shift1);
            else if (size == 32) htxIdct32_1d(src, dst, shift1);
            else break;
            for (int row = 0; row < size; row++) tmp[row * size + col] = dst[row];
        }
        TRANSFORM_CLIP_BITS.set(31);
        for (int row = 0; row < size; row++) {
            int base = row * size;
            for (int k = 0; k < size; k++) src[k] = tmp[base + k];
            if (size == 8) htxIdct8_1d(src, dst, shift2);
            else if (size == 16) htxIdct16_1d(src, dst, shift2);
            else if (size == 32) htxIdct32_1d(src, dst, shift2);
            else break;
            for (int k = 0; k < size; k++) output[base + k] = dst[k];
        }
        TRANSFORM_CLIP_BITS.set(15);
    }

    public static void inverseTransform(short[] coeffs, short[] output, int size,
                                        int bitDepth, boolean isIntra4x4Luma) {
        inverseTransformNnz(coeffs, output, size, bitDepth, isIntra4x4Luma, -1);
    }

    public static void inverseTransformNnz(short[] coeffs, short[] output, int size,
                                           int bitDepth, boolean isIntra4x4Luma, int numNonzero) {
        if (numNonzero == 0) {
            Arrays.fill(output, 0, size * size, (short) 0);
            return;
        }
        if (numNonzero == 1 && coeffs[0] != 0 && !(size == 4 && isIntra4x4Luma)) {
            htxIdctDcFill(output, size, coeffs[0], bitDepth);
            return;
        }
        switch (size) {
            case 4 -> {
                if (isIntra4x4Luma) idst4(coeffs, output, bitDepth);
                else idct4(coeffs, output, bitDepth);
            }
            case 8 -> idct8(coeffs, output, bitDepth);
            case 16 -> idct16(coeffs, output, bitDepth);
            case 32 -> idct32(coeffs, output, bitDepth);
        }
    }

    public static void addResidual(short[] plane, int stride, int x0, int y0,
                                   short[] residual, int size, int maxVal) {
        if (HevcSimd.addResidual(plane, stride, x0, y0, residual, size, maxVal)) return;
        for (int py = 0; py < size; py++) {
            int dstOff = (y0 + py) * stride + x0;
            int srcOff = py * size;
            for (int px = 0; px < size; px++) {
                int v = (plane[dstOff + px] & 0xFFFF) + residual[srcOff + px];
                if (v < 0) v = 0;
                else if (v > maxVal) v = maxVal;
                plane[dstOff + px] = (short) v;
            }
        }
    }
}
