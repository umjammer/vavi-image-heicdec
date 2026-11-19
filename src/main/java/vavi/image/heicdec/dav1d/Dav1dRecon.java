/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec.dav1d;

import java.util.Arrays;

import static vavi.image.heicdec.dav1d.Dav1dHeaders.*;
import static vavi.image.heicdec.dav1d.Dav1dMsac.*;
import static vavi.image.heicdec.dav1d.Dav1dScan.dav1d_scans;
import static vavi.image.heicdec.dav1d.Dav1dTables.*;


/**
 * Dav1dRecon — Single-threaded unified 8/10/12-bit port of dav1d {@code recon.h} and {@code recon_tmpl.c}.
 * <p>
 * Pixel buffers are {@code short[]} with strides in pixels (unsigned samples masked with {@code & 0xFFFF}).
 * Coefficient buffers ({@code t.cf}) are {@code int[32 * 32]}.
 */
public final class Dav1dRecon {

    private Dav1dRecon() {}

    // In-loop filter flags (dav1d.h)
    public static final int DAV1D_INLOOPFILTER_NONE        = 0;
    public static final int DAV1D_INLOOPFILTER_DEBLOCK     = 1 << 0;
    public static final int DAV1D_INLOOPFILTER_CDEF        = 1 << 1;
    public static final int DAV1D_INLOOPFILTER_RESTORATION = 1 << 2;

    // ---- Coefficient decoding helpers ----

    private static int read_golomb(MsacContext msac) {
        int len = 0;
        int val = 1;

        while (dav1d_msac_decode_bool_equi(msac) == 0 && len < 32) len++;
        while (len-- > 0) val = (val << 1) + dav1d_msac_decode_bool_equi(msac);

        return val - 1;
    }

    private static int get_skip_ctx(TxfmInfo t_dim, int bs,
                                    byte[] a, int aOff,
                                    byte[] l, int lOff,
                                    boolean chroma, int layout) {
        int[] b_dim = dav1d_block_dimensions[bs];

        if (chroma) {
            int ss_ver = layout == DAV1D_PIXEL_LAYOUT_I420 ? 1 : 0;
            int ss_hor = layout != DAV1D_PIXEL_LAYOUT_I444 ? 1 : 0;
            boolean not_one_blk =
                    (b_dim[2] - (b_dim[2] != 0 && ss_hor != 0 ? 1 : 0) > t_dim.lw) ||
                    (b_dim[3] - (b_dim[3] != 0 && ss_ver != 0 ? 1 : 0) > t_dim.lh);

            int ca = 0;
            int na = 1 << t_dim.lw;
            for (int i = 0; i < na; i++) {
                if ((a[aOff + i] & 0xFF) != 0x40) {
                    ca = 1;
                    break;
                }
            }
            int cl = 0;
            int nl = 1 << t_dim.lh;
            for (int i = 0; i < nl; i++) {
                if ((l[lOff + i] & 0xFF) != 0x40) {
                    cl = 1;
                    break;
                }
            }
            return 7 + (not_one_blk ? 3 : 0) + ca + cl;
        } else if (b_dim[2] == t_dim.lw && b_dim[3] == t_dim.lh) {
            return 0;
        } else {
            int la = 0;
            int na = 1 << t_dim.lw;
            for (int i = 0; i < na; i++) {
                la |= a[aOff + i] & 0xFF;
            }
            int ll = 0;
            int nl = 1 << t_dim.lh;
            for (int i = 0; i < nl; i++) {
                ll |= l[lOff + i] & 0xFF;
            }
            return dav1d_skip_ctx[imin(la & 0x3F, 4)][imin(ll & 0x3F, 4)];
        }
    }

    private static int get_dc_sign_ctx(TxfmInfo t_dim,
                                       byte[] a, int aOff,
                                       byte[] l, int lOff) {
        int na = t_dim.w;
        int nl = t_dim.h;
        int sum = 0;
        for (int i = 0; i < na; i++) {
            sum += (a[aOff + i] & 0xFF) >>> 6;
        }
        for (int i = 0; i < nl; i++) {
            sum += (l[lOff + i] & 0xFF) >>> 6;
        }
        int s = sum - na - nl;
        return (s != 0 ? 1 : 0) + (s > 0 ? 1 : 0);
    }

    private static int get_lo_ctx(byte[] levels, int levelOff,
                                  int tx_class, int[] hi_mag,
                                  int[][] ctx_offsets,
                                  int x, int y, int stride) {
        int mag = (levels[levelOff + 1] & 0xFF) + (levels[levelOff + stride] & 0xFF);
        int offset;
        if (tx_class == TX_CLASS_2D) {
            mag += levels[levelOff + stride + 1] & 0xFF;
            hi_mag[0] = mag;
            mag += (levels[levelOff + 2] & 0xFF) + (levels[levelOff + 2 * stride] & 0xFF);
            offset = ctx_offsets[imin(y, 4)][imin(x, 4)];
        } else {
            mag += levels[levelOff + 2] & 0xFF;
            hi_mag[0] = mag;
            mag += (levels[levelOff + 3] & 0xFF) + (levels[levelOff + 4] & 0xFF);
            offset = 26 + (y > 1 ? 10 : y * 5);
        }
        return offset + (mag > 512 ? 4 : (mag + 64) >> 7);
    }

    private static int decode_coefs(Dav1dTaskContext t,
                                    byte[] a, int aOff,
                                    byte[] l, int lOff,
                                    int tx, int bs,
                                    Av1Block b, boolean intra,
                                    int plane, int[] cf,
                                    int[] txtpOut, int[] resCtxOut) {
        Dav1dTileState ts = t.ts;
        boolean chroma = plane != 0;
        int chromaIdx = chroma ? 1 : 0;
        Dav1dFrameContext f = t.f;
        int lossless = f.frame_hdr.segmentation.lossless[b.seg_id];
        TxfmInfo t_dim = dav1d_txfm_dimensions[tx];

        // does this block have any non-zero coefficients
        int sctx = get_skip_ctx(t_dim, bs, a, aOff, l, lOff, chroma, f.cur.p.layout);
        int all_skip = dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.coef.skip[t_dim.ctx][sctx]);
        if (all_skip != 0) {
            resCtxOut[0] = 0x40;
            txtpOut[0] = lossless != 0 ? WHT_WHT : DCT_DCT;
            return -1;
        }

        // transform type (chroma: derived, luma: explicitly coded)
        int txtp;
        if (lossless != 0) {
            assert t_dim.max == TX_4X4;
            txtp = WHT_WHT;
        } else if (t_dim.max + (intra ? 1 : 0) >= TX_64X64) {
            txtp = DCT_DCT;
        } else if (chroma) {
            // inferred from either the luma txtp (inter) or a LUT (intra)
            txtp = intra ? dav1d_txtp_from_uvmode[b.uv_mode]
                         : Dav1dEnv.get_uv_inter_txtp(t_dim, txtpOut[0]);
        } else if (f.frame_hdr.segmentation.qidx[b.seg_id] == 0) {
            // In libaom, lossless is checked by a literal qidx == 0, but not all
            // such blocks are actually lossless. The remainder gets an implicit
            // transform type (for luma)
            txtp = DCT_DCT;
        } else {
            int idx;
            if (intra) {
                int y_mode_nofilt = b.y_mode == FILTER_PRED
                        ? dav1d_filter_mode_to_y_mode[b.y_angle] : b.y_mode;
                if (f.frame_hdr.reduced_txtp_set != 0 || t_dim.min == TX_16X16) {
                    idx = dav1d_msac_decode_symbol_adapt8(ts.msac,
                            ts.cdf.m.txtp_intra2[t_dim.min][y_mode_nofilt], 4);
                    txtp = dav1d_tx_types_per_set[idx];
                } else {
                    idx = dav1d_msac_decode_symbol_adapt8(ts.msac,
                            ts.cdf.m.txtp_intra1[t_dim.min][y_mode_nofilt], 6);
                    txtp = dav1d_tx_types_per_set[idx + 5];
                }
            } else {
                if (f.frame_hdr.reduced_txtp_set != 0 || t_dim.max == TX_32X32) {
                    idx = dav1d_msac_decode_bool_adapt(ts.msac,
                            ts.cdf.m.txtp_inter3[t_dim.min]);
                    txtp = idx != 0 ? DCT_DCT : IDTX;
                } else if (t_dim.min == TX_16X16) {
                    idx = dav1d_msac_decode_symbol_adapt16(ts.msac,
                            ts.cdf.m.txtp_inter2, 11);
                    txtp = dav1d_tx_types_per_set[idx + 12];
                } else {
                    idx = dav1d_msac_decode_symbol_adapt16(ts.msac,
                            ts.cdf.m.txtp_inter1[t_dim.min], 15);
                    txtp = dav1d_tx_types_per_set[idx + 24];
                }
            }
        }
        txtpOut[0] = txtp;

        // find end-of-block (eob)
        int eob;
        int slw = imin(t_dim.lw, TX_32X32), slh = imin(t_dim.lh, TX_32X32);
        int tx2dszctx = slw + slh;
        int tx_class = dav1d_tx_type_class[txtp];
        int is_1d = tx_class != TX_CLASS_2D ? 1 : 0;
        switch (tx2dszctx) {
            case 0:
                eob = dav1d_msac_decode_symbol_adapt8(ts.msac, ts.cdf.coef.eob_bin_16[chromaIdx][is_1d], 4);
                break;
            case 1:
                eob = dav1d_msac_decode_symbol_adapt8(ts.msac, ts.cdf.coef.eob_bin_32[chromaIdx][is_1d], 5);
                break;
            case 2:
                eob = dav1d_msac_decode_symbol_adapt8(ts.msac, ts.cdf.coef.eob_bin_64[chromaIdx][is_1d], 6);
                break;
            case 3:
                eob = dav1d_msac_decode_symbol_adapt8(ts.msac, ts.cdf.coef.eob_bin_128[chromaIdx][is_1d], 7);
                break;
            case 4:
                eob = dav1d_msac_decode_symbol_adapt16(ts.msac, ts.cdf.coef.eob_bin_256[chromaIdx][is_1d], 8);
                break;
            case 5:
                eob = dav1d_msac_decode_symbol_adapt16(ts.msac, ts.cdf.coef.eob_bin_512[chromaIdx], 9);
                break;
            case 6:
                eob = dav1d_msac_decode_symbol_adapt16(ts.msac, ts.cdf.coef.eob_bin_1024[chromaIdx], 10);
                break;
            default:
                throw new AssertionError("Invalid tx2dszctx: " + tx2dszctx);
        }
        if (eob > 1) {
            int eob_bin = eob - 2;
            int[] eob_hi_bit_cdf = ts.cdf.coef.eob_hi_bit[t_dim.ctx][chromaIdx][eob_bin];
            int eob_hi_bit = dav1d_msac_decode_bool_adapt(ts.msac, eob_hi_bit_cdf);
            eob = ((eob_hi_bit | 2) << eob_bin) | dav1d_msac_decode_bools(ts.msac, eob_bin);
        }
        assert eob >= 0;

        // base tokens
        int[][] eob_cdf = ts.cdf.coef.eob_base_tok[t_dim.ctx][chromaIdx];
        int[][] hi_cdf = ts.cdf.coef.br_tok[imin(t_dim.ctx, 3)][chromaIdx];
        int rc, dc_tok;

