/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec;

import java.util.Arrays;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;

/**
 * HevcSimd.
 * <p>
 * Port of hevc_simd.c using the Java Vector API (jdk.incubator.vector).
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-19 nsano initial version <br>
 */
public class HevcSimd {

    private static final VectorSpecies<Integer> I32_4 = IntVector.SPECIES_128;

    private static boolean gSimd = true;

    public static void init() {
        gSimd = System.getenv("HEIC_FORCE_SCALAR") == null
                && System.getProperty("heic.force.scalar") == null;
    }

    public static boolean enabled() {
        return gSimd;
    }

    private static IntVector hsMul(IntVector a, int c) {
        return a.mul(c);
    }

    private static IntVector hsAdd(IntVector a, IntVector b) {
        return a.add(b);
    }

    private static IntVector hsSub(IntVector a, IntVector b) {
        return a.sub(b);
    }

    private static IntVector hsClip16Shift(IntVector v, IntVector add, int shift) {
        IntVector r = v.add(add).lanewise(jdk.incubator.vector.VectorOperators.ASHR, shift);
        r = r.min(32767).max(-32768);
        return r;
    }

    private static void idct8_1d_x4(IntVector[] s, IntVector[] d, int shift) {
        IntVector add = IntVector.broadcast(I32_4, 1 << (shift - 1));
        IntVector o0 = hsAdd(hsAdd(hsMul(s[1], 89), hsMul(s[3], 75)),
                hsAdd(hsMul(s[5], 50), hsMul(s[7], 18)));
        IntVector o1 = hsAdd(hsAdd(hsMul(s[1], 75), hsMul(s[3], -18)),
                hsAdd(hsMul(s[5], -89), hsMul(s[7], -50)));
        IntVector o2 = hsAdd(hsAdd(hsMul(s[1], 50), hsMul(s[3], -89)),
                hsAdd(hsMul(s[5], 18), hsMul(s[7], 75)));
        IntVector o3 = hsAdd(hsAdd(hsMul(s[1], 18), hsMul(s[3], -50)),
                hsAdd(hsMul(s[5], 75), hsMul(s[7], -89)));
        IntVector ee0 = hsAdd(hsMul(s[0], 64), hsMul(s[4], 64));
        IntVector ee1 = hsSub(hsMul(s[0], 64), hsMul(s[4], 64));
        IntVector eo0 = hsAdd(hsMul(s[2], 83), hsMul(s[6], 36));
        IntVector eo1 = hsSub(hsMul(s[2], 36), hsMul(s[6], 83));
        IntVector e0 = hsAdd(ee0, eo0), e1 = hsAdd(ee1, eo1);
        IntVector e2 = hsSub(ee1, eo1), e3 = hsSub(ee0, eo0);
        d[0] = hsClip16Shift(hsAdd(e0, o0), add, shift);
        d[1] = hsClip16Shift(hsAdd(e1, o1), add, shift);
        d[2] = hsClip16Shift(hsAdd(e2, o2), add, shift);
        d[3] = hsClip16Shift(hsAdd(e3, o3), add, shift);
        d[4] = hsClip16Shift(hsSub(e3, o3), add, shift);
        d[5] = hsClip16Shift(hsSub(e2, o2), add, shift);
        d[6] = hsClip16Shift(hsSub(e1, o1), add, shift);
        d[7] = hsClip16Shift(hsSub(e0, o0), add, shift);
    }

    private static void load4ColsI16(short[] c, int n, int col, IntVector[] s, int nfreq) {
        int[] lane = new int[4];
        for (int k = 0; k < nfreq; k++) {
            int p = k * n + col;
            lane[0] = c[p];
            lane[1] = c[p + 1];
            lane[2] = c[p + 2];
            lane[3] = c[p + 3];
            s[k] = IntVector.fromArray(I32_4, lane, 0);
        }
    }

    private static void store4ColsI32(int[] tmp, int n, int col, IntVector[] d, int nfreq) {
        for (int k = 0; k < nfreq; k++) {
            d[k].intoArray(tmp, k * n + col);
        }
    }

    private static void load4RowsI32(int[] tmp, int n, int row, IntVector[] s, int nfreq) {
        int[] lane = new int[4];
        for (int k = 0; k < nfreq; k++) {
            lane[0] = tmp[row * n + k];
            lane[1] = tmp[(row + 1) * n + k];
            lane[2] = tmp[(row + 2) * n + k];
            lane[3] = tmp[(row + 3) * n + k];
            s[k] = IntVector.fromArray(I32_4, lane, 0);
        }
    }

    private static void store4RowsI16(short[] out, int n, int row, IntVector[] d, int nfreq) {
        int[] lane = new int[4];
        for (int k = 0; k < nfreq; k++) {
            d[k].intoArray(lane, 0);
            for (int r = 0; r < 4; r++) {
                out[(row + r) * n + k] = (short) lane[r];
            }
        }
    }

    private static IntVector m4(IntVector a, int c0, IntVector b, int c1, IntVector c, int c2, IntVector d, int c3) {
        return hsAdd(hsAdd(hsMul(a, c0), hsMul(b, c1)), hsAdd(hsMul(c, c2), hsMul(d, c3)));
    }

    private static IntVector a2(IntVector a, int ca, IntVector b, int cb) {
        return hsAdd(hsMul(a, ca), hsMul(b, cb));
    }

    private static IntVector a8(IntVector a, int ca, IntVector b, int cb, IntVector c, int cc, IntVector d, int cd,
                                IntVector e, int ce, IntVector f, int cf, IntVector g, int cg, IntVector h, int ch) {
        return hsAdd(m4(a, ca, b, cb, c, cc, d, cd), m4(e, ce, f, cf, g, cg, h, ch));
    }

    private static void idct16_1d_x4(IntVector[] s, IntVector[] d, int shift) {
        IntVector add = IntVector.broadcast(I32_4, 1 << (shift - 1));
        IntVector s1 = s[1], s3 = s[3], s5 = s[5], s7 = s[7];
        IntVector s9 = s[9], s11 = s[11], s13 = s[13], s15 = s[15];

        IntVector o0 = hsAdd(m4(s1, 90, s3, 87, s5, 80, s7, 70), m4(s9, 57, s11, 43, s13, 25, s15, 9));
        IntVector o1 = hsAdd(m4(s1, 87, s3, 57, s5, 9, s7, -43), m4(s9, -80, s11, -90, s13, -70, s15, -25));
        IntVector o2 = hsAdd(m4(s1, 80, s3, 9, s5, -70, s7, -87), m4(s9, -25, s11, 57, s13, 90, s15, 43));
        IntVector o3 = hsAdd(m4(s1, 70, s3, -43, s5, -87, s7, 9), m4(s9, 90, s11, 25, s13, -80, s15, -57));
        IntVector o4 = hsAdd(m4(s1, 57, s3, -80, s5, -25, s7, 90), m4(s9, -9, s11, -87, s13, 43, s15, 70));
        IntVector o5 = hsAdd(m4(s1, 43, s3, -90, s5, 57, s7, 25), m4(s9, -87, s11, 70, s13, 9, s15, -80));
        IntVector o6 = hsAdd(m4(s1, 25, s3, -70, s5, 90, s7, -80), m4(s9, 43, s11, 9, s13, -57, s15, 87));
        IntVector o7 = hsAdd(m4(s1, 9, s3, -25, s5, 43, s7, -57), m4(s9, 70, s11, -80, s13, 87, s15, -90));

        IntVector eo0 = m4(s[2], 89, s[6], 75, s[10], 50, s[14], 18);
        IntVector eo1 = m4(s[2], 75, s[6], -18, s[10], -89, s[14], -50);
        IntVector eo2 = m4(s[2], 50, s[6], -89, s[10], 18, s[14], 75);
        IntVector eo3 = m4(s[2], 18, s[6], -50, s[10], 75, s[14], -89);
        IntVector eee0 = hsAdd(hsMul(s[0], 64), hsMul(s[8], 64));
        IntVector eee1 = hsSub(hsMul(s[0], 64), hsMul(s[8], 64));
        IntVector eeo0 = hsAdd(hsMul(s[4], 83), hsMul(s[12], 36));
        IntVector eeo1 = hsSub(hsMul(s[4], 36), hsMul(s[12], 83));
        IntVector ee0 = hsAdd(eee0, eeo0);
        IntVector ee1 = hsAdd(eee1, eeo1);
        IntVector ee2 = hsSub(eee1, eeo1);
        IntVector ee3 = hsSub(eee0, eeo0);
        IntVector e0 = hsAdd(ee0, eo0);
        IntVector e1 = hsAdd(ee1, eo1);
        IntVector e2 = hsAdd(ee2, eo2);
        IntVector e3 = hsAdd(ee3, eo3);
        IntVector e4 = hsSub(ee3, eo3);
        IntVector e5 = hsSub(ee2, eo2);
        IntVector e6 = hsSub(ee1, eo1);
        IntVector e7 = hsSub(ee0, eo0);
        d[0] = hsClip16Shift(hsAdd(e0, o0), add, shift);
        d[1] = hsClip16Shift(hsAdd(e1, o1), add, shift);
        d[2] = hsClip16Shift(hsAdd(e2, o2), add, shift);
        d[3] = hsClip16Shift(hsAdd(e3, o3), add, shift);
        d[4] = hsClip16Shift(hsAdd(e4, o4), add, shift);
        d[5] = hsClip16Shift(hsAdd(e5, o5), add, shift);
        d[6] = hsClip16Shift(hsAdd(e6, o6), add, shift);
        d[7] = hsClip16Shift(hsAdd(e7, o7), add, shift);
        d[8] = hsClip16Shift(hsSub(e7, o7), add, shift);
        d[9] = hsClip16Shift(hsSub(e6, o6), add, shift);
        d[10] = hsClip16Shift(hsSub(e5, o5), add, shift);
        d[11] = hsClip16Shift(hsSub(e4, o4), add, shift);
        d[12] = hsClip16Shift(hsSub(e3, o3), add, shift);
        d[13] = hsClip16Shift(hsSub(e2, o2), add, shift);
        d[14] = hsClip16Shift(hsSub(e1, o1), add, shift);
        d[15] = hsClip16Shift(hsSub(e0, o0), add, shift);
    }

