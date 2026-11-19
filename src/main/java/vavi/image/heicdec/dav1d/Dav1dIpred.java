/*
 * Copyright © 2018-2021, VideoLAN and dav1d authors
 * Copyright © 2018, Two Orioles, LLC
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Java port of dav1d ipred_prepare.h, ipred_prepare_tmpl.c, ipred.h, and ipred_tmpl.c.
 */

package vavi.image.heicdec.dav1d;

import java.util.Arrays;

import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.ShortVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;

import static vavi.image.heicdec.dav1d.Dav1dHeaders.*;
import static vavi.image.heicdec.dav1d.Dav1dTables.dav1d_dr_intra_derivative;
import static vavi.image.heicdec.dav1d.Dav1dTables.dav1d_filter_intra_taps;
import static vavi.image.heicdec.dav1d.Dav1dTables.dav1d_sm_weights;


/**
 * Dav1dIpred — Unified 8/10/12-bit port of dav1d intra edge preparation and
 * intra prediction DSP functions (ipred_prepare.h, ipred_prepare_tmpl.c,
 * ipred.h, ipred_tmpl.c).
 */
public final class Dav1dIpred {

    private Dav1dIpred() {}

    // These flags are OR'd with the angle argument into intra predictors.
    // ANGLE_USE_EDGE_FILTER_FLAG signals that edges should be convolved
    // with a filter before using them to predict values in a block.
    // ANGLE_SMOOTH_EDGE_FLAG means that edges are smooth and should use
    // reduced filter strength.
    public static final int ANGLE_USE_EDGE_FILTER_FLAG = 1024;
    public static final int ANGLE_SMOOTH_EDGE_FLAG     =  512;

    private static final VectorSpecies<Integer> I_SPECIES = IntVector.SPECIES_128;
    private static final VectorSpecies<Short> S_SPECIES_4 = ShortVector.SPECIES_64;
    private static final VectorSpecies<Short> S_SPECIES_PREF = ShortVector.SPECIES_PREFERRED;

    private static final int[][][] AV1_MODE_CONV = new int[N_INTRA_PRED_MODES][2][2];

    static {
        AV1_MODE_CONV[DC_PRED][0][0] = DC_128_PRED;
        AV1_MODE_CONV[DC_PRED][0][1] = TOP_DC_PRED;
        AV1_MODE_CONV[DC_PRED][1][0] = LEFT_DC_PRED;
        AV1_MODE_CONV[DC_PRED][1][1] = DC_PRED;

        AV1_MODE_CONV[PAETH_PRED][0][0] = DC_128_PRED;
        AV1_MODE_CONV[PAETH_PRED][0][1] = VERT_PRED;
        AV1_MODE_CONV[PAETH_PRED][1][0] = HOR_PRED;
        AV1_MODE_CONV[PAETH_PRED][1][1] = PAETH_PRED;
    }

    private static final int[] AV1_MODE_TO_ANGLE_MAP = {
        90, 180, 45, 135, 113, 157, 203, 67
    };

    private static final int NEEDS_LEFT       = 1 << 0;
    private static final int NEEDS_TOP        = 1 << 1;
    private static final int NEEDS_TOPLEFT    = 1 << 2;
    private static final int NEEDS_TOPRIGHT   = 1 << 3;
    private static final int NEEDS_BOTTOMLEFT = 1 << 4;

    private static final int[] AV1_INTRA_PREDICTION_EDGES = new int[N_IMPL_INTRA_PRED_MODES];

    static {
        AV1_INTRA_PREDICTION_EDGES[DC_PRED]       = NEEDS_TOP | NEEDS_LEFT;
        AV1_INTRA_PREDICTION_EDGES[VERT_PRED]     = NEEDS_TOP;
        AV1_INTRA_PREDICTION_EDGES[HOR_PRED]      = NEEDS_LEFT;
        AV1_INTRA_PREDICTION_EDGES[LEFT_DC_PRED]  = NEEDS_LEFT;
        AV1_INTRA_PREDICTION_EDGES[TOP_DC_PRED]   = NEEDS_TOP;
        AV1_INTRA_PREDICTION_EDGES[DC_128_PRED]   = 0;
        AV1_INTRA_PREDICTION_EDGES[Z1_PRED]       = NEEDS_TOP | NEEDS_TOPRIGHT | NEEDS_TOPLEFT;
        AV1_INTRA_PREDICTION_EDGES[Z2_PRED]       = NEEDS_LEFT | NEEDS_TOP | NEEDS_TOPLEFT;
        AV1_INTRA_PREDICTION_EDGES[Z3_PRED]       = NEEDS_LEFT | NEEDS_BOTTOMLEFT | NEEDS_TOPLEFT;
        AV1_INTRA_PREDICTION_EDGES[SMOOTH_PRED]   = NEEDS_LEFT | NEEDS_TOP;
        AV1_INTRA_PREDICTION_EDGES[SMOOTH_V_PRED] = NEEDS_LEFT | NEEDS_TOP;
        AV1_INTRA_PREDICTION_EDGES[SMOOTH_H_PRED] = NEEDS_LEFT | NEEDS_TOP;
        AV1_INTRA_PREDICTION_EDGES[PAETH_PRED]    = NEEDS_LEFT | NEEDS_TOP | NEEDS_TOPLEFT;
        AV1_INTRA_PREDICTION_EDGES[FILTER_PRED]   = NEEDS_LEFT | NEEDS_TOP | NEEDS_TOPLEFT;
    }

    private static final int[][] FILTER_EDGE_KERNEL = {
        { 0, 4, 8, 4, 0 },
        { 0, 5, 6, 5, 0 },
        { 2, 4, 4, 4, 2 }
    };

