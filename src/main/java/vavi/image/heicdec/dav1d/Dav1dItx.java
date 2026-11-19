/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec.dav1d;

import java.util.Arrays;

import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.ShortVector;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorShape;
import jdk.incubator.vector.VectorSpecies;

import static vavi.image.heicdec.dav1d.Dav1dHeaders.*;


/**
 * Dav1dItx — Port of dav1d itx_1d.h, itx_1d.c, itx.h, and itx_tmpl.c.
 * Unified 8/10/12-bit inverse transforms using short[] pixel buffers (unsigned samples)
 * and int[] coefficient buffers.
 */
public final class Dav1dItx {

    private Dav1dItx() {}

    // enum Tx1dType (itx_1d.h)
    public static final int TX1D_DCT = 0;
    public static final int TX1D_ADST = 1;
    public static final int TX1D_IDENTITY = 2;
    public static final int TX1D_FLIPADST = 3;

    // Vector API species for hot row add+clip and intermediate shift+clip loops
    private static final VectorSpecies<Integer> INT_SPECIES = IntVector.SPECIES_PREFERRED;
    private static final VectorSpecies<Short> SHORT_SPECIES =
            INT_SPECIES.length() >= 4
                    ? VectorSpecies.of(short.class, VectorShape.forBitSize(INT_SPECIES.length() * 16))
                    : null;

    // Thread-local 64x64 scratch buffer to avoid per-block heap allocation
    private static final ThreadLocal<int[]> TMP_BUF = ThreadLocal.withInitial(() -> new int[64 * 64]);

    // Transform dimensions indexed by RectTxfmSize (TX_4X4..RTX_64X16): { w, h, lw, lh, shift }
    // Matches dav1d_txfm_dimensions[] (tables.c) and shift values in itx_tmpl.c
    private static final int[][] TX_INFO = new int[N_RECT_TX_SIZES][];

    static {
        TX_INFO[TX_4X4]    = new int[] {  4,  4, 0, 0, 0 };
        TX_INFO[TX_8X8]    = new int[] {  8,  8, 1, 1, 1 };
        TX_INFO[TX_16X16]  = new int[] { 16, 16, 2, 2, 2 };
        TX_INFO[TX_32X32]  = new int[] { 32, 32, 3, 3, 2 };
        TX_INFO[TX_64X64]  = new int[] { 64, 64, 4, 4, 2 };
        TX_INFO[RTX_4X8]   = new int[] {  4,  8, 0, 1, 0 };
        TX_INFO[RTX_8X4]   = new int[] {  8,  4, 1, 0, 0 };
        TX_INFO[RTX_8X16]  = new int[] {  8, 16, 1, 2, 1 };
        TX_INFO[RTX_16X8]  = new int[] { 16,  8, 2, 1, 1 };
        TX_INFO[RTX_16X32] = new int[] { 16, 32, 2, 3, 1 };
        TX_INFO[RTX_32X16] = new int[] { 32, 16, 3, 2, 1 };
        TX_INFO[RTX_32X64] = new int[] { 32, 64, 3, 4, 1 };
        TX_INFO[RTX_64X32] = new int[] { 64, 32, 4, 3, 1 };
        TX_INFO[RTX_4X16]  = new int[] {  4, 16, 0, 2, 1 };
        TX_INFO[RTX_16X4]  = new int[] { 16,  4, 2, 0, 1 };
        TX_INFO[RTX_8X32]  = new int[] {  8, 32, 1, 3, 2 };
        TX_INFO[RTX_32X8]  = new int[] { 32,  8, 3, 1, 2 };
        TX_INFO[RTX_16X64] = new int[] { 16, 64, 2, 4, 2 };
        TX_INFO[RTX_64X16] = new int[] { 64, 16, 4, 2, 2 };
    }

    // 1D transform pairs { first_1d (horizontal, along w), second_1d (vertical, along h) }
    // indexed directly by TxfmType as assigned in dav1d_itx_dsp_init (itx_tmpl.c).
    // Note: In AV1 TxfmType naming (V_H), e.g. ADST_DCT has vertical=ADST and horizontal=DCT,
    // which matches dav1d_itx_dsp_init's mapping to inv_txfm_add_dct_adst -> { DCT, ADST }.
    private static final int[][] TX1D_TYPES = new int[N_TX_TYPES][];

    static {
        TX1D_TYPES[DCT_DCT]           = new int[] { TX1D_DCT,      TX1D_DCT };
        TX1D_TYPES[ADST_DCT]          = new int[] { TX1D_DCT,      TX1D_ADST };
        TX1D_TYPES[DCT_ADST]          = new int[] { TX1D_ADST,     TX1D_DCT };
        TX1D_TYPES[ADST_ADST]         = new int[] { TX1D_ADST,     TX1D_ADST };
        TX1D_TYPES[FLIPADST_DCT]      = new int[] { TX1D_DCT,      TX1D_FLIPADST };
        TX1D_TYPES[DCT_FLIPADST]      = new int[] { TX1D_FLIPADST, TX1D_DCT };
        TX1D_TYPES[FLIPADST_FLIPADST] = new int[] { TX1D_FLIPADST, TX1D_FLIPADST };
        TX1D_TYPES[ADST_FLIPADST]     = new int[] { TX1D_FLIPADST, TX1D_ADST };
        TX1D_TYPES[FLIPADST_ADST]     = new int[] { TX1D_ADST,     TX1D_FLIPADST };
        TX1D_TYPES[IDTX]              = new int[] { TX1D_IDENTITY, TX1D_IDENTITY };
        TX1D_TYPES[V_DCT]             = new int[] { TX1D_IDENTITY, TX1D_DCT };
        TX1D_TYPES[H_DCT]             = new int[] { TX1D_DCT,      TX1D_IDENTITY };
        TX1D_TYPES[V_ADST]            = new int[] { TX1D_IDENTITY, TX1D_ADST };
        TX1D_TYPES[H_ADST]            = new int[] { TX1D_ADST,     TX1D_IDENTITY };
        TX1D_TYPES[V_FLIPADST]        = new int[] { TX1D_IDENTITY, TX1D_FLIPADST };
        TX1D_TYPES[H_FLIPADST]        = new int[] { TX1D_FLIPADST, TX1D_IDENTITY };
    }

    /**
     * Perform 2D inverse transform and add to destination pixel buffer.
     * Matches Dav1dInvTxfmDSPContext.itxfm_add[tx][txtp].
     * Zeroes the used coefficients in {@code cf} starting at {@code cfOff}.
     *
     * @param tx           RectTxfmSize (TX_4X4..RTX_64X16)
     * @param txtp         TxfmType (DCT_DCT..WHT_WHT)
     * @param dst          destination pixel buffer (unsigned samples in short)
     * @param dstOff       pixel offset in dst
     * @param stride       row stride in pixels
     * @param cf           coefficient buffer (zeroed on return)
     * @param cfOff        offset in cf
     * @param eob          end-of-block index (>= 0)
     * @param bitdepth_max 255 for 8-bit, 1023 for 10-bit, 4095 for 12-bit
     */
    public static void itxfm_add(int tx, int txtp,
                                 short[] dst, int dstOff, int stride,
                                 int[] cf, int cfOff, int eob, int bitdepth_max) {
        if (txtp == WHT_WHT) {
            inv_txfm_add_wht_wht_4x4(dst, dstOff, stride, cf, cfOff, bitdepth_max);
            return;
        }

        final int[] info = TX_INFO[tx];
        final int w = info[0];
        final int h = info[1];
        final int lw = info[2];
        final int lh = info[3];
        final int shift = info[4];

        final boolean is_rect2 = (w * 2 == h) || (h * 2 == w);
        final int rnd = (1 << shift) >> 1;

        // DC-only fast path (txtp == DCT_DCT && eob == 0)
        if (eob == 0 && txtp == DCT_DCT) {
            int dc = cf[cfOff];
            cf[cfOff] = 0;
            if (is_rect2)
                dc = (dc * 181 + 128) >> 8;
            dc = (dc * 181 + 128) >> 8;
            dc = (dc + rnd) >> shift;
            dc = (dc * 181 + 128 + 2048) >> 12;
            add_dc_clip(dst, dstOff, stride, w, h, dc, bitdepth_max);
            return;
        }

        final int[] txtps = TX1D_TYPES[txtp];
        final int firstType = txtps[0];
        final int secondType = txtps[1];
        final int sh = imin(h, 32);
        final int sw = imin(w, 32);

        final int row_clip_min, col_clip_min;
        if (bitdepth_max == 255) {
            row_clip_min = Short.MIN_VALUE;
            col_clip_min = Short.MIN_VALUE;
        } else {
            row_clip_min = (~bitdepth_max) << 7;
            col_clip_min = (~bitdepth_max) << 5;
        }
        final int row_clip_max = ~row_clip_min;
        final int col_clip_max = ~col_clip_min;

        final int[] tmp = TMP_BUF.get();

        // Determine upper bound on non-zero rows in first 1D transform
        final int last_nonzero_col;
        if (secondType == TX1D_IDENTITY && firstType != TX1D_IDENTITY) {
            last_nonzero_col = imin(sh - 1, eob);
        } else if (firstType == TX1D_IDENTITY && secondType != TX1D_IDENTITY) {
            last_nonzero_col = eob >> (lw + 2);
        } else if (eob == 0) {
            last_nonzero_col = 0;
        } else {
            last_nonzero_col = sh - 1;
        }

        // First 1D transform (horizontal, along w)
        for (int y = 0, rowOff = 0; y <= last_nonzero_col; y++, rowOff += w) {
            int nz = 0;
            if (is_rect2) {
                for (int x = 0; x < sw; x++) {
                    int v = cf[cfOff + y + x * sh];
                    nz |= v;
                    tmp[rowOff + x] = (v * 181 + 128) >> 8;
                }
            } else {
                for (int x = 0; x < sw; x++) {
                    int v = cf[cfOff + y + x * sh];
                    nz |= v;
                    tmp[rowOff + x] = v;
                }
            }
            if (nz != 0) {
                inv_tx1d(lw, firstType, tmp, rowOff, 1, row_clip_min, row_clip_max);
            } else if (w > sw) {
                Arrays.fill(tmp, rowOff + sw, rowOff + w, 0);
            }
        }
        if (last_nonzero_col + 1 < sh) {
            Arrays.fill(tmp, (last_nonzero_col + 1) * w, sh * w, 0);
        }

        // Zero used coefficients (exact side effect of itx_tmpl.c)
        Arrays.fill(cf, cfOff, cfOff + sw * sh, 0);

        // Intermediate shift + clip
        final int n = w * sh;
        int i = 0;
        final int upper = INT_SPECIES.loopBound(n);
        if (upper > 0) {
            final IntVector rndV = IntVector.broadcast(INT_SPECIES, rnd);
            final IntVector minV = IntVector.broadcast(INT_SPECIES, col_clip_min);
            final IntVector maxV = IntVector.broadcast(INT_SPECIES, col_clip_max);
            for (; i < upper; i += INT_SPECIES.length()) {
                IntVector v = IntVector.fromArray(INT_SPECIES, tmp, i);
                v.add(rndV).lanewise(VectorOperators.ASHR, shift)
                        .max(minV).min(maxV)
                        .intoArray(tmp, i);
            }
        }
        for (; i < n; i++) {
            tmp[i] = iclip((tmp[i] + rnd) >> shift, col_clip_min, col_clip_max);
        }

        // Second 1D transform (vertical, along h)
        for (int x = 0; x < w; x++) {
            inv_tx1d(lh, secondType, tmp, x, w, col_clip_min, col_clip_max);
        }

        // Final add + clip to dst
        add_tmp_clip(dst, dstOff, stride, tmp, w, h, bitdepth_max);
    }