    private static void idct32_1d_x4(IntVector[] s, IntVector[] d, int shift) {
        IntVector add = IntVector.broadcast(I32_4, 1 << (shift - 1));
        IntVector s1 = s[1], s3 = s[3], s5 = s[5], s7 = s[7];
        IntVector s9 = s[9], s11 = s[11], s13 = s[13], s15 = s[15];
        IntVector s17 = s[17], s19 = s[19], s21 = s[21], s23 = s[23];
        IntVector s25 = s[25], s27 = s[27], s29 = s[29], s31 = s[31];

        IntVector o0 = hsAdd(a8(s1, 90, s3, 90, s5, 88, s7, 85, s9, 82, s11, 78, s13, 73, s15, 67),
                a8(s17, 61, s19, 54, s21, 46, s23, 38, s25, 31, s27, 22, s29, 13, s31, 4));
        IntVector o1 = hsAdd(a8(s1, 90, s3, 82, s5, 67, s7, 46, s9, 22, s11, -4, s13, -31, s15, -54),
                a8(s17, -73, s19, -85, s21, -90, s23, -88, s25, -78, s27, -61, s29, -38, s31, -13));
        IntVector o2 = hsAdd(a8(s1, 88, s3, 67, s5, 31, s7, -13, s9, -54, s11, -82, s13, -90, s15, -78),
                a8(s17, -46, s19, -4, s21, 38, s23, 73, s25, 90, s27, 85, s29, 61, s31, 22));
        IntVector o3 = hsAdd(a8(s1, 85, s3, 46, s5, -13, s7, -67, s9, -90, s11, -73, s13, -22, s15, 38),
                a8(s17, 82, s19, 88, s21, 54, s23, -4, s25, -61, s27, -90, s29, -78, s31, -31));
        IntVector o4 = hsAdd(a8(s1, 82, s3, 22, s5, -54, s7, -90, s9, -61, s11, 13, s13, 78, s15, 85),
                a8(s17, 31, s19, -46, s21, -90, s23, -67, s25, 4, s27, 73, s29, 88, s31, 38));
        IntVector o5 = hsAdd(a8(s1, 78, s3, -4, s5, -82, s7, -73, s9, 13, s11, 85, s13, 67, s15, -22),
                a8(s17, -88, s19, -61, s21, 31, s23, 90, s25, 54, s27, -38, s29, -90, s31, -46));
        IntVector o6 = hsAdd(a8(s1, 73, s3, -31, s5, -90, s7, -22, s9, 78, s11, 67, s13, -38, s15, -90),
                a8(s17, -13, s19, 82, s21, 61, s23, -46, s25, -88, s27, -4, s29, 85, s31, 54));
        IntVector o7 = hsAdd(a8(s1, 67, s3, -54, s5, -78, s7, 38, s9, 85, s11, -22, s13, -90, s15, 4),
                a8(s17, 90, s19, 13, s21, -88, s23, -31, s25, 82, s27, 46, s29, -73, s31, -61));
        IntVector o8 = hsAdd(a8(s1, 61, s3, -73, s5, -46, s7, 82, s9, 31, s11, -88, s13, -13, s15, 90),
                a8(s17, -4, s19, -90, s21, 22, s23, 85, s25, -38, s27, -78, s29, 54, s31, 67));
        IntVector o9 = hsAdd(a8(s1, 54, s3, -85, s5, -4, s7, 88, s9, -46, s11, -61, s13, 82, s15, 13),
                a8(s17, -90, s19, 38, s21, 67, s23, -78, s25, -22, s27, 90, s29, -31, s31, -73));
        IntVector o10 = hsAdd(a8(s1, 46, s3, -90, s5, 38, s7, 54, s9, -90, s11, 31, s13, 61, s15, -88),
                a8(s17, 22, s19, 67, s21, -85, s23, 13, s25, 73, s27, -82, s29, 4, s31, 78));
        IntVector o11 = hsAdd(a8(s1, 38, s3, -88, s5, 73, s7, -4, s9, -67, s11, 90, s13, -46, s15, -31),
                a8(s17, 85, s19, -78, s21, 13, s23, 61, s25, -90, s27, 54, s29, 22, s31, -82));
        IntVector o12 = hsAdd(a8(s1, 31, s3, -78, s5, 90, s7, -61, s9, 4, s11, 54, s13, -88, s15, 82),
                a8(s17, -38, s19, -22, s21, 73, s23, -90, s25, 67, s27, -13, s29, -46, s31, 85));
        IntVector o13 = hsAdd(a8(s1, 22, s3, -61, s5, 85, s7, -90, s9, 73, s11, -38, s13, -4, s15, 46),
                a8(s17, -78, s19, 90, s21, -82, s23, 54, s25, -13, s27, -31, s29, 67, s31, -88));
        IntVector o14 = hsAdd(a8(s1, 13, s3, -38, s5, 61, s7, -78, s9, 88, s11, -90, s13, 85, s15, -73),
                a8(s17, 54, s19, -31, s21, 4, s23, 22, s25, -46, s27, 67, s29, -82, s31, 90));
        IntVector o15 = hsAdd(a8(s1, 4, s3, -13, s5, 22, s7, -31, s9, 38, s11, -46, s13, 54, s15, -61),
                a8(s17, 67, s19, -73, s21, 78, s23, -82, s25, 85, s27, -88, s29, 90, s31, -90));

        IntVector s0 = s[0], s2 = s[2], s4 = s[4], s6 = s[6];
        IntVector s8 = s[8], s10 = s[10], s12 = s[12], s14 = s[14];
        IntVector s16 = s[16], s18 = s[18], s20 = s[20], s22 = s[22];
        IntVector s24 = s[24], s26 = s[26], s28 = s[28], s30 = s[30];
        IntVector eo0 = a8(s2, 90, s6, 87, s10, 80, s14, 70, s18, 57, s22, 43, s26, 25, s30, 9);
        IntVector eo1 = a8(s2, 87, s6, 57, s10, 9, s14, -43, s18, -80, s22, -90, s26, -70, s30, -25);
        IntVector eo2 = a8(s2, 80, s6, 9, s10, -70, s14, -87, s18, -25, s22, 57, s26, 90, s30, 43);
        IntVector eo3 = a8(s2, 70, s6, -43, s10, -87, s14, 9, s18, 90, s22, 25, s26, -80, s30, -57);
        IntVector eo4 = a8(s2, 57, s6, -80, s10, -25, s14, 90, s18, -9, s22, -87, s26, 43, s30, 70);
        IntVector eo5 = a8(s2, 43, s6, -90, s10, 57, s14, 25, s18, -87, s22, 70, s26, 9, s30, -80);
        IntVector eo6 = a8(s2, 25, s6, -70, s10, 90, s14, -80, s18, 43, s22, 9, s26, -57, s30, 87);
        IntVector eo7 = a8(s2, 9, s6, -25, s10, 43, s14, -57, s18, 70, s22, -80, s26, 87, s30, -90);
        IntVector eeo0 = m4(s4, 89, s12, 75, s20, 50, s28, 18);
        IntVector eeo1 = m4(s4, 75, s12, -18, s20, -89, s28, -50);
        IntVector eeo2 = m4(s4, 50, s12, -89, s20, 18, s28, 75);
        IntVector eeo3 = m4(s4, 18, s12, -50, s20, 75, s28, -89);
        IntVector eeee0 = a2(s0, 64, s16, 64);
        IntVector eeee1 = a2(s0, 64, s16, -64);
        IntVector eeeo0 = a2(s8, 83, s24, 36);
        IntVector eeeo1 = a2(s8, 36, s24, -83);
        IntVector eee0 = hsAdd(eeee0, eeeo0);
        IntVector eee1 = hsAdd(eeee1, eeeo1);
        IntVector eee2 = hsSub(eeee1, eeeo1);
        IntVector eee3 = hsSub(eeee0, eeeo0);
        IntVector ee0 = hsAdd(eee0, eeo0);
        IntVector ee1 = hsAdd(eee1, eeo1);
        IntVector ee2 = hsAdd(eee2, eeo2);
        IntVector ee3 = hsAdd(eee3, eeo3);
        IntVector ee4 = hsSub(eee3, eeo3);
        IntVector ee5 = hsSub(eee2, eeo2);
        IntVector ee6 = hsSub(eee1, eeo1);
        IntVector ee7 = hsSub(eee0, eeo0);
        IntVector e0 = hsAdd(ee0, eo0);
        IntVector e1 = hsAdd(ee1, eo1);
        IntVector e2 = hsAdd(ee2, eo2);
        IntVector e3 = hsAdd(ee3, eo3);
        IntVector e4 = hsAdd(ee4, eo4);
        IntVector e5 = hsAdd(ee5, eo5);
        IntVector e6 = hsAdd(ee6, eo6);
        IntVector e7 = hsAdd(ee7, eo7);
        IntVector e8 = hsSub(ee7, eo7);
        IntVector e9 = hsSub(ee6, eo6);
        IntVector e10 = hsSub(ee5, eo5);
        IntVector e11 = hsSub(ee4, eo4);
        IntVector e12 = hsSub(ee3, eo3);
        IntVector e13 = hsSub(ee2, eo2);
        IntVector e14 = hsSub(ee1, eo1);
        IntVector e15 = hsSub(ee0, eo0);
        d[0] = hsClip16Shift(hsAdd(e0, o0), add, shift);
        d[1] = hsClip16Shift(hsAdd(e1, o1), add, shift);
        d[2] = hsClip16Shift(hsAdd(e2, o2), add, shift);
        d[3] = hsClip16Shift(hsAdd(e3, o3), add, shift);
        d[4] = hsClip16Shift(hsAdd(e4, o4), add, shift);
        d[5] = hsClip16Shift(hsAdd(e5, o5), add, shift);
        d[6] = hsClip16Shift(hsAdd(e6, o6), add, shift);
        d[7] = hsClip16Shift(hsAdd(e7, o7), add, shift);
        d[8] = hsClip16Shift(hsAdd(e8, o8), add, shift);
        d[9] = hsClip16Shift(hsAdd(e9, o9), add, shift);
        d[10] = hsClip16Shift(hsAdd(e10, o10), add, shift);
        d[11] = hsClip16Shift(hsAdd(e11, o11), add, shift);
        d[12] = hsClip16Shift(hsAdd(e12, o12), add, shift);
        d[13] = hsClip16Shift(hsAdd(e13, o13), add, shift);
        d[14] = hsClip16Shift(hsAdd(e14, o14), add, shift);
        d[15] = hsClip16Shift(hsAdd(e15, o15), add, shift);
        d[16] = hsClip16Shift(hsSub(e15, o15), add, shift);
        d[17] = hsClip16Shift(hsSub(e14, o14), add, shift);
        d[18] = hsClip16Shift(hsSub(e13, o13), add, shift);
        d[19] = hsClip16Shift(hsSub(e12, o12), add, shift);
        d[20] = hsClip16Shift(hsSub(e11, o11), add, shift);
        d[21] = hsClip16Shift(hsSub(e10, o10), add, shift);
        d[22] = hsClip16Shift(hsSub(e9, o9), add, shift);
        d[23] = hsClip16Shift(hsSub(e8, o8), add, shift);
        d[24] = hsClip16Shift(hsSub(e7, o7), add, shift);
        d[25] = hsClip16Shift(hsSub(e6, o6), add, shift);
        d[26] = hsClip16Shift(hsSub(e5, o5), add, shift);
        d[27] = hsClip16Shift(hsSub(e4, o4), add, shift);
        d[28] = hsClip16Shift(hsSub(e3, o3), add, shift);
        d[29] = hsClip16Shift(hsSub(e2, o2), add, shift);
        d[30] = hsClip16Shift(hsSub(e1, o1), add, shift);
        d[31] = hsClip16Shift(hsSub(e0, o0), add, shift);
    }