    // ---- Edge flags helpers (ipred_prepare.h) ----

    public static int sm_flag(BlockContext b, int idx) {
        if (b.intra[idx] == 0) return 0;
        int m = b.mode[idx] & 0xFF;
        return (m == SMOOTH_PRED || m == SMOOTH_H_PRED || m == SMOOTH_V_PRED)
                ? ANGLE_SMOOTH_EDGE_FLAG : 0;
    }

    public static int sm_uv_flag(BlockContext b, int idx) {
        int m = b.uvmode[idx] & 0xFF;
        return (m == SMOOTH_PRED || m == SMOOTH_H_PRED || m == SMOOTH_V_PRED)
                ? ANGLE_SMOOTH_EDGE_FLAG : 0;
    }

    // ---- Intra edge preparation (ipred_prepare_tmpl.c) ----

    public static int dav1d_prepare_intra_edges(int x, boolean have_left,
                                                int y, boolean have_top,
                                                int w, int h,
                                                int edge_flags,
                                                short[] dst, int dstOff, int stride,
                                                short[] pref_filters, int prefOff,
                                                int mode, int[] angleOut,
                                                int tw, int th, boolean filter_edge,
                                                short[] topleft_out, int topleftOff,
                                                int bitdepth_max) {
        int bitdepth = bitdepth_from_max(bitdepth_max);
        assert y < h && x < w;

        switch (mode) {
            case VERT_PRED:
            case HOR_PRED:
            case DIAG_DOWN_LEFT_PRED:
            case DIAG_DOWN_RIGHT_PRED:
            case VERT_RIGHT_PRED:
            case HOR_DOWN_PRED:
            case HOR_UP_PRED:
            case VERT_LEFT_PRED: {
                int a = AV1_MODE_TO_ANGLE_MAP[mode - VERT_PRED] + 3 * angleOut[0];
                angleOut[0] = a;

                if (a <= 90) {
                    mode = (a < 90 && have_top) ? Z1_PRED : VERT_PRED;
                } else if (a < 180) {
                    mode = Z2_PRED;
                } else {
                    mode = (a > 180 && have_left) ? Z3_PRED : HOR_PRED;
                }
                break;
            }
            case DC_PRED:
            case PAETH_PRED:
                mode = AV1_MODE_CONV[mode][have_left ? 1 : 0][have_top ? 1 : 0];
                break;
            default:
                break;
        }

        int needs = AV1_INTRA_PREDICTION_EDGES[mode];
        boolean needsLeft       = (needs & NEEDS_LEFT) != 0;
        boolean needsTop        = (needs & NEEDS_TOP) != 0;
        boolean needsTopLeft    = (needs & NEEDS_TOPLEFT) != 0;
        boolean needsTopRight   = (needs & NEEDS_TOPRIGHT) != 0;
        boolean needsBottomLeft = (needs & NEEDS_BOTTOMLEFT) != 0;

        short[] dstTopArr = null;
        int dstTopOff = 0;
        if (have_top && (needsTop || needsTopLeft || (needsLeft && !have_left))) {
            if (pref_filters != null) {
                dstTopArr = pref_filters;
                dstTopOff = prefOff + x * 4;
            } else {
                dstTopArr = dst;
                dstTopOff = dstOff - stride;
            }
        }

        if (needsLeft) {
            int sz = th << 2;
            int leftOff = topleftOff - sz;

            if (have_left) {
                int px_have = imin(sz, (h - y) << 2);
                for (int i = 0; i < px_have; i++) {
                    topleft_out[leftOff + sz - 1 - i] = dst[dstOff + stride * i - 1];
                }
                if (px_have < sz) {
                    Arrays.fill(topleft_out, leftOff, leftOff + sz - px_have,
                            topleft_out[leftOff + sz - px_have]);
                }
            } else {
                short fill = have_top ? dstTopArr[dstTopOff] : (short) (((1 << bitdepth) >> 1) + 1);
                Arrays.fill(topleft_out, leftOff, leftOff + sz, fill);
            }

            if (needsBottomLeft) {
                boolean have_bottomleft = have_left && (y + th < h) &&
                        ((edge_flags & EDGE_I444_LEFT_HAS_BOTTOM) != 0);
                if (have_bottomleft) {
                    int px_have = imin(sz, (h - y - th) << 2);
                    for (int i = 0; i < px_have; i++) {
                        topleft_out[leftOff - (i + 1)] = dst[dstOff + (sz + i) * stride - 1];
                    }
                    if (px_have < sz) {
                        Arrays.fill(topleft_out, leftOff - sz, leftOff - px_have,
                                topleft_out[leftOff - px_have]);
                    }
                } else {
                    Arrays.fill(topleft_out, leftOff - sz, leftOff, topleft_out[leftOff]);
                }
            }
        }

        if (needsTop) {
            int sz = tw << 2;
            int topOff = topleftOff + 1;

            if (have_top) {
                int px_have = imin(sz, (w - x) << 2);
                System.arraycopy(dstTopArr, dstTopOff, topleft_out, topOff, px_have);
                if (px_have < sz) {
                    Arrays.fill(topleft_out, topOff + px_have, topOff + sz,
                            topleft_out[topOff + px_have - 1]);
                }
            } else {
                short fill = have_left ? dst[dstOff - 1] : (short) (((1 << bitdepth) >> 1) - 1);
                Arrays.fill(topleft_out, topOff, topOff + sz, fill);
            }

            if (needsTopRight) {
                boolean have_topright = have_top && (x + tw < w) &&
                        ((edge_flags & EDGE_I444_TOP_HAS_RIGHT) != 0);
                if (have_topright) {
                    int px_have = imin(sz, (w - x - tw) << 2);
                    System.arraycopy(dstTopArr, dstTopOff + sz, topleft_out, topOff + sz, px_have);
                    if (px_have < sz) {
                        Arrays.fill(topleft_out, topOff + sz + px_have, topOff + sz + sz,
                                topleft_out[topOff + sz + px_have - 1]);
                    }
                } else {
                    Arrays.fill(topleft_out, topOff + sz, topOff + sz + sz,
                            topleft_out[topOff + sz - 1]);
                }
            }
        }

        if (needsTopLeft) {
            if (have_left) {
                topleft_out[topleftOff] = have_top ? dstTopArr[dstTopOff - 1] : dst[dstOff - 1];
            } else {
                topleft_out[topleftOff] = have_top ? dstTopArr[dstTopOff] : (short) ((1 << bitdepth) >> 1);
            }

            if (mode == Z2_PRED && tw + th >= 6 && filter_edge) {
                int tl = (((topleft_out[topleftOff - 1] & 0xFFFF) +
                           (topleft_out[topleftOff + 1] & 0xFFFF)) * 5 +
                          (topleft_out[topleftOff] & 0xFFFF) * 6 + 8) >> 4;
                topleft_out[topleftOff] = (short) tl;
            }
        }

        return mode;
    }