    private static void add_dc_clip(short[] dst, int dstOff, int stride,
                                    int w, int h, int dc, int bitdepth_max) {
        if (SHORT_SPECIES != null && w >= INT_SPECIES.length()) {
            final int vlen = INT_SPECIES.length();
            final int upper = INT_SPECIES.loopBound(w);
            final IntVector dcV = IntVector.broadcast(INT_SPECIES, dc);
            final IntVector zeroV = IntVector.zero(INT_SPECIES);
            final IntVector maxV = IntVector.broadcast(INT_SPECIES, bitdepth_max);
            for (int y = 0, rowOff = dstOff; y < h; y++, rowOff += stride) {
                int x = 0;
                for (; x < upper; x += vlen) {
                    ShortVector sv = ShortVector.fromArray(SHORT_SPECIES, dst, rowOff + x);
                    IntVector dv = (IntVector) sv.convertShape(VectorOperators.ZERO_EXTEND_S2I, INT_SPECIES, 0);
                    IntVector res = dv.add(dcV).max(zeroV).min(maxV);
                    ShortVector out = (ShortVector) res.convertShape(VectorOperators.I2S, SHORT_SPECIES, 0);
                    out.intoArray(dst, rowOff + x);
                }
                for (; x < w; x++) {
                    dst[rowOff + x] = (short) iclip_pixel((dst[rowOff + x] & 0xFFFF) + dc, bitdepth_max);
                }
            }
        } else {
            for (int y = 0, rowOff = dstOff; y < h; y++, rowOff += stride) {
                for (int x = 0; x < w; x++) {
                    dst[rowOff + x] = (short) iclip_pixel((dst[rowOff + x] & 0xFFFF) + dc, bitdepth_max);
                }
            }
        }
    }

    private static void add_tmp_clip(short[] dst, int dstOff, int stride,
                                     int[] tmp, int w, int h, int bitdepth_max) {
        if (SHORT_SPECIES != null && w >= INT_SPECIES.length()) {
            final int vlen = INT_SPECIES.length();
            final int upper = INT_SPECIES.loopBound(w);
            final IntVector eightV = IntVector.broadcast(INT_SPECIES, 8);
            final IntVector zeroV = IntVector.zero(INT_SPECIES);
            final IntVector maxV = IntVector.broadcast(INT_SPECIES, bitdepth_max);
            for (int y = 0, rowOff = dstOff, cOff = 0; y < h; y++, rowOff += stride, cOff += w) {
                int x = 0;
                for (; x < upper; x += vlen) {
                    ShortVector sv = ShortVector.fromArray(SHORT_SPECIES, dst, rowOff + x);
                    IntVector dv = (IntVector) sv.convertShape(VectorOperators.ZERO_EXTEND_S2I, INT_SPECIES, 0);
                    IntVector cv = IntVector.fromArray(INT_SPECIES, tmp, cOff + x);
                    IntVector res = dv.add(cv.add(eightV).lanewise(VectorOperators.ASHR, 4))
                            .max(zeroV).min(maxV);
                    ShortVector out = (ShortVector) res.convertShape(VectorOperators.I2S, SHORT_SPECIES, 0);
                    out.intoArray(dst, rowOff + x);
                }
                for (; x < w; x++) {
                    dst[rowOff + x] = (short) iclip_pixel(
                            (dst[rowOff + x] & 0xFFFF) + ((tmp[cOff + x] + 8) >> 4), bitdepth_max);
                }
            }
        } else {
            for (int y = 0, rowOff = dstOff, cOff = 0; y < h; y++, rowOff += stride, cOff += w) {
                for (int x = 0; x < w; x++) {
                    dst[rowOff + x] = (short) iclip_pixel(
                            (dst[rowOff + x] & 0xFFFF) + ((tmp[cOff + x] + 8) >> 4), bitdepth_max);
                }
            }
        }
    }

    private static void inv_txfm_add_wht_wht_4x4(short[] dst, int dstOff, int stride,
                                                 int[] cf, int cfOff, int bitdepth_max) {
        final int[] tmp = TMP_BUF.get();
        for (int y = 0, cOff = 0; y < 4; y++, cOff += 4) {
            for (int x = 0; x < 4; x++) {
                tmp[cOff + x] = cf[cfOff + y + x * 4] >> 2;
            }
            dav1d_inv_wht4_1d(tmp, cOff, 1);
        }
        Arrays.fill(cf, cfOff, cfOff + 16, 0);

        for (int x = 0; x < 4; x++) {
            dav1d_inv_wht4_1d(tmp, x, 4);
        }

        for (int y = 0, rowOff = dstOff, cOff = 0; y < 4; y++, rowOff += stride, cOff += 4) {
            for (int x = 0; x < 4; x++) {
                dst[rowOff + x] = (short) iclip_pixel((dst[rowOff + x] & 0xFFFF) + tmp[cOff + x], bitdepth_max);
            }
        }
    }

    // ---- 1D Inverse Transforms (itx_1d.c) ----

    private static void inv_tx1d(int logSize, int type, int[] c, int off, int stride, int min, int max) {
        switch (logSize) {
            case 0: // 4
                switch (type) {
                    case TX1D_DCT:      inv_dct4_1d_internal(c, off, stride, min, max, false); break;
                    case TX1D_ADST:     inv_adst4_1d_internal(c, off, stride, off, stride); break;
                    case TX1D_FLIPADST: inv_adst4_1d_internal(c, off, stride, off + 3 * stride, -stride); break;
                    case TX1D_IDENTITY: inv_identity4_1d(c, off, stride); break;
                }
                break;
            case 1: // 8
                switch (type) {
                    case TX1D_DCT:      inv_dct8_1d_internal(c, off, stride, min, max, false); break;
                    case TX1D_ADST:     inv_adst8_1d_internal(c, off, stride, min, max, off, stride); break;
                    case TX1D_FLIPADST: inv_adst8_1d_internal(c, off, stride, min, max, off + 7 * stride, -stride); break;
                    case TX1D_IDENTITY: inv_identity8_1d(c, off, stride); break;
                }
                break;
            case 2: // 16
                switch (type) {
                    case TX1D_DCT:      inv_dct16_1d_internal(c, off, stride, min, max, false); break;
                    case TX1D_ADST:     inv_adst16_1d_internal(c, off, stride, min, max, off, stride); break;
                    case TX1D_FLIPADST: inv_adst16_1d_internal(c, off, stride, min, max, off + 15 * stride, -stride); break;
                    case TX1D_IDENTITY: inv_identity16_1d(c, off, stride); break;
                }
                break;
            case 3: // 32
                switch (type) {
                    case TX1D_DCT:      inv_dct32_1d_internal(c, off, stride, min, max, false); break;
                    case TX1D_IDENTITY: inv_identity32_1d(c, off, stride); break;
                }
                break;
            case 4: // 64
                inv_dct64_1d(c, off, stride, min, max);
                break;
        }
    }

