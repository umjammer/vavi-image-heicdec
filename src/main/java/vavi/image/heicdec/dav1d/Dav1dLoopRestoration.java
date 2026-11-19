/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec.dav1d;

import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;

import static vavi.image.heicdec.dav1d.Dav1dHeaders.*;


/**
 * Dav1dLoopRestoration — Port of dav1d looprestoration.h and looprestoration_tmpl.c.
 * Unified 8/10/12-bit implementation using Java Vector API ({@link IntVector}) in hot loops.
 */
public final class Dav1dLoopRestoration {

    private Dav1dLoopRestoration() {}

    // 256 * 1.5 + 3 + 3 = 390
    private static final int REST_UNIT_STRIDE = 390;
    private static final int FILTER_OUT_STRIDE = 384;
    private static final int BUF_STRIDE = 384 + 16;

    private static final VectorSpecies<Integer> I_SPECIES = IntVector.SPECIES_PREFERRED;
    private static final int I_LEN = I_SPECIES.length();

    // ---- Public API ----

    /**
     * Wiener loop restoration filter (tapIdx: 0=7-tap, 1=5-tap).
     */
    public static void wiener(int tapIdx,
                              short[] dst, int dstOff, int dst_stride,
                              short[][] left, int leftOff,
                              short[] lpf, int lpfOff,
                              int w, int h,
                              LooprestorationParams params,
                              int edges, int bitdepth_max) {
        wiener_c(dst, dstOff, dst_stride, left, leftOff, lpf, lpfOff, w, h, params, edges, bitdepth_max);
    }

    /**
     * Self-guided restoration filter (sgrIdx: 0=5x5, 1=3x3, 2=mix).
     */
    public static void sgr(int sgrIdx,
                           short[] dst, int dstOff, int dst_stride,
                           short[][] left, int leftOff,
                           short[] lpf, int lpfOff,
                           int w, int h,
                           LooprestorationParams params,
                           int edges, int bitdepth_max) {
        switch (sgrIdx) {
            case 0 -> sgr_5x5_c(dst, dstOff, dst_stride, left, leftOff, lpf, lpfOff, w, h, params, edges, bitdepth_max);
            case 1 -> sgr_3x3_c(dst, dstOff, dst_stride, left, leftOff, lpf, lpfOff, w, h, params, edges, bitdepth_max);
            case 2 -> sgr_mix_c(dst, dstOff, dst_stride, left, leftOff, lpf, lpfOff, w, h, params, edges, bitdepth_max);
            default -> throw new IllegalArgumentException("Invalid sgrIdx: " + sgrIdx);
        }
    }

    // ---- Wiener filter ----

    private static void wiener_filter_h(int[] dst, short[] leftRow,
                                        short[] src, int srcOff, short[] fh,
                                        int w, int edges, int bitdepth_max,
                                        int[] rowBuf) {
        int bitdepth = bitdepth_from_max(bitdepth_max);
        int round_bits_h = 3 + (bitdepth == 12 ? 2 : 0);
        int rounding_off_h = 1 << (round_bits_h - 1);
        int clip_limit = 1 << (bitdepth + 1 + 7 - round_bits_h);
        int init_sum = 1 << (bitdepth + 6);

        int fh0 = fh[0];
        int fh1 = fh[1];
        int fh2 = fh[2];
        // For BITDEPTH == 8, dav1d adds src[x] * 128 separately in wiener_filter_h
        // because lr_stripe omits +128 from filter[0][3] for 8-bit.
        int fh3 = fh[3] + (bitdepth_max == 255 ? 128 : 0);
        int fh4 = fh[4];
        int fh5 = fh[5];
        int fh6 = fh[6];

        // Pad 3 pixels on left and 3 pixels on right into rowBuf[0 .. w + 5]
        if ((edges & LR_HAVE_LEFT) == 0) {
            int p0 = src[srcOff] & 0xFFFF;
            rowBuf[0] = p0;
            rowBuf[1] = p0;
            rowBuf[2] = p0;
        } else if (leftRow != null) {
            rowBuf[0] = leftRow[1] & 0xFFFF;
            rowBuf[1] = leftRow[2] & 0xFFFF;
            rowBuf[2] = leftRow[3] & 0xFFFF;
        } else {
            rowBuf[0] = src[srcOff - 3] & 0xFFFF;
            rowBuf[1] = src[srcOff - 2] & 0xFFFF;
            rowBuf[2] = src[srcOff - 1] & 0xFFFF;
        }

        for (int x = 0; x < w; x++) {
            rowBuf[3 + x] = src[srcOff + x] & 0xFFFF;
        }

        if ((edges & LR_HAVE_RIGHT) == 0) {
            int pw = src[srcOff + w - 1] & 0xFFFF;
            rowBuf[3 + w] = pw;
            rowBuf[4 + w] = pw;
            rowBuf[5 + w] = pw;
        } else {
            rowBuf[3 + w] = src[srcOff + w] & 0xFFFF;
            rowBuf[4 + w] = src[srcOff + w + 1] & 0xFFFF;
            rowBuf[5 + w] = src[srcOff + w + 2] & 0xFFFF;
        }

        int x = 0;
        int bound = I_SPECIES.loopBound(w);
        IntVector vInit = IntVector.broadcast(I_SPECIES, init_sum + rounding_off_h);
        IntVector vZero = IntVector.zero(I_SPECIES);
        IntVector vClip = IntVector.broadcast(I_SPECIES, clip_limit - 1);
        for (; x < bound; x += I_LEN) {
            IntVector sum = vInit
                    .add(IntVector.fromArray(I_SPECIES, rowBuf, x).mul(fh0))
                    .add(IntVector.fromArray(I_SPECIES, rowBuf, x + 1).mul(fh1))
                    .add(IntVector.fromArray(I_SPECIES, rowBuf, x + 2).mul(fh2))
                    .add(IntVector.fromArray(I_SPECIES, rowBuf, x + 3).mul(fh3))
                    .add(IntVector.fromArray(I_SPECIES, rowBuf, x + 4).mul(fh4))
                    .add(IntVector.fromArray(I_SPECIES, rowBuf, x + 5).mul(fh5))
                    .add(IntVector.fromArray(I_SPECIES, rowBuf, x + 6).mul(fh6));
            sum = sum.lanewise(VectorOperators.ASHR, round_bits_h).max(vZero).min(vClip);
            sum.intoArray(dst, x);
        }
        for (; x < w; x++) {
            int sum = init_sum
                    + rowBuf[x] * fh0
                    + rowBuf[x + 1] * fh1
                    + rowBuf[x + 2] * fh2
                    + rowBuf[x + 3] * fh3
                    + rowBuf[x + 4] * fh4
                    + rowBuf[x + 5] * fh5
                    + rowBuf[x + 6] * fh6;
            dst[x] = iclip((sum + rounding_off_h) >> round_bits_h, 0, clip_limit - 1);
        }
    }

    private static void wiener_filter_v_core(short[] p, int pOff,
                                             int[] r0, int[] r1, int[] r2,
                                             int[] r3, int[] r4, int[] r5, int[] r6,
                                             short[] fv, int w, int bitdepth_max,
                                             int[] outBuf) {
        int bitdepth = bitdepth_from_max(bitdepth_max);
        int round_bits_v = 11 - (bitdepth == 12 ? 2 : 0);
        int rounding_off_v = 1 << (round_bits_v - 1);
        int round_offset = 1 << (bitdepth + (round_bits_v - 1));

        int fv0 = fv[0], fv1 = fv[1], fv2 = fv[2], fv3 = fv[3], fv4 = fv[4], fv5 = fv[5], fv6 = fv[6];

        int i = 0;
        int bound = I_SPECIES.loopBound(w);
        IntVector vInit = IntVector.broadcast(I_SPECIES, -round_offset + rounding_off_v);
        IntVector vZero = IntVector.zero(I_SPECIES);
        IntVector vMax = IntVector.broadcast(I_SPECIES, bitdepth_max);
        for (; i < bound; i += I_LEN) {
            IntVector sum = vInit
                    .add(IntVector.fromArray(I_SPECIES, r0, i).mul(fv0))
                    .add(IntVector.fromArray(I_SPECIES, r1, i).mul(fv1))
                    .add(IntVector.fromArray(I_SPECIES, r2, i).mul(fv2))
                    .add(IntVector.fromArray(I_SPECIES, r3, i).mul(fv3))
                    .add(IntVector.fromArray(I_SPECIES, r4, i).mul(fv4))
                    .add(IntVector.fromArray(I_SPECIES, r5, i).mul(fv5))
                    .add(IntVector.fromArray(I_SPECIES, r6, i).mul(fv6));
            sum = sum.lanewise(VectorOperators.ASHR, round_bits_v).max(vZero).min(vMax);
            sum.intoArray(outBuf, i);
        }
        for (int k = 0; k < bound; k++) {
            p[pOff + k] = (short) outBuf[k];
        }
        for (; i < w; i++) {
            int sum = -round_offset
                    + r0[i] * fv0 + r1[i] * fv1 + r2[i] * fv2
                    + r3[i] * fv3 + r4[i] * fv4 + r5[i] * fv5 + r6[i] * fv6;
            p[pOff + i] = (short) iclip_pixel((sum + rounding_off_v) >> round_bits_v, bitdepth_max);
        }
    }