    // ---- Intra prediction dispatch (ipred_tmpl.c) ----

    public static void intra_pred(int mode, short[] dst, int dstOff, int stride,
                                  short[] topleft, int topleftOff,
                                  int width, int height, int angle,
                                  int max_width, int max_height,
                                  int bitdepth_max) {
        switch (mode) {
            case DC_PRED:
                splat_dc(dst, dstOff, stride, width, height,
                        dc_gen(topleft, topleftOff, width, height, bitdepth_max));
                break;
            case DC_128_PRED:
                splat_dc(dst, dstOff, stride, width, height, (bitdepth_max + 1) >> 1);
                break;
            case TOP_DC_PRED:
                splat_dc(dst, dstOff, stride, width, height,
                        dc_gen_top(topleft, topleftOff, width));
                break;
            case LEFT_DC_PRED:
                splat_dc(dst, dstOff, stride, width, height,
                        dc_gen_left(topleft, topleftOff, height));
                break;
            case HOR_PRED:
                ipred_h(dst, dstOff, stride, topleft, topleftOff, width, height);
                break;
            case VERT_PRED:
                ipred_v(dst, dstOff, stride, topleft, topleftOff, width, height);
                break;
            case PAETH_PRED:
                ipred_paeth(dst, dstOff, stride, topleft, topleftOff, width, height);
                break;
            case SMOOTH_PRED:
                ipred_smooth(dst, dstOff, stride, topleft, topleftOff, width, height);
                break;
            case SMOOTH_V_PRED:
                ipred_smooth_v(dst, dstOff, stride, topleft, topleftOff, width, height);
                break;
            case SMOOTH_H_PRED:
                ipred_smooth_h(dst, dstOff, stride, topleft, topleftOff, width, height);
                break;
            case Z1_PRED:
                ipred_z1(dst, dstOff, stride, topleft, topleftOff, width, height, angle, bitdepth_max);
                break;
            case Z2_PRED:
                ipred_z2(dst, dstOff, stride, topleft, topleftOff, width, height, angle,
                        max_width, max_height, bitdepth_max);
                break;
            case Z3_PRED:
                ipred_z3(dst, dstOff, stride, topleft, topleftOff, width, height, angle, bitdepth_max);
                break;
            case FILTER_PRED:
                ipred_filter(dst, dstOff, stride, topleft, topleftOff, width, height, angle, bitdepth_max);
                break;
            default:
                throw new IllegalArgumentException("Unknown intra prediction mode: " + mode);
        }
    }

    // ---- DC & CfL helpers ----

    private static void splat_dc(short[] dst, int dstOff, int stride,
                                 int width, int height, int dc) {
        short val = (short) dc;
        for (int y = 0; y < height; y++) {
            int row = dstOff + y * stride;
            Arrays.fill(dst, row, row + width, val);
        }
    }

    private static void cfl_pred_core(short[] dst, int dstOff, int stride,
                                      int width, int height, int dc,
                                      short[] ac, int alpha, int bitdepth_max) {
        IntVector vDc = IntVector.broadcast(I_SPECIES, dc);
        IntVector vZero = IntVector.zero(I_SPECIES);
        IntVector vMax = IntVector.broadcast(I_SPECIES, bitdepth_max);
        int acRow = 0;
        for (int y = 0; y < height; y++) {
            int dstRow = dstOff + y * stride;
            int x = 0;
            for (; x + 4 <= width; x += 4) {
                ShortVector sv = ShortVector.fromArray(S_SPECIES_4, ac, acRow + x);
                IntVector vDiff = ((IntVector) sv.castShape(I_SPECIES, 0)).mul(alpha);
                IntVector vAbs = vDiff.abs().add(32).lanewise(VectorOperators.ASHR, 6);
                VectorMask<Integer> ge0 = vDiff.compare(VectorOperators.GE, 0);
                IntVector vSigned = vAbs.neg().blend(vAbs, ge0);
                IntVector vRes = vDc.add(vSigned).max(vZero).min(vMax);
                ((ShortVector) vRes.castShape(S_SPECIES_4, 0)).intoArray(dst, dstRow + x);
            }
            for (; x < width; x++) {
                int diff = alpha * ac[acRow + x];
                dst[dstRow + x] = (short) iclip_pixel(
                        dc + apply_sign((Math.abs(diff) + 32) >> 6, diff), bitdepth_max);
            }
            acRow += width;
        }
    }