    private static void inv_dct4_1d_internal(int[] c, int off, int stride,
                                             int min, int max, boolean tx64) {
        final int in0 = c[off], in1 = c[off + stride];

        int t0, t1, t2, t3;
        if (tx64) {
            t0 = t1 = (in0 * 181 + 128) >> 8;
            t2 = (in1 * 1567 + 2048) >> 12;
            t3 = (in1 * 3784 + 2048) >> 12;
        } else {
            final int in2 = c[off + 2 * stride], in3 = c[off + 3 * stride];

            t0 = ((in0 + in2) * 181 + 128) >> 8;
            t1 = ((in0 - in2) * 181 + 128) >> 8;
            t2 = ((in1 *  1567         - in3 * (3784 - 4096) + 2048) >> 12) - in3;
            t3 = ((in1 * (3784 - 4096) + in3 *  1567         + 2048) >> 12) + in1;
        }

        c[off]              = iclip(t0 + t3, min, max);
        c[off +     stride] = iclip(t1 + t2, min, max);
        c[off + 2 * stride] = iclip(t1 - t2, min, max);
        c[off + 3 * stride] = iclip(t0 - t3, min, max);
    }

    private static void inv_dct8_1d_internal(int[] c, int off, int stride,
                                             int min, int max, boolean tx64) {
        inv_dct4_1d_internal(c, off, stride << 1, min, max, tx64);

        final int in1 = c[off + stride], in3 = c[off + 3 * stride];

        int t4a, t5a, t6a, t7a;
        if (tx64) {
            t4a = (in1 *   799 + 2048) >> 12;
            t5a = (in3 * -2276 + 2048) >> 12;
            t6a = (in3 *  3406 + 2048) >> 12;
            t7a = (in1 *  4017 + 2048) >> 12;
        } else {
            final int in5 = c[off + 5 * stride], in7 = c[off + 7 * stride];

            t4a = ((in1 *   799         - in7 * (4017 - 4096) + 2048) >> 12) - in7;
            t5a =  (in5 *  1703         - in3 *  1138         + 1024) >> 11;
            t6a =  (in5 *  1138         + in3 *  1703         + 1024) >> 11;
            t7a = ((in1 * (4017 - 4096) + in7 *   799         + 2048) >> 12) + in1;
        }

        final int t4  = iclip(t4a + t5a, min, max);
                  t5a = iclip(t4a - t5a, min, max);
        final int t7  = iclip(t7a + t6a, min, max);
                  t6a = iclip(t7a - t6a, min, max);

        final int t5  = ((t6a - t5a) * 181 + 128) >> 8;
        final int t6  = ((t6a + t5a) * 181 + 128) >> 8;

        final int t0 = c[off];
        final int t1 = c[off + 2 * stride];
        final int t2 = c[off + 4 * stride];
        final int t3 = c[off + 6 * stride];

        c[off]              = iclip(t0 + t7, min, max);
        c[off +     stride] = iclip(t1 + t6, min, max);
        c[off + 2 * stride] = iclip(t2 + t5, min, max);
        c[off + 3 * stride] = iclip(t3 + t4, min, max);
        c[off + 4 * stride] = iclip(t3 - t4, min, max);
        c[off + 5 * stride] = iclip(t2 - t5, min, max);
        c[off + 6 * stride] = iclip(t1 - t6, min, max);
        c[off + 7 * stride] = iclip(t0 - t7, min, max);
    }

    private static void inv_dct16_1d_internal(int[] c, int off, int stride,
                                              int min, int max, boolean tx64) {
        inv_dct8_1d_internal(c, off, stride << 1, min, max, tx64);

        final int in1 = c[off + stride],     in3 = c[off + 3 * stride];
        final int in5 = c[off + 5 * stride], in7 = c[off + 7 * stride];

        int t8a, t9a, t10a, t11a, t12a, t13a, t14a, t15a;
        if (tx64) {
            t8a  = (in1 *   401 + 2048) >> 12;
            t9a  = (in7 * -2598 + 2048) >> 12;
            t10a = (in5 *  1931 + 2048) >> 12;
            t11a = (in3 * -1189 + 2048) >> 12;
            t12a = (in3 *  3920 + 2048) >> 12;
            t13a = (in5 *  3612 + 2048) >> 12;
            t14a = (in7 *  3166 + 2048) >> 12;
            t15a = (in1 *  4076 + 2048) >> 12;
        } else {
            final int in9  = c[off +  9 * stride], in11 = c[off + 11 * stride];
            final int in13 = c[off + 13 * stride], in15 = c[off + 15 * stride];

            t8a  = ((in1  *   401         - in15 * (4076 - 4096) + 2048) >> 12) - in15;
            t9a  =  (in9  *  1583         - in7  *  1299         + 1024) >> 11;
            t10a = ((in5  *  1931         - in11 * (3612 - 4096) + 2048) >> 12) - in11;
            t11a = ((in13 * (3920 - 4096) - in3  *  1189         + 2048) >> 12) + in13;
            t12a = ((in13 *  1189         + in3  * (3920 - 4096) + 2048) >> 12) + in3;
            t13a = ((in5  * (3612 - 4096) + in11 *  1931         + 2048) >> 12) + in5;
            t14a =  (in9  *  1299         + in7  *  1583         + 1024) >> 11;
            t15a = ((in1  * (4076 - 4096) + in15 *   401         + 2048) >> 12) + in1;
        }

        int t8  = iclip(t8a  + t9a,  min, max);
        int t9  = iclip(t8a  - t9a,  min, max);
        int t10 = iclip(t11a - t10a, min, max);
        int t11 = iclip(t11a + t10a, min, max);
        int t12 = iclip(t12a + t13a, min, max);
        int t13 = iclip(t12a - t13a, min, max);
        int t14 = iclip(t15a - t14a, min, max);
        int t15 = iclip(t15a + t14a, min, max);

        t9a  = ((  t14 *  1567         - t9  * (3784 - 4096)  + 2048) >> 12) - t9;
        t14a = ((  t14 * (3784 - 4096) + t9  *  1567          + 2048) >> 12) + t14;
        t10a = ((-(t13 * (3784 - 4096) + t10 *  1567)         + 2048) >> 12) - t13;
        t13a = ((  t13 *  1567         - t10 * (3784 - 4096)  + 2048) >> 12) - t10;

        t8a  = iclip(t8   + t11,  min, max);
        t9   = iclip(t9a  + t10a, min, max);
        t10  = iclip(t9a  - t10a, min, max);
        t11a = iclip(t8   - t11,  min, max);
        t12a = iclip(t15  - t12,  min, max);
        t13  = iclip(t14a - t13a, min, max);
        t14  = iclip(t14a + t13a, min, max);
        t15a = iclip(t15  + t12,  min, max);

        t10a = ((t13  - t10)  * 181 + 128) >> 8;
        t13a = ((t13  + t10)  * 181 + 128) >> 8;
        t11  = ((t12a - t11a) * 181 + 128) >> 8;
        t12  = ((t12a + t11a) * 181 + 128) >> 8;

        final int t0 = c[off];
        final int t1 = c[off +  2 * stride];
        final int t2 = c[off +  4 * stride];
        final int t3 = c[off +  6 * stride];
        final int t4 = c[off +  8 * stride];
        final int t5 = c[off + 10 * stride];
        final int t6 = c[off + 12 * stride];
        final int t7 = c[off + 14 * stride];

        c[off]               = iclip(t0 + t15a, min, max);
        c[off +      stride] = iclip(t1 + t14,  min, max);
        c[off +  2 * stride] = iclip(t2 + t13a, min, max);
        c[off +  3 * stride] = iclip(t3 + t12,  min, max);
        c[off +  4 * stride] = iclip(t4 + t11,  min, max);
        c[off +  5 * stride] = iclip(t5 + t10a, min, max);
        c[off +  6 * stride] = iclip(t6 + t9,   min, max);
        c[off +  7 * stride] = iclip(t7 + t8a,  min, max);
        c[off +  8 * stride] = iclip(t7 - t8a,  min, max);
        c[off +  9 * stride] = iclip(t6 - t9,   min, max);
        c[off + 10 * stride] = iclip(t5 - t10a, min, max);
        c[off + 11 * stride] = iclip(t4 - t11,  min, max);
        c[off + 12 * stride] = iclip(t3 - t12,  min, max);
        c[off + 13 * stride] = iclip(t2 - t13a, min, max);
        c[off + 14 * stride] = iclip(t1 - t14,  min, max);
        c[off + 15 * stride] = iclip(t0 - t15a, min, max);
    }