    private static void wiener_filter_v(short[] p, int pOff, int[][] ptrs, short[] fv,
                                        int w, int bitdepth_max, int[] outBuf) {
        // Only filter using 6 input rows. The 7th row is assumed to be identical to the 6th.
        wiener_filter_v_core(p, pOff, ptrs[0], ptrs[1], ptrs[2], ptrs[3], ptrs[4], ptrs[5], ptrs[5],
                fv, w, bitdepth_max, outBuf);

        // Shift the pointers, but only update the first 5; the 6th pointer is kept as it was.
        for (int i = 0; i < 5; i++)
            ptrs[i] = ptrs[i + 1];
    }

    private static void wiener_filter_hv(short[] p, int pOff, int[][] ptrs, short[] leftRow,
                                         short[] src, int srcOff, short[][] filter,
                                         int w, int edges, int bitdepth_max,
                                         int[] tmp, int[] rowBuf, int[] outBuf) {
        short[] fh = filter[0];
        short[] fv = filter[1];

        wiener_filter_h(tmp, leftRow, src, srcOff, fh, w, edges, bitdepth_max, rowBuf);

        wiener_filter_v_core(p, pOff, ptrs[0], ptrs[1], ptrs[2], ptrs[3], ptrs[4], ptrs[5], tmp,
                fv, w, bitdepth_max, outBuf);

        System.arraycopy(tmp, 0, ptrs[6], 0, w);

        // Rotate the window of pointers. Shift the 6 pointers downwards one step.
        for (int i = 0; i < 6; i++)
            ptrs[i] = ptrs[i + 1];
        ptrs[6] = ptrs[0];
    }

    private static short[] getLeftRow(short[][] left, int leftOff, int edges) {
        return (left != null && (edges & LR_HAVE_LEFT) != 0) ? left[leftOff] : null;
    }

    private static void wiener_c(short[] p, int pOff, int stride,
                                 short[][] left, int leftOff,
                                 short[] lpf, int lpfOff,
                                 int w, int h,
                                 LooprestorationParams params,
                                 int edges, int bitdepth_max) {
        int[][] rows = new int[6][REST_UNIT_STRIDE];
        int[][] ptrs = new int[7][];
        int[] tmp = new int[REST_UNIT_STRIDE];
        int[] rowBuf = new int[REST_UNIT_STRIDE + 16];
        int[] outBuf = new int[REST_UNIT_STRIDE];

        short[][] filter = params.filter;
        short[] fh = filter[0];
        short[] fv = filter[1];
        int lpfBottomOff = lpfOff + 6 * stride;

        int srcOff = pOff;
        int vTail = 0;

        if ((edges & LR_HAVE_TOP) != 0) {
            ptrs[0] = rows[0];
            ptrs[1] = rows[0];
            ptrs[2] = rows[1];
            ptrs[3] = rows[2];
            ptrs[4] = rows[2];
            ptrs[5] = rows[2];

            wiener_filter_h(rows[0], null, lpf, lpfOff, fh, w, edges, bitdepth_max, rowBuf);
            lpfOff += stride;
            wiener_filter_h(rows[1], null, lpf, lpfOff, fh, w, edges, bitdepth_max, rowBuf);

            wiener_filter_h(rows[2], getLeftRow(left, leftOff, edges), p, srcOff, fh, w, edges, bitdepth_max, rowBuf);
            leftOff++;
            srcOff += stride;

            if (--h <= 0) {
                vTail = 1;
            } else {
                ptrs[4] = ptrs[5] = rows[3];
                wiener_filter_h(rows[3], getLeftRow(left, leftOff, edges), p, srcOff, fh, w, edges, bitdepth_max, rowBuf);
                leftOff++;
                srcOff += stride;

                if (--h <= 0) {
                    vTail = 2;
                } else {
                    ptrs[5] = rows[4];
                    wiener_filter_h(rows[4], getLeftRow(left, leftOff, edges), p, srcOff, fh, w, edges, bitdepth_max, rowBuf);
                    leftOff++;
                    srcOff += stride;

                    if (--h <= 0) {
                        vTail = 3;
                    }
                }
            }
        } else {
            ptrs[0] = rows[0];
            ptrs[1] = rows[0];
            ptrs[2] = rows[0];
            ptrs[3] = rows[0];
            ptrs[4] = rows[0];
            ptrs[5] = rows[0];

            wiener_filter_h(rows[0], getLeftRow(left, leftOff, edges), p, srcOff, fh, w, edges, bitdepth_max, rowBuf);
            leftOff++;
            srcOff += stride;

            if (--h <= 0) {
                vTail = 1;
            } else {
                ptrs[4] = ptrs[5] = rows[1];
                wiener_filter_h(rows[1], getLeftRow(left, leftOff, edges), p, srcOff, fh, w, edges, bitdepth_max, rowBuf);
                leftOff++;
                srcOff += stride;

                if (--h <= 0) {
                    vTail = 2;
                } else {
                    ptrs[5] = rows[2];
                    wiener_filter_h(rows[2], getLeftRow(left, leftOff, edges), p, srcOff, fh, w, edges, bitdepth_max, rowBuf);
                    leftOff++;
                    srcOff += stride;

                    if (--h <= 0) {
                        vTail = 3;
                    } else {
                        ptrs[6] = rows[3];
                        wiener_filter_hv(p, pOff, ptrs, getLeftRow(left, leftOff, edges),
                                p, srcOff, filter, w, edges, bitdepth_max, tmp, rowBuf, outBuf);
                        leftOff++;
                        srcOff += stride;
                        pOff += stride;

                        if (--h <= 0) {
                            vTail = 3;
                        } else {
                            ptrs[6] = rows[4];
                            wiener_filter_hv(p, pOff, ptrs, getLeftRow(left, leftOff, edges),
                                    p, srcOff, filter, w, edges, bitdepth_max, tmp, rowBuf, outBuf);
                            leftOff++;
                            srcOff += stride;
                            pOff += stride;

                            if (--h <= 0) {
                                vTail = 3;
                            }
                        }
                    }
                }
            }
        }

        if (vTail == 0) {
            ptrs[6] = rows[5];
            do {
                wiener_filter_hv(p, pOff, ptrs, getLeftRow(left, leftOff, edges),
                        p, srcOff, filter, w, edges, bitdepth_max, tmp, rowBuf, outBuf);
                leftOff++;
                srcOff += stride;
                pOff += stride;
            } while (--h > 0);

            if ((edges & LR_HAVE_BOTTOM) == 0) {
                vTail = 3;
            } else {
                wiener_filter_hv(p, pOff, ptrs, null, lpf, lpfBottomOff, filter, w, edges, bitdepth_max,
                        tmp, rowBuf, outBuf);
                lpfBottomOff += stride;
                pOff += stride;

                wiener_filter_hv(p, pOff, ptrs, null, lpf, lpfBottomOff, filter, w, edges, bitdepth_max,
                        tmp, rowBuf, outBuf);
                pOff += stride;

                vTail = 1;
            }
        }

        for (int i = 0; i < vTail; i++) {
            wiener_filter_v(p, pOff, ptrs, fv, w, bitdepth_max, outBuf);
            pOff += stride;
        }
    }

    // ---- SGR (Self-Guided Restoration) ----

    private static void rotate(int[][] sumsq_ptrs, int[][] sum_ptrs, int n) {
        int[] tmp32 = sumsq_ptrs[0];
        int[] tmpc = sum_ptrs[0];
        for (int i = 0; i < n - 1; i++) {
            sumsq_ptrs[i] = sumsq_ptrs[i + 1];
            sum_ptrs[i] = sum_ptrs[i + 1];
        }
        sumsq_ptrs[n - 1] = tmp32;
        sum_ptrs[n - 1] = tmpc;
    }