    private static int dc_gen_top(short[] topleft, int topleftOff, int width) {
        int dc = width >> 1;
        for (int i = 0; i < width; i++) {
            dc += topleft[topleftOff + 1 + i] & 0xFFFF;
        }
        return dc >>> ctz(width);
    }

    private static int dc_gen_left(short[] topleft, int topleftOff, int height) {
        int dc = height >> 1;
        for (int i = 0; i < height; i++) {
            dc += topleft[topleftOff - (1 + i)] & 0xFFFF;
        }
        return dc >>> ctz(height);
    }

    private static int dc_gen(short[] topleft, int topleftOff,
                              int width, int height, int bitdepth_max) {
        int dc = (width + height) >> 1;
        for (int i = 0; i < width; i++) {
            dc += topleft[topleftOff + 1 + i] & 0xFFFF;
        }
        for (int i = 0; i < height; i++) {
            dc += topleft[topleftOff - (1 + i)] & 0xFFFF;
        }
        dc >>>= ctz(width + height);

        if (width != height) {
            boolean ratio4 = (width > height * 2 || height > width * 2);
            if (bitdepth_max == 255) {
                dc = (int) ((dc * (long) (ratio4 ? 0x3334 : 0x5556)) >>> 16);
            } else {
                dc = (int) ((dc * (long) (ratio4 ? 0x6667 : 0xAAAB)) >>> 17);
            }
        }
        return dc;
    }

    // ---- CfL public entry points ----

    public static void cfl_ac(int layout_idx, short[] ac, short[] ypx, int ypxOff,
                              int stride, int w_pad, int h_pad, int cw, int ch) {
        int ss_hor;
        int ss_ver;
        switch (layout_idx) {
            case 0: // I420
                ss_hor = 1;
                ss_ver = 1;
                break;
            case 1: // I422
                ss_hor = 1;
                ss_ver = 0;
                break;
            case 2: // I444
                ss_hor = 0;
                ss_ver = 0;
                break;
            default:
                throw new IllegalArgumentException("Invalid CfL layout index: " + layout_idx);
        }

        assert w_pad >= 0 && w_pad * 4 < cw;
        assert h_pad >= 0 && h_pad * 4 < ch;

        int shift = 1 + (ss_ver == 0 ? 1 : 0) + (ss_hor == 0 ? 1 : 0);
        int acRow = 0;
        int yRow = ypxOff;
        int yLim = ch - 4 * h_pad;
        int xLim = cw - 4 * w_pad;

        int y;
        for (y = 0; y < yLim; y++) {
            int x;
            for (x = 0; x < xLim; x++) {
                int ac_sum = ypx[yRow + (x << ss_hor)] & 0xFFFF;
                if (ss_hor != 0) {
                    ac_sum += ypx[yRow + x * 2 + 1] & 0xFFFF;
                }
                if (ss_ver != 0) {
                    ac_sum += ypx[yRow + (x << ss_hor) + stride] & 0xFFFF;
                    if (ss_hor != 0) {
                        ac_sum += ypx[yRow + x * 2 + 1 + stride] & 0xFFFF;
                    }
                }
                ac[acRow + x] = (short) (ac_sum << shift);
            }
            if (x < cw) {
                Arrays.fill(ac, acRow + x, acRow + cw, ac[acRow + x - 1]);
            }
            acRow += cw;
            yRow += stride << ss_ver;
        }
        for (; y < ch; y++) {
            System.arraycopy(ac, acRow - cw, ac, acRow, cw);
            acRow += cw;
        }

        int total = cw * ch;
        int log2sz = ctz(cw) + ctz(ch);
        int sum = (1 << log2sz) >> 1;
        IntVector vSum = IntVector.zero(I_SPECIES);
        int i = 0;
        for (; i + 4 <= total; i += 4) {
            ShortVector sv = ShortVector.fromArray(S_SPECIES_4, ac, i);
            vSum = vSum.add((IntVector) sv.castShape(I_SPECIES, 0));
        }
        sum += vSum.reduceLanes(VectorOperators.ADD);
        for (; i < total; i++) {
            sum += ac[i];
        }
        sum >>= log2sz;

        // subtract DC
        short sSum = (short) sum;
        int vLen = S_SPECIES_PREF.length();
        ShortVector vDc = ShortVector.broadcast(S_SPECIES_PREF, sSum);
        i = 0;
        for (; i + vLen <= total; i += vLen) {
            ShortVector sv = ShortVector.fromArray(S_SPECIES_PREF, ac, i);
            sv.sub(vDc).intoArray(ac, i);
        }
        for (; i < total; i++) {
            ac[i] = (short) (ac[i] - sSum);
        }
    }

    public static void cfl_pred(int mode, short[] dst, int dstOff, int stride,
                                short[] topleft, int topleftOff,
                                int width, int height, short[] ac, int alpha,
                                int bitdepth_max) {
        int dc;
        switch (mode) {
            case DC_PRED:
                dc = dc_gen(topleft, topleftOff, width, height, bitdepth_max);
                break;
            case DC_128_PRED:
                dc = (bitdepth_max + 1) >> 1;
                break;
            case TOP_DC_PRED:
                dc = dc_gen_top(topleft, topleftOff, width);
                break;
            case LEFT_DC_PRED:
                dc = dc_gen_left(topleft, topleftOff, height);
                break;
            default:
                throw new IllegalArgumentException("Invalid CfL mode: " + mode);
        }
        cfl_pred_core(dst, dstOff, stride, width, height, dc, ac, alpha, bitdepth_max);
    }