    private static void inv_dct32_1d_internal(int[] c, int off, int stride,
                                              int min, int max, boolean tx64) {
        inv_dct16_1d_internal(c, off, stride << 1, min, max, tx64);

        final int in1  = c[off +  1 * stride], in3  = c[off +  3 * stride];
        final int in5  = c[off +  5 * stride], in7  = c[off +  7 * stride];
        final int in9  = c[off +  9 * stride], in11 = c[off + 11 * stride];
        final int in13 = c[off + 13 * stride], in15 = c[off + 15 * stride];

        int t16a, t17a, t18a, t19a, t20a, t21a, t22a, t23a;
        int t24a, t25a, t26a, t27a, t28a, t29a, t30a, t31a;
        if (tx64) {
            t16a = (in1  *   201 + 2048) >> 12;
            t17a = (in15 * -2751 + 2048) >> 12;
            t18a = (in9  *  1751 + 2048) >> 12;
            t19a = (in7  * -1380 + 2048) >> 12;
            t20a = (in5  *   995 + 2048) >> 12;
            t21a = (in11 * -2106 + 2048) >> 12;
            t22a = (in13 *  2440 + 2048) >> 12;
            t23a = (in3  *  -601 + 2048) >> 12;
            t24a = (in3  *  4052 + 2048) >> 12;
            t25a = (in13 *  3290 + 2048) >> 12;
            t26a = (in11 *  3513 + 2048) >> 12;
            t27a = (in5  *  3973 + 2048) >> 12;
            t28a = (in7  *  3857 + 2048) >> 12;
            t29a = (in9  *  3703 + 2048) >> 12;
            t30a = (in15 *  3035 + 2048) >> 12;
            t31a = (in1  *  4091 + 2048) >> 12;
        } else {
            final int in17 = c[off + 17 * stride], in19 = c[off + 19 * stride];
            final int in21 = c[off + 21 * stride], in23 = c[off + 23 * stride];
            final int in25 = c[off + 25 * stride], in27 = c[off + 27 * stride];
            final int in29 = c[off + 29 * stride], in31 = c[off + 31 * stride];

            t16a = ((in1  *   201         - in31 * (4091 - 4096) + 2048) >> 12) - in31;
            t17a = ((in17 * (3035 - 4096) - in15 *  2751         + 2048) >> 12) + in17;
            t18a = ((in9  *  1751         - in23 * (3703 - 4096) + 2048) >> 12) - in23;
            t19a = ((in25 * (3857 - 4096) - in7  *  1380         + 2048) >> 12) + in25;
            t20a = ((in5  *   995         - in27 * (3973 - 4096) + 2048) >> 12) - in27;
            t21a = ((in21 * (3513 - 4096) - in11 *  2106         + 2048) >> 12) + in21;
            t22a =  (in13 *  1220         - in19 *  1645         + 1024) >> 11;
            t23a = ((in29 * (4052 - 4096) - in3  *   601         + 2048) >> 12) + in29;
            t24a = ((in29 *   601         + in3  * (4052 - 4096) + 2048) >> 12) + in3;
            t25a =  (in13 *  1645         + in19 *  1220         + 1024) >> 11;
            t26a = ((in21 *  2106         + in11 * (3513 - 4096) + 2048) >> 12) + in11;
            t27a = ((in5  * (3973 - 4096) + in27 *   995         + 2048) >> 12) + in5;
            t28a = ((in25 *  1380         + in7  * (3857 - 4096) + 2048) >> 12) + in7;
            t29a = ((in9  * (3703 - 4096) + in23 *  1751         + 2048) >> 12) + in9;
            t30a = ((in17 *  2751         + in15 * (3035 - 4096) + 2048) >> 12) + in15;
            t31a = ((in1  * (4091 - 4096) + in31 *   201         + 2048) >> 12) + in1;
        }

        int t16 = iclip(t16a + t17a, min, max);
        int t17 = iclip(t16a - t17a, min, max);
        int t18 = iclip(t19a - t18a, min, max);
        int t19 = iclip(t19a + t18a, min, max);
        int t20 = iclip(t20a + t21a, min, max);
        int t21 = iclip(t20a - t21a, min, max);
        int t22 = iclip(t23a - t22a, min, max);
        int t23 = iclip(t23a + t22a, min, max);
        int t24 = iclip(t24a + t25a, min, max);
        int t25 = iclip(t24a - t25a, min, max);
        int t26 = iclip(t27a - t26a, min, max);
        int t27 = iclip(t27a + t26a, min, max);
        int t28 = iclip(t28a + t29a, min, max);
        int t29 = iclip(t28a - t29a, min, max);
        int t30 = iclip(t31a - t30a, min, max);
        int t31 = iclip(t31a + t30a, min, max);

        t17a = ((  t30 *   799         - t17 * (4017 - 4096)  + 2048) >> 12) - t17;
        t30a = ((  t30 * (4017 - 4096) + t17 *   799          + 2048) >> 12) + t30;
        t18a = ((-(t29 * (4017 - 4096) + t18 *   799)         + 2048) >> 12) - t29;
        t29a = ((  t29 *   799         - t18 * (4017 - 4096)  + 2048) >> 12) - t18;
        t21a =  (  t26 *  1703         - t21 *  1138          + 1024) >> 11;
        t26a =  (  t26 *  1138         + t21 *  1703          + 1024) >> 11;
        t22a =  (-(t25 *  1138         + t22 *  1703        ) + 1024) >> 11;
        t25a =  (  t25 *  1703         - t22 *  1138          + 1024) >> 11;

        t16a = iclip(t16  + t19,  min, max);
        t17  = iclip(t17a + t18a, min, max);
        t18  = iclip(t17a - t18a, min, max);
        t19a = iclip(t16  - t19,  min, max);
        t20a = iclip(t23  - t20,  min, max);
        t21  = iclip(t22a - t21a, min, max);
        t22  = iclip(t22a + t21a, min, max);
        t23a = iclip(t23  + t20,  min, max);
        t24a = iclip(t24  + t27,  min, max);
        t25  = iclip(t25a + t26a, min, max);
        t26  = iclip(t25a - t26a, min, max);
        t27a = iclip(t24  - t27,  min, max);
        t28a = iclip(t31  - t28,  min, max);
        t29  = iclip(t30a - t29a, min, max);
        t30  = iclip(t30a + t29a, min, max);
        t31a = iclip(t31  + t28,  min, max);

        t18a = ((  t29  *  1567         - t18  * (3784 - 4096)  + 2048) >> 12) - t18;
        t29a = ((  t29  * (3784 - 4096) + t18  *  1567          + 2048) >> 12) + t29;
        t19  = ((  t28a *  1567         - t19a * (3784 - 4096)  + 2048) >> 12) - t19a;
        t28  = ((  t28a * (3784 - 4096) + t19a *  1567          + 2048) >> 12) + t28a;
        t20  = ((-(t27a * (3784 - 4096) + t20a *  1567)         + 2048) >> 12) - t27a;
        t27  = ((  t27a *  1567         - t20a * (3784 - 4096)  + 2048) >> 12) - t20a;
        t21a = ((-(t26  * (3784 - 4096) + t21  *  1567)         + 2048) >> 12) - t26;
        t26a = ((  t26  *  1567         - t21  * (3784 - 4096)  + 2048) >> 12) - t21;

        t16  = iclip(t16a + t23a, min, max);
        t17a = iclip(t17  + t22,  min, max);
        t18  = iclip(t18a + t21a, min, max);
        t19a = iclip(t19  + t20,  min, max);
        t20a = iclip(t19  - t20,  min, max);
        t21  = iclip(t18a - t21a, min, max);
        t22a = iclip(t17  - t22,  min, max);
        t23  = iclip(t16a - t23a, min, max);
        t24  = iclip(t31a - t24a, min, max);
        t25a = iclip(t30  - t25,  min, max);
        t26  = iclip(t29a - t26a, min, max);
        t27a = iclip(t28  - t27,  min, max);
        t28a = iclip(t28  + t27,  min, max);
        t29  = iclip(t29a + t26a, min, max);
        t30a = iclip(t30  + t25,  min, max);
        t31  = iclip(t31a + t24a, min, max);

        t20  = ((t27a - t20a) * 181 + 128) >> 8;
        t27  = ((t27a + t20a) * 181 + 128) >> 8;
        t21a = ((t26  - t21 ) * 181 + 128) >> 8;
        t26a = ((t26  + t21 ) * 181 + 128) >> 8;
        t22  = ((t25a - t22a) * 181 + 128) >> 8;
        t25  = ((t25a + t22a) * 181 + 128) >> 8;
        t23a = ((t24  - t23 ) * 181 + 128) >> 8;
        t24a = ((t24  + t23 ) * 181 + 128) >> 8;

        final int t0  = c[off];
        final int t1  = c[off +  2 * stride];
        final int t2  = c[off +  4 * stride];
        final int t3  = c[off +  6 * stride];
        final int t4  = c[off +  8 * stride];
        final int t5  = c[off + 10 * stride];
        final int t6  = c[off + 12 * stride];
        final int t7  = c[off + 14 * stride];
        final int t8  = c[off + 16 * stride];
        final int t9  = c[off + 18 * stride];
        final int t10 = c[off + 20 * stride];
        final int t11 = c[off + 22 * stride];
        final int t12 = c[off + 24 * stride];
        final int t13 = c[off + 26 * stride];
        final int t14 = c[off + 28 * stride];
        final int t15 = c[off + 30 * stride];

        c[off]               = iclip(t0  + t31,  min, max);
        c[off +      stride] = iclip(t1  + t30a, min, max);
        c[off +  2 * stride] = iclip(t2  + t29,  min, max);
        c[off +  3 * stride] = iclip(t3  + t28a, min, max);
        c[off +  4 * stride] = iclip(t4  + t27,  min, max);
        c[off +  5 * stride] = iclip(t5  + t26a, min, max);
        c[off +  6 * stride] = iclip(t6  + t25,  min, max);
        c[off +  7 * stride] = iclip(t7  + t24a, min, max);
        c[off +  8 * stride] = iclip(t8  + t23a, min, max);
        c[off +  9 * stride] = iclip(t9  + t22,  min, max);
        c[off + 10 * stride] = iclip(t10 + t21a, min, max);
        c[off + 11 * stride] = iclip(t11 + t20,  min, max);
        c[off + 12 * stride] = iclip(t12 + t19a, min, max);
        c[off + 13 * stride] = iclip(t13 + t18,  min, max);
        c[off + 14 * stride] = iclip(t14 + t17a, min, max);
        c[off + 15 * stride] = iclip(t15 + t16,  min, max);
        c[off + 16 * stride] = iclip(t15 - t16,  min, max);
        c[off + 17 * stride] = iclip(t14 - t17a, min, max);
        c[off + 18 * stride] = iclip(t13 - t18,  min, max);
        c[off + 19 * stride] = iclip(t12 - t19a, min, max);
        c[off + 20 * stride] = iclip(t11 - t20,  min, max);
        c[off + 21 * stride] = iclip(t10 - t21a, min, max);
        c[off + 22 * stride] = iclip(t9  - t22,  min, max);
        c[off + 23 * stride] = iclip(t8  - t23a, min, max);
        c[off + 24 * stride] = iclip(t7  - t24a, min, max);
        c[off + 25 * stride] = iclip(t6  - t25,  min, max);
        c[off + 26 * stride] = iclip(t5  - t26a, min, max);
        c[off + 27 * stride] = iclip(t4  - t27,  min, max);
        c[off + 28 * stride] = iclip(t3  - t28a, min, max);
        c[off + 29 * stride] = iclip(t2  - t29,  min, max);
        c[off + 30 * stride] = iclip(t1  - t30a, min, max);
        c[off + 31 * stride] = iclip(t0  - t31,  min, max);
    }

