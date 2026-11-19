/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec.dav1d;

import static vavi.image.heicdec.dav1d.Dav1dHeaders.*;


/**
 * Dav1dWarpMv — Port of dav1d warpmv.h and warpmv.c.
 */
public final class Dav1dWarpMv {

    private Dav1dWarpMv() {}

    private static final int[] div_lut = {
        16384, 16320, 16257, 16194, 16132, 16070, 16009, 15948, 15888, 15828, 15768,
        15709, 15650, 15592, 15534, 15477, 15420, 15364, 15308, 15252, 15197, 15142,
        15087, 15033, 14980, 14926, 14873, 14821, 14769, 14717, 14665, 14614, 14564,
        14513, 14463, 14413, 14364, 14315, 14266, 14218, 14170, 14122, 14075, 14028,
        13981, 13935, 13888, 13843, 13797, 13752, 13707, 13662, 13618, 13574, 13530,
        13487, 13443, 13400, 13358, 13315, 13273, 13231, 13190, 13148, 13107, 13066,
        13026, 12985, 12945, 12906, 12866, 12827, 12788, 12749, 12710, 12672, 12633,
        12596, 12558, 12520, 12483, 12446, 12409, 12373, 12336, 12300, 12264, 12228,
        12193, 12157, 12122, 12087, 12053, 12018, 11984, 11950, 11916, 11882, 11848,
        11815, 11782, 11749, 11716, 11683, 11651, 11619, 11586, 11555, 11523, 11491,
        11460, 11429, 11398, 11367, 11336, 11305, 11275, 11245, 11215, 11185, 11155,
        11125, 11096, 11067, 11038, 11009, 10980, 10951, 10923, 10894, 10866, 10838,
        10810, 10782, 10755, 10727, 10700, 10673, 10645, 10618, 10592, 10565, 10538,
        10512, 10486, 10460, 10434, 10408, 10382, 10356, 10331, 10305, 10280, 10255,
        10230, 10205, 10180, 10156, 10131, 10107, 10082, 10058, 10034, 10010,  9986,
         9963,  9939,  9916,  9892,  9869,  9846,  9823,  9800,  9777,  9754,  9732,
         9709,  9687,  9664,  9642,  9620,  9598,  9576,  9554,  9533,  9511,  9489,
         9468,  9447,  9425,  9404,  9383,  9362,  9341,  9321,  9300,  9279,  9259,
         9239,  9218,  9198,  9178,  9158,  9138,  9118,  9098,  9079,  9059,  9039,
         9020,  9001,  8981,  8962,  8943,  8924,  8905,  8886,  8867,  8849,  8830,
         8812,  8793,  8775,  8756,  8738,  8720,  8702,  8684,  8666,  8648,  8630,
         8613,  8595,  8577,  8560,  8542,  8525,  8508,  8490,  8473,  8456,  8439,
         8422,  8405,  8389,  8372,  8355,  8339,  8322,  8306,  8289,  8273,  8257,
         8240,  8224,  8208,  8192,
    };

    private static int iclip_wmp(int v) {
        int cv = iclip(v, Short.MIN_VALUE, Short.MAX_VALUE);
        return apply_sign((Math.abs(cv) + 32) >> 6, cv) * (1 << 6);
    }

    private static int resolve_divisor_32(int d, int[] shiftOut) {
        int shift = ulog2(d);
        int e = d - (1 << shift);
        int f = shift > 8 ? (e + (1 << (shift - 9))) >> (shift - 8) : e << (8 - shift);
        shiftOut[0] = shift + 14;
        return div_lut[f];
    }

    public static int dav1d_get_shear_params(Dav1dWarpedMotionParams wm) {
        int[] mat = wm.matrix;
        if (mat[2] <= 0) return 1;

        wm.setAlpha(iclip_wmp(mat[2] - 0x10000));
        wm.setBeta(iclip_wmp(mat[3]));

        int[] shiftArr = new int[1];
        int y = apply_sign(resolve_divisor_32(Math.abs(mat[2]), shiftArr), mat[2]);
        int shift = shiftArr[0];
        long v1 = ((long) mat[4] * 0x10000L) * y;
        int rnd = (1 << shift) >> 1;
        wm.setGamma(iclip_wmp(apply_sign64((int) ((Math.abs(v1) + rnd) >> shift), v1)));
        long v2 = ((long) mat[3] * mat[4]) * y;
        wm.setDelta(iclip_wmp(mat[5] - apply_sign64((int) ((Math.abs(v2) + rnd) >> shift), v2) - 0x10000));

        return (4 * Math.abs(wm.alpha()) + 7 * Math.abs(wm.beta()) >= 0x10000 ||
                4 * Math.abs(wm.gamma()) + 4 * Math.abs(wm.delta()) >= 0x10000) ? 1 : 0;
    }