    public static void cfl_pred(short[] dst, int dstOff, int stride,
                                short[] topleft, int topleftOff,
                                int width, int height, short[] ac, int alpha,
                                int bitdepth_max) {
        cfl_pred(DC_PRED, dst, dstOff, stride, topleft, topleftOff,
                width, height, ac, alpha, bitdepth_max);
    }

    // ---- Palette prediction ----

    public static void pal_pred(short[] dst, int dstOff, int stride,
                                short[] pal, byte[] idx, int idxOff,
                                int w, int h) {
        int idxPos = idxOff;
        for (int y = 0; y < h; y++) {
            int row = dstOff + y * stride;
            for (int x = 0; x < w; x += 2) {
                int i = idx[idxPos++] & 0xFF;
                assert (i & 0x88) == 0;
                dst[row + x]     = pal[i & 7];
                dst[row + x + 1] = pal[i >> 4];
            }
        }
    }

    // ---- Basic directional & smooth predictors ----

    private static void ipred_v(short[] dst, int dstOff, int stride,
                                short[] topleft, int topleftOff,
                                int width, int height) {
        int topOff = topleftOff + 1;
        for (int y = 0; y < height; y++) {
            System.arraycopy(topleft, topOff, dst, dstOff + y * stride, width);
        }
    }

    private static void ipred_h(short[] dst, int dstOff, int stride,
                                short[] topleft, int topleftOff,
                                int width, int height) {
        for (int y = 0; y < height; y++) {
            int row = dstOff + y * stride;
            Arrays.fill(dst, row, row + width, topleft[topleftOff - (1 + y)]);
        }
    }

    private static void ipred_paeth(short[] dst, int dstOff, int stride,
                                    short[] tl_ptr, int tlOff,
                                    int width, int height) {
        int topleft = tl_ptr[tlOff] & 0xFFFF;
        IntVector vTopleft = IntVector.broadcast(I_SPECIES, topleft);
        IntVector vMask16 = IntVector.broadcast(I_SPECIES, 0xFFFF);

        for (int y = 0; y < height; y++) {
            int left = tl_ptr[tlOff - (y + 1)] & 0xFFFF;
            IntVector vLeft = IntVector.broadcast(I_SPECIES, left);
            int leftMinusTl = left - topleft;
            int dstRow = dstOff + y * stride;

            int x = 0;
            for (; x + 4 <= width; x += 4) {
                ShortVector svTop = ShortVector.fromArray(S_SPECIES_4, tl_ptr, tlOff + 1 + x);
                IntVector vTop = ((IntVector) svTop.castShape(I_SPECIES, 0)).and(vMask16);
                IntVector vBase = vTop.add(leftMinusTl);
                IntVector vLdiff = vLeft.sub(vBase).abs();
                IntVector vTdiff = vTop.sub(vBase).abs();
                IntVector vTldiff = vTopleft.sub(vBase).abs();

                VectorMask<Integer> mTop = vTdiff.compare(VectorOperators.LE, vTldiff);
                IntVector vRes = vTopleft.blend(vTop, mTop);
                VectorMask<Integer> mLeft = vLdiff.compare(VectorOperators.LE, vTdiff)
                        .and(vLdiff.compare(VectorOperators.LE, vTldiff));
                vRes = vRes.blend(vLeft, mLeft);
                ((ShortVector) vRes.castShape(S_SPECIES_4, 0)).intoArray(dst, dstRow + x);
            }
            for (; x < width; x++) {
                int top = tl_ptr[tlOff + 1 + x] & 0xFFFF;
                int base = left + top - topleft;
                int ldiff = Math.abs(left - base);
                int tdiff = Math.abs(top - base);
                int tldiff = Math.abs(topleft - base);

                dst[dstRow + x] = (short) (ldiff <= tdiff && ldiff <= tldiff ? left :
                        tdiff <= tldiff ? top : topleft);
            }
        }
    }

    private static void ipred_smooth(short[] dst, int dstOff, int stride,
                                     short[] topleft, int topleftOff,
                                     int width, int height) {
        int right = topleft[topleftOff + width] & 0xFFFF;
        int bottom = topleft[topleftOff - height] & 0xFFFF;
        IntVector vMask16 = IntVector.broadcast(I_SPECIES, 0xFFFF);
        IntVector v256 = IntVector.broadcast(I_SPECIES, 256);

        for (int y = 0; y < height; y++) {
            int wv = dav1d_sm_weights[height + y];
            int left = topleft[topleftOff - (1 + y)] & 0xFFFF;
            int base = (256 - wv) * bottom + 256;
            IntVector vBase = IntVector.broadcast(I_SPECIES, base);
            int dstRow = dstOff + y * stride;

            int x = 0;
            for (; x + 4 <= width; x += 4) {
                ShortVector svTop = ShortVector.fromArray(S_SPECIES_4, topleft, topleftOff + 1 + x);
                IntVector vTop = ((IntVector) svTop.castShape(I_SPECIES, 0)).and(vMask16);
                IntVector vWh = IntVector.fromArray(I_SPECIES, dav1d_sm_weights, width + x);
                IntVector vPred = vTop.mul(wv)
                        .add(vBase)
                        .add(vWh.mul(left))
                        .add(v256.sub(vWh).mul(right))
                        .lanewise(VectorOperators.ASHR, 9);
                ((ShortVector) vPred.castShape(S_SPECIES_4, 0)).intoArray(dst, dstRow + x);
            }
            for (; x < width; x++) {
                int wh = dav1d_sm_weights[width + x];
                int pred = wv * (topleft[topleftOff + 1 + x] & 0xFFFF) +
                           (256 - wv) * bottom +
                           wh * left +
                           (256 - wh) * right;
                dst[dstRow + x] = (short) ((pred + 256) >> 9);
            }
        }
    }