    private static boolean onlyDcN(short[] c, int n) {
        int nn = n * n;
        for (int i = 1; i < nn; i++) {
            if (c[i] != 0) return false;
        }
        return true;
    }

    private static void dcFillN(short[] out, int n, short dc, int bitDepth) {
        int shift1 = 7, shift2 = 20 - bitDepth;
        int add1 = 1 << (shift1 - 1), add2 = 1 << (shift2 - 1);
        int v1 = (64 * (int) dc + add1) >> shift1;
        if (v1 < -32768) v1 = -32768;
        if (v1 > 32767) v1 = 32767;
        v1 = (64 * v1 + add2) >> shift2;
        if (v1 < -32768) v1 = -32768;
        if (v1 > 32767) v1 = 32767;
        short v = (short) v1;
        Arrays.fill(out, 0, n * n, v);
    }

    private static boolean col4GroupZero(short[] c, int n, int col, int nfreq) {
        for (int k = 0; k < nfreq; k++) {
            int p = k * n + col;
            if ((c[p] | c[p + 1] | c[p + 2] | c[p + 3]) != 0) return false;
        }
        return true;
    }

    public static boolean idct8(short[] coeffs, short[] output, int bitDepth) {
        if (!gSimd) return false;
        if (onlyDcN(coeffs, 8)) {
            dcFillN(output, 8, coeffs[0], bitDepth);
            return true;
        }
        int shift1 = 7, shift2 = 20 - bitDepth;
        int[] tmp = new int[64];
        IntVector[] s = new IntVector[8];
        IntVector[] d = new IntVector[8];
        for (int col = 0; col < 8; col += 4) {
            if (col4GroupZero(coeffs, 8, col, 8)) continue;
            load4ColsI16(coeffs, 8, col, s, 8);
            idct8_1d_x4(s, d, shift1);
            store4ColsI32(tmp, 8, col, d, 8);
        }
        for (int row = 0; row < 8; row += 4) {
            load4RowsI32(tmp, 8, row, s, 8);
            idct8_1d_x4(s, d, shift2);
            store4RowsI16(output, 8, row, d, 8);
        }
        return true;
    }

    public static boolean idct16(short[] coeffs, short[] output, int bitDepth) {
        if (!gSimd) return false;
        if (onlyDcN(coeffs, 16)) {
            dcFillN(output, 16, coeffs[0], bitDepth);
            return true;
        }
        int shift1 = 7, shift2 = 20 - bitDepth;
        int[] tmp = new int[256];
        IntVector[] s = new IntVector[16];
        IntVector[] d = new IntVector[16];
        for (int col = 0; col < 16; col += 4) {
            if (col4GroupZero(coeffs, 16, col, 16)) continue;
            load4ColsI16(coeffs, 16, col, s, 16);
            idct16_1d_x4(s, d, shift1);
            store4ColsI32(tmp, 16, col, d, 16);
        }
        for (int row = 0; row < 16; row += 4) {
            load4RowsI32(tmp, 16, row, s, 16);
            idct16_1d_x4(s, d, shift2);
            store4RowsI16(output, 16, row, d, 16);
        }
        return true;
    }