    private static void rotate5_x2(int[][] sumsq_ptrs, int[][] sum_ptrs) {
        int[] sq0 = sumsq_ptrs[0], sq1 = sumsq_ptrs[1];
        int[] s0 = sum_ptrs[0], s1 = sum_ptrs[1];
        sumsq_ptrs[0] = sumsq_ptrs[2];
        sumsq_ptrs[1] = sumsq_ptrs[3];
        sumsq_ptrs[2] = sumsq_ptrs[4];
        sumsq_ptrs[3] = sq0;
        sumsq_ptrs[4] = sq1;
        sum_ptrs[0] = sum_ptrs[2];
        sum_ptrs[1] = sum_ptrs[3];
        sum_ptrs[2] = sum_ptrs[4];
        sum_ptrs[3] = s0;
        sum_ptrs[4] = s1;
    }

    private static void sgr_box3_row_h(int[] sumsq, int[] sum,
                                       short[] leftRow, short[] src, int srcOff,
                                       int w, int edges) {
        int a = (edges & LR_HAVE_LEFT) != 0 ? ((leftRow != null ? leftRow[2] : src[srcOff - 2]) & 0xFFFF) : (src[srcOff] & 0xFFFF);
        int b = (edges & LR_HAVE_LEFT) != 0 ? ((leftRow != null ? leftRow[3] : src[srcOff - 1]) & 0xFFFF) : (src[srcOff] & 0xFFFF);
        boolean haveRight = (edges & LR_HAVE_RIGHT) != 0;
        int rightPad = src[srcOff + w - 1] & 0xFFFF;
        for (int x = -1; x < w + 1; x++) {
            int c = (x + 1 < w || haveRight) ? (src[srcOff + x + 1] & 0xFFFF) : rightPad;
            sum[x + 1] = a + b + c;
            sumsq[x + 1] = a * a + b * b + c * c;
            a = b;
            b = c;
        }
    }

    private static void sgr_box5_row_h(int[] sumsq, int[] sum,
                                       short[] leftRow, short[] src, int srcOff,
                                       int w, int edges) {
        int a = (edges & LR_HAVE_LEFT) != 0 ? ((leftRow != null ? leftRow[1] : src[srcOff - 3]) & 0xFFFF) : (src[srcOff] & 0xFFFF);
        int b = (edges & LR_HAVE_LEFT) != 0 ? ((leftRow != null ? leftRow[2] : src[srcOff - 2]) & 0xFFFF) : (src[srcOff] & 0xFFFF);
        int c = (edges & LR_HAVE_LEFT) != 0 ? ((leftRow != null ? leftRow[3] : src[srcOff - 1]) & 0xFFFF) : (src[srcOff] & 0xFFFF);
        int d = src[srcOff] & 0xFFFF;
        boolean haveRight = (edges & LR_HAVE_RIGHT) != 0;
        int rightPad = src[srcOff + w - 1] & 0xFFFF;
        for (int x = -1; x < w + 1; x++) {
            int e = (x + 2 < w || haveRight) ? (src[srcOff + x + 2] & 0xFFFF) : rightPad;
            sum[x + 1] = a + b + c + d + e;
            sumsq[x + 1] = a * a + b * b + c * c + d * d + e * e;
            a = b;
            b = c;
            c = d;
            d = e;
        }
    }

    private static void sgr_box35_row_h(int[] sumsq3, int[] sum3,
                                        int[] sumsq5, int[] sum5,
                                        short[] leftRow, short[] src, int srcOff,
                                        int w, int edges) {
        sgr_box3_row_h(sumsq3, sum3, leftRow, src, srcOff, w, edges);
        sgr_box5_row_h(sumsq5, sum5, leftRow, src, srcOff, w, edges);
    }

    private static void sgr_box3_row_v(int[][] sumsq, int[][] sum,
                                       int[] sumsq_out, int[] sum_out, int w) {
        int[] sq0 = sumsq[0], sq1 = sumsq[1], sq2 = sumsq[2];
        int[] s0 = sum[0], s1 = sum[1], s2 = sum[2];
        int len = w + 2;
        int x = 0;
        int bound = I_SPECIES.loopBound(len);
        for (; x < bound; x += I_LEN) {
            IntVector.fromArray(I_SPECIES, sq0, x)
                    .add(IntVector.fromArray(I_SPECIES, sq1, x))
                    .add(IntVector.fromArray(I_SPECIES, sq2, x))
                    .intoArray(sumsq_out, x);
            IntVector.fromArray(I_SPECIES, s0, x)
                    .add(IntVector.fromArray(I_SPECIES, s1, x))
                    .add(IntVector.fromArray(I_SPECIES, s2, x))
                    .intoArray(sum_out, x);
        }
        for (; x < len; x++) {
            sumsq_out[x] = sq0[x] + sq1[x] + sq2[x];
            sum_out[x] = s0[x] + s1[x] + s2[x];
        }
    }

    private static void sgr_box5_row_v(int[][] sumsq, int[][] sum,
                                       int[] sumsq_out, int[] sum_out, int w) {
        int[] sq0 = sumsq[0], sq1 = sumsq[1], sq2 = sumsq[2], sq3 = sumsq[3], sq4 = sumsq[4];
        int[] s0 = sum[0], s1 = sum[1], s2 = sum[2], s3 = sum[3], s4 = sum[4];
        int len = w + 2;
        int x = 0;
        int bound = I_SPECIES.loopBound(len);
        for (; x < bound; x += I_LEN) {
            IntVector.fromArray(I_SPECIES, sq0, x)
                    .add(IntVector.fromArray(I_SPECIES, sq1, x))
                    .add(IntVector.fromArray(I_SPECIES, sq2, x))
                    .add(IntVector.fromArray(I_SPECIES, sq3, x))
                    .add(IntVector.fromArray(I_SPECIES, sq4, x))
                    .intoArray(sumsq_out, x);
            IntVector.fromArray(I_SPECIES, s0, x)
                    .add(IntVector.fromArray(I_SPECIES, s1, x))
                    .add(IntVector.fromArray(I_SPECIES, s2, x))
                    .add(IntVector.fromArray(I_SPECIES, s3, x))
                    .add(IntVector.fromArray(I_SPECIES, s4, x))
                    .intoArray(sum_out, x);
        }
        for (; x < len; x++) {
            sumsq_out[x] = sq0[x] + sq1[x] + sq2[x] + sq3[x] + sq4[x];
            sum_out[x] = s0[x] + s1[x] + s2[x] + s3[x] + s4[x];
        }
    }

    private static void sgr_calc_row_ab(int[] AA, int[] BB, int w, int s,
                                        int bitdepth_max, int n, int sgr_one_by_x) {
        int bitdepth_min_8 = bitdepth_from_max(bitdepth_max) - 8;
        int shift_a = 2 * bitdepth_min_8;
        int off_a = (1 << shift_a) >> 1;
        int off_b = (1 << bitdepth_min_8) >> 1;
        int[] x_by_x = Dav1dTables.dav1d_sgr_x_by_x;
        int len = w + 2;
        for (int i = 0; i < len; i++) {
            int a = (AA[i] + off_a) >> shift_a;
            int b = (BB[i] + off_b) >> bitdepth_min_8;

            int p = imax(a * n - b * b, 0);
            int z = (p * s + (1 << 19)) >>> 20;
            int x = x_by_x[umin(z, 255)];

            // This is where we invert A and B, so that B is of size coef.
            // Use unsigned right shift (>>>) to match C's unsigned arithmetic for 12-bit.
            AA[i] = (x * BB[i] * sgr_one_by_x + (1 << 11)) >>> 12;
            BB[i] = x;
        }
    }

    private static void sgr_box3_vert(int[][] sumsq, int[][] sum,
                                      int[] sumsq_out, int[] sum_out,
                                      int w, int s, int bitdepth_max) {
        sgr_box3_row_v(sumsq, sum, sumsq_out, sum_out, w);
        sgr_calc_row_ab(sumsq_out, sum_out, w, s, bitdepth_max, 9, 455);
        rotate(sumsq, sum, 3);
    }

    private static void sgr_box5_vert(int[][] sumsq, int[][] sum,
                                      int[] sumsq_out, int[] sum_out,
                                      int w, int s, int bitdepth_max) {
        sgr_box5_row_v(sumsq, sum, sumsq_out, sum_out, w);
        sgr_calc_row_ab(sumsq_out, sum_out, w, s, bitdepth_max, 25, 164);
        rotate5_x2(sumsq, sum);
    }

    private static void sgr_box3_hv(int[][] sumsq, int[][] sum,
                                    int[] AA, int[] BB,
                                    short[] leftRow, short[] src, int srcOff,
                                    int w, int s, int edges, int bitdepth_max) {
        sgr_box3_row_h(sumsq[2], sum[2], leftRow, src, srcOff, w, edges);
        sgr_box3_vert(sumsq, sum, AA, BB, w, s, bitdepth_max);
    }