    private static void ipred_smooth_v(short[] dst, int dstOff, int stride,
                                       short[] topleft, int topleftOff,
                                       int width, int height) {
        int bottom = topleft[topleftOff - height] & 0xFFFF;
        IntVector vMask16 = IntVector.broadcast(I_SPECIES, 0xFFFF);

        for (int y = 0; y < height; y++) {
            int wv = dav1d_sm_weights[height + y];
            int base = (256 - wv) * bottom + 128;
            IntVector vBase = IntVector.broadcast(I_SPECIES, base);
            int dstRow = dstOff + y * stride;

            int x = 0;
            for (; x + 4 <= width; x += 4) {
                ShortVector svTop = ShortVector.fromArray(S_SPECIES_4, topleft, topleftOff + 1 + x);
                IntVector vTop = ((IntVector) svTop.castShape(I_SPECIES, 0)).and(vMask16);
                IntVector vPred = vTop.mul(wv).add(vBase).lanewise(VectorOperators.ASHR, 8);
                ((ShortVector) vPred.castShape(S_SPECIES_4, 0)).intoArray(dst, dstRow + x);
            }
            for (; x < width; x++) {
                int pred = wv * (topleft[topleftOff + 1 + x] & 0xFFFF) +
                           (256 - wv) * bottom;
                dst[dstRow + x] = (short) ((pred + 128) >> 8);
            }
        }
    }

    private static void ipred_smooth_h(short[] dst, int dstOff, int stride,
                                       short[] topleft, int topleftOff,
                                       int width, int height) {
        int right = topleft[topleftOff + width] & 0xFFFF;
        IntVector v256 = IntVector.broadcast(I_SPECIES, 256);

        for (int y = 0; y < height; y++) {
            int left = topleft[topleftOff - (y + 1)] & 0xFFFF;
            int dstRow = dstOff + y * stride;

            int x = 0;
            for (; x + 4 <= width; x += 4) {
                IntVector vWh = IntVector.fromArray(I_SPECIES, dav1d_sm_weights, width + x);
                IntVector vPred = vWh.mul(left)
                        .add(v256.sub(vWh).mul(right))
                        .add(128)
                        .lanewise(VectorOperators.ASHR, 8);
                ((ShortVector) vPred.castShape(S_SPECIES_4, 0)).intoArray(dst, dstRow + x);
            }
            for (; x < width; x++) {
                int wh = dav1d_sm_weights[width + x];
                int pred = wh * left + (256 - wh) * right;
                dst[dstRow + x] = (short) ((pred + 128) >> 8);
            }
        }
    }

    // ---- Edge filtering & upsampling for angular predictors ----

    private static int get_filter_strength(int wh, int angle, int is_sm) {
        if (is_sm != 0) {
            if (wh <= 8) {
                if (angle >= 64) return 2;
                if (angle >= 40) return 1;
            } else if (wh <= 16) {
                if (angle >= 48) return 2;
                if (angle >= 20) return 1;
            } else if (wh <= 24) {
                if (angle >= 4) return 3;
            } else {
                return 3;
            }
        } else {
            if (wh <= 8) {
                if (angle >= 56) return 1;
            } else if (wh <= 16) {
                if (angle >= 40) return 1;
            } else if (wh <= 24) {
                if (angle >= 32) return 3;
                if (angle >= 16) return 2;
                if (angle >=  8) return 1;
            } else if (wh <= 32) {
                if (angle >= 32) return 3;
                if (angle >=  4) return 2;
                return 1;
            } else {
                return 3;
            }
        }
        return 0;
    }

    private static void filter_edge(short[] out, int outOff, int sz,
                                    int lim_from, int lim_to,
                                    short[] in, int inOff, int from, int to,
                                    int strength) {
        assert strength > 0;
        int[] k = FILTER_EDGE_KERNEL[strength - 1];
        int i = 0;
        int lim1 = imin(sz, lim_from);
        for (; i < lim1; i++) {
            out[outOff + i] = in[inOff + iclip(i, from, to - 1)];
        }
        int lim2 = imin(lim_to, sz);
        for (; i < lim2; i++) {
            int s = 0;
            for (int j = 0; j < 5; j++) {
                s += (in[inOff + iclip(i - 2 + j, from, to - 1)] & 0xFFFF) * k[j];
            }
            out[outOff + i] = (short) ((s + 8) >> 4);
        }
        for (; i < sz; i++) {
            out[outOff + i] = in[inOff + iclip(i, from, to - 1)];
        }
    }

    private static int get_upsample(int wh, int angle, int is_sm) {
        return (angle < 40 && wh <= (16 >> is_sm)) ? 1 : 0;
    }

    private static void upsample_edge(short[] out, int outOff, int hsz,
                                      short[] in, int inOff, int from, int to,
                                      int bitdepth_max) {
        int i;
        for (i = 0; i < hsz - 1; i++) {
            out[outOff + i * 2] = in[inOff + iclip(i, from, to - 1)];

            int s = -(in[inOff + iclip(i - 1, from, to - 1)] & 0xFFFF)
                    + 9 * (in[inOff + iclip(i,     from, to - 1)] & 0xFFFF)
                    + 9 * (in[inOff + iclip(i + 1, from, to - 1)] & 0xFFFF)
                    -     (in[inOff + iclip(i + 2, from, to - 1)] & 0xFFFF);
            out[outOff + i * 2 + 1] = (short) iclip_pixel((s + 8) >> 4, bitdepth_max);
        }
        out[outOff + i * 2] = in[inOff + iclip(i, from, to - 1)];
    }