    private static void inv_dct64_1d(int[] c, int off, int stride, int min, int max) {
        inv_dct32_1d_internal(c, off, stride << 1, min, max, true);

        final int in1  = c[off +  1 * stride], in3  = c[off +  3 * stride];
        final int in5  = c[off +  5 * stride], in7  = c[off +  7 * stride];
        final int in9  = c[off +  9 * stride], in11 = c[off + 11 * stride];
        final int in13 = c[off + 13 * stride], in15 = c[off + 15 * stride];
        final int in17 = c[off + 17 * stride], in19 = c[off + 19 * stride];
        final int in21 = c[off + 21 * stride], in23 = c[off + 23 * stride];
        final int in25 = c[off + 25 * stride], in27 = c[off + 27 * stride];
        final int in29 = c[off + 29 * stride], in31 = c[off + 31 * stride];

        int t32a = (in1  *   101 + 2048) >> 12;
        int t33a = (in31 * -2824 + 2048) >> 12;
        int t34a = (in17 *  1660 + 2048) >> 12;
        int t35a = (in15 * -1474 + 2048) >> 12;
        int t36a = (in9  *   897 + 2048) >> 12;
        int t37a = (in23 * -2191 + 2048) >> 12;
        int t38a = (in25 *  2359 + 2048) >> 12;
        int t39a = (in7  *  -700 + 2048) >> 12;
        int t40a = (in5  *   501 + 2048) >> 12;
        int t41a = (in27 * -2520 + 2048) >> 12;
        int t42a = (in21 *  2019 + 2048) >> 12;
        int t43a = (in11 * -1092 + 2048) >> 12;
        int t44a = (in13 *  1285 + 2048) >> 12;
        int t45a = (in19 * -1842 + 2048) >> 12;
        int t46a = (in29 *  2675 + 2048) >> 12;
        int t47a = (in3  *  -301 + 2048) >> 12;
        int t48a = (in3  *  4085 + 2048) >> 12;
        int t49a = (in29 *  3102 + 2048) >> 12;
        int t50a = (in19 *  3659 + 2048) >> 12;
        int t51a = (in13 *  3889 + 2048) >> 12;
        int t52a = (in11 *  3948 + 2048) >> 12;
        int t53a = (in21 *  3564 + 2048) >> 12;
        int t54a = (in27 *  3229 + 2048) >> 12;
        int t55a = (in5  *  4065 + 2048) >> 12;
        int t56a = (in7  *  4036 + 2048) >> 12;
        int t57a = (in25 *  3349 + 2048) >> 12;
        int t58a = (in23 *  3461 + 2048) >> 12;
        int t59a = (in9  *  3996 + 2048) >> 12;
        int t60a = (in15 *  3822 + 2048) >> 12;
        int t61a = (in17 *  3745 + 2048) >> 12;
        int t62a = (in31 *  2967 + 2048) >> 12;
        int t63a = (in1  *  4095 + 2048) >> 12;

        int t32 = iclip(t32a + t33a, min, max);
        int t33 = iclip(t32a - t33a, min, max);
        int t34 = iclip(t35a - t34a, min, max);
        int t35 = iclip(t35a + t34a, min, max);
        int t36 = iclip(t36a + t37a, min, max);
        int t37 = iclip(t36a - t37a, min, max);
        int t38 = iclip(t39a - t38a, min, max);
        int t39 = iclip(t39a + t38a, min, max);
        int t40 = iclip(t40a + t41a, min, max);
        int t41 = iclip(t40a - t41a, min, max);
        int t42 = iclip(t43a - t42a, min, max);
        int t43 = iclip(t43a + t42a, min, max);
        int t44 = iclip(t44a + t45a, min, max);
        int t45 = iclip(t44a - t45a, min, max);
        int t46 = iclip(t47a - t46a, min, max);
        int t47 = iclip(t47a + t46a, min, max);
        int t48 = iclip(t48a + t49a, min, max);
        int t49 = iclip(t48a - t49a, min, max);
        int t50 = iclip(t51a - t50a, min, max);
        int t51 = iclip(t51a + t50a, min, max);
        int t52 = iclip(t52a + t53a, min, max);
        int t53 = iclip(t52a - t53a, min, max);
        int t54 = iclip(t55a - t54a, min, max);
        int t55 = iclip(t55a + t54a, min, max);
        int t56 = iclip(t56a + t57a, min, max);
        int t57 = iclip(t56a - t57a, min, max);
        int t58 = iclip(t59a - t58a, min, max);
        int t59 = iclip(t59a + t58a, min, max);
        int t60 = iclip(t60a + t61a, min, max);
        int t61 = iclip(t60a - t61a, min, max);
        int t62 = iclip(t63a - t62a, min, max);
        int t63 = iclip(t63a + t62a, min, max);

        t33a = ((t33 * (4096 - 4076) + t62 *   401         + 2048) >> 12) - t33;
        t34a = ((t34 *  -401         + t61 * (4096 - 4076) + 2048) >> 12) - t61;
        t37a =  (t37 * -1299         + t58 *  1583         + 1024) >> 11;
        t38a =  (t38 * -1583         + t57 * -1299         + 1024) >> 11;
        t41a = ((t41 * (4096 - 3612) + t54 *  1931         + 2048) >> 12) - t41;
        t42a = ((t42 * -1931         + t53 * (4096 - 3612) + 2048) >> 12) - t53;
        t45a = ((t45 * -1189         + t50 * (3920 - 4096) + 2048) >> 12) + t50;
        t46a = ((t46 * (4096 - 3920) + t49 * -1189         + 2048) >> 12) - t46;
        t49a = ((t46 * -1189         + t49 * (3920 - 4096) + 2048) >> 12) + t49;
        t50a = ((t45 * (3920 - 4096) + t50 *  1189         + 2048) >> 12) + t45;
        t53a = ((t42 * (4096 - 3612) + t53 *  1931         + 2048) >> 12) - t42;
        t54a = ((t41 *  1931         + t54 * (3612 - 4096) + 2048) >> 12) + t54;
        t57a =  (t38 * -1299         + t57 *  1583         + 1024) >> 11;
        t58a =  (t37 *  1583         + t58 *  1299         + 1024) >> 11;
        t61a = ((t34 * (4096 - 4076) + t61 *   401         + 2048) >> 12) - t34;
        t62a = ((t33 *   401         + t62 * (4076 - 4096) + 2048) >> 12) + t62;

        t32a = iclip(t32  + t35,  min, max);
        t33  = iclip(t33a + t34a, min, max);
        t34  = iclip(t33a - t34a, min, max);
        t35a = iclip(t32  - t35,  min, max);
        t36a = iclip(t39  - t36,  min, max);
        t37  = iclip(t38a - t37a, min, max);
        t38  = iclip(t38a + t37a, min, max);
        t39a = iclip(t39  + t36,  min, max);
        t40a = iclip(t40  + t43,  min, max);
        t41  = iclip(t41a + t42a, min, max);
        t42  = iclip(t41a - t42a, min, max);
        t43a = iclip(t40  - t43,  min, max);
        t44a = iclip(t47  - t44,  min, max);
        t45  = iclip(t46a - t45a, min, max);
        t46  = iclip(t46a + t45a, min, max);
        t47a = iclip(t47  + t44,  min, max);
        t48a = iclip(t48  + t51,  min, max);
        t49  = iclip(t49a + t50a, min, max);
        t50  = iclip(t49a - t50a, min, max);
        t51a = iclip(t48  - t51,  min, max);
        t52a = iclip(t55  - t52,  min, max);
        t53  = iclip(t54a - t53a, min, max);
        t54  = iclip(t54a + t53a, min, max);
        t55a = iclip(t55  + t52,  min, max);
        t56a = iclip(t56  + t59,  min, max);
        t57  = iclip(t57a + t58a, min, max);
        t58  = iclip(t57a - t58a, min, max);
        t59a = iclip(t56  - t59,  min, max);
        t60a = iclip(t63  - t60,  min, max);
        t61  = iclip(t62a - t61a, min, max);
        t62  = iclip(t62a + t61a, min, max);
        t63a = iclip(t63  + t60,  min, max);

        t34a = ((t34  * (4096 - 4017) + t61  *   799         + 2048) >> 12) - t34;
        t35  = ((t35a * (4096 - 4017) + t60a *   799         + 2048) >> 12) - t35a;
        t36  = ((t36a *  -799         + t59a * (4096 - 4017) + 2048) >> 12) - t59a;
        t37a = ((t37  *  -799         + t58  * (4096 - 4017) + 2048) >> 12) - t58;
        t42a =  (t42  * -1138         + t53  *  1703         + 1024) >> 11;
        t43  =  (t43a * -1138         + t52a *  1703         + 1024) >> 11;
        t44  =  (t44a * -1703         + t51a * -1138         + 1024) >> 11;
        t45a =  (t45  * -1703         + t50  * -1138         + 1024) >> 11;
        t50a =  (t45  * -1138         + t50  *  1703         + 1024) >> 11;
        t51  =  (t44a * -1138         + t51a *  1703         + 1024) >> 11;
        t52  =  (t43a *  1703         + t52a *  1138         + 1024) >> 11;
        t53a =  (t42  *  1703         + t53  *  1138         + 1024) >> 11;
        t58a = ((t37  * (4096 - 4017) + t58  *   799         + 2048) >> 12) - t37;
        t59  = ((t36a * (4096 - 4017) + t59a *   799         + 2048) >> 12) - t36a;
        t60  = ((t35a *   799         + t60a * (4017 - 4096) + 2048) >> 12) + t60a;
        t61a = ((t34  *   799         + t61  * (4017 - 4096) + 2048) >> 12) + t61;

        t32  = iclip(t32a + t39a, min, max);
        t33a = iclip(t33  + t38,  min, max);
        t34  = iclip(t34a + t37a, min, max);
        t35a = iclip(t35  + t36,  min, max);
        t36a = iclip(t35  - t36,  min, max);
        t37  = iclip(t34a - t37a, min, max);
        t38a = iclip(t33  - t38,  min, max);
        t39  = iclip(t32a - t39a, min, max);
        t40  = iclip(t47a - t40a, min, max);
        t41a = iclip(t46  - t41,  min, max);
        t42  = iclip(t45a - t42a, min, max);
        t43a = iclip(t44  - t43,  min, max);
        t44a = iclip(t44  + t43,  min, max);
        t45  = iclip(t45a + t42a, min, max);
        t46a = iclip(t46  + t41,  min, max);
        t47  = iclip(t47a + t40a, min, max);
        t48  = iclip(t48a + t55a, min, max);
        t49a = iclip(t49  + t54,  min, max);
        t50  = iclip(t50a + t53a, min, max);
        t51a = iclip(t51  + t52,  min, max);
        t52a = iclip(t51  - t52,  min, max);
        t53  = iclip(t50a - t53a, min, max);
        t54a = iclip(t49  - t54,  min, max);
        t55  = iclip(t48a - t55a, min, max);
        t56  = iclip(t63a - t56a, min, max);
        t57a = iclip(t62  - t57,  min, max);
        t58  = iclip(t61a - t58a, min, max);
        t59a = iclip(t60  - t59,  min, max);
        t60a = iclip(t60  + t59,  min, max);
        t61  = iclip(t61a + t58a, min, max);
        t62a = iclip(t62  + t57,  min, max);
        t63  = iclip(t63a + t56a, min, max);

        t36  = ((t36a * (4096 - 3784) + t59a *  1567         + 2048) >> 12) - t36a;
        t37a = ((t37  * (4096 - 3784) + t58  *  1567         + 2048) >> 12) - t37;
        t38  = ((t38a * (4096 - 3784) + t57a *  1567         + 2048) >> 12) - t38a;
        t39a = ((t39  * (4096 - 3784) + t56  *  1567         + 2048) >> 12) - t39;
        t40a = ((t40  * -1567         + t55  * (4096 - 3784) + 2048) >> 12) - t55;
        t41  = ((t41a * -1567         + t54a * (4096 - 3784) + 2048) >> 12) - t54a;
        t42a = ((t42  * -1567         + t53  * (4096 - 3784) + 2048) >> 12) - t53;
        t43  = ((t43a * -1567         + t52a * (4096 - 3784) + 2048) >> 12) - t52a;
        t52  = ((t43a * (4096 - 3784) + t52a *  1567         + 2048) >> 12) - t43a;
        t53a = ((t42  * (4096 - 3784) + t53  *  1567         + 2048) >> 12) - t42;
        t54  = ((t41a * (4096 - 3784) + t54a *  1567         + 2048) >> 12) - t41a;
        t55a = ((t40  * (4096 - 3784) + t55  *  1567         + 2048) >> 12) - t40;
        t56a = ((t39  *  1567         + t56  * (3784 - 4096) + 2048) >> 12) + t56;
        t57  = ((t38a *  1567         + t57a * (3784 - 4096) + 2048) >> 12) + t57a;
        t58a = ((t37  *  1567         + t58  * (3784 - 4096) + 2048) >> 12) + t58;
        t59  = ((t36a *  1567         + t59a * (3784 - 4096) + 2048) >> 12) + t59a;

        t32a = iclip(t32  + t47,  min, max);
        t33  = iclip(t33a + t46a, min, max);
        t34a = iclip(t34  + t45,  min, max);
        t35  = iclip(t35a + t44a, min, max);
        t36a = iclip(t36  + t43,  min, max);
        t37  = iclip(t37a + t42a, min, max);
        t38a = iclip(t38  + t41,  min, max);
        t39  = iclip(t39a + t40a, min, max);
        t40  = iclip(t39a - t40a, min, max);
        t41a = iclip(t38  - t41,  min, max);
        t42  = iclip(t37a - t42a, min, max);
        t43a = iclip(t36  - t43,  min, max);
        t44  = iclip(t35a - t44a, min, max);
        t45a = iclip(t34  - t45,  min, max);
        t46  = iclip(t33a - t46a, min, max);
        t47a = iclip(t32  - t47,  min, max);
        t48a = iclip(t63  - t48,  min, max);
        t49  = iclip(t62a - t49a, min, max);
        t50a = iclip(t61  - t50,  min, max);
        t51  = iclip(t60a - t51a, min, max);
        t52a = iclip(t59  - t52,  min, max);
        t53  = iclip(t58a - t53a, min, max);
        t54a = iclip(t57  - t54,  min, max);
        t55  = iclip(t56a - t55a, min, max);
        t56  = iclip(t56a + t55a, min, max);
        t57a = iclip(t57  + t54,  min, max);
        t58  = iclip(t58a + t53a, min, max);
        t59a = iclip(t59  + t52,  min, max);
        t60  = iclip(t60a + t51a, min, max);
        t61a = iclip(t61  + t50,  min, max);
        t62  = iclip(t62a + t49a, min, max);
        t63a = iclip(t63  + t48,  min, max);

        t40a = ((t55  - t40 ) * 181 + 128) >> 8;
        t41  = ((t54a - t41a) * 181 + 128) >> 8;
        t42a = ((t53  - t42 ) * 181 + 128) >> 8;
        t43  = ((t52a - t43a) * 181 + 128) >> 8;
        t44a = ((t51  - t44 ) * 181 + 128) >> 8;
        t45  = ((t50a - t45a) * 181 + 128) >> 8;
        t46a = ((t49  - t46 ) * 181 + 128) >> 8;
        t47  = ((t48a - t47a) * 181 + 128) >> 8;
        t48  = ((t47a + t48a) * 181 + 128) >> 8;
        t49a = ((t46  + t49 ) * 181 + 128) >> 8;
        t50  = ((t45a + t50a) * 181 + 128) >> 8;
        t51a = ((t44  + t51 ) * 181 + 128) >> 8;
        t52  = ((t43a + t52a) * 181 + 128) >> 8;
        t53a = ((t42  + t53 ) * 181 + 128) >> 8;
        t54  = ((t41a + t54a) * 181 + 128) >> 8;
        t55a = ((t40  + t55 ) * 181 + 128) >> 8;

        final int t0  = c[off];
        final int t1  = c[off +  2 * stride];
        final int t2  = c[off +  4 * stride];
        final int t3  = c[off +  6 * stride];
        final int t4  = c[off +  8 * stride];
        final int t5  = c[off + 10 * stride];
        final int t6  = c[off + 12 * stride];
        final int t7  = c[off + 14 * stride];
        final int t8  = c[off + 16 * stride];
        final int t9  = c[off + 18 * stride];
        final int t10 = c[off + 20 * stride];
        final int t11 = c[off + 22 * stride];
        final int t12 = c[off + 24 * stride];
        final int t13 = c[off + 26 * stride];
        final int t14 = c[off + 28 * stride];
        final int t15 = c[off + 30 * stride];
        final int t16 = c[off + 32 * stride];
        final int t17 = c[off + 34 * stride];
        final int t18 = c[off + 36 * stride];
        final int t19 = c[off + 38 * stride];
        final int t20 = c[off + 40 * stride];
        final int t21 = c[off + 42 * stride];
        final int t22 = c[off + 44 * stride];
        final int t23 = c[off + 46 * stride];
        final int t24 = c[off + 48 * stride];
        final int t25 = c[off + 50 * stride];
        final int t26 = c[off + 52 * stride];
        final int t27 = c[off + 54 * stride];
        final int t28 = c[off + 56 * stride];
        final int t29 = c[off + 58 * stride];
        final int t30 = c[off + 60 * stride];
        final int t31 = c[off + 62 * stride];

        c[off]               = iclip(t0  + t63a, min, max);
        c[off +      stride] = iclip(t1  + t62,  min, max);
        c[off +  2 * stride] = iclip(t2  + t61a, min, max);
        c[off +  3 * stride] = iclip(t3  + t60,  min, max);
        c[off +  4 * stride] = iclip(t4  + t59a, min, max);
        c[off +  5 * stride] = iclip(t5  + t58,  min, max);
        c[off +  6 * stride] = iclip(t6  + t57a, min, max);
        c[off +  7 * stride] = iclip(t7  + t56,  min, max);
        c[off +  8 * stride] = iclip(t8  + t55a, min, max);
        c[off +  9 * stride] = iclip(t9  + t54,  min, max);
        c[off + 10 * stride] = iclip(t10 + t53a, min, max);
        c[off + 11 * stride] = iclip(t11 + t52,  min, max);
        c[off + 12 * stride] = iclip(t12 + t51a, min, max);
        c[off + 13 * stride] = iclip(t13 + t50,  min, max);
        c[off + 14 * stride] = iclip(t14 + t49a, min, max);
        c[off + 15 * stride] = iclip(t15 + t48,  min, max);
        c[off + 16 * stride] = iclip(t16 + t47,  min, max);
        c[off + 17 * stride] = iclip(t17 + t46a, min, max);
        c[off + 18 * stride] = iclip(t18 + t45,  min, max);
        c[off + 19 * stride] = iclip(t19 + t44a, min, max);
        c[off + 20 * stride] = iclip(t20 + t43,  min, max);
        c[off + 21 * stride] = iclip(t21 + t42a, min, max);
        c[off + 22 * stride] = iclip(t22 + t41,  min, max);
        c[off + 23 * stride] = iclip(t23 + t40a, min, max);
        c[off + 24 * stride] = iclip(t24 + t39,  min, max);
        c[off + 25 * stride] = iclip(t25 + t38a, min, max);
        c[off + 26 * stride] = iclip(t26 + t37,  min, max);
        c[off + 27 * stride] = iclip(t27 + t36a, min, max);
        c[off + 28 * stride] = iclip(t28 + t35,  min, max);
        c[off + 29 * stride] = iclip(t29 + t34a, min, max);
        c[off + 30 * stride] = iclip(t30 + t33,  min, max);
        c[off + 31 * stride] = iclip(t31 + t32a, min, max);
        c[off + 32 * stride] = iclip(t31 - t32a, min, max);
        c[off + 33 * stride] = iclip(t30 - t33,  min, max);
        c[off + 34 * stride] = iclip(t29 - t34a, min, max);
        c[off + 35 * stride] = iclip(t28 - t35,  min, max);
        c[off + 36 * stride] = iclip(t27 - t36a, min, max);
        c[off + 37 * stride] = iclip(t26 - t37,  min, max);
        c[off + 38 * stride] = iclip(t25 - t38a, min, max);
        c[off + 39 * stride] = iclip(t24 - t39,  min, max);
        c[off + 40 * stride] = iclip(t23 - t40a, min, max);
        c[off + 41 * stride] = iclip(t22 - t41,  min, max);
        c[off + 42 * stride] = iclip(t21 - t42a, min, max);
        c[off + 43 * stride] = iclip(t20 - t43,  min, max);
        c[off + 44 * stride] = iclip(t19 - t44a, min, max);
        c[off + 45 * stride] = iclip(t18 - t45,  min, max);
        c[off + 46 * stride] = iclip(t17 - t46a, min, max);
        c[off + 47 * stride] = iclip(t16 - t47,  min, max);
        c[off + 48 * stride] = iclip(t15 - t48,  min, max);
        c[off + 49 * stride] = iclip(t14 - t49a, min, max);
        c[off + 50 * stride] = iclip(t13 - t50,  min, max);
        c[off + 51 * stride] = iclip(t12 - t51a, min, max);
        c[off + 52 * stride] = iclip(t11 - t52,  min, max);
        c[off + 53 * stride] = iclip(t10 - t53a, min, max);
        c[off + 54 * stride] = iclip(t9  - t54,  min, max);
        c[off + 55 * stride] = iclip(t8  - t55a, min, max);
        c[off + 56 * stride] = iclip(t7  - t56,  min, max);
        c[off + 57 * stride] = iclip(t6  - t57a, min, max);
        c[off + 58 * stride] = iclip(t5  - t58,  min, max);
        c[off + 59 * stride] = iclip(t4  - t59a, min, max);
        c[off + 60 * stride] = iclip(t3  - t60,  min, max);
        c[off + 61 * stride] = iclip(t2  - t61a, min, max);
        c[off + 62 * stride] = iclip(t1  - t62,  min, max);
        c[off + 63 * stride] = iclip(t0  - t63a, min, max);
    }