        if (eob != 0) {
            int[][] lo_cdf = ts.cdf.coef.base_tok[t_dim.ctx][chromaIdx];
            byte[] levels = t.levels; // bits 0-5: tok, 6-7: lo_tok

            // eob
            int ctx = 1 + (eob > (2 << tx2dszctx) ? 1 : 0) + (eob > (4 << tx2dszctx) ? 1 : 0);
            int eob_tok = dav1d_msac_decode_symbol_adapt4(ts.msac, eob_cdf[ctx], 2);
            int tok = eob_tok + 1;
            int level_tok = tok * 0x41;
            int[] magBox = new int[1];

            int[] scan = null;
            int[][] lo_ctx_offsets = null;
            int stride, shift, shift2 = 0, mask;

            switch (tx_class) {
                case TX_CLASS_2D: {
                    int nonsquare_tx = tx >= RTX_4X8 ? 1 : 0;
                    lo_ctx_offsets = dav1d_lo_ctx_offsets[nonsquare_tx + (tx & nonsquare_tx)];
                    scan = dav1d_scans[tx];
                    stride = 4 << slh;
                    shift = slh + 2;
                    mask = (4 << slh) - 1;
                    Arrays.fill(levels, 0, stride * ((4 << slw) + 2), (byte) 0);
                    break;
                }
                case TX_CLASS_H: {
                    stride = 16;
                    shift = slh + 2;
                    mask = (4 << slh) - 1;
                    Arrays.fill(levels, 0, stride * ((4 << slh) + 2), (byte) 0);
                    break;
                }
                case TX_CLASS_V: {
                    stride = 16;
                    shift = slw + 2;
                    shift2 = slh + 2;
                    mask = (4 << slw) - 1;
                    Arrays.fill(levels, 0, stride * ((4 << slw) + 2), (byte) 0);
                    break;
                }
                default:
                    throw new AssertionError("Invalid tx_class: " + tx_class);
            }

            int x, y;
            if (tx_class == TX_CLASS_2D) {
                rc = scan[eob];
                x = rc >>> shift;
                y = rc & mask;
            } else if (tx_class == TX_CLASS_H) {
                // Transposing reduces the stride and padding requirements
                x = eob & mask;
                y = eob >>> shift;
                rc = eob;
            } else { // TX_CLASS_V
                x = eob & mask;
                y = eob >>> shift;
                rc = (x << shift2) | y;
            }
            if (eob_tok == 2) {
                ctx = (tx_class == TX_CLASS_2D ? (x | y) > 1 : y != 0) ? 14 : 7;
                tok = dav1d_msac_decode_hi_tok(ts.msac, hi_cdf[ctx]);
                level_tok = tok + (3 << 6);
            }
            cf[rc] = tok << 11;
            int levelOff = tx_class == TX_CLASS_2D ? rc : (x * stride + y);
            levels[levelOff] = (byte) level_tok;

            for (int i = eob - 1; i > 0; i--) { // ac
                int rc_i;
                if (tx_class == TX_CLASS_2D) {
                    rc_i = scan[i];
                    x = rc_i >>> shift;
                    y = rc_i & mask;
                } else if (tx_class == TX_CLASS_H) {
                    x = i & mask;
                    y = i >>> shift;
                    rc_i = i;
                } else { // TX_CLASS_V
                    x = i & mask;
                    y = i >>> shift;
                    rc_i = (x << shift2) | y;
                }
                assert x < 32 && y < 32;
                levelOff = tx_class == TX_CLASS_2D ? rc_i : (x * stride + y);
                ctx = get_lo_ctx(levels, levelOff, tx_class, magBox, lo_ctx_offsets, x, y, stride);
                if (tx_class == TX_CLASS_2D)
                    y |= x;
                tok = dav1d_msac_decode_symbol_adapt4(ts.msac, lo_cdf[ctx], 3);
                if (tok == 3) {
                    int mag = magBox[0] & 63;
                    ctx = (y > (tx_class == TX_CLASS_2D ? 1 : 0) ? 14 : 7) +
                          (mag > 12 ? 6 : (mag + 1) >> 1);
                    tok = dav1d_msac_decode_hi_tok(ts.msac, hi_cdf[ctx]);
                    levels[levelOff] = (byte) (tok + (3 << 6));
                    cf[rc_i] = (tok << 11) | rc;
                    rc = rc_i;
                } else if (tok != 0) {
                    levels[levelOff] = (byte) (tok * 0x41);
                    cf[rc_i] = (tok << 11) | rc;
                    rc = rc_i;
                } else {
                    levels[levelOff] = 0;
                    cf[rc_i] = 0;
                }
            }

            // dc
            ctx = (tx_class == TX_CLASS_2D) ? 0
                    : get_lo_ctx(levels, 0, tx_class, magBox, lo_ctx_offsets, 0, 0, stride);
            dc_tok = dav1d_msac_decode_symbol_adapt4(ts.msac, lo_cdf[ctx], 3);
            if (dc_tok == 3) {
                int mag;
                if (tx_class == TX_CLASS_2D) {
                    mag = (levels[1] & 0xFF) + (levels[stride] & 0xFF) + (levels[stride + 1] & 0xFF);
                } else {
                    mag = magBox[0];
                }
                mag &= 63;
                ctx = mag > 12 ? 6 : (mag + 1) >> 1;
                dc_tok = dav1d_msac_decode_hi_tok(ts.msac, hi_cdf[ctx]);
            }
        } else { // dc-only
            int tok_br = dav1d_msac_decode_symbol_adapt4(ts.msac, eob_cdf[0], 2);
            dc_tok = 1 + tok_br;
            if (tok_br == 2) {
                dc_tok = dav1d_msac_decode_hi_tok(ts.msac, hi_cdf[0]);
            }
            rc = 0;
        }

        // residual and sign
        int[] dq_tbl = ts.dq[b.seg_id][plane];
        byte[] qm_tbl = txtp < IDTX ? f.qm[tx][plane] : null;
        int dq_shift = imax(0, t_dim.ctx - 2);
        int cf_max = ~(~127 << f.cur.p.bpc);
        int cul_level, dc_sign_level;

        if (dc_tok == 0) {
            cul_level = 0;
            dc_sign_level = 1 << 6;
        } else {
            int dc_sign_ctx = get_dc_sign_ctx(t_dim, a, aOff, l, lOff);
            int[] dc_sign_cdf = ts.cdf.coef.dc_sign[chromaIdx][dc_sign_ctx];
            int dc_sign = dav1d_msac_decode_bool_adapt(ts.msac, dc_sign_cdf);

            int dc_dq = dq_tbl[0];
            dc_sign_level = (dc_sign - 1) & (2 << 6);

            if (qm_tbl != null) {
                dc_dq = (dc_dq * (qm_tbl[0] & 0xFF) + 16) >> 5;
                if (dc_tok == 15) {
                    dc_tok = (read_golomb(ts.msac) + 15) & 0xfffff;
                    dc_dq = (dc_dq * dc_tok) & 0xffffff;
                } else {
                    dc_dq *= dc_tok;
                    assert dc_dq <= 0xffffff;
                }
                cul_level = dc_tok;
                dc_dq >>= dq_shift;
                dc_dq = imin(dc_dq, cf_max + dc_sign);
                cf[0] = dc_sign != 0 ? -dc_dq : dc_dq;
            } else {
                if (dc_tok == 15) {
                    dc_tok = (read_golomb(ts.msac) + 15) & 0xfffff;
                    dc_dq = ((dc_dq * dc_tok) & 0xffffff) >> dq_shift;
                    dc_dq = imin(dc_dq, cf_max + dc_sign);
                } else {
                    dc_dq = (dc_dq * dc_tok) >> dq_shift;
                    assert dc_dq <= cf_max;
                }
                cul_level = dc_tok;
                cf[0] = dc_sign != 0 ? -dc_dq : dc_dq;
            }
        }

        if (rc != 0) {
            int ac_dq = dq_tbl[1];
            if (qm_tbl != null) {
                do {
                    int sign = dav1d_msac_decode_bool_equi(ts.msac);
                    int rc_tok = cf[rc];
                    int tok;
                    int dq = (ac_dq * (qm_tbl[rc] & 0xFF) + 16) >> 5;

                    if (rc_tok >= (15 << 11)) {
                        tok = (read_golomb(ts.msac) + 15) & 0xfffff;
                        dq = (dq * tok) & 0xffffff;
                    } else {
                        tok = rc_tok >>> 11;
                        dq *= tok;
                        assert dq <= 0xffffff;
                    }
                    cul_level += tok;
                    dq >>= dq_shift;
                    int dq_sat = imin(dq, cf_max + sign);
                    cf[rc] = sign != 0 ? -dq_sat : dq_sat;

                    rc = rc_tok & 0x3ff;
                } while (rc != 0);
            } else {
                // non-qmatrix is the common case and allows for additional optimizations
                do {
                    int sign = dav1d_msac_decode_bool_equi(ts.msac);
                    int rc_tok = cf[rc];
                    int tok;
                    int dq;

                    // residual
                    if (rc_tok >= (15 << 11)) {
                        // coefficient parsing, see 5.11.39
                        tok = (read_golomb(ts.msac) + 15) & 0xfffff;
                        // dequant, see 7.12.3
                        dq = ((ac_dq * tok) & 0xffffff) >> dq_shift;
                        dq = imin(dq, cf_max + sign);
                    } else {
                        // cannot exceed cf_max, so we can avoid the clipping
                        tok = rc_tok >>> 11;
                        dq = (ac_dq * tok) >> dq_shift;
                        assert dq <= cf_max;
                    }
                    cul_level += tok;
                    cf[rc] = sign != 0 ? -dq : dq;

                    rc = rc_tok & 0x3ff; // next non-zero rc, zero if eob
                } while (rc != 0);
            }
        }

        // context
        resCtxOut[0] = umin(cul_level, 63) | dc_sign_level;