    private static void sgr_finish_filter_row1(int[] tmp, int tmpOff,
                                               short[] src, int srcOff,
                                               int[] A0, int[] A1, int[] A2,
                                               int[] B0, int[] B1, int[] B2,
                                               int w, int[] srcRow) {
        for (int i = 0; i < w; i++) {
            srcRow[i] = src[srcOff + i] & 0xFFFF;
        }
        int i = 0;
        int bound = I_SPECIES.loopBound(w);
        IntVector vRound = IntVector.broadcast(I_SPECIES, 1 << 8);
        for (; i < bound; i += I_LEN) {
            IntVector a = IntVector.fromArray(I_SPECIES, B1, i + 1)
                    .add(IntVector.fromArray(I_SPECIES, B1, i))
                    .add(IntVector.fromArray(I_SPECIES, B1, i + 2))
                    .add(IntVector.fromArray(I_SPECIES, B0, i + 1))
                    .add(IntVector.fromArray(I_SPECIES, B2, i + 1))
                    .mul(4)
                    .add(IntVector.fromArray(I_SPECIES, B0, i)
                            .add(IntVector.fromArray(I_SPECIES, B2, i))
                            .add(IntVector.fromArray(I_SPECIES, B0, i + 2))
                            .add(IntVector.fromArray(I_SPECIES, B2, i + 2))
                            .mul(3));
            IntVector b = IntVector.fromArray(I_SPECIES, A1, i + 1)
                    .add(IntVector.fromArray(I_SPECIES, A1, i))
                    .add(IntVector.fromArray(I_SPECIES, A1, i + 2))
                    .add(IntVector.fromArray(I_SPECIES, A0, i + 1))
                    .add(IntVector.fromArray(I_SPECIES, A2, i + 1))
                    .mul(4)
                    .add(IntVector.fromArray(I_SPECIES, A0, i)
                            .add(IntVector.fromArray(I_SPECIES, A2, i))
                            .add(IntVector.fromArray(I_SPECIES, A0, i + 2))
                            .add(IntVector.fromArray(I_SPECIES, A2, i + 2))
                            .mul(3));
            IntVector vSrc = IntVector.fromArray(I_SPECIES, srcRow, i);
            b.sub(a.mul(vSrc)).add(vRound).lanewise(VectorOperators.ASHR, 9).intoArray(tmp, tmpOff + i);
        }
        for (; i < w; i++) {
            int k = i + 1;
            int a = (B1[k] + B1[k - 1] + B1[k + 1] + B0[k] + B2[k]) * 4
                    + (B0[k - 1] + B2[k - 1] + B0[k + 1] + B2[k + 1]) * 3;
            int b = (A1[k] + A1[k - 1] + A1[k + 1] + A0[k] + A2[k]) * 4
                    + (A0[k - 1] + A2[k - 1] + A0[k + 1] + A2[k + 1]) * 3;
            tmp[tmpOff + i] = (b - a * srcRow[i] + (1 << 8)) >> 9;
        }
    }

    private static void sgr_finish_filter2(int[] tmp,
                                           short[] src, int srcOff, int src_stride,
                                           int[][] A_ptrs, int[][] B_ptrs,
                                           int w, int h, int[] srcRow) {
        int[] A0 = A_ptrs[0], A1 = A_ptrs[1];
        int[] B0 = B_ptrs[0], B1 = B_ptrs[1];

        for (int i = 0; i < w; i++) {
            srcRow[i] = src[srcOff + i] & 0xFFFF;
        }
        int i = 0;
        int bound = I_SPECIES.loopBound(w);
        IntVector vRound9 = IntVector.broadcast(I_SPECIES, 1 << 8);
        for (; i < bound; i += I_LEN) {
            IntVector a = IntVector.fromArray(I_SPECIES, B0, i + 1)
                    .add(IntVector.fromArray(I_SPECIES, B1, i + 1))
                    .mul(6)
                    .add(IntVector.fromArray(I_SPECIES, B0, i)
                            .add(IntVector.fromArray(I_SPECIES, B1, i))
                            .add(IntVector.fromArray(I_SPECIES, B0, i + 2))
                            .add(IntVector.fromArray(I_SPECIES, B1, i + 2))
                            .mul(5));
            IntVector b = IntVector.fromArray(I_SPECIES, A0, i + 1)
                    .add(IntVector.fromArray(I_SPECIES, A1, i + 1))
                    .mul(6)
                    .add(IntVector.fromArray(I_SPECIES, A0, i)
                            .add(IntVector.fromArray(I_SPECIES, A1, i))
                            .add(IntVector.fromArray(I_SPECIES, A0, i + 2))
                            .add(IntVector.fromArray(I_SPECIES, A1, i + 2))
                            .mul(5));
            IntVector vSrc = IntVector.fromArray(I_SPECIES, srcRow, i);
            b.sub(a.mul(vSrc)).add(vRound9).lanewise(VectorOperators.ASHR, 9).intoArray(tmp, i);
        }
        for (; i < w; i++) {
            int k = i + 1;
            int a = (B0[k] + B1[k]) * 6 + (B0[k - 1] + B1[k - 1] + B0[k + 1] + B1[k + 1]) * 5;
            int b = (A0[k] + A1[k]) * 6 + (A0[k - 1] + A1[k - 1] + A0[k + 1] + A1[k + 1]) * 5;
            tmp[i] = (b - a * srcRow[i] + (1 << 8)) >> 9;
        }

        if (h <= 1)
            return;

        srcOff += src_stride;
        for (int j = 0; j < w; j++) {
            srcRow[j] = src[srcOff + j] & 0xFFFF;
        }
        i = 0;
        IntVector vRound8 = IntVector.broadcast(I_SPECIES, 1 << 7);
        for (; i < bound; i += I_LEN) {
            IntVector a = IntVector.fromArray(I_SPECIES, B1, i + 1).mul(6)
                    .add(IntVector.fromArray(I_SPECIES, B1, i)
                            .add(IntVector.fromArray(I_SPECIES, B1, i + 2))
                            .mul(5));
            IntVector b = IntVector.fromArray(I_SPECIES, A1, i + 1).mul(6)
                    .add(IntVector.fromArray(I_SPECIES, A1, i)
                            .add(IntVector.fromArray(I_SPECIES, A1, i + 2))
                            .mul(5));
            IntVector vSrc = IntVector.fromArray(I_SPECIES, srcRow, i);
            b.sub(a.mul(vSrc)).add(vRound8).lanewise(VectorOperators.ASHR, 8).intoArray(tmp, FILTER_OUT_STRIDE + i);
        }
        for (; i < w; i++) {
            int k = i + 1;
            int a = B1[k] * 6 + (B1[k - 1] + B1[k + 1]) * 5;
            int b = A1[k] * 6 + (A1[k - 1] + A1[k + 1]) * 5;
            tmp[FILTER_OUT_STRIDE + i] = (b - a * srcRow[i] + (1 << 7)) >> 8;
        }
    }

    private static void sgr_weighted_row1(short[] dst, int dstOff, int[] t1, int t1Off,
                                          int w, int w1, int bitdepth_max) {
        for (int i = 0; i < w; i++) {
            int v = w1 * t1[t1Off + i];
            dst[dstOff + i] = (short) iclip_pixel((dst[dstOff + i] & 0xFFFF) + ((v + (1 << 10)) >> 11), bitdepth_max);
        }
    }

    private static void sgr_weighted2(short[] dst, int dstOff, int dst_stride,
                                      int[] t1, int[] t2,
                                      int w, int h, int w0, int w1, int bitdepth_max) {
        int tOff = 0;
        for (int j = 0; j < h; j++) {
            for (int i = 0; i < w; i++) {
                int v = w0 * t1[tOff + i] + w1 * t2[tOff + i];
                dst[dstOff + i] = (short) iclip_pixel((dst[dstOff + i] & 0xFFFF) + ((v + (1 << 10)) >> 11), bitdepth_max);
            }
            dstOff += dst_stride;
            tOff += FILTER_OUT_STRIDE;
        }
    }

    private static int sgr_finish1(short[] dst, int dstOff, int stride,
                                   int[][] A_ptrs, int[][] B_ptrs,
                                   int w, int w1, int bitdepth_max,
                                   int[] tmp, int[] srcRow) {
        sgr_finish_filter_row1(tmp, 0, dst, dstOff,
                A_ptrs[0], A_ptrs[1], A_ptrs[2],
                B_ptrs[0], B_ptrs[1], B_ptrs[2], w, srcRow);
        sgr_weighted_row1(dst, dstOff, tmp, 0, w, w1, bitdepth_max);
        dstOff += stride;
        rotate(A_ptrs, B_ptrs, 3);
        return dstOff;
    }