    // ---- Angular predictors (Z1, Z2, Z3) ----

    private static void ipred_z1(short[] dst, int dstOff, int stride,
                                 short[] topleft_in, int topleftOff,
                                 int width, int height, int angle,
                                 int bitdepth_max) {
        int is_sm = (angle >> 9) & 0x1;
        int enable_intra_edge_filter = angle >> 10;
        angle &= 511;
        assert angle < 90;
        int dx = dav1d_dr_intra_derivative[angle >> 1];
        short[] top_out = null;
        short[] top;
        int topOff;
        int max_base_x;
        int upsample_above = enable_intra_edge_filter != 0
                ? get_upsample(width + height, 90 - angle, is_sm) : 0;
        if (upsample_above != 0) {
            top_out = new short[64 + 64];
            upsample_edge(top_out, 0, width + height, topleft_in, topleftOff + 1,
                    -1, width + imin(width, height), bitdepth_max);
            top = top_out;
            topOff = 0;
            max_base_x = 2 * (width + height) - 2;
            dx <<= 1;
        } else {
            int filter_strength = enable_intra_edge_filter != 0
                    ? get_filter_strength(width + height, 90 - angle, is_sm) : 0;
            if (filter_strength != 0) {
                top_out = new short[64 + 64];
                filter_edge(top_out, 0, width + height, 0, width + height,
                        topleft_in, topleftOff + 1, -1, width + imin(width, height),
                        filter_strength);
                top = top_out;
                topOff = 0;
                max_base_x = width + height - 1;
            } else {
                top = topleft_in;
                topOff = topleftOff + 1;
                max_base_x = width + imin(width, height) - 1;
            }
        }
        int base_inc = 1 + upsample_above;
        for (int y = 0, xpos = dx; y < height; y++, xpos += dx) {
            int frac = xpos & 0x3E;
            int invFrac = 64 - frac;
            int dstRow = dstOff + y * stride;

            for (int x = 0, base = xpos >> 6; x < width; x++, base += base_inc) {
                if (base < max_base_x) {
                    int v = (top[topOff + base] & 0xFFFF) * invFrac +
                            (top[topOff + base + 1] & 0xFFFF) * frac;
                    dst[dstRow + x] = (short) ((v + 32) >> 6);
                } else {
                    Arrays.fill(dst, dstRow + x, dstRow + width, top[topOff + max_base_x]);
                    break;
                }
            }
        }
    }

    private static void ipred_z2(short[] dst, int dstOff, int stride,
                                 short[] topleft_in, int topleftOff,
                                 int width, int height, int angle,
                                 int max_width, int max_height,
                                 int bitdepth_max) {
        int is_sm = (angle >> 9) & 0x1;
        int enable_intra_edge_filter = angle >> 10;
        angle &= 511;
        assert angle > 90 && angle < 180;
        int dy = dav1d_dr_intra_derivative[(angle - 90) >> 1];
        int dx = dav1d_dr_intra_derivative[(180 - angle) >> 1];
        int upsample_left = enable_intra_edge_filter != 0
                ? get_upsample(width + height, 180 - angle, is_sm) : 0;
        int upsample_above = enable_intra_edge_filter != 0
                ? get_upsample(width + height, angle - 90, is_sm) : 0;
        short[] edge = new short[64 + 64 + 1];
        int tlOff = 64;

        if (upsample_above != 0) {
            upsample_edge(edge, tlOff, width + 1, topleft_in, topleftOff,
                    0, width + 1, bitdepth_max);
            dx <<= 1;
        } else {
            int filter_strength = enable_intra_edge_filter != 0
                    ? get_filter_strength(width + height, angle - 90, is_sm) : 0;
            if (filter_strength != 0) {
                filter_edge(edge, tlOff + 1, width, 0, max_width,
                        topleft_in, topleftOff + 1, -1, width, filter_strength);
            } else {
                System.arraycopy(topleft_in, topleftOff + 1, edge, tlOff + 1, width);
            }
        }
        if (upsample_left != 0) {
            upsample_edge(edge, tlOff - height * 2, height + 1,
                    topleft_in, topleftOff - height, 0, height + 1, bitdepth_max);
            dy <<= 1;
        } else {
            int filter_strength = enable_intra_edge_filter != 0
                    ? get_filter_strength(width + height, 180 - angle, is_sm) : 0;
            if (filter_strength != 0) {
                filter_edge(edge, tlOff - height, height, height - max_height, height,
                        topleft_in, topleftOff - height, 0, height + 1, filter_strength);
            } else {
                System.arraycopy(topleft_in, topleftOff - height, edge, tlOff - height, height);
            }
        }
        edge[tlOff] = topleft_in[topleftOff];

        int base_inc_x = 1 + upsample_above;
        int leftOff = tlOff - (1 + upsample_left);
        for (int y = 0, xpos = ((1 + upsample_above) << 6) - dx; y < height;
             y++, xpos -= dx) {
            int base_x = xpos >> 6;
            int frac_x = xpos & 0x3E;
            int invFracX = 64 - frac_x;
            int dstRow = dstOff + y * stride;

            for (int x = 0, ypos = (y << (6 + upsample_left)) - dy; x < width;
                 x++, base_x += base_inc_x, ypos -= dy) {
                int v;
                if (base_x >= 0) {
                    v = (edge[tlOff + base_x] & 0xFFFF) * invFracX +
                        (edge[tlOff + base_x + 1] & 0xFFFF) * frac_x;
                } else {
                    int base_y = ypos >> 6;
                    assert base_y >= -(1 + upsample_left);
                    int frac_y = ypos & 0x3E;
                    v = (edge[leftOff - base_y] & 0xFFFF) * (64 - frac_y) +
                        (edge[leftOff - (base_y + 1)] & 0xFFFF) * frac_y;
                }
                dst[dstRow + x] = (short) ((v + 32) >> 6);
            }
        }
    }