    private static int resolve_divisor_64(long d, int[] shiftOut) {
        int shift = u64log2(d);
        long e = d - (1L << shift);
        int f = (int) (shift > 8 ? (e + (1L << (shift - 9))) >> (shift - 8) : e << (8 - shift));
        shiftOut[0] = shift + 14;
        return div_lut[f];
    }

    private static int get_mult_shift_ndiag(long px, int idet, int shift) {
        long v1 = px * idet;
        int v2 = apply_sign64((int) ((Math.abs(v1) + ((1L << shift) >> 1)) >> shift), v1);
        return iclip(v2, -0x1fff, 0x1fff);
    }

    private static int get_mult_shift_diag(long px, int idet, int shift) {
        long v1 = px * idet;
        int v2 = apply_sign64((int) ((Math.abs(v1) + ((1L << shift) >> 1)) >> shift), v1);
        return iclip(v2, 0xe001, 0x11fff);
    }

    public static void dav1d_set_affine_mv2d(int bw4, int bh4, Mv mv, Dav1dWarpedMotionParams wm, int bx4, int by4) {
        int[] mat = wm.matrix;
        int rsuy = 2 * bh4 - 1;
        int rsux = 2 * bw4 - 1;
        int isuy = by4 * 4 + rsuy;
        int isux = bx4 * 4 + rsux;

        mat[0] = iclip(mv.x * 0x2000 - (isux * (mat[2] - 0x10000) + isuy * mat[3]), -0x800000, 0x7fffff);
        mat[1] = iclip(mv.y * 0x2000 - (isux * mat[4] + isuy * (mat[5] - 0x10000)), -0x800000, 0x7fffff);
    }

    public static int dav1d_find_affine_int(int[][][] pts, int np, int bw4, int bh4, Mv mv,
                                            Dav1dWarpedMotionParams wm, int bx4, int by4) {
        int[] mat = wm.matrix;
        int a00 = 0, a01 = 0, a11 = 0;
        int bx0 = 0, bx1 = 0, by0 = 0, by1 = 0;
        int rsuy = 2 * bh4 - 1;
        int rsux = 2 * bw4 - 1;
        int suy = rsuy * 8;
        int sux = rsux * 8;
        int duy = suy + mv.y;
        int dux = sux + mv.x;
        int isuy = by4 * 4 + rsuy;
        int isux = bx4 * 4 + rsux;

        for (int i = 0; i < np; i++) {
            int dx = pts[i][1][0] - dux;
            int dy = pts[i][1][1] - duy;
            int sx = pts[i][0][0] - sux;
            int sy = pts[i][0][1] - suy;
            if (Math.abs(sx - dx) < 256 && Math.abs(sy - dy) < 256) {
                a00 += ((sx * sx) >> 2) + sx * 2 + 8;
                a01 += ((sx * sy) >> 2) + sx + sy + 4;
                a11 += ((sy * sy) >> 2) + sy * 2 + 8;
                bx0 += ((sx * dx) >> 2) + sx + dx + 8;
                bx1 += ((sy * dx) >> 2) + sy + dx + 4;
                by0 += ((sx * dy) >> 2) + sx + dy + 4;
                by1 += ((sy * dy) >> 2) + sy + dy + 8;
            }
        }

        long det = (long) a00 * a11 - (long) a01 * a01;
        if (det == 0) return 1;
        int[] shiftArr = new int[1];
        int idet = apply_sign64(resolve_divisor_64(Math.abs(det), shiftArr), det);
        int shift = shiftArr[0] - 16;
        if (shift < 0) {
            idet <<= -shift;
            shift = 0;
        }

        mat[2] = get_mult_shift_diag((long) a11 * bx0 - (long) a01 * bx1, idet, shift);
        mat[3] = get_mult_shift_ndiag((long) a00 * bx1 - (long) a01 * bx0, idet, shift);
        mat[4] = get_mult_shift_ndiag((long) a11 * by0 - (long) a01 * by1, idet, shift);
        mat[5] = get_mult_shift_diag((long) a00 * by1 - (long) a01 * by0, idet, shift);

        mat[0] = iclip(mv.x * 0x2000 - (isux * (mat[2] - 0x10000) + isuy * mat[3]), -0x800000, 0x7fffff);
        mat[1] = iclip(mv.y * 0x2000 - (isux * mat[4] + isuy * (mat[5] - 0x10000)), -0x800000, 0x7fffff);

        return 0;
    }
}