    private static int sgr_finish2(short[] dst, int dstOff, int stride,
                                   int[][] A_ptrs, int[][] B_ptrs,
                                   int w, int h, int w1, int bitdepth_max,
                                   int[] tmp, int[] srcRow) {
        sgr_finish_filter2(tmp, dst, dstOff, stride, A_ptrs, B_ptrs, w, h, srcRow);
        sgr_weighted_row1(dst, dstOff, tmp, 0, w, w1, bitdepth_max);
        dstOff += stride;
        if (h > 1) {
            sgr_weighted_row1(dst, dstOff, tmp, FILTER_OUT_STRIDE, w, w1, bitdepth_max);
            dstOff += stride;
        }
        rotate(A_ptrs, B_ptrs, 2);
        return dstOff;
    }

    private static int sgr_finish_mix(short[] dst, int dstOff, int stride,
                                      int[][] A5_ptrs, int[][] B5_ptrs,
                                      int[][] A3_ptrs, int[][] B3_ptrs,
                                      int w, int h, int w0, int w1, int bitdepth_max,
                                      int[] tmp5, int[] tmp3, int[] srcRow) {
        sgr_finish_filter2(tmp5, dst, dstOff, stride, A5_ptrs, B5_ptrs, w, h, srcRow);
        sgr_finish_filter_row1(tmp3, 0, dst, dstOff,
                A3_ptrs[0], A3_ptrs[1], A3_ptrs[2],
                B3_ptrs[0], B3_ptrs[1], B3_ptrs[2], w, srcRow);
        if (h > 1) {
            sgr_finish_filter_row1(tmp3, FILTER_OUT_STRIDE, dst, dstOff + stride,
                    A3_ptrs[1], A3_ptrs[2], A3_ptrs[3],
                    B3_ptrs[1], B3_ptrs[2], B3_ptrs[3], w, srcRow);
        }
        sgr_weighted2(dst, dstOff, stride, tmp5, tmp3, w, h, w0, w1, bitdepth_max);
        dstOff += h * stride;
        rotate(A5_ptrs, B5_ptrs, 2);
        rotate(A3_ptrs, B3_ptrs, 4);
        return dstOff;
    }

    private static void sgr_3x3_c(short[] dst, int dstOff, int stride,
                                  short[][] left, int leftOff,
                                  short[] lpf, int lpfOff,
                                  int w, int h,
                                  LooprestorationParams params,
                                  int edges, int bitdepth_max) {
        int[][] sumsq_rows = new int[3][BUF_STRIDE];
        int[][] sum_rows = new int[3][BUF_STRIDE];
        int[][] sumsq_ptrs = new int[3][];
        int[][] sum_ptrs = new int[3][];

        int[][] A_ptrs = new int[3][BUF_STRIDE];
        int[][] B_ptrs = new int[3][BUF_STRIDE];
        int[] tmp = new int[FILTER_OUT_STRIDE];
        int[] srcRow = new int[FILTER_OUT_STRIDE];

        int s1 = params.s1;
        int w1 = params.w1;
        int srcOff = dstOff;
        int lpfBottomOff = lpfOff + 6 * stride;
        int tail = 0; // 0 = normal, 1 = vert_1, 2 = vert_2

        if ((edges & LR_HAVE_TOP) != 0) {
            sumsq_ptrs[0] = sumsq_rows[0];
            sumsq_ptrs[1] = sumsq_rows[1];
            sumsq_ptrs[2] = sumsq_rows[2];
            sum_ptrs[0] = sum_rows[0];
            sum_ptrs[1] = sum_rows[1];
            sum_ptrs[2] = sum_rows[2];

            sgr_box3_row_h(sumsq_rows[0], sum_rows[0], null, lpf, lpfOff, w, edges);
            lpfOff += stride;
            sgr_box3_row_h(sumsq_rows[1], sum_rows[1], null, lpf, lpfOff, w, edges);

            sgr_box3_hv(sumsq_ptrs, sum_ptrs, A_ptrs[2], B_ptrs[2],
                    getLeftRow(left, leftOff, edges), dst, srcOff, w, s1, edges, bitdepth_max);
            leftOff++;
            srcOff += stride;
            rotate(A_ptrs, B_ptrs, 3);

            if (--h <= 0) {
                tail = 1;
            } else {
                sgr_box3_hv(sumsq_ptrs, sum_ptrs, A_ptrs[2], B_ptrs[2],
                        getLeftRow(left, leftOff, edges), dst, srcOff, w, s1, edges, bitdepth_max);
                leftOff++;
                srcOff += stride;
                rotate(A_ptrs, B_ptrs, 3);

                if (--h <= 0) {
                    tail = 2;
                }
            }
        } else {
            sumsq_ptrs[0] = sumsq_rows[0];
            sumsq_ptrs[1] = sumsq_rows[0];
            sumsq_ptrs[2] = sumsq_rows[0];
            sum_ptrs[0] = sum_rows[0];
            sum_ptrs[1] = sum_rows[0];
            sum_ptrs[2] = sum_rows[0];

            sgr_box3_row_h(sumsq_rows[0], sum_rows[0],
                    getLeftRow(left, leftOff, edges), dst, srcOff, w, edges);
            leftOff++;
            srcOff += stride;

            sgr_box3_vert(sumsq_ptrs, sum_ptrs, A_ptrs[2], B_ptrs[2], w, s1, bitdepth_max);
            rotate(A_ptrs, B_ptrs, 3);

            if (--h <= 0) {
                tail = 1;
            } else {
                sumsq_ptrs[2] = sumsq_rows[1];
                sum_ptrs[2] = sum_rows[1];

                sgr_box3_hv(sumsq_ptrs, sum_ptrs, A_ptrs[2], B_ptrs[2],
                        getLeftRow(left, leftOff, edges), dst, srcOff, w, s1, edges, bitdepth_max);
                leftOff++;
                srcOff += stride;
                rotate(A_ptrs, B_ptrs, 3);

                if (--h <= 0) {
                    tail = 2;
                } else {
                    sumsq_ptrs[2] = sumsq_rows[2];
                    sum_ptrs[2] = sum_rows[2];
                }
            }
        }

        if (tail == 0) {
            do {
                sgr_box3_hv(sumsq_ptrs, sum_ptrs, A_ptrs[2], B_ptrs[2],
                        getLeftRow(left, leftOff, edges), dst, srcOff, w, s1, edges, bitdepth_max);
                leftOff++;
                srcOff += stride;

                dstOff = sgr_finish1(dst, dstOff, stride, A_ptrs, B_ptrs, w, w1, bitdepth_max, tmp, srcRow);
            } while (--h > 0);

            if ((edges & LR_HAVE_BOTTOM) == 0) {
                tail = 2;
            } else {
                sgr_box3_hv(sumsq_ptrs, sum_ptrs, A_ptrs[2], B_ptrs[2],
                        null, lpf, lpfBottomOff, w, s1, edges, bitdepth_max);
                lpfBottomOff += stride;

                dstOff = sgr_finish1(dst, dstOff, stride, A_ptrs, B_ptrs, w, w1, bitdepth_max, tmp, srcRow);

                sgr_box3_hv(sumsq_ptrs, sum_ptrs, A_ptrs[2], B_ptrs[2],
                        null, lpf, lpfBottomOff, w, s1, edges, bitdepth_max);

                sgr_finish1(dst, dstOff, stride, A_ptrs, B_ptrs, w, w1, bitdepth_max, tmp, srcRow);
                return;
            }
        }

        if (tail == 1) {
            // vert_1
            sumsq_ptrs[2] = sumsq_ptrs[1];
            sum_ptrs[2] = sum_ptrs[1];
            sgr_box3_vert(sumsq_ptrs, sum_ptrs, A_ptrs[2], B_ptrs[2], w, s1, bitdepth_max);
            rotate(A_ptrs, B_ptrs, 3);
        } else {
            // vert_2
            sumsq_ptrs[2] = sumsq_ptrs[1];
            sum_ptrs[2] = sum_ptrs[1];
            sgr_box3_vert(sumsq_ptrs, sum_ptrs, A_ptrs[2], B_ptrs[2], w, s1, bitdepth_max);
            dstOff = sgr_finish1(dst, dstOff, stride, A_ptrs, B_ptrs, w, w1, bitdepth_max, tmp, srcRow);
        }

        // output_1
        sumsq_ptrs[2] = sumsq_ptrs[1];
        sum_ptrs[2] = sum_ptrs[1];
        sgr_box3_vert(sumsq_ptrs, sum_ptrs, A_ptrs[2], B_ptrs[2], w, s1, bitdepth_max);
        sgr_finish1(dst, dstOff, stride, A_ptrs, B_ptrs, w, w1, bitdepth_max, tmp, srcRow);
    }