        return eob;
    }

    private static void read_coef_tree(Dav1dTaskContext t,
                                       int bs, Av1Block b,
                                       int ytx, int depth,
                                       int[] tx_split,
                                       int x_off, int y_off,
                                       short[] dst, int dstOff) {
        Dav1dFrameContext f = t.f;
        TxfmInfo t_dim = dav1d_txfm_dimensions[ytx];
        int txw = t_dim.w, txh = t_dim.h;

        /* y_off can be larger than 3 since lossless blocks use TX_4X4 but can't
         * be split. Avoids an undefined left shift. */
        if (depth < 2 && tx_split[depth] != 0 &&
            (tx_split[depth] & (1 << (y_off * 4 + x_off))) != 0) {
            int sub = t_dim.sub;
            TxfmInfo sub_t_dim = dav1d_txfm_dimensions[sub];
            int txsw = sub_t_dim.w, txsh = sub_t_dim.h;

            read_coef_tree(t, bs, b, sub, depth + 1, tx_split,
                    x_off * 2, y_off * 2, dst, dstOff);
            t.bx += txsw;
            if (txw >= txh && t.bx < f.bw) {
                read_coef_tree(t, bs, b, sub, depth + 1, tx_split,
                        x_off * 2 + 1, y_off * 2, dst, dstOff + 4 * txsw);
            }
            t.bx -= txsw;
            t.by += txsh;
            if (txh >= txw && t.by < f.bh) {
                int dstRowOff = dstOff + 4 * txsh * f.cur.stride[0];
                read_coef_tree(t, bs, b, sub, depth + 1, tx_split,
                        x_off * 2, y_off * 2 + 1, dst, dstRowOff);
                t.bx += txsw;
                if (txw >= txh && t.bx < f.bw) {
                    read_coef_tree(t, bs, b, sub, depth + 1, tx_split,
                            x_off * 2 + 1, y_off * 2 + 1, dst, dstRowOff + 4 * txsw);
                }
                t.bx -= txsw;
            }
            t.by -= txsh;
        } else {
            int bx4 = t.bx & 31, by4 = t.by & 31;
            int[] txtpOut = new int[1];
            int[] cfCtxOut = new int[1];
            int eob = decode_coefs(t, t.a.lcoef, bx4, t.l.lcoef, by4,
                    ytx, bs, b, false, 0, t.cf, txtpOut, cfCtxOut);
            byte cfCtxByte = (byte) cfCtxOut[0];
            Arrays.fill(t.a.lcoef, bx4, bx4 + imin(txw, f.bw - t.bx), cfCtxByte);
            Arrays.fill(t.l.lcoef, by4, by4 + imin(txh, f.bh - t.by), cfCtxByte);

            byte txtpByte = (byte) txtpOut[0];
            int mapOff = by4 * 32 + bx4;
            for (int y = 0; y < txh; y++, mapOff += 32) {
                Arrays.fill(t.txtp_map, mapOff, mapOff + txw, txtpByte);
            }

            if (eob >= 0) {
                Dav1dItx.itxfm_add(ytx, txtpOut[0], dst, dstOff, f.cur.stride[0],
                        t.cf, 0, eob, f.bitdepth_max);
            }
        }
    }

    // ---- Motion compensation helpers ----

    private static int mc(Dav1dTaskContext t,
                          short[] dst8, int dst8Off,
                          short[] dst16, int dst16Off,
                          int dst_stride,
                          int bw4, int bh4,
                          int bx, int by, int pl,
                          Mv mv, Dav1dThreadPicture refp, int refidx,
                          int filter_2d) {
        assert (dst8 != null) ^ (dst16 != null);
        Dav1dFrameContext f = t.f;
        int ss_ver = (pl != 0 && f.cur.p.layout == DAV1D_PIXEL_LAYOUT_I420) ? 1 : 0;
        int ss_hor = (pl != 0 && f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I444) ? 1 : 0;
        int h_mul = 4 >> ss_hor, v_mul = 4 >> ss_ver;
        int mvx = mv.x, mvy = mv.y;
        int mx = mvx & (15 >> (ss_hor == 0 ? 1 : 0));
        int my = mvy & (15 >> (ss_ver == 0 ? 1 : 0));
        int ref_stride = refp.p.stride[pl != 0 ? 1 : 0];
        short[] refBuf;
        int refOff;

        if (refp.p.p.w == f.cur.p.w && refp.p.p.h == f.cur.p.h) {
            int dx = bx * h_mul + (mvx >> (3 + ss_hor));
            int dy = by * v_mul + (mvy >> (3 + ss_ver));
            int w, h;

            if (refp.p.data[0] != f.cur.data[0]) { // i.e. not for intrabc
                w = (f.cur.p.w + ss_hor) >> ss_hor;
                h = (f.cur.p.h + ss_ver) >> ss_ver;
            } else {
                w = (f.bw * 4) >> ss_hor;
                h = (f.bh * 4) >> ss_ver;
            }
            int mxNz = mx != 0 ? 1 : 0;
            int myNz = my != 0 ? 1 : 0;
            if (dx < mxNz * 3 || dy < myNz * 3 ||
                dx + bw4 * h_mul + mxNz * 4 > w ||
                dy + bh4 * v_mul + myNz * 4 > h) {
                Dav1dMc.emu_edge(bw4 * h_mul + mxNz * 7, bh4 * v_mul + myNz * 7,
                        w, h, dx - mxNz * 3, dy - myNz * 3,
                        t.emu_edge, 0, 192,
                        refp.p.data[pl], 0, ref_stride);
                refBuf = t.emu_edge;
                refOff = 192 * myNz * 3 + mxNz * 3;
                ref_stride = 192;
            } else {
                refBuf = refp.p.data[pl];
                refOff = ref_stride * dy + dx;
            }

            if (dst8 != null) {
                Dav1dMc.mc(filter_2d, dst8, dst8Off, dst_stride, refBuf, refOff, ref_stride,
                        bw4 * h_mul, bh4 * v_mul,
                        mx << (ss_hor == 0 ? 1 : 0), my << (ss_ver == 0 ? 1 : 0),
                        f.bitdepth_max);
            } else {
                Dav1dMc.mct(filter_2d, dst16, dst16Off, refBuf, refOff, ref_stride,
                        bw4 * h_mul, bh4 * v_mul,
                        mx << (ss_hor == 0 ? 1 : 0), my << (ss_ver == 0 ? 1 : 0),
                        f.bitdepth_max);
            }
        } else {
            assert refp != f.sr_cur;

            int orig_pos_y = (by * v_mul << 4) + mvy * (1 << (ss_ver == 0 ? 1 : 0));
            int orig_pos_x = (bx * h_mul << 4) + mvx * (1 << (ss_hor == 0 ? 1 : 0));
            int scaleX = f.svc[refidx][0].scale;
            int scaleY = f.svc[refidx][1].scale;
            long tmpX = (long) orig_pos_x * scaleX + (scaleX - 0x4000) * 8L;
            int pos_x = apply_sign64((int) ((Math.abs(tmpX) + 128) >> 8), tmpX) + 32;
            long tmpY = (long) orig_pos_y * scaleY + (scaleY - 0x4000) * 8L;
            int pos_y = apply_sign64((int) ((Math.abs(tmpY) + 128) >> 8), tmpY) + 32;

            int left = pos_x >> 10;
            int top = pos_y >> 10;
            int right = ((pos_x + (bw4 * h_mul - 1) * f.svc[refidx][0].step) >> 10) + 1;
            int bottom = ((pos_y + (bh4 * v_mul - 1) * f.svc[refidx][1].step) >> 10) + 1;

            int w = (refp.p.p.w + ss_hor) >> ss_hor;
            int h = (refp.p.p.h + ss_ver) >> ss_ver;
            if (left < 3 || top < 3 || right + 4 > w || bottom + 4 > h) {
                Dav1dMc.emu_edge(right - left + 7, bottom - top + 7,
                        w, h, left - 3, top - 3,
                        t.emu_edge, 0, 320,
                        refp.p.data[pl], 0, ref_stride);
                refBuf = t.emu_edge;
                refOff = 320 * 3 + 3;
                ref_stride = 320;
            } else {
                refBuf = refp.p.data[pl];
                refOff = ref_stride * top + left;
            }

            if (dst8 != null) {
                Dav1dMc.mc_scaled(filter_2d, dst8, dst8Off, dst_stride, refBuf, refOff, ref_stride,
                        bw4 * h_mul, bh4 * v_mul,
                        pos_x & 0x3ff, pos_y & 0x3ff,
                        f.svc[refidx][0].step, f.svc[refidx][1].step,
                        f.bitdepth_max);
            } else {
                Dav1dMc.mct_scaled(filter_2d, dst16, dst16Off, refBuf, refOff, ref_stride,
                        bw4 * h_mul, bh4 * v_mul,
                        pos_x & 0x3ff, pos_y & 0x3ff,
                        f.svc[refidx][0].step, f.svc[refidx][1].step,
                        f.bitdepth_max);
            }
        }

        return 0;
    }

    private static int obmc(Dav1dTaskContext t,
                            short[] dst, int dstOff, int dst_stride,
                            int[] b_dim, int pl,
                            int bx4, int by4, int w4, int h4) {
        assert (t.bx & 1) == 0 && (t.by & 1) == 0;
        Dav1dFrameContext f = t.f;
        RefMvsBlock[] rArr = t.rt.rf.r;
        int[] rOffs = t.rt.r_off;
        int rBase = (t.by & 31) + 5;
        short[] lap = t.lap;
        int ss_ver = (pl != 0 && f.cur.p.layout == DAV1D_PIXEL_LAYOUT_I420) ? 1 : 0;
        int ss_hor = (pl != 0 && f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I444) ? 1 : 0;
        int h_mul = 4 >> ss_hor, v_mul = 4 >> ss_ver;
        int res;

        if (t.by > t.ts.tiling.row_start &&
            (pl == 0 || b_dim[0] * h_mul + b_dim[1] * v_mul >= 16)) {
            for (int i = 0, x = 0; x < w4 && i < imin(b_dim[2], 4); ) {
                // only odd blocks are considered for overlap handling, hence +1
                RefMvsBlock a_r = rArr[rOffs[rBase - 1] + t.bx + x + 1];
                int[] a_b_dim = dav1d_block_dimensions[a_r.bs];
                int step4 = iclip(a_b_dim[0], 2, 16);

                if (a_r.ref.ref[0] > 0) {
                    int ow4 = imin(step4, b_dim[0]);
                    int oh4 = imin(b_dim[1], 16) >> 1;
                    res = mc(t, lap, 0, null, 0, ow4 * h_mul, ow4, (oh4 * 3 + 3) >> 2,
                            t.bx + x, t.by, pl, a_r.mv.mv[0],
                            f.refp[a_r.ref.ref[0] - 1], a_r.ref.ref[0] - 1,
                            dav1d_filter_2d[t.a.filter[1][bx4 + x + 1] & 0xFF][t.a.filter[0][bx4 + x + 1] & 0xFF]);
                    if (res != 0) return res;
                    Dav1dMc.blend_h(dst, dstOff + x * h_mul, dst_stride, lap, 0,
                            h_mul * ow4, v_mul * oh4);
                    i++;
                }
                x += step4;
            }
        }

        if (t.bx > t.ts.tiling.col_start) {
            for (int i = 0, y = 0; y < h4 && i < imin(b_dim[3], 4); ) {
                // only odd blocks are considered for overlap handling, hence +1
                RefMvsBlock l_r = rArr[rOffs[rBase + y + 1] + t.bx - 1];
                int[] l_b_dim = dav1d_block_dimensions[l_r.bs];
                int step4 = iclip(l_b_dim[1], 2, 16);

                if (l_r.ref.ref[0] > 0) {
                    int ow4 = imin(b_dim[0], 16) >> 1;
                    int oh4 = imin(step4, b_dim[1]);
                    res = mc(t, lap, 0, null, 0, h_mul * ow4, ow4, oh4,
                            t.bx, t.by + y, pl, l_r.mv.mv[0],
                            f.refp[l_r.ref.ref[0] - 1], l_r.ref.ref[0] - 1,
                            dav1d_filter_2d[t.l.filter[1][by4 + y + 1] & 0xFF][t.l.filter[0][by4 + y + 1] & 0xFF]);
                    if (res != 0) return res;
                    Dav1dMc.blend_v(dst, dstOff + y * v_mul * dst_stride, dst_stride, lap, 0,
                            h_mul * ow4, v_mul * oh4);
                    i++;
                }
                y += step4;
            }
        }
        return 0;
    }

    private static int warp_affine(Dav1dTaskContext t,
                                   short[] dst8, int dst8Off,
                                   short[] dst16, int dst16Off,
                                   int dstride,
                                   int[] b_dim, int pl,
                                   Dav1dThreadPicture refp,
                                   Dav1dWarpedMotionParams wmp) {
        assert (dst8 != null) ^ (dst16 != null);
        Dav1dFrameContext f = t.f;
        int ss_ver = (pl != 0 && f.cur.p.layout == DAV1D_PIXEL_LAYOUT_I420) ? 1 : 0;
        int ss_hor = (pl != 0 && f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I444) ? 1 : 0;
        int h_mul = 4 >> ss_hor, v_mul = 4 >> ss_ver;
        assert ((b_dim[0] * h_mul) & 7) == 0 && ((b_dim[1] * v_mul) & 7) == 0;
        int[] mat = wmp.matrix;
        int alpha = wmp.alpha(), beta = wmp.beta(), gamma = wmp.gamma(), delta = wmp.delta();
        int width = (refp.p.p.w + ss_hor) >> ss_hor;
        int height = (refp.p.p.h + ss_ver) >> ss_ver;

        for (int y = 0; y < b_dim[1] * v_mul; y += 8) {
            int src_y = t.by * 4 + ((y + 4) << ss_ver);
            long mat3_y = (long) mat[3] * src_y + mat[0];
            long mat5_y = (long) mat[5] * src_y + mat[1];
            for (int x = 0; x < b_dim[0] * h_mul; x += 8) {
                // calculate transformation relative to center of 8x8 block in luma pixel units
                int src_x = t.bx * 4 + ((x + 4) << ss_hor);
                long mvx = ((long) mat[2] * src_x + mat3_y) >> ss_hor;
                long mvy = ((long) mat[4] * src_x + mat5_y) >> ss_ver;

                int dx = (int) (mvx >> 16) - 4;
                int mx = (((int) mvx & 0xffff) - alpha * 4 - beta * 7) & ~0x3f;
                int dy = (int) (mvy >> 16) - 4;
                int my = (((int) mvy & 0xffff) - gamma * 4 - delta * 4) & ~0x3f;

                short[] refBuf;
                int refOff;
                int ref_stride = refp.p.stride[pl != 0 ? 1 : 0];

                if (dx < 3 || dx + 8 + 4 > width || dy < 3 || dy + 8 + 4 > height) {
                    Dav1dMc.emu_edge(15, 15, width, height, dx - 3, dy - 3,
                            t.emu_edge, 0, 32,
                            refp.p.data[pl], 0, ref_stride);
                    refBuf = t.emu_edge;
                    refOff = 32 * 3 + 3;
                    ref_stride = 32;
                } else {
                    refBuf = refp.p.data[pl];
                    refOff = ref_stride * dy + dx;
                }
                if (dst16 != null) {
                    Dav1dMc.warp8x8t(dst16, dst16Off + x, dstride, refBuf, refOff, ref_stride,
                            wmp.abcd, mx, my, f.bitdepth_max);
                } else {
                    Dav1dMc.warp8x8(dst8, dst8Off + x, dstride, refBuf, refOff, ref_stride,
                            wmp.abcd, mx, my, f.bitdepth_max);
                }
            }
            if (dst8 != null) dst8Off += 8 * dstride;
            else dst16Off += 8 * dstride;
        }
        return 0;
    }

    // ---- Block reconstruction (intra / inter) ----

    public static void dav1d_recon_b_intra(Dav1dTaskContext t, int bs,
                                           int intra_edge_flags, Av1Block b) {
        Dav1dTileState ts = t.ts;
        Dav1dFrameContext f = t.f;
        int bx4 = t.bx & 31, by4 = t.by & 31;
        int ss_ver = f.cur.p.layout == DAV1D_PIXEL_LAYOUT_I420 ? 1 : 0;
        int ss_hor = f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I444 ? 1 : 0;
        int cbx4 = bx4 >> ss_hor, cby4 = by4 >> ss_ver;
        int[] b_dim = dav1d_block_dimensions[bs];
        int bw4 = b_dim[0], bh4 = b_dim[1];
        int w4 = imin(bw4, f.bw - t.bx), h4 = imin(bh4, f.bh - t.by);
        int cw4 = (w4 + ss_hor) >> ss_hor, ch4 = (h4 + ss_ver) >> ss_ver;
        boolean has_chroma = f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I400 &&
                             (bw4 > ss_hor || (t.bx & 1) != 0) &&
                             (bh4 > ss_ver || (t.by & 1) != 0);
        TxfmInfo t_dim = dav1d_txfm_dimensions[b.tx];
        TxfmInfo uv_t_dim = dav1d_txfm_dimensions[b.uvtx];

        // coefficient coding
        short[] edge = t.edge;
        int edgeOff = 128;
        int cbw4 = (bw4 + ss_hor) >> ss_hor, cbh4 = (bh4 + ss_ver) >> ss_ver;

        int intra_edge_filter_flag = f.seq_hdr.intra_edge_filter << 10;
        int[] angleOut = new int[1];
        int[] txtpOut = new int[1];
        int[] cfCtxOut = new int[1];

        for (int init_y = 0; init_y < h4; init_y += 16) {
            int sub_h4 = imin(h4, 16 + init_y);
            int sub_ch4 = imin(ch4, (init_y + 16) >> ss_ver);
            for (int init_x = 0; init_x < w4; init_x += 16) {
                if (b.pal_sz[0] != 0) {
                    int dstOff = 4 * (t.by * f.cur.stride[0] + t.bx);
                    Dav1dIpred.pal_pred(f.cur.data[0], dstOff, f.cur.stride[0],
                            t.pal[0], t.pal_idx_y, 0, bw4 * 4, bh4 * 4);
                }

                int intra_flags = Dav1dIpred.sm_flag(t.a, bx4) |
                                  Dav1dIpred.sm_flag(t.l, by4) |
                                  intra_edge_filter_flag;
                int sb_has_tr = init_x + 16 < w4 ? 1 : (init_y != 0 ? 0 :
                                (intra_edge_flags & EDGE_I444_TOP_HAS_RIGHT));
                int sb_has_bl = init_x != 0 ? 0 : (init_y + 16 < h4 ? 1 :
                                (intra_edge_flags & EDGE_I444_LEFT_HAS_BOTTOM));
                int y, x;
                int sub_w4 = imin(w4, init_x + 16);
                for (y = init_y, t.by += init_y; y < sub_h4;
                     y += t_dim.h, t.by += t_dim.h) {
                    int dstOff = 4 * (t.by * f.cur.stride[0] + t.bx + init_x);
                    for (x = init_x, t.bx += init_x; x < sub_w4;
                         x += t_dim.w, t.bx += t_dim.w) {
                        if (b.pal_sz[0] == 0) {
                            angleOut[0] = b.y_angle;
                            int edge_flags =
                                    (((y > init_y || sb_has_tr == 0) && (x + t_dim.w >= sub_w4))
                                            ? 0 : EDGE_I444_TOP_HAS_RIGHT) |
                                    ((x > init_x || (sb_has_bl == 0 && y + t_dim.h >= sub_h4))
                                            ? 0 : EDGE_I444_LEFT_HAS_BOTTOM);
                            short[] top_sb_edge = null;
                            int top_sb_edge_off = 0;
                            if ((t.by & (f.sb_step - 1)) == 0) {
                                top_sb_edge = f.ipred_edge[0];
                                int sby = t.by >> f.sb_shift;
                                top_sb_edge_off = f.sb128w * 128 * (sby - 1);
                            }
                            int m = Dav1dIpred.dav1d_prepare_intra_edges(
                                    t.bx, t.bx > ts.tiling.col_start,
                                    t.by, t.by > ts.tiling.row_start,
                                    ts.tiling.col_end, ts.tiling.row_end,
                                    edge_flags, f.cur.data[0], dstOff, f.cur.stride[0],
                                    top_sb_edge, top_sb_edge_off,
                                    b.y_mode, angleOut, t_dim.w, t_dim.h,
                                    f.seq_hdr.intra_edge_filter != 0,
                                    edge, edgeOff, f.bitdepth_max);
                            Dav1dIpred.intra_pred(m, f.cur.data[0], dstOff, f.cur.stride[0],
                                    edge, edgeOff, t_dim.w * 4, t_dim.h * 4,
                                    angleOut[0] | intra_flags,
                                    4 * f.bw - 4 * t.bx, 4 * f.bh - 4 * t.by,
                                    f.bitdepth_max);
                        }

                        if (b.skip == 0) {
                            int eob = decode_coefs(t, t.a.lcoef, bx4 + x, t.l.lcoef, by4 + y,
                                    b.tx, bs, b, true, 0, t.cf, txtpOut, cfCtxOut);
                            byte cfCtxByte = (byte) cfCtxOut[0];
                            Arrays.fill(t.a.lcoef, bx4 + x, bx4 + x + imin(t_dim.w, f.bw - t.bx), cfCtxByte);
                            Arrays.fill(t.l.lcoef, by4 + y, by4 + y + imin(t_dim.h, f.bh - t.by), cfCtxByte);
                            if (eob >= 0) {
                                Dav1dItx.itxfm_add(b.tx, txtpOut[0], f.cur.data[0], dstOff,
                                        f.cur.stride[0], t.cf, 0, eob, f.bitdepth_max);
                            }
                        } else {
                            Arrays.fill(t.a.lcoef, bx4 + x, bx4 + x + t_dim.w, (byte) 0x40);
                            Arrays.fill(t.l.lcoef, by4 + y, by4 + y + t_dim.h, (byte) 0x40);
                        }
                        dstOff += 4 * t_dim.w;
                    }
                    t.bx -= x;
                }
                t.by -= y;

                if (!has_chroma) continue;

                int stride = f.cur.stride[1];

                if (b.uv_mode == CFL_PRED) {
                    assert init_x == 0 && init_y == 0;

                    short[] ac = t.ac;
                    int y_src_off = 4 * (t.bx & ~ss_hor) +
                                    4 * (t.by & ~ss_ver) * f.cur.stride[0];
                    int uv_off = 4 * ((t.bx >> ss_hor) + (t.by >> ss_ver) * stride);

                    int furthest_r = ((cw4 << ss_hor) + t_dim.w - 1) & ~(t_dim.w - 1);
                    int furthest_b = ((ch4 << ss_ver) + t_dim.h - 1) & ~(t_dim.h - 1);
                    Dav1dIpred.cfl_ac(f.cur.p.layout - 1, ac, f.cur.data[0], y_src_off,
                            f.cur.stride[0],
                            cbw4 - (furthest_r >> ss_hor),
                            cbh4 - (furthest_b >> ss_ver),
                            cbw4 * 4, cbh4 * 4);
                    for (int pl = 0; pl < 2; pl++) {
                        if (b.cfl_alpha[pl] == 0) continue;
                        angleOut[0] = 0;
                        short[] top_sb_edge = null;
                        int top_sb_edge_off = 0;
                        if (((t.by & ~ss_ver) & (f.sb_step - 1)) == 0) {
                            top_sb_edge = f.ipred_edge[pl + 1];
                            int sby = t.by >> f.sb_shift;
                            top_sb_edge_off = f.sb128w * 128 * (sby - 1);
                        }
                        int xpos = t.bx >> ss_hor, ypos = t.by >> ss_ver;
                        int xstart = ts.tiling.col_start >> ss_hor;
                        int ystart = ts.tiling.row_start >> ss_ver;
                        int m = Dav1dIpred.dav1d_prepare_intra_edges(
                                xpos, xpos > xstart, ypos, ypos > ystart,
                                ts.tiling.col_end >> ss_hor, ts.tiling.row_end >> ss_ver,
                                0, f.cur.data[1 + pl], uv_off, stride,
                                top_sb_edge, top_sb_edge_off,
                                DC_PRED, angleOut, uv_t_dim.w, uv_t_dim.h, false,
                                edge, edgeOff, f.bitdepth_max);
                        Dav1dIpred.cfl_pred(m, f.cur.data[1 + pl], uv_off, stride,
                                edge, edgeOff, uv_t_dim.w * 4, uv_t_dim.h * 4,
                                ac, b.cfl_alpha[pl], f.bitdepth_max);
                    }
                } else if (b.pal_sz[1] != 0) {
                    int uv_dstoff = 4 * ((t.bx >> ss_hor) + (t.by >> ss_ver) * stride);
                    Dav1dIpred.pal_pred(f.cur.data[1], uv_dstoff, stride,
                            t.pal[1], t.pal_idx_uv, 0, cbw4 * 4, cbh4 * 4);
                    Dav1dIpred.pal_pred(f.cur.data[2], uv_dstoff, stride,
                            t.pal[2], t.pal_idx_uv, 0, cbw4 * 4, cbh4 * 4);
                }

                int sm_uv_fl = Dav1dIpred.sm_uv_flag(t.a, cbx4) |
                               Dav1dIpred.sm_uv_flag(t.l, cby4);
                int uv_sb_has_tr =
                        ((init_x + 16) >> ss_hor) < cw4 ? 1 : (init_y != 0 ? 0 :
                        (intra_edge_flags & (EDGE_I420_TOP_HAS_RIGHT >> (f.cur.p.layout - 1))));
                int uv_sb_has_bl =
                        init_x != 0 ? 0 : (((init_y + 16) >> ss_ver) < ch4 ? 1 :
                        (intra_edge_flags & (EDGE_I420_LEFT_HAS_BOTTOM >> (f.cur.p.layout - 1))));
                int sub_cw4 = imin(cw4, (init_x + 16) >> ss_hor);
                for (int pl = 0; pl < 2; pl++) {
                    for (y = init_y >> ss_ver, t.by += init_y; y < sub_ch4;
                         y += uv_t_dim.h, t.by += uv_t_dim.h << ss_ver) {
                        int dstOff = 4 * ((t.by >> ss_ver) * stride +
                                          ((t.bx + init_x) >> ss_hor));
                        for (x = init_x >> ss_hor, t.bx += init_x; x < sub_cw4;
                             x += uv_t_dim.w, t.bx += uv_t_dim.w << ss_hor) {
                            if (!((b.uv_mode == CFL_PRED && b.cfl_alpha[pl] != 0) ||
                                  b.pal_sz[1] != 0)) {
                                angleOut[0] = b.uv_angle;
                                // this probably looks weird because we're using
                                // luma flags in a chroma loop, but that's because
                                // prepare_intra_edges() expects luma flags as input
                                int edge_flags =
                                        (((y > (init_y >> ss_ver) || uv_sb_has_tr == 0) &&
                                          (x + uv_t_dim.w >= sub_cw4))
                                                ? 0 : EDGE_I444_TOP_HAS_RIGHT) |
                                        ((x > (init_x >> ss_hor) ||
                                          (uv_sb_has_bl == 0 && y + uv_t_dim.h >= sub_ch4))
                                                ? 0 : EDGE_I444_LEFT_HAS_BOTTOM);
                                short[] top_sb_edge = null;
                                int top_sb_edge_off = 0;
                                if (((t.by & ~ss_ver) & (f.sb_step - 1)) == 0) {
                                    top_sb_edge = f.ipred_edge[1 + pl];
                                    int sby = t.by >> f.sb_shift;
                                    top_sb_edge_off = f.sb128w * 128 * (sby - 1);
                                }
                                int uv_mode = b.uv_mode == CFL_PRED ? DC_PRED : b.uv_mode;
                                int xpos = t.bx >> ss_hor, ypos = t.by >> ss_ver;
                                int xstart = ts.tiling.col_start >> ss_hor;
                                int ystart = ts.tiling.row_start >> ss_ver;
                                int m = Dav1dIpred.dav1d_prepare_intra_edges(
                                        xpos, xpos > xstart, ypos, ypos > ystart,
                                        ts.tiling.col_end >> ss_hor, ts.tiling.row_end >> ss_ver,
                                        edge_flags, f.cur.data[1 + pl], dstOff, stride,
                                        top_sb_edge, top_sb_edge_off,
                                        uv_mode, angleOut, uv_t_dim.w, uv_t_dim.h,
                                        f.seq_hdr.intra_edge_filter != 0,
                                        edge, edgeOff, f.bitdepth_max);
                                int angle = angleOut[0] | intra_edge_filter_flag;
                                Dav1dIpred.intra_pred(m, f.cur.data[1 + pl], dstOff, stride,
                                        edge, edgeOff, uv_t_dim.w * 4, uv_t_dim.h * 4,
                                        angle | sm_uv_fl,
                                        (4 * f.bw + ss_hor - 4 * (t.bx & ~ss_hor)) >> ss_hor,
                                        (4 * f.bh + ss_ver - 4 * (t.by & ~ss_ver)) >> ss_ver,
                                        f.bitdepth_max);
                            }

                            if (b.skip == 0) {
                                int eob = decode_coefs(t, t.a.ccoef[pl], cbx4 + x,
                                        t.l.ccoef[pl], cby4 + y,
                                        b.uvtx, bs, b, true, 1 + pl,
                                        t.cf, txtpOut, cfCtxOut);
                                int ctw = imin(uv_t_dim.w, (f.bw - t.bx + ss_hor) >> ss_hor);
                                int cth = imin(uv_t_dim.h, (f.bh - t.by + ss_ver) >> ss_ver);
                                byte cfCtxByte = (byte) cfCtxOut[0];
                                Arrays.fill(t.a.ccoef[pl], cbx4 + x, cbx4 + x + ctw, cfCtxByte);
                                Arrays.fill(t.l.ccoef[pl], cby4 + y, cby4 + y + cth, cfCtxByte);
                                if (eob >= 0) {
                                    Dav1dItx.itxfm_add(b.uvtx, txtpOut[0],
                                            f.cur.data[1 + pl], dstOff, stride,
                                            t.cf, 0, eob, f.bitdepth_max);
                                }
                            } else {
                                Arrays.fill(t.a.ccoef[pl], cbx4 + x, cbx4 + x + uv_t_dim.w, (byte) 0x40);
                                Arrays.fill(t.l.ccoef[pl], cby4 + y, cby4 + y + uv_t_dim.h, (byte) 0x40);
                            }
                            dstOff += uv_t_dim.w * 4;
                        }
                        t.bx -= x << ss_hor;
                    }
                    t.by -= y << ss_ver;
                }
            }
        }
    }

    public static int dav1d_recon_b_inter(Dav1dTaskContext t, int bs, Av1Block b) {
        Dav1dTileState ts = t.ts;
        Dav1dFrameContext f = t.f;
        int bx4 = t.bx & 31, by4 = t.by & 31;
        int ss_ver = f.cur.p.layout == DAV1D_PIXEL_LAYOUT_I420 ? 1 : 0;
        int ss_hor = f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I444 ? 1 : 0;
        int cbx4 = bx4 >> ss_hor, cby4 = by4 >> ss_ver;
        int[] b_dim = dav1d_block_dimensions[bs];
        int bw4 = b_dim[0], bh4 = b_dim[1];
        int w4 = imin(bw4, f.bw - t.bx), h4 = imin(bh4, f.bh - t.by);
        boolean has_chroma = f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I400 &&
                             (bw4 > ss_hor || (t.bx & 1) != 0) &&
                             (bh4 > ss_ver || (t.by & 1) != 0);
        int chr_layout_idx = f.cur.p.layout == DAV1D_PIXEL_LAYOUT_I400 ? 0
                : DAV1D_PIXEL_LAYOUT_I444 - f.cur.p.layout;
        int res;

        // prediction
        int cbh4 = (bh4 + ss_ver) >> ss_ver, cbw4 = (bw4 + ss_hor) >> ss_hor;
        short[] yData = f.cur.data[0];
        int dstOff = 4 * (t.by * f.cur.stride[0] + t.bx);
        int uvdstoff = 4 * ((t.bx >> ss_hor) + (t.by >> ss_ver) * f.cur.stride[1]);

        if (IS_KEY_OR_INTRA(f.frame_hdr)) {
            // intrabc
            assert f.frame_hdr.super_res.enabled == 0;
            res = mc(t, yData, dstOff, null, 0, f.cur.stride[0], bw4, bh4, t.bx, t.by, 0,
                    b.mv[0], f.sr_cur, 0, FILTER_2D_BILINEAR);
            if (res != 0) return res;
            if (has_chroma) {
                for (int pl = 1; pl < 3; pl++) {
                    res = mc(t, f.cur.data[pl], uvdstoff, null, 0, f.cur.stride[1],
                            bw4 << (bw4 == ss_hor ? 1 : 0), bh4 << (bh4 == ss_ver ? 1 : 0),
                            t.bx & ~ss_hor, t.by & ~ss_ver, pl, b.mv[0],
                            f.sr_cur, 0, FILTER_2D_BILINEAR);
                    if (res != 0) return res;
                }
            }
        } else if (b.comp_type == COMP_INTER_NONE) {
            int ref0 = b.ref[0];
            Dav1dThreadPicture refp = f.refp[ref0];
            int filter_2d = b.filter2d;

            if (imin(bw4, bh4) > 1 &&
                ((b.inter_mode == GLOBALMV && f.gmv_warp_allowed[ref0] != 0) ||
                 (b.motion_mode == MM_WARP && t.warpmv.type > DAV1D_WM_TYPE_TRANSLATION))) {
                res = warp_affine(t, yData, dstOff, null, 0, f.cur.stride[0], b_dim, 0, refp,
                        b.motion_mode == MM_WARP ? t.warpmv : f.frame_hdr.gmv[ref0]);
                if (res != 0) return res;
            } else {
                res = mc(t, yData, dstOff, null, 0, f.cur.stride[0],
                        bw4, bh4, t.bx, t.by, 0, b.mv[0], refp, ref0, filter_2d);
                if (res != 0) return res;
                if (b.motion_mode == MM_OBMC) {
                    res = obmc(t, yData, dstOff, f.cur.stride[0], b_dim, 0, bx4, by4, w4, h4);
                    if (res != 0) return res;
                }
            }
            if (b.interintra_type != 0) {
                short[] tl_edge = t.edge;
                int tl_edge_off = 32;
                int m = b.interintra_mode == II_SMOOTH_PRED ? SMOOTH_PRED : b.interintra_mode;
                short[] tmp = t.interintra;
                int[] angleOut = new int[1];
                short[] top_sb_edge = null;
                int top_sb_edge_off = 0;
                if ((t.by & (f.sb_step - 1)) == 0) {
                    top_sb_edge = f.ipred_edge[0];
                    int sby = t.by >> f.sb_shift;
                    top_sb_edge_off = f.sb128w * 128 * (sby - 1);
                }
                m = Dav1dIpred.dav1d_prepare_intra_edges(
                        t.bx, t.bx > ts.tiling.col_start,
                        t.by, t.by > ts.tiling.row_start,
                        ts.tiling.col_end, ts.tiling.row_end,
                        0, yData, dstOff, f.cur.stride[0],
                        top_sb_edge, top_sb_edge_off,
                        m, angleOut, bw4, bh4, false, tl_edge, tl_edge_off, f.bitdepth_max);
                Dav1dIpred.intra_pred(m, tmp, 0, 4 * bw4,
                        tl_edge, tl_edge_off, bw4 * 4, bh4 * 4, 0, 0, 0, f.bitdepth_max);
                int iiMaskOff = Dav1dWedge.iiMaskOffset(0, bs, b.interintra_type,
                        b.interintra_mode, b.wedge_idx);
                Dav1dMc.blend(yData, dstOff, f.cur.stride[0], tmp, 0,
                        bw4 * 4, bh4 * 4, Dav1dWedge.MASK_DATA, iiMaskOff);
            }

            if (has_chroma) {
                // sub8x8 derivation
                boolean is_sub8x8 = bw4 == ss_hor || bh4 == ss_ver;
                RefMvsBlock[] rArr = null;
                int[] rOffs = null;
                int rBase = 0;
                if (is_sub8x8) {
                    assert ss_hor == 1;
                    rArr = t.rt.rf.r;
                    rOffs = t.rt.r_off;
                    rBase = (t.by & 31) + 5;
                    if (bw4 == 1) is_sub8x8 &= rArr[rOffs[rBase] + t.bx - 1].ref.ref[0] > 0;
                    if (bh4 == ss_ver) is_sub8x8 &= rArr[rOffs[rBase - 1] + t.bx].ref.ref[0] > 0;
                    if (bw4 == 1 && bh4 == ss_ver)
                        is_sub8x8 &= rArr[rOffs[rBase - 1] + t.bx - 1].ref.ref[0] > 0;
                }

                // chroma prediction
                if (is_sub8x8) {
                    assert ss_hor == 1;
                    int h_off = 0, v_off = 0;
                    if (bw4 == 1 && bh4 == ss_ver) {
                        RefMvsBlock tl_r = rArr[rOffs[rBase - 1] + t.bx - 1];
                        for (int pl = 0; pl < 2; pl++) {
                            res = mc(t, f.cur.data[1 + pl], uvdstoff, null, 0, f.cur.stride[1],
                                    bw4, bh4, t.bx - 1, t.by - 1, 1 + pl,
                                    tl_r.mv.mv[0], f.refp[tl_r.ref.ref[0] - 1],
                                    tl_r.ref.ref[0] - 1, t.tl_4x4_filter);
                            if (res != 0) return res;
                        }
                        v_off = 2 * f.cur.stride[1];
                        h_off = 2;
                    }
                    if (bw4 == 1) {
                        int left_filter_2d = dav1d_filter_2d[t.l.filter[1][by4] & 0xFF][t.l.filter[0][by4] & 0xFF];
                        RefMvsBlock l_r = rArr[rOffs[rBase] + t.bx - 1];
                        for (int pl = 0; pl < 2; pl++) {
                            res = mc(t, f.cur.data[1 + pl], uvdstoff + v_off, null, 0, f.cur.stride[1],
                                    bw4, bh4, t.bx - 1, t.by, 1 + pl,
                                    l_r.mv.mv[0], f.refp[l_r.ref.ref[0] - 1],
                                    l_r.ref.ref[0] - 1, left_filter_2d);
                            if (res != 0) return res;
                        }
                        h_off = 2;
                    }
                    if (bh4 == ss_ver) {
                        int top_filter_2d = dav1d_filter_2d[t.a.filter[1][bx4] & 0xFF][t.a.filter[0][bx4] & 0xFF];
                        RefMvsBlock a_r = rArr[rOffs[rBase - 1] + t.bx];
                        for (int pl = 0; pl < 2; pl++) {
                            res = mc(t, f.cur.data[1 + pl], uvdstoff + h_off, null, 0, f.cur.stride[1],
                                    bw4, bh4, t.bx, t.by - 1, 1 + pl,
                                    a_r.mv.mv[0], f.refp[a_r.ref.ref[0] - 1],
                                    a_r.ref.ref[0] - 1, top_filter_2d);
                            if (res != 0) return res;
                        }
                        v_off = 2 * f.cur.stride[1];
                    }
                    for (int pl = 0; pl < 2; pl++) {
                        res = mc(t, f.cur.data[1 + pl], uvdstoff + h_off + v_off, null, 0, f.cur.stride[1],
                                bw4, bh4, t.bx, t.by, 1 + pl, b.mv[0], refp, ref0, filter_2d);
                        if (res != 0) return res;
                    }
                } else {
                    if (imin(cbw4, cbh4) > 1 &&
                        ((b.inter_mode == GLOBALMV && f.gmv_warp_allowed[ref0] != 0) ||
                         (b.motion_mode == MM_WARP && t.warpmv.type > DAV1D_WM_TYPE_TRANSLATION))) {
                        for (int pl = 0; pl < 2; pl++) {
                            res = warp_affine(t, f.cur.data[1 + pl], uvdstoff, null, 0,
                                    f.cur.stride[1], b_dim, 1 + pl, refp,
                                    b.motion_mode == MM_WARP ? t.warpmv : f.frame_hdr.gmv[ref0]);
                            if (res != 0) return res;
                        }
                    } else {
                        for (int pl = 0; pl < 2; pl++) {
                            res = mc(t, f.cur.data[1 + pl], uvdstoff, null, 0, f.cur.stride[1],
                                    bw4 << (bw4 == ss_hor ? 1 : 0), bh4 << (bh4 == ss_ver ? 1 : 0),
                                    t.bx & ~ss_hor, t.by & ~ss_ver,
                                    1 + pl, b.mv[0], refp, ref0, filter_2d);
                            if (res != 0) return res;
                            if (b.motion_mode == MM_OBMC) {
                                res = obmc(t, f.cur.data[1 + pl], uvdstoff, f.cur.stride[1],
                                        b_dim, 1 + pl, bx4, by4, w4, h4);
                                if (res != 0) return res;
                            }
                        }
                    }
                    if (b.interintra_type != 0) {
                        // FIXME for 8x32 with 4:2:2 subsampling, this probably does
                        // the wrong thing since it will select 4x16, not 4x32, as a
                        // transform size...
                        int iiMaskOff = Dav1dWedge.iiMaskOffset(chr_layout_idx, bs,
                                b.interintra_type, b.interintra_mode, b.wedge_idx);
                        int[] angleOut = new int[1];

                        for (int pl = 0; pl < 2; pl++) {
                            short[] tmp = t.interintra;
                            short[] tl_edge = t.edge;
                            int tl_edge_off = 32;
                            int m = b.interintra_mode == II_SMOOTH_PRED ? SMOOTH_PRED : b.interintra_mode;
                            angleOut[0] = 0;
                            short[] uvdst = f.cur.data[1 + pl];
                            short[] top_sb_edge = null;
                            int top_sb_edge_off = 0;
                            if ((t.by & (f.sb_step - 1)) == 0) {
                                top_sb_edge = f.ipred_edge[pl + 1];
                                int sby = t.by >> f.sb_shift;
                                top_sb_edge_off = f.sb128w * 128 * (sby - 1);
                            }
                            m = Dav1dIpred.dav1d_prepare_intra_edges(
                                    t.bx >> ss_hor, (t.bx >> ss_hor) > (ts.tiling.col_start >> ss_hor),
                                    t.by >> ss_ver, (t.by >> ss_ver) > (ts.tiling.row_start >> ss_ver),
                                    ts.tiling.col_end >> ss_hor, ts.tiling.row_end >> ss_ver,
                                    0, uvdst, uvdstoff, f.cur.stride[1],
                                    top_sb_edge, top_sb_edge_off,
                                    m, angleOut, cbw4, cbh4, false, tl_edge, tl_edge_off,
                                    f.bitdepth_max);
                            Dav1dIpred.intra_pred(m, tmp, 0, cbw4 * 4,
                                    tl_edge, tl_edge_off, cbw4 * 4, cbh4 * 4, 0, 0, 0,
                                    f.bitdepth_max);
                            Dav1dMc.blend(uvdst, uvdstoff, f.cur.stride[1], tmp, 0,
                                    cbw4 * 4, cbh4 * 4, Dav1dWedge.MASK_DATA, iiMaskOff);
                        }
                    }
                }
            }
            t.tl_4x4_filter = filter_2d;
        } else {
            int filter_2d = b.filter2d;
            // Maximum super block size is 128x128
            short[][] tmp = t.compinter;
            int jnt_weight = 0;
            byte[] seg_mask = t.seg_mask;
            byte[] maskBuf = null;
            int maskOff = 0;

            for (int i = 0; i < 2; i++) {
                int refi = b.ref[i];
                Dav1dThreadPicture refp = f.refp[refi];

                if (b.inter_mode == GLOBALMV_GLOBALMV && f.gmv_warp_allowed[refi] != 0) {
                    res = warp_affine(t, null, 0, tmp[i], 0, bw4 * 4, b_dim, 0, refp,
                            f.frame_hdr.gmv[refi]);
                    if (res != 0) return res;
                } else {
                    res = mc(t, null, 0, tmp[i], 0, 0, bw4, bh4, t.bx, t.by, 0,
                            b.mv[i], refp, refi, filter_2d);
                    if (res != 0) return res;
                }
            }
            switch (b.comp_type) {
                case COMP_INTER_AVG:
                    Dav1dMc.avg(yData, dstOff, f.cur.stride[0], tmp[0], 0, tmp[1], 0,
                            bw4 * 4, bh4 * 4, f.bitdepth_max);
                    break;
                case COMP_INTER_WEIGHTED_AVG:
                    jnt_weight = f.jnt_weights[b.ref[0]][b.ref[1]];
                    Dav1dMc.w_avg(yData, dstOff, f.cur.stride[0], tmp[0], 0, tmp[1], 0,
                            bw4 * 4, bh4 * 4, jnt_weight, f.bitdepth_max);
                    break;
                case COMP_INTER_SEG:
                    Dav1dMc.w_mask(chr_layout_idx, yData, dstOff, f.cur.stride[0],
                            tmp[b.mask_sign], 0, tmp[b.mask_sign ^ 1], 0,
                            bw4 * 4, bh4 * 4, seg_mask, 0, b.mask_sign, f.bitdepth_max);
                    maskBuf = seg_mask;
                    maskOff = 0;
                    break;
                case COMP_INTER_WEDGE:
                    maskBuf = Dav1dWedge.MASK_DATA;
                    maskOff = Dav1dWedge.wedgeMaskOffset(0, bs, 0, b.wedge_idx);
                    Dav1dMc.mask(yData, dstOff, f.cur.stride[0],
                            tmp[b.mask_sign], 0, tmp[b.mask_sign ^ 1], 0,
                            bw4 * 4, bh4 * 4, maskBuf, maskOff, f.bitdepth_max);
                    if (has_chroma) {
                        maskOff = Dav1dWedge.wedgeMaskOffset(chr_layout_idx, bs, b.mask_sign, b.wedge_idx);
                    }
                    break;
                default:
                    break;
            }

            // chroma
            if (has_chroma) {
                for (int pl = 0; pl < 2; pl++) {
                    for (int i = 0; i < 2; i++) {
                        int refi = b.ref[i];
                        Dav1dThreadPicture refp = f.refp[refi];
                        if (b.inter_mode == GLOBALMV_GLOBALMV &&
                            imin(cbw4, cbh4) > 1 && f.gmv_warp_allowed[refi] != 0) {
                            res = warp_affine(t, null, 0, tmp[i], 0, (bw4 * 4) >> ss_hor,
                                    b_dim, 1 + pl, refp, f.frame_hdr.gmv[refi]);
                            if (res != 0) return res;
                        } else {
                            res = mc(t, null, 0, tmp[i], 0, 0, bw4, bh4, t.bx, t.by,
                                    1 + pl, b.mv[i], refp, refi, filter_2d);
                            if (res != 0) return res;
                        }
                    }
                    short[] uvdst = f.cur.data[1 + pl];
                    switch (b.comp_type) {
                        case COMP_INTER_AVG:
                            Dav1dMc.avg(uvdst, uvdstoff, f.cur.stride[1], tmp[0], 0, tmp[1], 0,
                                    (bw4 * 4) >> ss_hor, (bh4 * 4) >> ss_ver, f.bitdepth_max);
                            break;
                        case COMP_INTER_WEIGHTED_AVG:
                            Dav1dMc.w_avg(uvdst, uvdstoff, f.cur.stride[1], tmp[0], 0, tmp[1], 0,
                                    (bw4 * 4) >> ss_hor, (bh4 * 4) >> ss_ver, jnt_weight, f.bitdepth_max);
                            break;
                        case COMP_INTER_WEDGE:
                        case COMP_INTER_SEG:
                            Dav1dMc.mask(uvdst, uvdstoff, f.cur.stride[1],
                                    tmp[b.mask_sign], 0, tmp[b.mask_sign ^ 1], 0,
                                    (bw4 * 4) >> ss_hor, (bh4 * 4) >> ss_ver,
                                    maskBuf, maskOff, f.bitdepth_max);
                            break;
                        default:
                            break;
                    }
                }
            }
        }

        int cw4 = (w4 + ss_hor) >> ss_hor, ch4 = (h4 + ss_ver) >> ss_ver;

        if (b.skip != 0) {
            // reset coef contexts
            BlockContext a = t.a;
            Arrays.fill(a.lcoef, bx4, bx4 + bw4, (byte) 0x40);
            Arrays.fill(t.l.lcoef, by4, by4 + bh4, (byte) 0x40);
            if (has_chroma) {
                Arrays.fill(a.ccoef[0], cbx4, cbx4 + cbw4, (byte) 0x40);
                Arrays.fill(a.ccoef[1], cbx4, cbx4 + cbw4, (byte) 0x40);
                Arrays.fill(t.l.ccoef[0], cby4, cby4 + cbh4, (byte) 0x40);
                Arrays.fill(t.l.ccoef[1], cby4, cby4 + cbh4, (byte) 0x40);
            }
            return 0;
        }

        TxfmInfo uvtx = dav1d_txfm_dimensions[b.uvtx];
        TxfmInfo ytx = dav1d_txfm_dimensions[b.max_ytx];
        int[] tx_split = { b.tx_split0, b.tx_split1 };
        int[] txtpOut = new int[1];
        int[] cfCtxOut = new int[1];

        for (int init_y = 0; init_y < bh4; init_y += 16) {
            for (int init_x = 0; init_x < bw4; init_x += 16) {
                // coefficient coding & inverse transforms
                int y_off = init_y != 0 ? 1 : 0, y;
                dstOff += f.cur.stride[0] * 4 * init_y;
                for (y = init_y, t.by += init_y; y < imin(h4, init_y + 16);
                     y += ytx.h, y_off++) {
                    int x, x_off = init_x != 0 ? 1 : 0;
                    for (x = init_x, t.bx += init_x; x < imin(w4, init_x + 16);
                         x += ytx.w, x_off++) {
                        read_coef_tree(t, bs, b, b.max_ytx, 0, tx_split,
                                x_off, y_off, yData, dstOff + x * 4);
                        t.bx += ytx.w;
                    }
                    dstOff += f.cur.stride[0] * 4 * ytx.h;
                    t.bx -= x;
                    t.by += ytx.h;
                }
                dstOff -= f.cur.stride[0] * 4 * y;
                t.by -= y;

                // chroma coefs and inverse transform
                if (has_chroma) {
                    for (int pl = 0; pl < 2; pl++) {
                        short[] uvdst = f.cur.data[1 + pl];
                        int uvdstOff = uvdstoff + ((f.cur.stride[1] * init_y * 4) >> ss_ver);
                        for (y = init_y >> ss_ver, t.by += init_y;
                             y < imin(ch4, (init_y + 16) >> ss_ver); y += uvtx.h) {
                            int x;
                            for (x = init_x >> ss_hor, t.bx += init_x;
                                 x < imin(cw4, (init_x + 16) >> ss_hor); x += uvtx.w) {
                                txtpOut[0] = t.txtp_map[(by4 + (y << ss_ver)) * 32 +
                                                        bx4 + (x << ss_hor)] & 0xFF;
                                int eob = decode_coefs(t, t.a.ccoef[pl], cbx4 + x,
                                        t.l.ccoef[pl], cby4 + y,
                                        b.uvtx, bs, b, false, 1 + pl,
                                        t.cf, txtpOut, cfCtxOut);
                                int ctw = imin(uvtx.w, (f.bw - t.bx + ss_hor) >> ss_hor);
                                int cth = imin(uvtx.h, (f.bh - t.by + ss_ver) >> ss_ver);
                                byte cfCtxByte = (byte) cfCtxOut[0];
                                Arrays.fill(t.a.ccoef[pl], cbx4 + x, cbx4 + x + ctw, cfCtxByte);
                                Arrays.fill(t.l.ccoef[pl], cby4 + y, cby4 + y + cth, cfCtxByte);
                                if (eob >= 0) {
                                    Dav1dItx.itxfm_add(b.uvtx, txtpOut[0],
                                            uvdst, uvdstOff + 4 * x, f.cur.stride[1],
                                            t.cf, 0, eob, f.bitdepth_max);
                                }
                                t.bx += uvtx.w << ss_hor;
                            }
                            uvdstOff += f.cur.stride[1] * 4 * uvtx.h;
                            t.bx -= x << ss_hor;
                            t.by += uvtx.h << ss_ver;
                        }
                        t.by -= y << ss_ver;
                    }
                }
            }
        }
        return 0;
    }

    // ---- In-loop filter per superblock row ----

    public static void dav1d_filter_sbrow_deblock_cols(Dav1dFrameContext f, int sby) {
        if ((f.c.inloop_filters & DAV1D_INLOOPFILTER_DEBLOCK) == 0 ||
            (f.frame_hdr.loopfilter.level_y[0] == 0 && f.frame_hdr.loopfilter.level_y[1] == 0)) {
            return;
        }
        int y = sby * f.sb_step * 4;
        int ss_ver = f.cur.p.layout == DAV1D_PIXEL_LAYOUT_I420 ? 1 : 0;
        int[] pOff = {
            f.lf.p_off[0] + y * f.cur.stride[0],
            f.lf.p_off[1] + ((y * f.cur.stride[1]) >> ss_ver),
            f.lf.p_off[2] + ((y * f.cur.stride[1]) >> ss_ver)
        };
        int maskOff = (sby >> (f.seq_hdr.sb128 == 0 ? 1 : 0)) * f.sb128w;
        Dav1dFilterApply.dav1d_loopfilter_sbrow_cols(f, f.cur.data, pOff,
                f.lf.mask, maskOff, sby, f.lf.start_of_tile_row[sby] & 0xFF);
    }

    public static void dav1d_filter_sbrow_deblock_rows(Dav1dFrameContext f, int sby) {
        int y = sby * f.sb_step * 4;
        int ss_ver = f.cur.p.layout == DAV1D_PIXEL_LAYOUT_I420 ? 1 : 0;
        int[] pOff = {
            f.lf.p_off[0] + y * f.cur.stride[0],
            f.lf.p_off[1] + ((y * f.cur.stride[1]) >> ss_ver),
            f.lf.p_off[2] + ((y * f.cur.stride[1]) >> ss_ver)
        };
        int maskOff = (sby >> (f.seq_hdr.sb128 == 0 ? 1 : 0)) * f.sb128w;
        if ((f.c.inloop_filters & DAV1D_INLOOPFILTER_DEBLOCK) != 0 &&
            (f.frame_hdr.loopfilter.level_y[0] != 0 || f.frame_hdr.loopfilter.level_y[1] != 0)) {
            Dav1dFilterApply.dav1d_loopfilter_sbrow_rows(f, f.cur.data, pOff,
                    f.lf.mask, maskOff, sby);
        }
        if (f.seq_hdr.cdef != 0 || f.lf.restore_planes != 0) {
            // Store loop filtered pixels required by CDEF / LR
            Dav1dFilterApply.dav1d_copy_lpf(f, f.cur.data, pOff, sby);
        }
    }

    public static void dav1d_filter_sbrow_cdef(Dav1dTaskContext tc, int sby) {
        Dav1dFrameContext f = tc.f;
        if ((f.c.inloop_filters & DAV1D_INLOOPFILTER_CDEF) == 0) return;
        int sbsz = f.sb_step;
        int y = sby * sbsz * 4;
        int ss_ver = f.cur.p.layout == DAV1D_PIXEL_LAYOUT_I420 ? 1 : 0;
        int[] pOff = {
            f.lf.p_off[0] + y * f.cur.stride[0],
            f.lf.p_off[1] + ((y * f.cur.stride[1]) >> ss_ver),
            f.lf.p_off[2] + ((y * f.cur.stride[1]) >> ss_ver)
        };
        int is_sb64 = f.seq_hdr.sb128 == 0 ? 1 : 0;
        int prevMaskOff = ((sby - 1) >> is_sb64) * f.sb128w;
        int maskOff = (sby >> is_sb64) * f.sb128w;
        int start = sby * sbsz;
        if (sby != 0) {
            int[] pUpOff = {
                pOff[0] - 8 * f.cur.stride[0],
                pOff[1] - ((8 * f.cur.stride[1]) >> ss_ver),
                pOff[2] - ((8 * f.cur.stride[1]) >> ss_ver)
            };
            Dav1dFilterApply.dav1d_cdef_brow(tc, f.cur.data, pUpOff,
                    f.lf.mask, prevMaskOff, start - 2, start);
        }
        int n_blks = sbsz - 2 * (sby + 1 < f.sbh ? 1 : 0);
        int end = imin(start + n_blks, f.bh);
        Dav1dFilterApply.dav1d_cdef_brow(tc, f.cur.data, pOff,
                f.lf.mask, maskOff, start, end);
    }

    public static void dav1d_filter_sbrow_resize(Dav1dFrameContext f, int sby) {
        int sbsz = f.sb_step;
        int y = sby * sbsz * 4;
        int ss_ver_uv = f.cur.p.layout == DAV1D_PIXEL_LAYOUT_I420 ? 1 : 0;
        int[] pOff = {
            f.lf.p_off[0] + y * f.cur.stride[0],
            f.lf.p_off[1] + ((y * f.cur.stride[1]) >> ss_ver_uv),
            f.lf.p_off[2] + ((y * f.cur.stride[1]) >> ss_ver_uv)
        };
        int[] srPOff = {
            f.lf.sr_p_off[0] + y * f.sr_cur.p.stride[0],
            f.lf.sr_p_off[1] + ((y * f.sr_cur.p.stride[1]) >> ss_ver_uv),
            f.lf.sr_p_off[2] + ((y * f.sr_cur.p.stride[1]) >> ss_ver_uv)
        };
        int has_chroma = f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I400 ? 1 : 0;
        for (int pl = 0; pl < 1 + 2 * has_chroma; pl++) {
            int ss_ver = (pl != 0 && f.cur.p.layout == DAV1D_PIXEL_LAYOUT_I420) ? 1 : 0;
            int h_start = (8 * (sby != 0 ? 1 : 0)) >> ss_ver;
            int dst_stride = f.sr_cur.p.stride[pl != 0 ? 1 : 0];
            int dstOff = srPOff[pl] - h_start * dst_stride;
            int src_stride = f.cur.stride[pl != 0 ? 1 : 0];
            int srcOff = pOff[pl] - h_start * src_stride;
            int h_end = (4 * (sbsz - 2 * (sby + 1 < f.sbh ? 1 : 0))) >> ss_ver;
            int ss_hor = (pl != 0 && f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I444) ? 1 : 0;
            int dst_w = (f.sr_cur.p.p.w + ss_hor) >> ss_hor;
            int src_w = (4 * f.bw + ss_hor) >> ss_hor;
            int img_h = (f.cur.p.h - sbsz * 4 * sby + ss_ver) >> ss_ver;

            Dav1dMc.resize(f.sr_cur.p.data[pl], dstOff, dst_stride,
                    f.cur.data[pl], srcOff, src_stride,
                    dst_w, imin(img_h, h_end) + h_start, src_w,
                    f.resize_step[pl != 0 ? 1 : 0], f.resize_start[pl != 0 ? 1 : 0],
                    f.bitdepth_max);
        }
    }

    public static void dav1d_filter_sbrow_lr(Dav1dFrameContext f, int sby) {
        if ((f.c.inloop_filters & DAV1D_INLOOPFILTER_RESTORATION) == 0) return;
        int y = sby * f.sb_step * 4;
        int ss_ver = f.cur.p.layout == DAV1D_PIXEL_LAYOUT_I420 ? 1 : 0;
        int[] srPOff = {
            f.lf.sr_p_off[0] + y * f.sr_cur.p.stride[0],
            f.lf.sr_p_off[1] + ((y * f.sr_cur.p.stride[1]) >> ss_ver),
            f.lf.sr_p_off[2] + ((y * f.sr_cur.p.stride[1]) >> ss_ver)
        };
        Dav1dFilterApply.dav1d_lr_sbrow(f, f.sr_cur.p.data, srPOff, sby);
    }

    public static void dav1d_filter_sbrow(Dav1dFrameContext f, int sby) {
        dav1d_filter_sbrow_deblock_cols(f, sby);
        dav1d_filter_sbrow_deblock_rows(f, sby);
        if (f.seq_hdr.cdef != 0)
            dav1d_filter_sbrow_cdef(f.c.tc, sby);
        if (f.frame_hdr.width[0] != f.frame_hdr.width[1])
            dav1d_filter_sbrow_resize(f, sby);
        if (f.lf.restore_planes != 0)
            dav1d_filter_sbrow_lr(f, sby);
    }

    // ---- Intra edge backup & Palette decoding ----

    public static void dav1d_backup_ipred_edge(Dav1dTaskContext t) {
        Dav1dFrameContext f = t.f;
        Dav1dTileState ts = t.ts;
        int sby = t.by >> f.sb_shift;
        int sby_off = f.sb128w * 128 * sby;
        int x_off = ts.tiling.col_start;

        int yOff = x_off * 4 + ((t.by + f.sb_step) * 4 - 1) * f.cur.stride[0];
        System.arraycopy(f.cur.data[0], yOff, f.ipred_edge[0], sby_off + x_off * 4,
                4 * (ts.tiling.col_end - x_off));

        if (f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I400) {
            int ss_ver = f.cur.p.layout == DAV1D_PIXEL_LAYOUT_I420 ? 1 : 0;
            int ss_hor = f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I444 ? 1 : 0;

            int uv_off = (x_off * 4 >> ss_hor) +
                         (((t.by + f.sb_step) * 4 >> ss_ver) - 1) * f.cur.stride[1];
            for (int pl = 1; pl <= 2; pl++) {
                System.arraycopy(f.cur.data[pl], uv_off,
                        f.ipred_edge[pl], sby_off + (x_off * 4 >> ss_hor),
                        (4 * (ts.tiling.col_end - x_off)) >> ss_hor);
            }
        }
    }

    public static void dav1d_copy_pal_block_y(Dav1dTaskContext t,
                                              int bx4, int by4,
                                              int bw4, int bh4) {
        short[] pal = t.pal[0];
        for (int x = 0; x < bw4; x++)
            System.arraycopy(pal, 0, t.al_pal[0][bx4 + x][0], 0, 8);
        for (int y = 0; y < bh4; y++)
            System.arraycopy(pal, 0, t.al_pal[1][by4 + y][0], 0, 8);
    }

    public static void dav1d_copy_pal_block_uv(Dav1dTaskContext t,
                                               int bx4, int by4,
                                               int bw4, int bh4) {
        short[][] pal = t.pal;
        // see aomedia bug 2183 for why we use luma coordinates here
        for (int pl = 1; pl <= 2; pl++) {
            for (int x = 0; x < bw4; x++)
                System.arraycopy(pal[pl], 0, t.al_pal[0][bx4 + x][pl], 0, 8);
            for (int y = 0; y < bh4; y++)
                System.arraycopy(pal[pl], 0, t.al_pal[1][by4 + y][pl], 0, 8);
        }
    }

    public static void dav1d_read_pal_plane(Dav1dTaskContext t, Av1Block b,
                                            boolean pl, int sz_ctx,
                                            int bx4, int by4) {
        Dav1dTileState ts = t.ts;
        Dav1dFrameContext f = t.f;
        int plIdx = pl ? 1 : 0;
        int pal_sz = b.pal_sz[plIdx] =
                dav1d_msac_decode_symbol_adapt8(ts.msac, ts.cdf.m.pal_sz[plIdx][sz_ctx], 6) + 2;
        short[] cache = new short[16];
        short[] used_cache = new short[8];
        int l_cache = pl ? (t.pal_sz_uv[1][by4] & 0xFF) : (t.l.pal_sz[by4] & 0xFF);
        int n_cache = 0;
        // don't reuse above palette outside SB64 boundaries
        int a_cache = (by4 & 15) != 0
                ? (pl ? (t.pal_sz_uv[0][bx4] & 0xFF) : (t.a.pal_sz[bx4] & 0xFF)) : 0;
        short[] lArr = t.al_pal[1][by4][plIdx];
        short[] aArr = t.al_pal[0][bx4][plIdx];
        int lIdx = 0, aIdx = 0;

        // fill/sort cache
        while (l_cache != 0 && a_cache != 0) {
            int lv = lArr[lIdx] & 0xFFFF;
            int av = aArr[aIdx] & 0xFFFF;
            if (lv < av) {
                if (n_cache == 0 || (cache[n_cache - 1] & 0xFFFF) != lv)
                    cache[n_cache++] = (short) lv;
                lIdx++;
                l_cache--;
            } else {
                if (av == lv) {
                    lIdx++;
                    l_cache--;
                }
                if (n_cache == 0 || (cache[n_cache - 1] & 0xFFFF) != av)
                    cache[n_cache++] = (short) av;
                aIdx++;
                a_cache--;
            }
        }
        if (l_cache != 0) {
            do {
                int lv = lArr[lIdx++] & 0xFFFF;
                if (n_cache == 0 || (cache[n_cache - 1] & 0xFFFF) != lv)
                    cache[n_cache++] = (short) lv;
            } while (--l_cache > 0);
        } else if (a_cache != 0) {
            do {
                int av = aArr[aIdx++] & 0xFFFF;
                if (n_cache == 0 || (cache[n_cache - 1] & 0xFFFF) != av)
                    cache[n_cache++] = (short) av;
            } while (--a_cache > 0);
        }

        // find reused cache entries
        int i = 0;
        for (int n = 0; n < n_cache && i < pal_sz; n++) {
            if (dav1d_msac_decode_bool_equi(ts.msac) != 0)
                used_cache[i++] = cache[n];
        }
        int n_used_cache = i;

        // parse new entries
        short[] pal = t.pal[plIdx];
        if (i < pal_sz) {
            int bpc = f.cur.p.bpc;
            int prev = dav1d_msac_decode_bools(ts.msac, bpc);
            pal[i++] = (short) prev;

            if (i < pal_sz) {
                int bits = bpc - 3 + dav1d_msac_decode_bools(ts.msac, 2);
                int max = (1 << bpc) - 1;
                int notPl = pl ? 0 : 1;

                do {
                    int delta = dav1d_msac_decode_bools(ts.msac, bits);
                    prev = imin(prev + delta + notPl, max);
                    pal[i++] = (short) prev;
                    if (prev + notPl >= max) {
                        for (; i < pal_sz; i++)
                            pal[i] = (short) max;
                        break;
                    }
                    bits = imin(bits, 1 + ulog2(max - prev - notPl));
                } while (i < pal_sz);
            }

            // merge cache+new entries
            int n = 0, m = n_used_cache;
            for (i = 0; i < pal_sz; i++) {
                if (n < n_used_cache && (m >= pal_sz || (used_cache[n] & 0xFFFF) <= (pal[m] & 0xFFFF))) {
                    pal[i] = used_cache[n++];
                } else {
                    assert m < pal_sz;
                    pal[i] = pal[m++];
                }
            }
        } else {
            System.arraycopy(used_cache, 0, pal, 0, n_used_cache);
        }
    }

    public static void dav1d_read_pal_uv(Dav1dTaskContext t, Av1Block b,
                                         int sz_ctx, int bx4, int by4) {
        dav1d_read_pal_plane(t, b, true, sz_ctx, bx4, by4);

        // V pal coding
        Dav1dTileState ts = t.ts;
        Dav1dFrameContext f = t.f;
        short[] pal = t.pal[2];
        int bpc = f.cur.p.bpc;
        if (dav1d_msac_decode_bool_equi(ts.msac) != 0) {
            int bits = bpc - 4 + dav1d_msac_decode_bools(ts.msac, 2);
            int prev = dav1d_msac_decode_bools(ts.msac, bpc);
            pal[0] = (short) prev;
            int max = (1 << bpc) - 1;
            for (int i = 1; i < b.pal_sz[1]; i++) {
                int delta = dav1d_msac_decode_bools(ts.msac, bits);
                if (delta != 0 && dav1d_msac_decode_bool_equi(ts.msac) != 0) delta = -delta;
                prev = (prev + delta) & max;
                pal[i] = (short) prev;
            }
        } else {
            for (int i = 0; i < b.pal_sz[1]; i++)
                pal[i] = (short) dav1d_msac_decode_bools(ts.msac, bpc);
        }
    }
}