    private static void inv_adst4_1d_internal(int[] c, int inOff, int inS,
                                              int outOff, int outS) {
        final int in0 = c[inOff],            in1 = c[inOff + inS];
        final int in2 = c[inOff + 2 * inS],  in3 = c[inOff + 3 * inS];

        c[outOff]            = (( 1321         * in0 + (3803 - 4096) * in2 +
                                 (2482 - 4096) * in3 + (3344 - 4096) * in1 + 2048) >> 12) +
                               in2 + in3 + in1;
        c[outOff +     outS] = (((2482 - 4096) * in0 -  1321         * in2 -
                                 (3803 - 4096) * in3 + (3344 - 4096) * in1 + 2048) >> 12) +
                               in0 - in3 + in1;
        c[outOff + 2 * outS] = (209 * (in0 - in2 + in3) + 128) >> 8;
        c[outOff + 3 * outS] = (((3803 - 4096) * in0 + (2482 - 4096) * in2 -
                                  1321         * in3 - (3344 - 4096) * in1 + 2048) >> 12) +
                               in0 + in2 - in1;
    }

    private static void inv_adst8_1d_internal(int[] c, int inOff, int inS,
                                              int min, int max,
                                              int outOff, int outS) {
        final int in0 = c[inOff],           in1 = c[inOff +     inS];
        final int in2 = c[inOff + 2 * inS], in3 = c[inOff + 3 * inS];
        final int in4 = c[inOff + 4 * inS], in5 = c[inOff + 5 * inS];
        final int in6 = c[inOff + 6 * inS], in7 = c[inOff + 7 * inS];

        final int t0a = (((4076 - 4096) * in7 +   401         * in0 + 2048) >> 12) + in7;
        final int t1a = ((  401         * in7 - (4076 - 4096) * in0 + 2048) >> 12) - in0;
        final int t2a = (((3612 - 4096) * in5 +  1931         * in2 + 2048) >> 12) + in5;
        final int t3a = (( 1931         * in5 - (3612 - 4096) * in2 + 2048) >> 12) - in2;
              int t4a =  ( 1299         * in3 +  1583         * in4 + 1024) >> 11;
              int t5a =  ( 1583         * in3 -  1299         * in4 + 1024) >> 11;
              int t6a = (( 1189         * in1 + (3920 - 4096) * in6 + 2048) >> 12) + in6;
              int t7a = (((3920 - 4096) * in1 -  1189         * in6 + 2048) >> 12) + in1;

        final int t0 = iclip(t0a + t4a, min, max);
        final int t1 = iclip(t1a + t5a, min, max);
              int t2 = iclip(t2a + t6a, min, max);
              int t3 = iclip(t3a + t7a, min, max);
        final int t4 = iclip(t0a - t4a, min, max);
        final int t5 = iclip(t1a - t5a, min, max);
              int t6 = iclip(t2a - t6a, min, max);
              int t7 = iclip(t3a - t7a, min, max);

        t4a = (((3784 - 4096) * t4 +  1567         * t5 + 2048) >> 12) + t4;
        t5a = (( 1567         * t4 - (3784 - 4096) * t5 + 2048) >> 12) - t5;
        t6a = (((3784 - 4096) * t7 -  1567         * t6 + 2048) >> 12) + t7;
        t7a = (( 1567         * t7 + (3784 - 4096) * t6 + 2048) >> 12) + t6;

        c[outOff]            =  iclip(t0  + t2,  min, max);
        c[outOff + 7 * outS] = -iclip(t1  + t3,  min, max);
        t2                   =  iclip(t0  - t2,  min, max);
        t3                   =  iclip(t1  - t3,  min, max);
        c[outOff +     outS] = -iclip(t4a + t6a, min, max);
        c[outOff + 6 * outS] =  iclip(t5a + t7a, min, max);
        t6                   =  iclip(t4a - t6a, min, max);
        t7                   =  iclip(t5a - t7a, min, max);

        c[outOff + 3 * outS] = -(((t2 + t3) * 181 + 128) >> 8);
        c[outOff + 4 * outS] =   ((t2 - t3) * 181 + 128) >> 8;
        c[outOff + 2 * outS] =   ((t6 + t7) * 181 + 128) >> 8;
        c[outOff + 5 * outS] = -(((t6 - t7) * 181 + 128) >> 8);
    }