    private static void sgr_5x5_c(short[] dst, int dstOff, int stride,
                                  short[][] left, int leftOff,
                                  short[] lpf, int lpfOff,
                                  int w, int h,
                                  LooprestorationParams params,
                                  int edges, int bitdepth_max) {
        int[][] sumsq_rows = new int[5][BUF_STRIDE];
        int[][] sum_rows = new int[5][BUF_STRIDE];
        int[][] sumsq_ptrs = new int[5][];
        int[][] sum_ptrs = new int[5][];

        int[][] A_ptrs = new int[2][BUF_STRIDE];
        int[][] B_ptrs = new int[2][BUF_STRIDE];
        int[] tmp = new int[2 * FILTER_OUT_STRIDE];
        int[] srcRow = new int[FILTER_OUT_STRIDE];

        int s0 = params.s0;
        int w0 = params.w0;
        int srcOff = dstOff;
        int lpfBottomOff = lpfOff + 6 * stride;
        int tail = 0; // 0 = normal, 1 = vert_1, 2 = vert_2, 3 = odd

        if ((edges & LR_HAVE_TOP) != 0) {
            sumsq_ptrs[0] = sumsq_rows[0];
            sumsq_ptrs[1] = sumsq_rows[0];
            sumsq_ptrs[2] = sumsq_rows[1];
            sumsq_ptrs[3] = sumsq_rows[2];
            sumsq_ptrs[4] = sumsq_rows[3];
            sum_ptrs[0] = sum_rows[0];
            sum_ptrs[1] = sum_rows[0];
            sum_ptrs[2] = sum_rows[1];
            sum_ptrs[3] = sum_rows[2];
            sum_ptrs[4] = sum_rows[3];

            sgr_box5_row_h(sumsq_rows[0], sum_rows[0], null, lpf, lpfOff, w, edges);
            lpfOff += stride;
            sgr_box5_row_h(sumsq_rows[1], sum_rows[1], null, lpf, lpfOff, w, edges);

            sgr_box5_row_h(sumsq_rows[2], sum_rows[2],
                    getLeftRow(left, leftOff, edges), dst, srcOff, w, edges);
            leftOff++;
            srcOff += stride;

            if (--h <= 0) {
                tail = 1;
            } else {
                sgr_box5_row_h(sumsq_rows[3], sum_rows[3],
                        getLeftRow(left, leftOff, edges), dst, srcOff, w, edges);
                leftOff++;
                srcOff += stride;
                sgr_box5_vert(sumsq_ptrs, sum_ptrs, A_ptrs[1], B_ptrs[1], w, s0, bitdepth_max);
                rotate(A_ptrs, B_ptrs, 2);

                if (--h <= 0) {
                    tail = 2;
                } else {
                    // ptrs are rotated by 2; both [3] and [4] now point at rows[0]; set
                    // one of them to point at the previously unused rows[4].
                    sumsq_ptrs[3] = sumsq_rows[4];
                    sum_ptrs[3] = sum_rows[4];
                }
            }
        } else {
            sumsq_ptrs[0] = sumsq_rows[0];
            sumsq_ptrs[1] = sumsq_rows[0];
            sumsq_ptrs[2] = sumsq_rows[0];
            sumsq_ptrs[3] = sumsq_rows[0];
            sumsq_ptrs[4] = sumsq_rows[0];
            sum_ptrs[0] = sum_rows[0];
            sum_ptrs[1] = sum_rows[0];
            sum_ptrs[2] = sum_rows[0];
            sum_ptrs[3] = sum_rows[0];
            sum_ptrs[4] = sum_rows[0];

            sgr_box5_row_h(sumsq_rows[0], sum_rows[0],
                    getLeftRow(left, leftOff, edges), dst, srcOff, w, edges);
            leftOff++;
            srcOff += stride;

            if (--h <= 0) {
                tail = 1;
            } else {
                sumsq_ptrs[4] = sumsq_rows[1];
                sum_ptrs[4] = sum_rows[1];

                sgr_box5_row_h(sumsq_rows[1], sum_rows[1],
                        getLeftRow(left, leftOff, edges), dst, srcOff, w, edges);
                leftOff++;
                srcOff += stride;

                sgr_box5_vert(sumsq_ptrs, sum_ptrs, A_ptrs[1], B_ptrs[1], w, s0, bitdepth_max);
                rotate(A_ptrs, B_ptrs, 2);

                if (--h <= 0) {
                    tail = 2;
                } else {
                    sumsq_ptrs[3] = sumsq_rows[2];
                    sumsq_ptrs[4] = sumsq_rows[3];
                    sum_ptrs[3] = sum_rows[2];
                    sum_ptrs[4] = sum_rows[3];

                    sgr_box5_row_h(sumsq_rows[2], sum_rows[2],
                            getLeftRow(left, leftOff, edges), dst, srcOff, w, edges);
                    leftOff++;
                    srcOff += stride;

                    if (--h <= 0) {
                        tail = 3;
                    } else {
                        sgr_box5_row_h(sumsq_rows[3], sum_rows[3],
                                getLeftRow(left, leftOff, edges), dst, srcOff, w, edges);
                        leftOff++;
                        srcOff += stride;

                        sgr_box5_vert(sumsq_ptrs, sum_ptrs, A_ptrs[1], B_ptrs[1], w, s0, bitdepth_max);
                        dstOff = sgr_finish2(dst, dstOff, stride, A_ptrs, B_ptrs, w, 2, w0, bitdepth_max, tmp, srcRow);

                        if (--h <= 0) {
                            tail = 2;
                        } else {
                            // ptrs are rotated by 2; both [3] and [4] now point at rows[0]; set
                            // one of them to point at the previously unused rows[4].
                            sumsq_ptrs[3] = sumsq_rows[4];
                            sum_ptrs[3] = sum_rows[4];
                        }
                    }
                }
            }
        }

        if (tail == 0) {
            do {
                sgr_box5_row_h(sumsq_ptrs[3], sum_ptrs[3],
                        getLeftRow(left, leftOff, edges), dst, srcOff, w, edges);
                leftOff++;
                srcOff += stride;

                if (--h <= 0) {
                    tail = 3;
                    break;
                }

                sgr_box5_row_h(sumsq_ptrs[4], sum_ptrs[4],
                        getLeftRow(left, leftOff, edges), dst, srcOff, w, edges);
                leftOff++;
                srcOff += stride;

                sgr_box5_vert(sumsq_ptrs, sum_ptrs, A_ptrs[1], B_ptrs[1], w, s0, bitdepth_max);
                dstOff = sgr_finish2(dst, dstOff, stride, A_ptrs, B_ptrs, w, 2, w0, bitdepth_max, tmp, srcRow);
            } while (--h > 0);
        }

        if (tail == 0) {
            if ((edges & LR_HAVE_BOTTOM) == 0) {
                tail = 2;
            } else {
                sgr_box5_row_h(sumsq_ptrs[3], sum_ptrs[3], null, lpf, lpfBottomOff, w, edges);
                lpfBottomOff += stride;
                sgr_box5_row_h(sumsq_ptrs[4], sum_ptrs[4], null, lpf, lpfBottomOff, w, edges);
                // output_2
                sgr_box5_vert(sumsq_ptrs, sum_ptrs, A_ptrs[1], B_ptrs[1], w, s0, bitdepth_max);
                sgr_finish2(dst, dstOff, stride, A_ptrs, B_ptrs, w, 2, w0, bitdepth_max, tmp, srcRow);
                return;
            }
        }

        if (tail == 2) {
            // vert_2 -> output_2
            sumsq_ptrs[3] = sumsq_ptrs[2];
            sumsq_ptrs[4] = sumsq_ptrs[2];
            sum_ptrs[3] = sum_ptrs[2];
            sum_ptrs[4] = sum_ptrs[2];
            sgr_box5_vert(sumsq_ptrs, sum_ptrs, A_ptrs[1], B_ptrs[1], w, s0, bitdepth_max);
            sgr_finish2(dst, dstOff, stride, A_ptrs, B_ptrs, w, 2, w0, bitdepth_max, tmp, srcRow);
            return;
        }

        if (tail == 1) {
            // vert_1 -> output_1
            sumsq_ptrs[4] = sumsq_ptrs[3];
            sum_ptrs[4] = sum_ptrs[3];
            sgr_box5_vert(sumsq_ptrs, sum_ptrs, A_ptrs[1], B_ptrs[1], w, s0, bitdepth_max);
            rotate(A_ptrs, B_ptrs, 2);
        } else {
            // odd -> output_1
            sumsq_ptrs[4] = sumsq_ptrs[3];
            sum_ptrs[4] = sum_ptrs[3];
            sgr_box5_vert(sumsq_ptrs, sum_ptrs, A_ptrs[1], B_ptrs[1], w, s0, bitdepth_max);
            dstOff = sgr_finish2(dst, dstOff, stride, A_ptrs, B_ptrs, w, 2, w0, bitdepth_max, tmp, srcRow);
        }

        // output_1
        sumsq_ptrs[3] = sumsq_ptrs[2];
        sumsq_ptrs[4] = sumsq_ptrs[2];
        sum_ptrs[3] = sum_ptrs[2];
        sum_ptrs[4] = sum_ptrs[2];
        sgr_box5_vert(sumsq_ptrs, sum_ptrs, A_ptrs[1], B_ptrs[1], w, s0, bitdepth_max);
        sgr_finish2(dst, dstOff, stride, A_ptrs, B_ptrs, w, 1, w0, bitdepth_max, tmp, srcRow);
    }