    public static boolean idct32(short[] coeffs, short[] output, int bitDepth) {
        if (!gSimd) return false;
        if (onlyDcN(coeffs, 32)) {
            dcFillN(output, 32, coeffs[0], bitDepth);
            return true;
        }
        int shift1 = 7, shift2 = 20 - bitDepth;
        int[] tmp = new int[1024];
        IntVector[] s = new IntVector[32];
        IntVector[] d = new IntVector[32];
        for (int col = 0; col < 32; col += 4) {
            if (col4GroupZero(coeffs, 32, col, 32)) continue;
            load4ColsI16(coeffs, 32, col, s, 32);
            idct32_1d_x4(s, d, shift1);
            store4ColsI32(tmp, 32, col, d, 32);
        }
        for (int row = 0; row < 32; row += 4) {
            load4RowsI32(tmp, 32, row, s, 32);
            idct32_1d_x4(s, d, shift2);
            store4RowsI16(output, 32, row, d, 32);
        }
        return true;
    }

    public static boolean addResidual(short[] plane, int stride, int x0, int y0,
                                      short[] residual, int size, int maxVal) {
        if (!gSimd || maxVal > 65535) return false;
        int[] dBuf = new int[4];
        int[] rBuf = new int[4];
        for (int py = 0; py < size; py++) {
            int dstOff = (y0 + py) * stride + x0;
            int srcOff = py * size;
            int px = 0;
            for (; px + 4 <= size; px += 4) {
                for (int k = 0; k < 4; k++) {
                    dBuf[k] = plane[dstOff + px + k] & 0xFFFF;
                    rBuf[k] = residual[srcOff + px + k];
                }
                IntVector dv = IntVector.fromArray(I32_4, dBuf, 0);
                IntVector rv = IntVector.fromArray(I32_4, rBuf, 0);
                IntVector sv = dv.add(rv).max(0).min(maxVal);
                sv.intoArray(dBuf, 0);
                for (int k = 0; k < 4; k++) {
                    plane[dstOff + px + k] = (short) dBuf[k];
                }
            }
            for (; px < size; px++) {
                int v = (plane[dstOff + px] & 0xFFFF) + residual[srcOff + px];
                if (v < 0) v = 0;
                else if (v > maxVal) v = maxVal;
                plane[dstOff + px] = (short) v;
            }
        }
        return true;
    }

    private static IntVector clampU8Epi32(IntVector v) {
        return v.max(0).min(255);
    }

    private static void storeRgb4(IntVector r, IntVector g, IntVector b, byte[] dst, int off,
                                  int[] rArr, int[] gArr, int[] bArr) {
        r.intoArray(rArr, 0);
        g.intoArray(gArr, 0);
        b.intoArray(bArr, 0);
        for (int i = 0; i < 4; i++) {
            dst[off + i * 3] = (byte) rArr[i];
            dst[off + i * 3 + 1] = (byte) gArr[i];
            dst[off + i * 3 + 2] = (byte) bArr[i];
        }
    }

    public static boolean ycc444Row(short[] yp, int ypOff, short[] cbp, int cbpOff, short[] crp, int crpOff,
                                    byte[] row, int rowOff, int w, boolean full,
                                    int[] yv, int[] crR, int[] cbG, int[] crG, int[] cbB) {
        if (!gSimd || w < 4) return false;
        int x = 0;
        int[] yArr = new int[4], cbArr = new int[4], crArr = new int[4];
        int[] rOut = new int[4], gOut = new int[4], bOut = new int[4];
        if (full) {
            IntVector round = IntVector.broadcast(I32_4, 128);
            IntVector center = IntVector.broadcast(I32_4, 128);
            IntVector kCrR = IntVector.broadcast(I32_4, crR[129]);
            IntVector kCbG = IntVector.broadcast(I32_4, cbG[129]);
            IntVector kCrG = IntVector.broadcast(I32_4, crG[129]);
            IntVector kCbB = IntVector.broadcast(I32_4, cbB[129]);
            for (; x + 4 <= w; x += 4) {
                for (int k = 0; k < 4; k++) {
                    yArr[k] = yp[ypOff + x + k] & 255;
                    cbArr[k] = cbp[cbpOff + x + k] & 255;
                    crArr[k] = crp[crpOff + x + k] & 255;
                }
                IntVector Y = IntVector.fromArray(I32_4, yArr, 0);
                IntVector Cb = IntVector.fromArray(I32_4, cbArr, 0).sub(center);
                IntVector Cr = IntVector.fromArray(I32_4, crArr, 0).sub(center);
                IntVector vCrR = Cr.mul(kCrR);
                IntVector vCbG = Cb.mul(kCbG);
                IntVector vCrG = Cr.mul(kCrG);
                IntVector vCbB = Cb.mul(kCbB);
                IntVector rr = clampU8Epi32(Y.add(vCrR.add(round).lanewise(jdk.incubator.vector.VectorOperators.ASHR, 8)));
                IntVector gg = clampU8Epi32(Y.add(vCbG.add(vCrG).add(round).lanewise(jdk.incubator.vector.VectorOperators.ASHR, 8)));
                IntVector bb = clampU8Epi32(Y.add(vCbB.add(round).lanewise(jdk.incubator.vector.VectorOperators.ASHR, 8)));
                storeRgb4(rr, gg, bb, row, rowOff + x * 3, rOut, gOut, bOut);
            }
        } else {
            IntVector round = IntVector.broadcast(I32_4, 4096);
            IntVector kY = IntVector.broadcast(I32_4, yv[17] != 0 ? yv[17] : 9576);
            IntVector kCrR = IntVector.broadcast(I32_4, crR[129]);
            IntVector kCbG = IntVector.broadcast(I32_4, cbG[129]);
            IntVector kCrG = IntVector.broadcast(I32_4, crG[129]);
            IntVector kCbB = IntVector.broadcast(I32_4, cbB[129]);
            for (; x + 4 <= w; x += 4) {
                for (int k = 0; k < 4; k++) {
                    yArr[k] = yp[ypOff + x + k] & 255;
                    cbArr[k] = cbp[cbpOff + x + k] & 255;
                    crArr[k] = crp[crpOff + x + k] & 255;
                }
                IntVector Y = IntVector.fromArray(I32_4, yArr, 0).max(16).min(235);
                IntVector Cb = IntVector.fromArray(I32_4, cbArr, 0).max(16).min(240);
                IntVector Cr = IntVector.fromArray(I32_4, crArr, 0).max(16).min(240);
                IntVector Yv = Y.sub(16).mul(kY);
                IntVector Cbz = Cb.sub(128);
                IntVector Crz = Cr.sub(128);
                IntVector vCrR = Crz.mul(kCrR);
                IntVector vCbG = Cbz.mul(kCbG);
                IntVector vCrG = Crz.mul(kCrG);
                IntVector vCbB = Cbz.mul(kCbB);
                IntVector rr = clampU8Epi32(Yv.add(vCrR).add(round).lanewise(jdk.incubator.vector.VectorOperators.ASHR, 13));
                IntVector gg = clampU8Epi32(Yv.add(vCbG).add(vCrG).add(round).lanewise(jdk.incubator.vector.VectorOperators.ASHR, 13));
                IntVector bb = clampU8Epi32(Yv.add(vCbB).add(round).lanewise(jdk.incubator.vector.VectorOperators.ASHR, 13));
                storeRgb4(rr, gg, bb, row, rowOff + x * 3, rOut, gOut, bOut);
            }
        }
        for (; x < w; x++) {
            int Y = yp[ypOff + x] & 255, Cb = cbp[cbpOff + x] & 255, Cr = crp[crpOff + x] & 255;
            int rr, gg, bb;
            if (full) {
                rr = yv[Y] + ((crR[Cr] + 128) >> 8);
                gg = yv[Y] + ((cbG[Cb] + crG[Cr] + 128) >> 8);
                bb = yv[Y] + ((cbB[Cb] + 128) >> 8);
            } else {
                rr = (yv[Y] + crR[Cr] + 4096) >> 13;
                gg = (yv[Y] + cbG[Cb] + crG[Cr] + 4096) >> 13;
                bb = (yv[Y] + cbB[Cb] + 4096) >> 13;
            }
            if (rr < 0) rr = 0; else if (rr > 255) rr = 255;
            if (gg < 0) gg = 0; else if (gg > 255) gg = 255;
            if (bb < 0) bb = 0; else if (bb > 255) bb = 255;
            row[rowOff + x * 3] = (byte) rr;
            row[rowOff + x * 3 + 1] = (byte) gg;
            row[rowOff + x * 3 + 2] = (byte) bb;
        }
        return true;
    }