    private static void inv_adst16_1d_internal(int[] c, int inOff, int inS,
                                               int min, int max,
                                               int outOff, int outS) {
        final int in0  = c[inOff],            in1  = c[inOff +      inS];
        final int in2  = c[inOff +  2 * inS], in3  = c[inOff +  3 * inS];
        final int in4  = c[inOff +  4 * inS], in5  = c[inOff +  5 * inS];
        final int in6  = c[inOff +  6 * inS], in7  = c[inOff +  7 * inS];
        final int in8  = c[inOff +  8 * inS], in9  = c[inOff +  9 * inS];
        final int in10 = c[inOff + 10 * inS], in11 = c[inOff + 11 * inS];
        final int in12 = c[inOff + 12 * inS], in13 = c[inOff + 13 * inS];
        final int in14 = c[inOff + 14 * inS], in15 = c[inOff + 15 * inS];

        int t0  = ((in15 * (4091 - 4096) + in0  *   201         + 2048) >> 12) + in15;
        int t1  = ((in15 *   201         - in0  * (4091 - 4096) + 2048) >> 12) - in0;
        int t2  = ((in13 * (3973 - 4096) + in2  *   995         + 2048) >> 12) + in13;
        int t3  = ((in13 *   995         - in2  * (3973 - 4096) + 2048) >> 12) - in2;
        int t4  = ((in11 * (3703 - 4096) + in4  *  1751         + 2048) >> 12) + in11;
        int t5  = ((in11 *  1751         - in4  * (3703 - 4096) + 2048) >> 12) - in4;
        int t6  =  (in9  *  1645         + in6  *  1220         + 1024) >> 11;
        int t7  =  (in9  *  1220         - in6  *  1645         + 1024) >> 11;
        int t8  = ((in7  *  2751         + in8  * (3035 - 4096) + 2048) >> 12) + in8;
        int t9  = ((in7  * (3035 - 4096) - in8  *  2751         + 2048) >> 12) + in7;
        int t10 = ((in5  *  2106         + in10 * (3513 - 4096) + 2048) >> 12) + in10;
        int t11 = ((in5  * (3513 - 4096) - in10 *  2106         + 2048) >> 12) + in5;
        int t12 = ((in3  *  1380         + in12 * (3857 - 4096) + 2048) >> 12) + in12;
        int t13 = ((in3  * (3857 - 4096) - in12 *  1380         + 2048) >> 12) + in3;
        int t14 = ((in1  *   601         + in14 * (4052 - 4096) + 2048) >> 12) + in14;
        int t15 = ((in1  * (4052 - 4096) - in14 *   601         + 2048) >> 12) + in1;

        int t0a  = iclip(t0 + t8,  min, max);
        int t1a  = iclip(t1 + t9,  min, max);
        int t2a  = iclip(t2 + t10, min, max);
        int t3a  = iclip(t3 + t11, min, max);
        int t4a  = iclip(t4 + t12, min, max);
        int t5a  = iclip(t5 + t13, min, max);
        int t6a  = iclip(t6 + t14, min, max);
        int t7a  = iclip(t7 + t15, min, max);
        int t8a  = iclip(t0 - t8,  min, max);
        int t9a  = iclip(t1 - t9,  min, max);
        int t10a = iclip(t2 - t10, min, max);
        int t11a = iclip(t3 - t11, min, max);
        int t12a = iclip(t4 - t12, min, max);
        int t13a = iclip(t5 - t13, min, max);
        int t14a = iclip(t6 - t14, min, max);
        int t15a = iclip(t7 - t15, min, max);

        t8   = ((t8a  * (4017 - 4096) + t9a  *   799         + 2048) >> 12) + t8a;
        t9   = ((t8a  *   799         - t9a  * (4017 - 4096) + 2048) >> 12) - t9a;
        t10  = ((t10a *  2276         + t11a * (3406 - 4096) + 2048) >> 12) + t11a;
        t11  = ((t10a * (3406 - 4096) - t11a *  2276         + 2048) >> 12) + t10a;
        t12  = ((t13a * (4017 - 4096) - t12a *   799         + 2048) >> 12) + t13a;
        t13  = ((t13a *   799         + t12a * (4017 - 4096) + 2048) >> 12) + t12a;
        t14  = ((t15a *  2276         - t14a * (3406 - 4096) + 2048) >> 12) - t14a;
        t15  = ((t15a * (3406 - 4096) + t14a *  2276         + 2048) >> 12) + t15a;

        t0   = iclip(t0a + t4a, min, max);
        t1   = iclip(t1a + t5a, min, max);
        t2   = iclip(t2a + t6a, min, max);
        t3   = iclip(t3a + t7a, min, max);
        t4   = iclip(t0a - t4a, min, max);
        t5   = iclip(t1a - t5a, min, max);
        t6   = iclip(t2a - t6a, min, max);
        t7   = iclip(t3a - t7a, min, max);
        t8a  = iclip(t8  + t12, min, max);
        t9a  = iclip(t9  + t13, min, max);
        t10a = iclip(t10 + t14, min, max);
        t11a = iclip(t11 + t15, min, max);
        t12a = iclip(t8  - t12, min, max);
        t13a = iclip(t9  - t13, min, max);
        t14a = iclip(t10 - t14, min, max);
        t15a = iclip(t11 - t15, min, max);

        t4a  = ((t4   * (3784 - 4096) + t5   *  1567         + 2048) >> 12) + t4;
        t5a  = ((t4   *  1567         - t5   * (3784 - 4096) + 2048) >> 12) - t5;
        t6a  = ((t7   * (3784 - 4096) - t6   *  1567         + 2048) >> 12) + t7;
        t7a  = ((t7   *  1567         + t6   * (3784 - 4096) + 2048) >> 12) + t6;
        t12  = ((t12a * (3784 - 4096) + t13a *  1567         + 2048) >> 12) + t12a;
        t13  = ((t12a *  1567         - t13a * (3784 - 4096) + 2048) >> 12) - t13a;
        t14  = ((t15a * (3784 - 4096) - t14a *  1567         + 2048) >> 12) + t15a;
        t15  = ((t15a *  1567         + t14a * (3784 - 4096) + 2048) >> 12) + t14a;

        c[outOff]             =  iclip(t0  + t2,   min, max);
        c[outOff + 15 * outS] = -iclip(t1  + t3,   min, max);
        t2a                   =  iclip(t0  - t2,   min, max);
        t3a                   =  iclip(t1  - t3,   min, max);
        c[outOff +  3 * outS] = -iclip(t4a + t6a,  min, max);
        c[outOff + 12 * outS] =  iclip(t5a + t7a,  min, max);
        t6                    =  iclip(t4a - t6a,  min, max);
        t7                    =  iclip(t5a - t7a,  min, max);
        c[outOff +      outS] = -iclip(t8a + t10a, min, max);
        c[outOff + 14 * outS] =  iclip(t9a + t11a, min, max);
        t10                   =  iclip(t8a - t10a, min, max);
        t11                   =  iclip(t9a - t11a, min, max);
        c[outOff +  2 * outS] =  iclip(t12 + t14,  min, max);
        c[outOff + 13 * outS] = -iclip(t13 + t15,  min, max);
        t14a                  =  iclip(t12 - t14,  min, max);
        t15a                  =  iclip(t13 - t15,  min, max);

        c[outOff +  7 * outS] = -(((t2a  + t3a)  * 181 + 128) >> 8);
        c[outOff +  8 * outS] =   ((t2a  - t3a)  * 181 + 128) >> 8;
        c[outOff +  4 * outS] =   ((t6   + t7)   * 181 + 128) >> 8;
        c[outOff + 11 * outS] = -(((t6   - t7)   * 181 + 128) >> 8);
        c[outOff +  6 * outS] =   ((t10  + t11)  * 181 + 128) >> 8;
        c[outOff +  9 * outS] = -(((t10  - t11)  * 181 + 128) >> 8);
        c[outOff +  5 * outS] = -(((t14a + t15a) * 181 + 128) >> 8);
        c[outOff + 10 * outS] =   ((t14a - t15a) * 181 + 128) >> 8;
    }