    private static void sgr_mix_c(short[] dst, int dstOff, int stride,
                                  short[][] left, int leftOff,
                                  short[] lpf, int lpfOff,
                                  int w, int h,
                                  LooprestorationParams params,
                                  int edges, int bitdepth_max) {
        int[][] sumsq5_rows = new int[5][BUF_STRIDE];
        int[][] sum5_rows = new int[5][BUF_STRIDE];
        int[][] sumsq5_ptrs = new int[5][];
        int[][] sum5_ptrs = new int[5][];

        int[][] sumsq3_rows = new int[3][BUF_STRIDE];
        int[][] sum3_rows = new int[3][BUF_STRIDE];
        int[][] sumsq3_ptrs = new int[3][];
        int[][] sum3_ptrs = new int[3][];

        int[][] A5_ptrs = new int[2][BUF_STRIDE];
        int[][] B5_ptrs = new int[2][BUF_STRIDE];
        int[][] A3_ptrs = new int[4][BUF_STRIDE];
        int[][] B3_ptrs = new int[4][BUF_STRIDE];

        int[] tmp5 = new int[2 * FILTER_OUT_STRIDE];
        int[] tmp3 = new int[2 * FILTER_OUT_STRIDE];
        int[] srcRow = new int[FILTER_OUT_STRIDE];

        int s0 = params.s0;
        int s1 = params.s1;
        int w0 = params.w0;
        int w1 = params.w1;
        int srcOff = dstOff;
        int lpfBottomOff = lpfOff + 6 * stride;
        int tail = 0; // 0 = normal, 1 = vert_1, 2 = vert_2, 3 = odd

        if ((edges & LR_HAVE_TOP) != 0) {
            sumsq5_ptrs[0] = sumsq5_rows[0];
            sumsq5_ptrs[1] = sumsq5_rows[0];
            sumsq5_ptrs[2] = sumsq5_rows[1];
            sumsq5_ptrs[3] = sumsq5_rows[2];
            sumsq5_ptrs[4] = sumsq5_rows[3];
            sum5_ptrs[0] = sum5_rows[0];
            sum5_ptrs[1] = sum5_rows[0];
            sum5_ptrs[2] = sum5_rows[1];
            sum5_ptrs[3] = sum5_rows[2];
            sum5_ptrs[4] = sum5_rows[3];

            sumsq3_ptrs[0] = sumsq3_rows[0];
            sumsq3_ptrs[1] = sumsq3_rows[1];
            sumsq3_ptrs[2] = sumsq3_rows[2];
            sum3_ptrs[0] = sum3_rows[0];
            sum3_ptrs[1] = sum3_rows[1];
            sum3_ptrs[2] = sum3_rows[2];

            sgr_box35_row_h(sumsq3_rows[0], sum3_rows[0],
                    sumsq5_rows[0], sum5_rows[0],
                    null, lpf, lpfOff, w, edges);
            lpfOff += stride;
            sgr_box35_row_h(sumsq3_rows[1], sum3_rows[1],
                    sumsq5_rows[1], sum5_rows[1],
                    null, lpf, lpfOff, w, edges);

            sgr_box35_row_h(sumsq3_rows[2], sum3_rows[2],
                    sumsq5_rows[2], sum5_rows[2],
                    getLeftRow(left, leftOff, edges), dst, srcOff, w, edges);
            leftOff++;
            srcOff += stride;

            sgr_box3_vert(sumsq3_ptrs, sum3_ptrs, A3_ptrs[3], B3_ptrs[3], w, s1, bitdepth_max);
            rotate(A3_ptrs, B3_ptrs, 4);

            if (--h <= 0) {
                tail = 1;
            } else {
                sgr_box35_row_h(sumsq3_ptrs[2], sum3_ptrs[2],
                        sumsq5_rows[3], sum5_rows[3],
                        getLeftRow(left, leftOff, edges), dst, srcOff, w, edges);
                leftOff++;
                srcOff += stride;
                sgr_box5_vert(sumsq5_ptrs, sum5_ptrs, A5_ptrs[1], B5_ptrs[1], w, s0, bitdepth_max);
                rotate(A5_ptrs, B5_ptrs, 2);
                sgr_box3_vert(sumsq3_ptrs, sum3_ptrs, A3_ptrs[3], B3_ptrs[3], w, s1, bitdepth_max);
                rotate(A3_ptrs, B3_ptrs, 4);

                if (--h <= 0) {
                    tail = 2;
                } else {
                    // ptrs are rotated by 2; both [3] and [4] now point at rows[0]; set
                    // one of them to point at the previously unused rows[4].
                    sumsq5_ptrs[3] = sumsq5_rows[4];
                    sum5_ptrs[3] = sum5_rows[4];
                }
            }
        } else {
            sumsq5_ptrs[0] = sumsq5_rows[0];
            sumsq5_ptrs[1] = sumsq5_rows[0];
            sumsq5_ptrs[2] = sumsq5_rows[0];
            sumsq5_ptrs[3] = sumsq5_rows[0];
            sumsq5_ptrs[4] = sumsq5_rows[0];
            sum5_ptrs[0] = sum5_rows[0];
            sum5_ptrs[1] = sum5_rows[0];
            sum5_ptrs[2] = sum5_rows[0];
            sum5_ptrs[3] = sum5_rows[0];
            sum5_ptrs[4] = sum5_rows[0];

            sumsq3_ptrs[0] = sumsq3_rows[0];
            sumsq3_ptrs[1] = sumsq3_rows[0];
            sumsq3_ptrs[2] = sumsq3_rows[0];
            sum3_ptrs[0] = sum3_rows[0];
            sum3_ptrs[1] = sum3_rows[0];
            sum3_ptrs[2] = sum3_rows[0];

            sgr_box35_row_h(sumsq3_rows[0], sum3_rows[0],
                    sumsq5_rows[0], sum5_rows[0],
                    getLeftRow(left, leftOff, edges), dst, srcOff, w, edges);
            leftOff++;
            srcOff += stride;

            sgr_box3_vert(sumsq3_ptrs, sum3_ptrs, A3_ptrs[3], B3_ptrs[3], w, s1, bitdepth_max);
            rotate(A3_ptrs, B3_ptrs, 4);

            if (--h <= 0) {
                tail = 1;
            } else {
                sumsq5_ptrs[4] = sumsq5_rows[1];
                sum5_ptrs[4] = sum5_rows[1];

                sumsq3_ptrs[2] = sumsq3_rows[1];
                sum3_ptrs[2] = sum3_rows[1];

                sgr_box35_row_h(sumsq3_rows[1], sum3_rows[1],
                        sumsq5_rows[1], sum5_rows[1],
                        getLeftRow(left, leftOff, edges), dst, srcOff, w, edges);
                leftOff++;
                srcOff += stride;

                sgr_box5_vert(sumsq5_ptrs, sum5_ptrs, A5_ptrs[1], B5_ptrs[1], w, s0, bitdepth_max);
                rotate(A5_ptrs, B5_ptrs, 2);
                sgr_box3_vert(sumsq3_ptrs, sum3_ptrs, A3_ptrs[3], B3_ptrs[3], w, s1, bitdepth_max);
                rotate(A3_ptrs, B3_ptrs, 4);

                if (--h <= 0) {
                    tail = 2;
                } else {
                    sumsq5_ptrs[3] = sumsq5_rows[2];
                    sumsq5_ptrs[4] = sumsq5_rows[3];
                    sum5_ptrs[3] = sum5_rows[2];
                    sum5_ptrs[4] = sum5_rows[3];

                    sumsq3_ptrs[2] = sumsq3_rows[2];
                    sum3_ptrs[2] = sum3_rows[2];

                    sgr_box35_row_h(sumsq3_rows[2], sum3_rows[2],
                            sumsq5_rows[2], sum5_rows[2],
                            getLeftRow(left, leftOff, edges), dst, srcOff, w, edges);
                    leftOff++;
                    srcOff += stride;

                    sgr_box3_vert(sumsq3_ptrs, sum3_ptrs, A3_ptrs[3], B3_ptrs[3], w, s1, bitdepth_max);
                    rotate(A3_ptrs, B3_ptrs, 4);

                    if (--h <= 0) {
                        tail = 3;
                    } else {
                        sgr_box35_row_h(sumsq3_ptrs[2], sum3_ptrs[2],
                                sumsq5_rows[3], sum5_rows[3],
                                getLeftRow(left, leftOff, edges), dst, srcOff, w, edges);
                        leftOff++;
                        srcOff += stride;

                        sgr_box5_vert(sumsq5_ptrs, sum5_ptrs, A5_ptrs[1], B5_ptrs[1], w, s0, bitdepth_max);
                        sgr_box3_vert(sumsq3_ptrs, sum3_ptrs, A3_ptrs[3], B3_ptrs[3], w, s1, bitdepth_max);
                        dstOff = sgr_finish_mix(dst, dstOff, stride, A5_ptrs, B5_ptrs, A3_ptrs, B3_ptrs,
                                w, 2, w0, w1, bitdepth_max, tmp5, tmp3, srcRow);

                        if (--h <= 0) {
                            tail = 2;
                        } else {
                            // ptrs are rotated by 2; both [3] and [4] now point at rows[0]; set
                            // one of them to point at the previously unused rows[4].
                            sumsq5_ptrs[3] = sumsq5_rows[4];
                            sum5_ptrs[3] = sum5_rows[4];
                        }
                    }
                }
            }
        }

        if (tail == 0) {
            do {
                sgr_box35_row_h(sumsq3_ptrs[2], sum3_ptrs[2],
                        sumsq5_ptrs[3], sum5_ptrs[3],
                        getLeftRow(left, leftOff, edges), dst, srcOff, w, edges);
                leftOff++;
                srcOff += stride;

                sgr_box3_vert(sumsq3_ptrs, sum3_ptrs, A3_ptrs[3], B3_ptrs[3], w, s1, bitdepth_max);
                rotate(A3_ptrs, B3_ptrs, 4);

                if (--h <= 0) {
                    tail = 3;
                    break;
                }

                sgr_box35_row_h(sumsq3_ptrs[2], sum3_ptrs[2],
                        sumsq5_ptrs[4], sum5_ptrs[4],
                        getLeftRow(left, leftOff, edges), dst, srcOff, w, edges);
                leftOff++;
                srcOff += stride;

                sgr_box5_vert(sumsq5_ptrs, sum5_ptrs, A5_ptrs[1], B5_ptrs[1], w, s0, bitdepth_max);
                sgr_box3_vert(sumsq3_ptrs, sum3_ptrs, A3_ptrs[3], B3_ptrs[3], w, s1, bitdepth_max);
                dstOff = sgr_finish_mix(dst, dstOff, stride, A5_ptrs, B5_ptrs, A3_ptrs, B3_ptrs,
                        w, 2, w0, w1, bitdepth_max, tmp5, tmp3, srcRow);
            } while (--h > 0);
        }

        if (tail == 0) {
            if ((edges & LR_HAVE_BOTTOM) == 0) {
                tail = 2;
            } else {
                sgr_box35_row_h(sumsq3_ptrs[2], sum3_ptrs[2],
                        sumsq5_ptrs[3], sum5_ptrs[3],
                        null, lpf, lpfBottomOff, w, edges);
                lpfBottomOff += stride;
                sgr_box3_vert(sumsq3_ptrs, sum3_ptrs, A3_ptrs[3], B3_ptrs[3], w, s1, bitdepth_max);
                rotate(A3_ptrs, B3_ptrs, 4);

                sgr_box35_row_h(sumsq3_ptrs[2], sum3_ptrs[2],
                        sumsq5_ptrs[4], sum5_ptrs[4],
                        null, lpf, lpfBottomOff, w, edges);

                // output_2
                sgr_box5_vert(sumsq5_ptrs, sum5_ptrs, A5_ptrs[1], B5_ptrs[1], w, s0, bitdepth_max);
                sgr_box3_vert(sumsq3_ptrs, sum3_ptrs, A3_ptrs[3], B3_ptrs[3], w, s1, bitdepth_max);
                sgr_finish_mix(dst, dstOff, stride, A5_ptrs, B5_ptrs, A3_ptrs, B3_ptrs,
                        w, 2, w0, w1, bitdepth_max, tmp5, tmp3, srcRow);
                return;
            }
        }

        if (tail == 2) {
            // vert_2 -> output_2
            sumsq5_ptrs[3] = sumsq5_ptrs[2];
            sumsq5_ptrs[4] = sumsq5_ptrs[2];
            sum5_ptrs[3] = sum5_ptrs[2];
            sum5_ptrs[4] = sum5_ptrs[2];

            sumsq3_ptrs[2] = sumsq3_ptrs[1];
            sum3_ptrs[2] = sum3_ptrs[1];
            sgr_box3_vert(sumsq3_ptrs, sum3_ptrs, A3_ptrs[3], B3_ptrs[3], w, s1, bitdepth_max);
            rotate(A3_ptrs, B3_ptrs, 4);

            sumsq3_ptrs[2] = sumsq3_ptrs[1];
            sum3_ptrs[2] = sum3_ptrs[1];

            sgr_box5_vert(sumsq5_ptrs, sum5_ptrs, A5_ptrs[1], B5_ptrs[1], w, s0, bitdepth_max);
            sgr_box3_vert(sumsq3_ptrs, sum3_ptrs, A3_ptrs[3], B3_ptrs[3], w, s1, bitdepth_max);
            sgr_finish_mix(dst, dstOff, stride, A5_ptrs, B5_ptrs, A3_ptrs, B3_ptrs,
                    w, 2, w0, w1, bitdepth_max, tmp5, tmp3, srcRow);
            return;
        }

        if (tail == 1) {
            // vert_1 -> output_1
            sumsq5_ptrs[4] = sumsq5_ptrs[3];
            sum5_ptrs[4] = sum5_ptrs[3];

            sumsq3_ptrs[2] = sumsq3_ptrs[1];
            sum3_ptrs[2] = sum3_ptrs[1];

            sgr_box5_vert(sumsq5_ptrs, sum5_ptrs, A5_ptrs[1], B5_ptrs[1], w, s0, bitdepth_max);
            rotate(A5_ptrs, B5_ptrs, 2);
            sgr_box3_vert(sumsq3_ptrs, sum3_ptrs, A3_ptrs[3], B3_ptrs[3], w, s1, bitdepth_max);
            rotate(A3_ptrs, B3_ptrs, 4);
        } else {
            // odd -> output_1
            sumsq5_ptrs[4] = sumsq5_ptrs[3];
            sum5_ptrs[4] = sum5_ptrs[3];

            sumsq3_ptrs[2] = sumsq3_ptrs[1];
            sum3_ptrs[2] = sum3_ptrs[1];

            sgr_box5_vert(sumsq5_ptrs, sum5_ptrs, A5_ptrs[1], B5_ptrs[1], w, s0, bitdepth_max);
            sgr_box3_vert(sumsq3_ptrs, sum3_ptrs, A3_ptrs[3], B3_ptrs[3], w, s1, bitdepth_max);
            dstOff = sgr_finish_mix(dst, dstOff, stride, A5_ptrs, B5_ptrs, A3_ptrs, B3_ptrs,
                    w, 2, w0, w1, bitdepth_max, tmp5, tmp3, srcRow);
        }

        // output_1
        sumsq5_ptrs[3] = sumsq5_ptrs[2];
        sumsq5_ptrs[4] = sumsq5_ptrs[2];
        sum5_ptrs[3] = sum5_ptrs[2];
        sum5_ptrs[4] = sum5_ptrs[2];

        sumsq3_ptrs[2] = sumsq3_ptrs[1];
        sum3_ptrs[2] = sum3_ptrs[1];

        sgr_box5_vert(sumsq5_ptrs, sum5_ptrs, A5_ptrs[1], B5_ptrs[1], w, s0, bitdepth_max);
        sgr_box3_vert(sumsq3_ptrs, sum3_ptrs, A3_ptrs[3], B3_ptrs[3], w, s1, bitdepth_max);
        rotate(A3_ptrs, B3_ptrs, 4);
        // Output only one row
        sgr_finish_mix(dst, dstOff, stride, A5_ptrs, B5_ptrs, A3_ptrs, B3_ptrs,
                w, 1, w0, w1, bitdepth_max, tmp5, tmp3, srcRow);
    }
}