    private static IntVector chroma420Epi32(short[] p, int pOff, int phase, int[] scratch) {
        int a = p[pOff] & 255;
        int b = (pOff + 1 < p.length) ? (p[pOff + 1] & 255) : a;
        int c = (pOff + 2 < p.length) ? (p[pOff + 2] & 255) : b;
        if (phase != 0) {
            scratch[0] = a; scratch[1] = b; scratch[2] = b; scratch[3] = c;
        } else {
            scratch[0] = a; scratch[1] = a; scratch[2] = b; scratch[3] = b;
        }
        return IntVector.fromArray(I32_4, scratch, 0);
    }

    private static IntVector chroma420Centered(short[] p, int pOff, int phase, int[] scratch) {
        return chroma420Epi32(p, pOff, phase, scratch).sub(128);
    }

    private static IntVector chroma420LimitedZ(short[] p, int pOff, int phase, int[] scratch) {
        return chroma420Epi32(p, pOff, phase, scratch).max(16).min(240).sub(128);
    }

    private static void ycc420Tail(short[] yp, int ypOff, short[] cbp, int cbpOff,
                                   short[] crp, int crpOff, byte[] row, int rowOff,
                                   int x0, int w, int phase, boolean full,
                                   int[] yv, int[] crR, int[] cbG, int[] crG, int[] cbB) {
        for (int x = x0; x < w; x++) {
            int cx = (phase + x) >> 1;
            int cbIdx = Math.min(cbpOff + cx, cbp.length - 1);
            int crIdx = Math.min(crpOff + cx, crp.length - 1);
            int Y = yp[ypOff + x] & 255, Cb = cbp[cbIdx] & 255, Cr = crp[crIdx] & 255;
            int rr, gg, bb;
            if (full) {
                rr = yv[Y] + ((crR[Cr] + 128) >> 8);
                gg = yv[Y] + ((cbG[Cb] + crG[Cr] + 128) >> 8);
                bb = yv[Y] + ((cbB[Cb] + 128) >> 8);
            } else {
                rr = (yv[Y] + crR[Cr] + 4096) >> 13;
                gg = (yv[Y] + cbG[Cb] + crG[Cr] + 4096) >> 13;
                bb = (yv[Y] + cbB[Cb] + 4096) >> 13;
            }
            if (rr < 0) rr = 0; else if (rr > 255) rr = 255;
            if (gg < 0) gg = 0; else if (gg > 255) gg = 255;
            if (bb < 0) bb = 0; else if (bb > 255) bb = 255;
            row[rowOff + x * 3] = (byte) rr;
            row[rowOff + x * 3 + 1] = (byte) gg;
            row[rowOff + x * 3 + 2] = (byte) bb;
        }
    }

    public static boolean ycc420Row(short[] yp, int ypOff, short[] cbp, int cbpOff, short[] crp, int crpOff,
                                    byte[] row, int rowOff, int w, int phase, boolean full,
                                    int[] yv, int[] crR, int[] cbG, int[] crG, int[] cbB) {
        if (!gSimd || w < 4) return false;
        int x = 0;
        int[] yArr = new int[4], cScratch = new int[4];
        int[] rOut = new int[4], gOut = new int[4], bOut = new int[4];
        if (full) {
            IntVector round = IntVector.broadcast(I32_4, 128);
            IntVector kCrR = IntVector.broadcast(I32_4, crR[129]);
            IntVector kCbG = IntVector.broadcast(I32_4, cbG[129]);
            IntVector kCrG = IntVector.broadcast(I32_4, crG[129]);
            IntVector kCbB = IntVector.broadcast(I32_4, cbB[129]);
            for (; x + 4 <= w; x += 4) {
                int cDelta = (phase + x) >> 1;
                if (cbpOff + cDelta + 2 >= cbp.length || crpOff + cDelta + 2 >= crp.length) break;
                for (int k = 0; k < 4; k++) yArr[k] = yp[ypOff + x + k] & 255;
                IntVector Y = IntVector.fromArray(I32_4, yArr, 0);
                IntVector Cb = chroma420Centered(cbp, cbpOff + cDelta, phase, cScratch);
                IntVector Cr = chroma420Centered(crp, crpOff + cDelta, phase, cScratch);
                IntVector vCrR = Cr.mul(kCrR);
                IntVector vCbG = Cb.mul(kCbG);
                IntVector vCrG = Cr.mul(kCrG);
                IntVector vCbB = Cb.mul(kCbB);
                IntVector rr = clampU8Epi32(Y.add(vCrR.add(round).lanewise(jdk.incubator.vector.VectorOperators.ASHR, 8)));
                IntVector gg = clampU8Epi32(Y.add(vCbG.add(vCrG).add(round).lanewise(jdk.incubator.vector.VectorOperators.ASHR, 8)));
                IntVector bb = clampU8Epi32(Y.add(vCbB.add(round).lanewise(jdk.incubator.vector.VectorOperators.ASHR, 8)));
                storeRgb4(rr, gg, bb, row, rowOff + x * 3, rOut, gOut, bOut);
            }
        } else {
            IntVector round = IntVector.broadcast(I32_4, 4096);
            IntVector kY = IntVector.broadcast(I32_4, yv[17] != 0 ? yv[17] : 9576);
            IntVector kCrR = IntVector.broadcast(I32_4, crR[129]);
            IntVector kCbG = IntVector.broadcast(I32_4, cbG[129]);
            IntVector kCrG = IntVector.broadcast(I32_4, crG[129]);
            IntVector kCbB = IntVector.broadcast(I32_4, cbB[129]);
            for (; x + 4 <= w; x += 4) {
                int cDelta = (phase + x) >> 1;
                if (cbpOff + cDelta + 2 >= cbp.length || crpOff + cDelta + 2 >= crp.length) break;
                for (int k = 0; k < 4; k++) yArr[k] = yp[ypOff + x + k] & 255;
                IntVector Y = IntVector.fromArray(I32_4, yArr, 0).max(16).min(235);
                IntVector Cbz = chroma420LimitedZ(cbp, cbpOff + cDelta, phase, cScratch);
                IntVector Crz = chroma420LimitedZ(crp, crpOff + cDelta, phase, cScratch);
                IntVector Yv = Y.sub(16).mul(kY);
                IntVector vCrR = Crz.mul(kCrR);
                IntVector vCbG = Cbz.mul(kCbG);
                IntVector vCrG = Crz.mul(kCrG);
                IntVector vCbB = Cbz.mul(kCbB);
                IntVector rr = clampU8Epi32(Yv.add(vCrR).add(round).lanewise(jdk.incubator.vector.VectorOperators.ASHR, 13));
                IntVector gg = clampU8Epi32(Yv.add(vCbG).add(vCrG).add(round).lanewise(jdk.incubator.vector.VectorOperators.ASHR, 13));
                IntVector bb = clampU8Epi32(Yv.add(vCbB).add(round).lanewise(jdk.incubator.vector.VectorOperators.ASHR, 13));
                storeRgb4(rr, gg, bb, row, rowOff + x * 3, rOut, gOut, bOut);
            }
        }
        ycc420Tail(yp, ypOff, cbp, cbpOff, crp, crpOff, row, rowOff, x, w, phase, full, yv, crR, cbG, crG, cbB);
        return true;
    }