    private static void inv_identity4_1d(int[] c, int off, int stride) {
        for (int i = 0; i < 4; i++) {
            final int in = c[off + stride * i];
            c[off + stride * i] = in + ((in * 1697 + 2048) >> 12);
        }
    }

    private static void inv_identity8_1d(int[] c, int off, int stride) {
        for (int i = 0; i < 8; i++) {
            c[off + stride * i] *= 2;
        }
    }

    private static void inv_identity16_1d(int[] c, int off, int stride) {
        for (int i = 0; i < 16; i++) {
            final int in = c[off + stride * i];
            c[off + stride * i] = 2 * in + ((in * 1697 + 1024) >> 11);
        }
    }

    private static void inv_identity32_1d(int[] c, int off, int stride) {
        for (int i = 0; i < 32; i++) {
            c[off + stride * i] *= 4;
        }
    }

    public static void dav1d_inv_wht4_1d(int[] c, int off, int stride) {
        final int in0 = c[off],              in1 = c[off +     stride];
        final int in2 = c[off + 2 * stride], in3 = c[off + 3 * stride];

        final int t0 = in0 + in1;
        final int t2 = in2 - in3;
        final int t4 = (t0 - t2) >> 1;
        final int t3 = t4 - in3;
        final int t1 = t4 - in1;

        c[off]              = t0 - t3;
        c[off +     stride] = t3;
        c[off + 2 * stride] = t1;
        c[off + 3 * stride] = t2 + t1;
    }
}
