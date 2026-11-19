/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec.dav1d;

import static vavi.image.heicdec.dav1d.Dav1dHeaders.*;


/**
 * Dav1dCdef — Port of dav1d cdef.h and cdef_tmpl.c.
 */
public final class Dav1dCdef {

    private Dav1dCdef() {}

    public static final int CDEF_HAVE_LEFT = 1 << 0;
    public static final int CDEF_HAVE_RIGHT = 1 << 1;
    public static final int CDEF_HAVE_TOP = 1 << 2;
    public static final int CDEF_HAVE_BOTTOM = 1 << 3;

    private static int constrain(int diff, int threshold, int shift) {
        int adiff = Math.abs(diff);
        return apply_sign(imin(adiff, imax(0, threshold - (adiff >> shift))), diff);
    }

    private static void fill(short[] tmp, int tmpOff, int stride, int w, int h) {
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                tmp[tmpOff + x] = Short.MIN_VALUE;
            }
            tmpOff += stride;
        }
    }

    private static void padding(short[] tmp, int tmpOff, int tmp_stride,
                                short[] src, int srcOff, int src_stride,
                                short[][] left, int leftOff,
                                short[] top, int topOff,
                                short[] bottom, int bottomOff,
                                int w, int h, int edges) {
        int x_start = -2, x_end = w + 2, y_start = -2, y_end = h + 2;
        if ((edges & CDEF_HAVE_TOP) == 0) {
            fill(tmp, tmpOff - 2 - 2 * tmp_stride, tmp_stride, w + 4, 2);
            y_start = 0;
        }
        if ((edges & CDEF_HAVE_BOTTOM) == 0) {
            fill(tmp, tmpOff + h * tmp_stride - 2, tmp_stride, w + 4, 2);
            y_end -= 2;
        }
        if ((edges & CDEF_HAVE_LEFT) == 0) {
            fill(tmp, tmpOff + y_start * tmp_stride - 2, tmp_stride, 2, y_end - y_start);
            x_start = 0;
        }
        if ((edges & CDEF_HAVE_RIGHT) == 0) {
            fill(tmp, tmpOff + y_start * tmp_stride + w, tmp_stride, 2, y_end - y_start);
            x_end -= 2;
        }

        for (int y = y_start; y < 0; y++) {
            for (int x = x_start; x < x_end; x++) {
                tmp[tmpOff + x + y * tmp_stride] = top[topOff + x];
            }
            topOff += src_stride;
        }
        for (int y = 0; y < h; y++) {
            for (int x = x_start; x < 0; x++) {
                tmp[tmpOff + x + y * tmp_stride] = left[leftOff + y][2 + x];
            }
        }
        int curTmp = tmpOff;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < x_end; x++) {
                tmp[curTmp + x] = src[srcOff + x];
            }
            srcOff += src_stride;
            curTmp += tmp_stride;
        }
        for (int y = h; y < y_end; y++) {
            for (int x = x_start; x < x_end; x++) {
                tmp[curTmp + x] = bottom[bottomOff + x];
            }
            bottomOff += src_stride;
            curTmp += tmp_stride;
        }
    }

    public static void cdef_filter_block(int fbIdx, short[] dst, int dstOff, int dst_stride,
                                         short[][] left, int leftOff,
                                         short[] top, int topOff,
                                         short[] bottom, int bottomOff,
                                         int pri_strength, int sec_strength,
                                         int dir, int damping, int edges, int bitdepth_max) {
        int w = fbIdx == 0 ? 8 : 4;
        int h = fbIdx == 2 ? 4 : 8;
        cdef_filter_block_c(dst, dstOff, dst_stride, left, leftOff, top, topOff, bottom, bottomOff,
                pri_strength, sec_strength, dir, damping, w, h, edges, bitdepth_max);
    }

    private static void cdef_filter_block_c(short[] dst, int dstOff, int dst_stride,
                                            short[][] left, int leftOff,
                                            short[] top, int topOff,
                                            short[] bottom, int bottomOff,
                                            int pri_strength, int sec_strength,
                                            int dir, int damping, int w, int h,
                                            int edges, int bitdepth_max) {
        int tmp_stride = 12;
        short[] tmp = new short[144];
        int tmpOff = 2 * tmp_stride + 2;

        padding(tmp, tmpOff, tmp_stride, dst, dstOff, dst_stride, left, leftOff, top, topOff, bottom, bottomOff, w, h, edges);

        int[][] dirs = Dav1dTables.dav1d_cdef_directions;
        if (pri_strength != 0) {
            int bitdepth_min_8 = bitdepth_from_max(bitdepth_max) - 8;
            int pri_tap = 4 - ((pri_strength >> bitdepth_min_8) & 1);
            int pri_shift = imax(0, damping - ulog2(pri_strength));
            if (sec_strength != 0) {
                int sec_shift = damping - ulog2(sec_strength);
                do {
                    for (int x = 0; x < w; x++) {
                        int px = dst[dstOff + x] & 0xFFFF;
                        int sum = 0;
                        int max = px, min = px;
                        int pri_tap_k = pri_tap;
                        for (int k = 0; k < 2; k++) {
                            int off1 = dirs[dir + 2][k];
                            int p0 = tmp[tmpOff + x + off1];
                            int p1 = tmp[tmpOff + x - off1];
                            sum += pri_tap_k * constrain(p0 - px, pri_strength, pri_shift);
                            sum += pri_tap_k * constrain(p1 - px, pri_strength, pri_shift);
                            pri_tap_k = (pri_tap_k & 3) | 2;
                            min = umin(p0, min);
                            max = imax(p0, max);
                            min = umin(p1, min);
                            max = imax(p1, max);
                            int off2 = dirs[dir + 4][k];
                            int off3 = dirs[dir][k];
                            int s0 = tmp[tmpOff + x + off2];
                            int s1 = tmp[tmpOff + x - off2];
                            int s2 = tmp[tmpOff + x + off3];
                            int s3 = tmp[tmpOff + x - off3];
                            int sec_tap = 2 - k;
                            sum += sec_tap * constrain(s0 - px, sec_strength, sec_shift);
                            sum += sec_tap * constrain(s1 - px, sec_strength, sec_shift);
                            sum += sec_tap * constrain(s2 - px, sec_strength, sec_shift);
                            sum += sec_tap * constrain(s3 - px, sec_strength, sec_shift);
                            min = umin(s0, min);
                            max = imax(s0, max);
                            min = umin(s1, min);
                            max = imax(s1, max);
                            min = umin(s2, min);
                            max = imax(s2, max);
                            min = umin(s3, min);
                            max = imax(s3, max);
                        }
                        dst[dstOff + x] = (short) iclip(px + ((sum - (sum < 0 ? 1 : 0) + 8) >> 4), min, max);
                    }
                    dstOff += dst_stride;
                    tmpOff += tmp_stride;
                } while (--h != 0);
            } else {
                do {
                    for (int x = 0; x < w; x++) {
                        int px = dst[dstOff + x] & 0xFFFF;
                        int sum = 0;
                        int pri_tap_k = pri_tap;
                        for (int k = 0; k < 2; k++) {
                            int off = dirs[dir + 2][k];
                            int p0 = tmp[tmpOff + x + off];
                            int p1 = tmp[tmpOff + x - off];
                            sum += pri_tap_k * constrain(p0 - px, pri_strength, pri_shift);
                            sum += pri_tap_k * constrain(p1 - px, pri_strength, pri_shift);
                            pri_tap_k = (pri_tap_k & 3) | 2;
                        }
                        dst[dstOff + x] = (short) (px + ((sum - (sum < 0 ? 1 : 0) + 8) >> 4));
                    }
                    dstOff += dst_stride;
                    tmpOff += tmp_stride;
                } while (--h != 0);
            }
        } else {
            int sec_shift = damping - ulog2(sec_strength);
            do {
                for (int x = 0; x < w; x++) {
                    int px = dst[dstOff + x] & 0xFFFF;
                    int sum = 0;
                    for (int k = 0; k < 2; k++) {
                        int off1 = dirs[dir + 4][k];
                        int off2 = dirs[dir][k];
                        int s0 = tmp[tmpOff + x + off1];
                        int s1 = tmp[tmpOff + x - off1];
                        int s2 = tmp[tmpOff + x + off2];
                        int s3 = tmp[tmpOff + x - off2];
                        int sec_tap = 2 - k;
                        sum += sec_tap * constrain(s0 - px, sec_strength, sec_shift);
                        sum += sec_tap * constrain(s1 - px, sec_strength, sec_shift);
                        sum += sec_tap * constrain(s2 - px, sec_strength, sec_shift);
                        sum += sec_tap * constrain(s3 - px, sec_strength, sec_shift);
                    }
                    dst[dstOff + x] = (short) (px + ((sum - (sum < 0 ? 1 : 0) + 8) >> 4));
                }
                dstOff += dst_stride;
                tmpOff += tmp_stride;
            } while (--h != 0);
        }
    }

    private static final int[] DIV_TABLE = { 840, 420, 280, 210, 168, 140, 120 };

    public static int cdef_find_dir(short[] img, int imgOff, int stride, int[] varOut, int bitdepth_max) {
        int bitdepth_min_8 = bitdepth_from_max(bitdepth_max) - 8;
        int[][] partial_sum_hv = new int[2][8];
        int[][] partial_sum_diag = new int[2][15];
        int[][] partial_sum_alt = new int[4][11];

        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                int px = ((img[imgOff + x] & 0xFFFF) >> bitdepth_min_8) - 128;
                partial_sum_diag[0][y + x] += px;
                partial_sum_alt[0][y + (x >> 1)] += px;
                partial_sum_hv[0][y] += px;
                partial_sum_alt[1][3 + y - (x >> 1)] += px;
                partial_sum_diag[1][7 + y - x] += px;
                partial_sum_alt[2][3 - (y >> 1) + x] += px;
                partial_sum_hv[1][x] += px;
                partial_sum_alt[3][(y >> 1) + x] += px;
            }
            imgOff += stride;
        }

        int[] cost = new int[8];
        for (int n = 0; n < 8; n++) {
            cost[2] += partial_sum_hv[0][n] * partial_sum_hv[0][n];
            cost[6] += partial_sum_hv[1][n] * partial_sum_hv[1][n];
        }
        cost[2] *= 105;
        cost[6] *= 105;

        for (int n = 0; n < 7; n++) {
            int d = DIV_TABLE[n];
            cost[0] += (partial_sum_diag[0][n] * partial_sum_diag[0][n] +
                        partial_sum_diag[0][14 - n] * partial_sum_diag[0][14 - n]) * d;
            cost[4] += (partial_sum_diag[1][n] * partial_sum_diag[1][n] +
                        partial_sum_diag[1][14 - n] * partial_sum_diag[1][14 - n]) * d;
        }
        cost[0] += partial_sum_diag[0][7] * partial_sum_diag[0][7] * 105;
        cost[4] += partial_sum_diag[1][7] * partial_sum_diag[1][7] * 105;

        for (int n = 0; n < 4; n++) {
            int c = 0;
            for (int m = 0; m < 5; m++)
                c += partial_sum_alt[n][3 + m] * partial_sum_alt[n][3 + m];
            c *= 105;
            for (int m = 0; m < 3; m++) {
                int d = DIV_TABLE[2 * m + 1];
                c += (partial_sum_alt[n][m] * partial_sum_alt[n][m] +
                      partial_sum_alt[n][10 - m] * partial_sum_alt[n][10 - m]) * d;
            }
            cost[n * 2 + 1] = c;
        }

        int best_dir = 0;
        int best_cost = cost[0];
        for (int n = 1; n < 8; n++) {
            if (Integer.compareUnsigned(cost[n], best_cost) > 0) {
                best_cost = cost[n];
                best_dir = n;
            }
        }

        varOut[0] = (best_cost - cost[best_dir ^ 4]) >>> 10;
        return best_dir;
    }
}