    public static boolean ycc420_2Rows(short[] yp0, int yp0Off, short[] yp1, int yp1Off,
                                       short[] cbp, int cbpOff, short[] crp, int crpOff,
                                       byte[] row0, int row0Off, byte[] row1, int row1Off,
                                       int w, int phase, boolean full,
                                       int[] yv, int[] crR, int[] cbG, int[] crG, int[] cbB) {
        if (!gSimd || w < 4 || yp1 == null || row1 == null) return false;
        int x = 0;
        int[] y0Arr = new int[4], y1Arr = new int[4], cScratch = new int[4];
        int[] rOut = new int[4], gOut = new int[4], bOut = new int[4];
        if (full) {
            IntVector round = IntVector.broadcast(I32_4, 128);
            IntVector kCrR = IntVector.broadcast(I32_4, crR[129]);
            IntVector kCbG = IntVector.broadcast(I32_4, cbG[129]);
            IntVector kCrG = IntVector.broadcast(I32_4, crG[129]);
            IntVector kCbB = IntVector.broadcast(I32_4, cbB[129]);
            for (; x + 4 <= w; x += 4) {
                int cDelta = (phase + x) >> 1;
                if (cbpOff + cDelta + 2 >= cbp.length || crpOff + cDelta + 2 >= crp.length) break;
                for (int k = 0; k < 4; k++) {
                    y0Arr[k] = yp0[yp0Off + x + k] & 255;
                    y1Arr[k] = yp1[yp1Off + x + k] & 255;
                }
                IntVector Y0 = IntVector.fromArray(I32_4, y0Arr, 0);
                IntVector Y1 = IntVector.fromArray(I32_4, y1Arr, 0);
                IntVector Cb = chroma420Centered(cbp, cbpOff + cDelta, phase, cScratch);
                IntVector Cr = chroma420Centered(crp, crpOff + cDelta, phase, cScratch);
                IntVector dR = Cr.mul(kCrR).add(round).lanewise(jdk.incubator.vector.VectorOperators.ASHR, 8);
                IntVector dG = Cb.mul(kCbG).add(Cr.mul(kCrG)).add(round).lanewise(jdk.incubator.vector.VectorOperators.ASHR, 8);
                IntVector dB = Cb.mul(kCbB).add(round).lanewise(jdk.incubator.vector.VectorOperators.ASHR, 8);
                storeRgb4(clampU8Epi32(Y0.add(dR)), clampU8Epi32(Y0.add(dG)), clampU8Epi32(Y0.add(dB)),
                        row0, row0Off + x * 3, rOut, gOut, bOut);
                storeRgb4(clampU8Epi32(Y1.add(dR)), clampU8Epi32(Y1.add(dG)), clampU8Epi32(Y1.add(dB)),
                        row1, row1Off + x * 3, rOut, gOut, bOut);
            }
        } else {
            IntVector round = IntVector.broadcast(I32_4, 4096);
            IntVector kY = IntVector.broadcast(I32_4, yv[17] != 0 ? yv[17] : 9576);
            IntVector kCrR = IntVector.broadcast(I32_4, crR[129]);
            IntVector kCbG = IntVector.broadcast(I32_4, cbG[129]);
            IntVector kCrG = IntVector.broadcast(I32_4, crG[129]);
            IntVector kCbB = IntVector.broadcast(I32_4, cbB[129]);
            for (; x + 4 <= w; x += 4) {
                int cDelta = (phase + x) >> 1;
                if (cbpOff + cDelta + 2 >= cbp.length || crpOff + cDelta + 2 >= crp.length) break;
                for (int k = 0; k < 4; k++) {
                    y0Arr[k] = yp0[yp0Off + x + k] & 255;
                    y1Arr[k] = yp1[yp1Off + x + k] & 255;
                }
                IntVector Y0 = IntVector.fromArray(I32_4, y0Arr, 0).max(16).min(235);
                IntVector Y1 = IntVector.fromArray(I32_4, y1Arr, 0).max(16).min(235);
                IntVector Cbz = chroma420LimitedZ(cbp, cbpOff + cDelta, phase, cScratch);
                IntVector Crz = chroma420LimitedZ(crp, crpOff + cDelta, phase, cScratch);
                IntVector dR = Crz.mul(kCrR).add(round);
                IntVector dG = Cbz.mul(kCbG).add(Crz.mul(kCrG)).add(round);
                IntVector dB = Cbz.mul(kCbB).add(round);
                IntVector Yv0 = Y0.sub(16).mul(kY);
                IntVector Yv1 = Y1.sub(16).mul(kY);
                storeRgb4(clampU8Epi32(Yv0.add(dR).lanewise(jdk.incubator.vector.VectorOperators.ASHR, 13)),
                        clampU8Epi32(Yv0.add(dG).lanewise(jdk.incubator.vector.VectorOperators.ASHR, 13)),
                        clampU8Epi32(Yv0.add(dB).lanewise(jdk.incubator.vector.VectorOperators.ASHR, 13)),
                        row0, row0Off + x * 3, rOut, gOut, bOut);
                storeRgb4(clampU8Epi32(Yv1.add(dR).lanewise(jdk.incubator.vector.VectorOperators.ASHR, 13)),
                        clampU8Epi32(Yv1.add(dG).lanewise(jdk.incubator.vector.VectorOperators.ASHR, 13)),
                        clampU8Epi32(Yv1.add(dB).lanewise(jdk.incubator.vector.VectorOperators.ASHR, 13)),
                        row1, row1Off + x * 3, rOut, gOut, bOut);
            }
        }
        ycc420Tail(yp0, yp0Off, cbp, cbpOff, crp, crpOff, row0, row0Off, x, w, phase, full, yv, crR, cbG, crG, cbB);
        ycc420Tail(yp1, yp1Off, cbp, cbpOff, crp, crpOff, row1, row1Off, x, w, phase, full, yv, crR, cbG, crG, cbB);
        return true;
    }

    public static boolean chromaEdge4(short[] plane, int stride, int baseQ0, int across,
                                      int tc, int maxVal, boolean alongIsStride) {
        if (!gSimd || tc <= 0) return false;
        int along = alongIsStride ? stride : 1;
        int b0 = baseQ0;
        int b1 = baseQ0 + along;
        int b2 = baseQ0 + 2 * along;
        int b3 = baseQ0 + 3 * along;

        IntVector p1 = IntVector.fromArray(I32_4, new int[] {
                plane[b0 - 2 * across] & 0xFFFF, plane[b1 - 2 * across] & 0xFFFF,
                plane[b2 - 2 * across] & 0xFFFF, plane[b3 - 2 * across] & 0xFFFF }, 0);
        IntVector p0 = IntVector.fromArray(I32_4, new int[] {
                plane[b0 - across] & 0xFFFF, plane[b1 - across] & 0xFFFF,
                plane[b2 - across] & 0xFFFF, plane[b3 - across] & 0xFFFF }, 0);
        IntVector q0 = IntVector.fromArray(I32_4, new int[] {
                plane[b0] & 0xFFFF, plane[b1] & 0xFFFF,
                plane[b2] & 0xFFFF, plane[b3] & 0xFFFF }, 0);
        IntVector q1 = IntVector.fromArray(I32_4, new int[] {
                plane[b0 + across] & 0xFFFF, plane[b1 + across] & 0xFFFF,
                plane[b2 + across] & 0xFFFF, plane[b3 + across] & 0xFFFF }, 0);

        IntVector delta = q0.sub(p0)
                .lanewise(jdk.incubator.vector.VectorOperators.LSHL, 2)
                .add(p1).sub(q1).add(4)
                .lanewise(jdk.incubator.vector.VectorOperators.ASHR, 3)
                .min(tc).max(-tc);
        IntVector p0n = p0.add(delta).max(0).min(maxVal);
        IntVector q0n = q0.sub(delta).max(0).min(maxVal);

        int[] pn = new int[4], qn = new int[4];
        p0n.intoArray(pn, 0);
        q0n.intoArray(qn, 0);
        plane[b0 - across] = (short) pn[0];
        plane[b1 - across] = (short) pn[1];
        plane[b2 - across] = (short) pn[2];
        plane[b3 - across] = (short) pn[3];
        plane[b0] = (short) qn[0];
        plane[b1] = (short) qn[1];
        plane[b2] = (short) qn[2];
        plane[b3] = (short) qn[3];
        return true;
    }

    private static IntVector load4Along(short[] plane, int base, int along, int[] scratch) {
        scratch[0] = plane[base] & 0xFFFF;
        scratch[1] = plane[base + along] & 0xFFFF;
        scratch[2] = plane[base + 2 * along] & 0xFFFF;
        scratch[3] = plane[base + 3 * along] & 0xFFFF;
        return IntVector.fromArray(I32_4, scratch, 0);
    }

    private static void store4Along(short[] plane, int base, int along, IntVector v, int[] scratch) {
        v.intoArray(scratch, 0);
        plane[base] = (short) scratch[0];
        plane[base + along] = (short) scratch[1];
        plane[base + 2 * along] = (short) scratch[2];
        plane[base + 3 * along] = (short) scratch[3];
    }