    private static void ipred_z3(short[] dst, int dstOff, int stride,
                                 short[] topleft_in, int topleftOff,
                                 int width, int height, int angle,
                                 int bitdepth_max) {
        int is_sm = (angle >> 9) & 0x1;
        int enable_intra_edge_filter = angle >> 10;
        angle &= 511;
        assert angle > 180;
        int dy = dav1d_dr_intra_derivative[(270 - angle) >> 1];
        short[] left_out = null;
        short[] left;
        int leftOff;
        int max_base_y;
        int upsample_left = enable_intra_edge_filter != 0
                ? get_upsample(width + height, angle - 180, is_sm) : 0;
        if (upsample_left != 0) {
            left_out = new short[64 + 64];
            upsample_edge(left_out, 0, width + height,
                    topleft_in, topleftOff - (width + height),
                    imax(width - height, 0), width + height + 1, bitdepth_max);
            left = left_out;
            leftOff = 2 * (width + height) - 2;
            max_base_y = 2 * (width + height) - 2;
            dy <<= 1;
        } else {
            int filter_strength = enable_intra_edge_filter != 0
                    ? get_filter_strength(width + height, angle - 180, is_sm) : 0;
            if (filter_strength != 0) {
                left_out = new short[64 + 64];
                filter_edge(left_out, 0, width + height, 0, width + height,
                        topleft_in, topleftOff - (width + height),
                        imax(width - height, 0), width + height + 1,
                        filter_strength);
                left = left_out;
                leftOff = width + height - 1;
                max_base_y = width + height - 1;
            } else {
                left = topleft_in;
                leftOff = topleftOff - 1;
                max_base_y = height + imin(width, height) - 1;
            }
        }
        int base_inc = 1 + upsample_left;
        for (int x = 0, ypos = dy; x < width; x++, ypos += dy) {
            int frac = ypos & 0x3E;
            int invFrac = 64 - frac;

            for (int y = 0, base = ypos >> 6; y < height; y++, base += base_inc) {
                if (base < max_base_y) {
                    int v = (left[leftOff - base] & 0xFFFF) * invFrac +
                            (left[leftOff - (base + 1)] & 0xFFFF) * frac;
                    dst[dstOff + y * stride + x] = (short) ((v + 32) >> 6);
                } else {
                    short fill = left[leftOff - max_base_y];
                    do {
                        dst[dstOff + y * stride + x] = fill;
                    } while (++y < height);
                    break;
                }
            }
        }
    }

    // ---- Recursive filter intra predictor (up to 32x32 only) ----

    private static void ipred_filter(short[] dst, int dstOff, int stride,
                                     short[] topleft_in, int topleftOff,
                                     int width, int height, int filt_idx,
                                     int bitdepth_max) {
        filt_idx &= 511;
        assert filt_idx < 5;

        // tables.bin stores dav1d_filter_intra_taps in the non-x86 layout:
        // taps for pixel i (0..7) are at filter[i + 0, 8, 16, 24, 32, 40, 48].
        int[] filter = dav1d_filter_intra_taps[filt_idx];
        short[] topArr = topleft_in;
        int topOff = topleftOff + 1;
        int curDstOff = dstOff;

        for (int y = 0; y < height; y += 2) {
            short[] tlArr = topleft_in;
            int tlOff = topleftOff - y;
            short[] leftArr = topleft_in;
            int leftOff = tlOff - 1;
            int leftStride = -1;

            for (int x = 0; x < width; x += 4) {
                int p0 = tlArr[tlOff] & 0xFFFF;
                int p1 = topArr[topOff]     & 0xFFFF;
                int p2 = topArr[topOff + 1] & 0xFFFF;
                int p3 = topArr[topOff + 2] & 0xFFFF;
                int p4 = topArr[topOff + 3] & 0xFFFF;
                int p5 = leftArr[leftOff]              & 0xFFFF;
                int p6 = leftArr[leftOff + leftStride] & 0xFFFF;

                int ptrOff = curDstOff + x;
                int fltOff = 0;
                for (int yy = 0; yy < 2; yy++) {
                    for (int xx = 0; xx < 4; xx++, fltOff++) {
                        int acc = filter[fltOff     ] * p0 +
                                  filter[fltOff +  8] * p1 +
                                  filter[fltOff + 16] * p2 +
                                  filter[fltOff + 24] * p3 +
                                  filter[fltOff + 32] * p4 +
                                  filter[fltOff + 40] * p5 +
                                  filter[fltOff + 48] * p6;
                        dst[ptrOff + xx] = (short) iclip_pixel((acc + 8) >> 4, bitdepth_max);
                    }
                    ptrOff += stride;
                }
                leftArr = dst;
                leftOff = curDstOff + x + 3;
                leftStride = stride;
                topOff += 4;
                tlArr = topArr;
                tlOff = topOff - 1;
            }
            topArr = dst;
            topOff = curDstOff + stride;
            curDstOff += stride * 2;
        }
    }
}