    public static boolean lumaFilter4(short[] plane, int baseP, int baseQ,
                                      int stepAlong, int stepAcross, boolean strong,
                                      boolean dEp, boolean dEq, int tc, int maxVal) {
        if (!gSimd || tc <= 0) return false;
        int[] scratch = new int[4];
        IntVector p0 = load4Along(plane, baseP, stepAlong, scratch);
        IntVector p1 = load4Along(plane, baseP - stepAcross, stepAlong, scratch);
        IntVector p2 = load4Along(plane, baseP - 2 * stepAcross, stepAlong, scratch);
        IntVector q0 = load4Along(plane, baseQ, stepAlong, scratch);
        IntVector q1 = load4Along(plane, baseQ + stepAcross, stepAlong, scratch);
        IntVector q2 = load4Along(plane, baseQ + 2 * stepAcross, stepAlong, scratch);

        if (strong) {
            int tc2 = 2 * tc;
            IntVector p3 = load4Along(plane, baseP - 3 * stepAcross, stepAlong, scratch);
            IntVector q3 = load4Along(plane, baseQ + 3 * stepAcross, stepAlong, scratch);

            IntVector p0f = p2.add(p1.mul(2)).add(p0.mul(2)).add(q0.mul(2)).add(q1).add(4)
                    .lanewise(jdk.incubator.vector.VectorOperators.ASHR, 3)
                    .min(p0.add(tc2)).max(p0.sub(tc2)).max(0).min(maxVal);
            IntVector p1f = p2.add(p1).add(p0).add(q0).add(2)
                    .lanewise(jdk.incubator.vector.VectorOperators.ASHR, 2)
                    .min(p1.add(tc2)).max(p1.sub(tc2)).max(0).min(maxVal);
            IntVector p2f = p3.mul(2).add(p2.mul(3)).add(p1).add(p0).add(q0).add(4)
                    .lanewise(jdk.incubator.vector.VectorOperators.ASHR, 3)
                    .min(p2.add(tc2)).max(p2.sub(tc2)).max(0).min(maxVal);
            IntVector q0f = p1.add(p0.mul(2)).add(q0.mul(2)).add(q1.mul(2)).add(q2).add(4)
                    .lanewise(jdk.incubator.vector.VectorOperators.ASHR, 3)
                    .min(q0.add(tc2)).max(q0.sub(tc2)).max(0).min(maxVal);
            IntVector q1f = p0.add(q0).add(q1).add(q2).add(2)
                    .lanewise(jdk.incubator.vector.VectorOperators.ASHR, 2)
                    .min(q1.add(tc2)).max(q1.sub(tc2)).max(0).min(maxVal);
            IntVector q2f = p0.add(q0).add(q1).add(q2.mul(3)).add(q3.mul(2)).add(4)
                    .lanewise(jdk.incubator.vector.VectorOperators.ASHR, 3)
                    .min(q2.add(tc2)).max(q2.sub(tc2)).max(0).min(maxVal);

            store4Along(plane, baseP, stepAlong, p0f, scratch);
            store4Along(plane, baseP - stepAcross, stepAlong, p1f, scratch);
            store4Along(plane, baseP - 2 * stepAcross, stepAlong, p2f, scratch);
            store4Along(plane, baseQ, stepAlong, q0f, scratch);
            store4Along(plane, baseQ + stepAcross, stepAlong, q1f, scratch);
            store4Along(plane, baseQ + 2 * stepAcross, stepAlong, q2f, scratch);
        } else {
            IntVector diff0 = q0.sub(p0);
            IntVector diff1 = q1.sub(p1);
            IntVector delta = diff0.mul(9).sub(diff1.mul(3)).add(8)
                    .lanewise(jdk.incubator.vector.VectorOperators.ASHR, 4);
            IntVector absd = delta.abs();
            VectorMask<Integer> mask = absd.lt(10 * tc);
            delta = delta.max(-tc).min(tc);
            delta = IntVector.zero(I32_4).blend(delta, mask);

            IntVector p0n = p0.blend(p0.add(delta).max(0).min(maxVal), mask);
            IntVector q0n = q0.blend(q0.sub(delta).max(0).min(maxVal), mask);
            store4Along(plane, baseP, stepAlong, p0n, scratch);
            store4Along(plane, baseQ, stepAlong, q0n, scratch);

            if (dEp) {
                int tch = tc >> 1;
                IntVector dp = p2.add(p0).add(1)
                        .lanewise(jdk.incubator.vector.VectorOperators.ASHR, 1)
                        .sub(p1).add(delta)
                        .lanewise(jdk.incubator.vector.VectorOperators.ASHR, 1)
                        .max(-tch).min(tch);
                IntVector p1n = p1.blend(p1.add(dp).max(0).min(maxVal), mask);
                store4Along(plane, baseP - stepAcross, stepAlong, p1n, scratch);
            }
            if (dEq) {
                int tch = tc >> 1;
                IntVector dq = q2.add(q0).add(1)
                        .lanewise(jdk.incubator.vector.VectorOperators.ASHR, 1)
                        .sub(q1).sub(delta)
                        .lanewise(jdk.incubator.vector.VectorOperators.ASHR, 1)
                        .max(-tch).min(tch);
                IntVector q1n = q1.blend(q1.add(dq).max(0).min(maxVal), mask);
                store4Along(plane, baseQ + stepAcross, stepAlong, q1n, scratch);
            }
        }
        return true;
    }

    public static boolean dequant(short[] coeffs, int n, int combined, int shift) {
        if (!gSimd || shift < 0 || combined > 65536 || n < 8) return false;
        int addVal = shift > 0 ? (1 << (shift - 1)) : 0;
        IntVector c = IntVector.broadcast(I32_4, combined);
        IntVector add = IntVector.broadcast(I32_4, addVal);
        int[] buf = new int[4];
        int i = 0;
        for (; i + 4 <= n; i += 4) {
            if ((coeffs[i] | coeffs[i + 1] | coeffs[i + 2] | coeffs[i + 3]) == 0) continue;
            buf[0] = coeffs[i];
            buf[1] = coeffs[i + 1];
            buf[2] = coeffs[i + 2];
            buf[3] = coeffs[i + 3];
            IntVector a = IntVector.fromArray(I32_4, buf, 0);
            a = a.mul(c).add(add).lanewise(jdk.incubator.vector.VectorOperators.ASHR, shift)
                    .max(-32768).min(32767);
            a.intoArray(buf, 0);
            coeffs[i] = (short) buf[0];
            coeffs[i + 1] = (short) buf[1];
            coeffs[i + 2] = (short) buf[2];
            coeffs[i + 3] = (short) buf[3];
        }
        for (; i < n; i++) {
            if (coeffs[i] == 0) continue;
            int v = ((int) coeffs[i] * combined + addVal) >> shift;
            if (v < -32768) v = -32768;
            if (v > 32767) v = 32767;
            coeffs[i] = (short) v;
        }
        return true;
    }

    public static boolean intraAngRow(short[] dst, int dstOff, int[] ref, int refOff,
                                      int n, int a, int b, int maxVal) {
        if (!gSimd || n < 4) return false;
        IntVector va = IntVector.broadcast(I32_4, a);
        IntVector vb = IntVector.broadcast(I32_4, b);
        IntVector round = IntVector.broadcast(I32_4, 16);
        int[] t = new int[4];
        int i = 0;
        for (; i + 4 <= n; i += 4) {
            IntVector r0 = IntVector.fromArray(I32_4, ref, refOff + i);
            IntVector r1 = IntVector.fromArray(I32_4, ref, refOff + i + 1);
            IntVector pred = va.mul(r0).add(vb.mul(r1)).add(round)
                    .lanewise(jdk.incubator.vector.VectorOperators.ASHR, 5)
                    .max(0).min(maxVal);
            pred.intoArray(t, 0);
            dst[dstOff + i] = (short) t[0];
            dst[dstOff + i + 1] = (short) t[1];
            dst[dstOff + i + 2] = (short) t[2];
            dst[dstOff + i + 3] = (short) t[3];
        }
        for (; i < n; i++) {
            int pred = (a * ref[refOff + i] + b * ref[refOff + i + 1] + 16) >> 5;
            if (pred < 0) pred = 0;
            if (pred > maxVal) pred = maxVal;
            dst[dstOff + i] = (short) pred;
        }
        return true;
    }

    public static boolean u16ToI32Avail(short[] src, int srcOff, int[] border, int borderOff,
                                        boolean[] avail, int availOff, int n) {
        if (!gSimd || n < 4) return false;
        int i = 0;
        int[] t = new int[4];
        for (; i + 4 <= n; i += 4) {
            t[0] = src[srcOff + i] & 0xFFFF;
            t[1] = src[srcOff + i + 1] & 0xFFFF;
            t[2] = src[srcOff + i + 2] & 0xFFFF;
            t[3] = src[srcOff + i + 3] & 0xFFFF;
            IntVector v = IntVector.fromArray(I32_4, t, 0);
            v.intoArray(border, borderOff + i);
            avail[availOff + i] = avail[availOff + i + 1] = avail[availOff + i + 2] = avail[availOff + i + 3] = true;
        }
        for (; i < n; i++) {
            border[borderOff + i] = src[srcOff + i] & 0xFFFF;
            avail[availOff + i] = true;
        }
        return true;
    }

    public static boolean borderTopExt(short[] src, int srcOff, int[] border, int borderOff,
                                       boolean[] avail, int availOff, int n) {
        if (!gSimd || n < 4) return false;
        for (int i = 0; i < n; i++) {
            int s = src[srcOff + i] & 0xFFFF;
            if (s != Heic.UNINIT_SAMPLE) {
                border[borderOff + i] = s;
                avail[availOff + i] = true;
            }
        }
        return true;
    }

    public static boolean intraAngRowVar(short[] dst, int dstOff, int[] ref, int n,
                                         int rowBase, int angle, int maxVal) {
        if (!gSimd || n < 4) return false;
        int px = 0;
        int[] pred4 = new int[4];
        for (; px + 4 <= n; px += 4) {
            for (int k = 0; k < 4; k++) {
                int p = px + k;
                int iIdx = ((p + 1) * angle) >> 5;
                int iFact = ((p + 1) * angle) & 31;
                int idx = rowBase + iIdx;
                int pred;
                if (iFact != 0) {
                    pred = ((32 - iFact) * ref[idx] + iFact * ref[idx + 1] + 16) >> 5;
                } else {
                    pred = ref[idx];
                }
                pred4[k] = pred;
            }
            IntVector p = IntVector.fromArray(I32_4, pred4, 0).max(0).min(maxVal);
            p.intoArray(pred4, 0);
            dst[dstOff + px] = (short) pred4[0];
            dst[dstOff + px + 1] = (short) pred4[1];
            dst[dstOff + px + 2] = (short) pred4[2];
            dst[dstOff + px + 3] = (short) pred4[3];
        }
        for (; px < n; px++) {
            int iIdx = ((px + 1) * angle) >> 5;
            int iFact = ((px + 1) * angle) & 31;
            int idx = rowBase + iIdx;
            int pred;
            if (iFact != 0) {
                pred = ((32 - iFact) * ref[idx] + iFact * ref[idx + 1] + 16) >> 5;
            } else {
                pred = ref[idx];
            }
            if (pred < 0) pred = 0;
            if (pred > maxVal) pred = maxVal;
            dst[dstOff + px] = (short) pred;
        }
        return true;
    }

    private static IntVector isign4(IntVector a) {
        VectorMask<Integer> gt = a.compare(VectorOperators.GT, 0);
        VectorMask<Integer> lt = a.compare(VectorOperators.LT, 0);
        IntVector res = IntVector.zero(I32_4);
        res = res.blend(1, gt);
        res = res.blend(-1, lt);
        return res;
    }

    public static boolean saoBandRow(short[] row, int rowOff, int x0, int x1, int bandShift,
                                     short[] bandTable, int maxVal) {
        if (!gSimd || x1 - x0 < 8) return false;
        for (int x = x0; x < x1; x++) {
            int sample = row[rowOff + x] & 0xFFFF;
            if (sample > maxVal) sample = maxVal;
            int band = sample >> bandShift;
            int offset = bandTable[band & 31];
            if (offset != 0) {
                int v = sample + offset;
                if (v < 0) v = 0;
                else if (v > maxVal) v = maxVal;
                row[rowOff + x] = (short) v;
            }
        }
        return true;
    }

    public static boolean saoEdgeHRow(short[] srow, int srowOff, short[] drow, int drowOff,
                                      int x0, int x1, int[] offsetTable, int maxVal) {
        if (!gSimd || x1 - x0 < 4) return false;
        int x = x0;
        int[] sArr = new int[4], n0Arr = new int[4], n1Arr = new int[4];
        int[] ei = new int[4];
        for (; x + 4 <= x1; x += 4) {
            for (int k = 0; k < 4; k++) {
                sArr[k] = srow[srowOff + x + k] & 0xFFFF;
                n0Arr[k] = srow[srowOff + x + k - 1] & 0xFFFF;
                n1Arr[k] = srow[srowOff + x + k + 1] & 0xFFFF;
            }
            IntVector s = IntVector.fromArray(I32_4, sArr, 0);
            IntVector n0 = IntVector.fromArray(I32_4, n0Arr, 0);
            IntVector n1 = IntVector.fromArray(I32_4, n1Arr, 0);
            IntVector e = IntVector.broadcast(I32_4, 2)
                    .add(isign4(s.sub(n0))).add(isign4(s.sub(n1)));
            e.intoArray(ei, 0);
            for (int k = 0; k < 4; k++) {
                int off = offsetTable[ei[k]];
                if (off != 0) {
                    int v = sArr[k] + off;
                    if (v < 0) v = 0;
                    else if (v > maxVal) v = maxVal;
                    drow[drowOff + x + k] = (short) v;
                }
            }
        }
        for (; x < x1; x++) {
            int sample = srow[srowOff + x] & 0xFFFF;
            int prev = srow[srowOff + x - 1] & 0xFFFF;
            int next = srow[srowOff + x + 1] & 0xFFFF;
            int edgeIdx = 2 + Integer.compare(sample, prev) + Integer.compare(sample, next);
            int off = offsetTable[edgeIdx];
            if (off != 0) {
                int v = sample + off;
                if (v < 0) v = 0;
                else if (v > maxVal) v = maxVal;
                drow[drowOff + x] = (short) v;
            }
        }
        return true;
    }

    public static boolean saoEdgeVRow(short[] src, short[] dst, int stride, int y,
                                      int x0, int x1, int[] offsetTable, int maxVal) {
        if (!gSimd || x1 - x0 < 4) return false;
        int srowOff = y * stride;
        int upOff = (y - 1) * stride;
        int dnOff = (y + 1) * stride;
        int drowOff = y * stride;
        int x = x0;
        int[] sArr = new int[4], n0Arr = new int[4], n1Arr = new int[4];
        int[] ei = new int[4];
        for (; x + 4 <= x1; x += 4) {
            for (int k = 0; k < 4; k++) {
                sArr[k] = src[srowOff + x + k] & 0xFFFF;
                n0Arr[k] = src[upOff + x + k] & 0xFFFF;
                n1Arr[k] = src[dnOff + x + k] & 0xFFFF;
            }
            IntVector s = IntVector.fromArray(I32_4, sArr, 0);
            IntVector n0 = IntVector.fromArray(I32_4, n0Arr, 0);
            IntVector n1 = IntVector.fromArray(I32_4, n1Arr, 0);
            IntVector e = IntVector.broadcast(I32_4, 2)
                    .add(isign4(s.sub(n0))).add(isign4(s.sub(n1)));
            e.intoArray(ei, 0);
            for (int k = 0; k < 4; k++) {
                int off = offsetTable[ei[k]];
                if (off != 0) {
                    int v = sArr[k] + off;
                    if (v < 0) v = 0;
                    else if (v > maxVal) v = maxVal;
                    dst[drowOff + x + k] = (short) v;
                }
            }
        }
        for (; x < x1; x++) {
            int sample = src[srowOff + x] & 0xFFFF;
            int up = src[upOff + x] & 0xFFFF;
            int dn = src[dnOff + x] & 0xFFFF;
            int edgeIdx = 2 + Integer.compare(sample, up) + Integer.compare(sample, dn);
            int off = offsetTable[edgeIdx];
            if (off != 0) {
                int v = sample + off;
                if (v < 0) v = 0;
                else if (v > maxVal) v = maxVal;
                dst[drowOff + x] = (short) v;
            }
        }
        return true;
    }
}
