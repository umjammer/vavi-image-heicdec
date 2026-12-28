/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec.dav1d;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

import static vavi.image.heicdec.dav1d.Dav1dHeaders.*;


/**
 * Dav1dDecode — Port of dav1d decode.c, lib.c, and picture.c
 * (n_fc == 1, apply_grain == 0). Threads are used in a simpler way than the original task scheduler,
 * see decode_frame_main_threads.
 */
public final class Dav1dDecode {

    private Dav1dDecode() {}

    // ---- Constants ----

    private static final int DAV1D_EVENT_FLAG_NEW_SEQUENCE = 1 << 0;
    private static final int DAV1D_EVENT_FLAG_NEW_OP_PARAMS_INFO = 1 << 1;

    private static final int[][] QUANT_DIST_WEIGHT = {
            { 2, 3 }, { 2, 5 }, { 2, 7 }
    };

    private static final int[][] QUANT_DIST_LOOKUP_TABLE = {
            { 9, 7 }, { 11, 5 }, { 12, 4 }, { 13, 3 }
    };

    /**
     * Color order used by the palette index decoder, indexed by (top << 6) | (left << 3) | topleft.
     * The color for symbol k is packed in bits [3 * k, 3 * k + 3): first the distinct neighbors in
     * order of priority, then the remaining colors in ascending order.
     */
    private static final int[] PAL_COLOR_ORDER = new int[8 * 8 * 8];

    static {
        for (int t = 0; t < 8; t++) {
            for (int l = 0; l < 8; l++) {
                for (int tl = 0; tl < 8; tl++) {
                    int[] prio;
                    if (t == l) prio = new int[] { t, tl };
                    else if (tl == t || tl == l) prio = new int[] { tl, tl == t ? l : t };
                    else prio = new int[] { imin(t, l), imax(t, l), tl };

                    int order = 0, n = 0, used = 0;
                    for (int c : prio) {
                        if ((used & (1 << c)) != 0) continue;
                        used |= 1 << c;
                        order |= c << (3 * n++);
                    }
                    for (int c = 0; c < 8; c++) {
                        if ((used & (1 << c)) == 0) order |= c << (3 * n++);
                    }
                    PAL_COLOR_ORDER[(t << 6) | (l << 3) | tl] = order;
                }
            }
        }
    }

    // ---- Picture allocation (picture.c) ----

    private static int picture_alloc(Dav1dPicture p, int w, int h,
                                     Dav1dSequenceHeader seq_hdr,
                                     Dav1dFrameHeader frame_hdr,
                                     int bpc, Dav1dDataProps props) {
        if (p.data[0] != null) return -1;

        p.p.w = w;
        p.p.h = h;
        p.seq_hdr = seq_hdr;
        p.frame_hdr = frame_hdr;
        p.p.layout = seq_hdr.layout;
        p.p.bpc = bpc;
        if (props != null) p.m.copyFrom(props);

        boolean has_chroma = p.p.layout != DAV1D_PIXEL_LAYOUT_I400;
        int ss_ver = p.p.layout == DAV1D_PIXEL_LAYOUT_I420 ? 1 : 0;
        int ss_hor = p.p.layout != DAV1D_PIXEL_LAYOUT_I444 ? 1 : 0;
        int y_stride = (w + 127) & ~127;
        int uv_stride = has_chroma ? ((((w + ss_hor) >> ss_hor) + 63) & ~63) : 0;
        int aligned_h = ((h + 127) & ~127) + 16;
        int uv_h = has_chroma ? (((aligned_h + ss_ver) >> ss_ver) + 16) : 0;

        p.stride[0] = y_stride;
        p.stride[1] = uv_stride;
        p.data[0] = new short[y_stride * aligned_h];
        if (has_chroma) {
            p.data[1] = new short[uv_stride * uv_h];
            p.data[2] = new short[uv_stride * uv_h];
        } else {
            p.data[1] = null;
            p.data[2] = null;
        }
        return 0;
    }

    private static void picture_copy_props(Dav1dPicture p,
                                           Dav1dContentLightLevel content_light,
                                           Dav1dMasteringDisplay mastering_display,
                                           Dav1dITUTT35[] itut_t35, int n_itut_t35,
                                           Dav1dDataProps props) {
        if (props != null) p.m.copyFrom(props);
        p.content_light = content_light;
        p.mastering_display = mastering_display;
        p.itut_t35 = itut_t35;
        p.n_itut_t35 = n_itut_t35;
    }

    public static int dav1d_thread_picture_alloc(Dav1dContext c, Dav1dFrameContext f, int bpc) {
        Dav1dThreadPicture p = f.sr_cur;
        int res = picture_alloc(p.p, f.frame_hdr.width[1], f.frame_hdr.height,
                f.seq_hdr, f.frame_hdr, bpc, f.tile[0].data.m);
        if (res != 0) return res;

        p.visible = f.frame_hdr.show_frame != 0;
        p.showable = f.frame_hdr.showable_frame != 0;
        p.highest_layer = f.frame_hdr.spatial_id >= c.max_spatial_id;
        p.temporal_unit = c.temporal_unit;

        if (p.visible) {
            picture_copy_props(p.p, c.content_light, c.mastering_display,
                    c.itut_t35, c.n_itut_t35, f.tile[0].data.m);
            c.itut_t35 = null;
            c.n_itut_t35 = 0;
        } else {
            p.p.m.copyFrom(f.tile[0].data.m);
        }

        return 0;
    }

    public static int dav1d_picture_alloc_copy(Dav1dPicture dst, int w, Dav1dPicture src) {
        int res = picture_alloc(dst, w, src.p.h, src.seq_hdr, src.frame_hdr, src.p.bpc, src.m);
        if (res != 0) return res;
        picture_copy_props(dst, src.content_light, src.mastering_display,
                src.itut_t35, src.n_itut_t35, src.m);
        return 0;
    }

    // ---- Quantization & MV helpers (decode.c) ----

    private static void init_quant_tables(Dav1dSequenceHeader seq_hdr,
                                          Dav1dFrameHeader frame_hdr,
                                          int qidx, int[][][] dq) {
        int nSeg = frame_hdr.segmentation.enabled != 0 ? 8 : 1;
        for (int i = 0; i < nSeg; i++) {
            int yac = frame_hdr.segmentation.enabled != 0
                    ? iclip_u8(qidx + frame_hdr.segmentation.seg_data.d[i].delta_q) : qidx;
            int ydc = iclip_u8(yac + frame_hdr.quant.ydc_delta);
            int uac = iclip_u8(yac + frame_hdr.quant.uac_delta);
            int udc = iclip_u8(yac + frame_hdr.quant.udc_delta);
            int vac = iclip_u8(yac + frame_hdr.quant.vac_delta);
            int vdc = iclip_u8(yac + frame_hdr.quant.vdc_delta);

            dq[i][0][0] = Dav1dTables.dav1d_dq_tbl[seq_hdr.hbd][ydc][0];
            dq[i][0][1] = Dav1dTables.dav1d_dq_tbl[seq_hdr.hbd][yac][1];
            dq[i][1][0] = Dav1dTables.dav1d_dq_tbl[seq_hdr.hbd][udc][0];
            dq[i][1][1] = Dav1dTables.dav1d_dq_tbl[seq_hdr.hbd][uac][1];
            dq[i][2][0] = Dav1dTables.dav1d_dq_tbl[seq_hdr.hbd][vdc][0];
            dq[i][2][1] = Dav1dTables.dav1d_dq_tbl[seq_hdr.hbd][vac][1];
        }
    }

    private static int read_mv_component_diff(Dav1dMsac.MsacContext msac,
                                              CdfMvComponent mv_comp,
                                              int mv_prec) {
        int sign = Dav1dMsac.dav1d_msac_decode_bool_adapt(msac, mv_comp.sign);
        int cl = Dav1dMsac.dav1d_msac_decode_symbol_adapt16(msac, mv_comp.classes, 10);
        int up, fp = 3, hp = 1;

        if (cl == 0) {
            up = Dav1dMsac.dav1d_msac_decode_bool_adapt(msac, mv_comp.class0);
            if (mv_prec >= 0) { // !force_integer_mv
                fp = Dav1dMsac.dav1d_msac_decode_symbol_adapt4(msac, mv_comp.class0_fp[up], 3);
                if (mv_prec > 0) // allow_high_precision_mv
                    hp = Dav1dMsac.dav1d_msac_decode_bool_adapt(msac, mv_comp.class0_hp);
            }
        } else {
            up = 1 << cl;
            for (int n = 0; n < cl; n++)
                up |= Dav1dMsac.dav1d_msac_decode_bool_adapt(msac, mv_comp.classN[n]) << n;
            if (mv_prec >= 0) { // !force_integer_mv
                fp = Dav1dMsac.dav1d_msac_decode_symbol_adapt4(msac, mv_comp.classN_fp, 3);
                if (mv_prec > 0) // allow_high_precision_mv
                    hp = Dav1dMsac.dav1d_msac_decode_bool_adapt(msac, mv_comp.classN_hp);
            }
        }

        int diff = ((up << 3) | (fp << 1) | hp) + 1;
        return sign != 0 ? -diff : diff;
    }

    private static void read_mv_residual(Dav1dTileState ts, Mv ref_mv, int mv_prec) {
        Dav1dMsac.MsacContext msac = ts.msac;
        int mv_joint = Dav1dMsac.dav1d_msac_decode_symbol_adapt4(msac, ts.cdf.mv.joint, N_MV_JOINTS - 1);
        if ((mv_joint & MV_JOINT_V) != 0)
            ref_mv.y = (short) (ref_mv.y + read_mv_component_diff(msac, ts.cdf.mv.comp[0], mv_prec));
        if ((mv_joint & MV_JOINT_H) != 0)
            ref_mv.x = (short) (ref_mv.x + read_mv_component_diff(msac, ts.cdf.mv.comp[1], mv_prec));
    }

    private static void read_tx_tree(Dav1dTaskContext t, int from, int depth,
                                     int[] masks, int x_off, int y_off) {
        Dav1dFrameContext f = t.f;
        int bx4 = t.bx & 31, by4 = t.by & 31;
        TxfmInfo t_dim = Dav1dTables.dav1d_txfm_dimensions[from];
        int txw = t_dim.lw(), txh = t_dim.lh();
        int is_split;

        if (depth < 2 && from > TX_4X4) {
            int cat = 2 * (TX_64X64 - t_dim.max()) - depth;
            int a = (t.a.tx[bx4] & 0xFF) < txw ? 1 : 0;
            int l = (t.l.tx[by4] & 0xFF) < txh ? 1 : 0;

            is_split = Dav1dMsac.dav1d_msac_decode_bool_adapt(t.ts.msac, t.ts.cdf.m.txpart[cat][a + l]);
            if (is_split != 0)
                masks[depth] |= 1 << (y_off * 4 + x_off);
        } else {
            is_split = 0;
        }

        if (is_split != 0 && t_dim.max() > TX_8X8) {
            int sub = t_dim.sub();
            TxfmInfo sub_t_dim = Dav1dTables.dav1d_txfm_dimensions[sub];
            int txsw = sub_t_dim.w(), txsh = sub_t_dim.h();

            read_tx_tree(t, sub, depth + 1, masks, x_off * 2, y_off * 2);
            t.bx += txsw;
            if (txw >= txh && t.bx < f.bw)
                read_tx_tree(t, sub, depth + 1, masks, x_off * 2 + 1, y_off * 2);
            t.bx -= txsw;
            t.by += txsh;
            if (txh >= txw && t.by < f.bh) {
                read_tx_tree(t, sub, depth + 1, masks, x_off * 2, y_off * 2 + 1);
                t.bx += txsw;
                if (txw >= txh && t.bx < f.bw)
                    read_tx_tree(t, sub, depth + 1, masks, x_off * 2 + 1, y_off * 2 + 1);
                t.bx -= txsw;
            }
            t.by -= txsh;
        } else {
            Arrays.fill(t.a.tx, bx4, bx4 + (1 << t_dim.lw()), (byte) (is_split != 0 ? TX_4X4 : txw));
            Arrays.fill(t.l.tx, by4, by4 + (1 << t_dim.lh()), (byte) (is_split != 0 ? TX_4X4 : txh));
        }
    }

    private static int neg_deinterleave(int diff, int ref, int max) {
        if (ref == 0) return diff;
        if (ref >= (max - 1)) return max - diff - 1;
        if (2 * ref < max) {
            if (diff <= 2 * ref) {
                if ((diff & 1) != 0)
                    return ref + ((diff + 1) >> 1);
                else
                    return ref - (diff >> 1);
            }
            return diff;
        } else {
            if (diff <= 2 * (max - ref - 1)) {
                if ((diff & 1) != 0)
                    return ref + ((diff + 1) >> 1);
                else
                    return ref - (diff >> 1);
            }
            return max - (diff + 1);
        }
    }

    private static boolean matchesRef(RefMvsBlock rp, int ref) {
        return rp.ref.ref[0] == ref + 1 && rp.ref.ref[1] == -1;
    }

    private static void find_matching_ref(Dav1dTaskContext t, int intra_edge_flags,
                                          int bw4, int bh4, int w4, int h4,
                                          boolean have_left, boolean have_top,
                                          int ref, long[] masks) {
        RefMvsBlock[] rArr = t.rt.rf.r;
        int[] rOff = t.rt.r_off;
        int rBase = (t.by & 31) + 5;
        int count = 0;
        boolean have_topleft = have_top && have_left;
        boolean have_topright = imax(bw4, bh4) < 32 &&
                have_top && t.bx + bw4 < t.ts.tiling.col_end &&
                (intra_edge_flags & EDGE_I444_TOP_HAS_RIGHT) != 0;

        if (have_top) {
            int topRow = rOff[rBase - 1];
            int idx = topRow + t.bx;
            if (matchesRef(rArr[idx], ref)) {
                masks[0] |= 1L;
                count = 1;
            }
            int aw4 = Dav1dTables.dav1d_block_dimensions[rArr[idx].bs][0];
            if (aw4 >= bw4) {
                int off = t.bx & (aw4 - 1);
                if (off != 0) have_topleft = false;
                if (aw4 - off > bw4) have_topright = false;
            } else {
                long mask = 1L << aw4;
                for (int x = aw4; x < w4; x += aw4) {
                    idx += aw4;
                    if (matchesRef(rArr[idx], ref)) {
                        masks[0] |= mask;
                        if (++count >= 8) return;
                    }
                    aw4 = Dav1dTables.dav1d_block_dimensions[rArr[idx].bs][0];
                    mask <<= aw4;
                }
            }
        }
        if (have_left) {
            int r2 = rBase;
            RefMvsBlock rb = rArr[rOff[r2] + t.bx - 1];
            if (matchesRef(rb, ref)) {
                masks[1] |= 1L;
                if (++count >= 8) return;
            }
            int lh4 = Dav1dTables.dav1d_block_dimensions[rb.bs][1];
            if (lh4 >= bh4) {
                if ((t.by & (lh4 - 1)) != 0) have_topleft = false;
            } else {
                long mask = 1L << lh4;
                for (int y = lh4; y < h4; y += lh4) {
                    r2 += lh4;
                    rb = rArr[rOff[r2] + t.bx - 1];
                    if (matchesRef(rb, ref)) {
                        masks[1] |= mask;
                        if (++count >= 8) return;
                    }
                    lh4 = Dav1dTables.dav1d_block_dimensions[rb.bs][1];
                    mask <<= lh4;
                }
            }
        }
        if (have_topleft && matchesRef(rArr[rOff[rBase - 1] + t.bx - 1], ref)) {
            masks[1] |= 1L << 32;
            if (++count >= 8) return;
        }
        if (have_topright && matchesRef(rArr[rOff[rBase - 1] + t.bx + bw4], ref)) {
            masks[0] |= 1L << 32;
        }
    }

    private static void addWarpSample(int[][][] pts, int np, int dx, int dy, int sx, int sy, RefMvsBlock rp) {
        int[] bdim = Dav1dTables.dav1d_block_dimensions[rp.bs];
        pts[np][0][0] = 16 * (2 * dx + sx * bdim[0]) - 8;
        pts[np][0][1] = 16 * (2 * dy + sy * bdim[1]) - 8;
        pts[np][1][0] = pts[np][0][0] + rp.mv.mv[0].x;
        pts[np][1][1] = pts[np][0][1] + rp.mv.mv[0].y;
    }

    private static void derive_warpmv(Dav1dTaskContext t, int bw4, int bh4,
                                      long[] masks, Mv mv, Dav1dWarpedMotionParams wmp) {
        int[][][] pts = new int[8][2][2];
        int np = 0;
        RefMvsBlock[] rArr = t.rt.rf.r;
        int[] rOff = t.rt.r_off;
        int rBase = (t.by & 31) + 5;

        // use masks[] to find the projectable motion vectors in the edges
        if (((int) masks[0]) == 1 && (masks[1] >>> 32) == 0) {
            RefMvsBlock rp = rArr[rOff[rBase - 1] + t.bx];
            int off = t.bx & (Dav1dTables.dav1d_block_dimensions[rp.bs][0] - 1);
            addWarpSample(pts, np++, -off, 0, 1, -1, rp);
        } else {
            int off = 0;
            int xmask = (int) masks[0];
            while (np < 8 && xmask != 0) { // top
                int tz = ctz(xmask);
                off += tz;
                xmask >>>= tz;
                addWarpSample(pts, np++, off, 0, 1, -1, rArr[rOff[rBase - 1] + t.bx + off]);
                xmask &= ~1;
            }
        }
        if (np < 8 && masks[1] == 1L) {
            RefMvsBlock rp = rArr[rOff[rBase] + t.bx - 1];
            int off = t.by & (Dav1dTables.dav1d_block_dimensions[rp.bs][1] - 1);
            addWarpSample(pts, np++, 0, -off, -1, 1, rArr[rOff[rBase - off] + t.bx - 1]);
        } else {
            int off = 0;
            int ymask = (int) masks[1];
            while (np < 8 && ymask != 0) { // left
                int tz = ctz(ymask);
                off += tz;
                ymask >>>= tz;
                addWarpSample(pts, np++, 0, off, -1, 1, rArr[rOff[rBase + off] + t.bx - 1]);
                ymask &= ~1;
            }
        }
        if (np < 8 && (masks[1] >>> 32) != 0) // top/left
            addWarpSample(pts, np++, 0, 0, -1, -1, rArr[rOff[rBase - 1] + t.bx - 1]);
        if (np < 8 && (masks[0] >>> 32) != 0) // top/right
            addWarpSample(pts, np++, bw4, 0, 1, -1, rArr[rOff[rBase - 1] + t.bx + bw4]);

        // select according to motion vector difference against a threshold
        int[] mvd = new int[8];
        int ret = 0;
        int thresh = 4 * iclip(imax(bw4, bh4), 4, 28);
        for (int i = 0; i < np; i++) {
            mvd[i] = Math.abs(pts[i][1][0] - pts[i][0][0] - mv.x) +
                     Math.abs(pts[i][1][1] - pts[i][0][1] - mv.y);
            if (mvd[i] > thresh)
                mvd[i] = -1;
            else
                ret++;
        }
        if (ret == 0) {
            ret = 1;
        } else {
            for (int i = 0, j = np - 1, k = 0; k < np - ret; k++, i++, j--) {
                while (mvd[i] != -1) i++;
                while (mvd[j] == -1) j--;
                if (i > j) break;
                mvd[i] = mvd[j];
                pts[i][0][0] = pts[j][0][0];
                pts[i][0][1] = pts[j][0][1];
                pts[i][1][0] = pts[j][1][0];
                pts[i][1][1] = pts[j][1][1];
            }
        }

        if (Dav1dWarpMv.dav1d_find_affine_int(pts, ret, bw4, bh4, mv, wmp, t.bx, t.by) == 0 &&
            Dav1dWarpMv.dav1d_get_shear_params(wmp) == 0) {
            wmp.type = DAV1D_WM_TYPE_AFFINE;
        } else {
            wmp.type = DAV1D_WM_TYPE_IDENTITY;
        }
    }

    private static boolean findoddzero(byte[] buf, int off, int len) {
        for (int n = 0; n < len; n++)
            if (buf[off + n * 2] == 0) return true;
        return false;
    }

    private static byte pal_decode_pixel(Dav1dMsac.MsacContext msac, int[] cdf, int pal_sz, int order) {
        int color_idx = pal_sz <= 4
                ? Dav1dMsac.dav1d_msac_decode_symbol_adapt4(msac, cdf, pal_sz - 1)
                : Dav1dMsac.dav1d_msac_decode_symbol_adapt8(msac, cdf, pal_sz - 1);
        return (byte) ((order >> (3 * color_idx)) & 7);
    }

    /** Decodes the palette indices of a block, except for the top-left one. */
    private static void pal_idx_decode(byte[] pal_tmp, Dav1dMsac.MsacContext msac, int[][] cdf,
                                       int pal_sz, int w, int h, int stride) {
        for (int i = 1; i < w + h - 1; i++) {
            // top/left-to-bottom/right diagonals ("wave-front")
            int j = imin(i, w - 1);
            int last = imax(0, i - h + 1);
            int px = j + (i - j) * stride;
            if (i == j) { // top edge
                int l = pal_tmp[px - 1];
                pal_tmp[px] = pal_decode_pixel(msac, cdf[0], pal_sz, PAL_COLOR_ORDER[(l << 6) | (l << 3) | l]);
                j--;
                px += stride - 1;
            }
            for (int end = imax(last, 1); j >= end; j--, px += stride - 1) {
                int l = pal_tmp[px - 1], tp = pal_tmp[px - stride], tl = pal_tmp[px - (stride + 1)];
                // 1: all colors distinct
                // 2: tl == tp || tl == l
                // 3: tp == l && l != tl
                // 4: all colors equal
                int ctx = 1 + (tp == l ? 2 : 0) + (tl == tp || tl == l ? 1 : 0);
                pal_tmp[px] = pal_decode_pixel(msac, cdf[ctx], pal_sz, PAL_COLOR_ORDER[(tp << 6) | (l << 3) | tl]);
            }
            if (last == 0) { // left edge
                int tp = pal_tmp[px - stride];
                pal_tmp[px] = pal_decode_pixel(msac, cdf[0], pal_sz, PAL_COLOR_ORDER[(tp << 6) | (tp << 3) | tp]);
            }
        }
    }

    private static void read_pal_indices(Dav1dTaskContext t, byte[] pal_idx,
                                         int pal_sz, int pl,
                                         int w4, int h4, int bw4, int bh4) {
        Dav1dTileState ts = t.ts;
        int stride = bw4 * 4;
        byte[] pal_tmp = t.pal_idx_uv;
        pal_tmp[0] = (byte) Dav1dMsac.dav1d_msac_decode_uniform(ts.msac, pal_sz);
        int[][] color_map_cdf = ts.cdf.m.color_map[pl][pal_sz - 2];

        if (pal_sz == 2) {
            for (int i = 1; i < 4 * (w4 + h4) - 1; i++) {
                int first = imin(i, w4 * 4 - 1);
                int last = imax(0, i - h4 * 4 + 1);
                boolean have_top = i > first;
                int pal_row = first + (i - first) * stride;
                for (int j = first; j >= last; have_top = true, j--, pal_row += stride - 1) {
                    boolean have_left = j > 0;
                    int ctx, p0;
                    if (!have_left) {
                        ctx = 0;
                        p0 = pal_tmp[pal_row - stride] & 0xFF;
                    } else if (!have_top) {
                        ctx = 0;
                        p0 = pal_tmp[pal_row - 1] & 0xFF;
                    } else {
                        int l = pal_tmp[pal_row - 1] & 0xFF;
                        int tp = pal_tmp[pal_row - stride] & 0xFF;
                        int tl = pal_tmp[pal_row - (stride + 1)] & 0xFF;
                        int same_t_l = tp == l ? 1 : 0;
                        int same_t_tl = tp == tl ? 1 : 0;
                        ctx = 2 + same_t_l + (same_t_l & same_t_tl);
                        p0 = same_t_l != 0 ? tp : tl;
                    }
                    int bit = Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, color_map_cdf[ctx]);
                    pal_tmp[(i - j) * stride + j] = (byte) (bit ^ p0);
                }
            }
        } else {
            pal_idx_decode(pal_tmp, ts.msac, color_map_cdf, pal_sz, w4 * 4, h4 * 4, stride);
        }

        Dav1dPal.pal_idx_finish(pal_idx, 0, pal_tmp, 0, bw4 * 4, bh4 * 4, w4 * 4, h4 * 4);
    }

    private static void copy_pal_block_y(Dav1dTaskContext t, int bx4, int by4, int bw4, int bh4) {
        short[] pal = t.pal[0];
        for (int x = 0; x < bw4; x++)
            System.arraycopy(pal, 0, t.al_pal[0][bx4 + x][0], 0, 8);
        for (int y = 0; y < bh4; y++)
            System.arraycopy(pal, 0, t.al_pal[1][by4 + y][0], 0, 8);
    }

    private static void copy_pal_block_uv(Dav1dTaskContext t, int bx4, int by4, int bw4, int bh4) {
        for (int pl = 1; pl <= 2; pl++) {
            short[] pal = t.pal[pl];
            for (int x = 0; x < bw4; x++)
                System.arraycopy(pal, 0, t.al_pal[0][bx4 + x][pl], 0, 8);
            for (int y = 0; y < bh4; y++)
                System.arraycopy(pal, 0, t.al_pal[1][by4 + y][pl], 0, 8);
        }
    }

    private static void read_vartx_tree(Dav1dTaskContext t, Av1Block b, int bs, int bx4, int by4) {
        Dav1dFrameContext f = t.f;
        int[] b_dim = Dav1dTables.dav1d_block_dimensions[bs];
        int bw4 = b_dim[0], bh4 = b_dim[1];

        int[] tx_split = new int[2];
        b.max_ytx = Dav1dTables.dav1d_max_txfm_size_for_bs[bs][0];
        if (b.skip == 0 && (f.frame_hdr.segmentation.lossless[b.seg_id] != 0 || b.max_ytx == TX_4X4)) {
            b.max_ytx = b.uvtx = TX_4X4;
            if (f.frame_hdr.txfm_mode == DAV1D_TX_SWITCHABLE) {
                Arrays.fill(t.a.tx, bx4, bx4 + (1 << b_dim[2]), (byte) TX_4X4);
                Arrays.fill(t.l.tx, by4, by4 + (1 << b_dim[3]), (byte) TX_4X4);
            }
        } else if (f.frame_hdr.txfm_mode != DAV1D_TX_SWITCHABLE || b.skip != 0) {
            if (f.frame_hdr.txfm_mode == DAV1D_TX_SWITCHABLE) {
                Arrays.fill(t.a.tx, bx4, bx4 + (1 << b_dim[2]), (byte) b_dim[2]);
                Arrays.fill(t.l.tx, by4, by4 + (1 << b_dim[3]), (byte) b_dim[3]);
            }
            b.uvtx = Dav1dTables.dav1d_max_txfm_size_for_bs[bs][f.cur.p.layout];
        } else {
            int y, x, y_off, x_off;
            TxfmInfo ytx = Dav1dTables.dav1d_txfm_dimensions[b.max_ytx];
            for (y = 0, y_off = 0; y < bh4; y += ytx.h(), y_off++) {
                for (x = 0, x_off = 0; x < bw4; x += ytx.w(), x_off++) {
                    read_tx_tree(t, b.max_ytx, 0, tx_split, x_off, y_off);
                    t.bx += ytx.w();
                }
                t.bx -= x;
                t.by += ytx.h();
            }
            t.by -= y;
            b.uvtx = Dav1dTables.dav1d_max_txfm_size_for_bs[bs][f.cur.p.layout];
        }
        b.tx_split0 = tx_split[0] & 0xFF;
        b.tx_split1 = tx_split[1] & 0xFFFF;
    }

    private static int get_prev_frame_segid(int by, int bx, int w4, int h4,
                                            byte[] ref_seg_map, int stride) {
        int seg_id = 8;
        int off = by * stride + bx;
        do {
            for (int x = 0; x < w4; x++)
                seg_id = imin(seg_id, ref_seg_map[off + x] & 0xFF);
            off += stride;
        } while (--h4 > 0 && seg_id != 0);
        return seg_id;
    }

    private static void splat_oneref_mv(Dav1dTaskContext t, int bs, Av1Block b, int bw4, int bh4) {
        int mode = b.inter_mode;
        RefMvsBlock tmpl = new RefMvsBlock();
        tmpl.ref.ref[0] = (byte) (b.ref[0] + 1);
        tmpl.ref.ref[1] = (byte) (b.interintra_type != 0 ? 0 : -1);
        tmpl.mv.mv[0].set(b.mv[0]);
        tmpl.bs = bs;
        tmpl.mf = ((mode == GLOBALMV && imin(bw4, bh4) >= 2) ? 1 : 0) | ((mode == NEWMV ? 1 : 0) * 2);
        Dav1dRefMvs.splat_mv(t.rt, (t.by & 31) + 5, tmpl, t.bx, bw4, bh4);
    }

    private static void splat_intrabc_mv(Dav1dTaskContext t, int bs, Av1Block b, int bw4, int bh4) {
        RefMvsBlock tmpl = new RefMvsBlock();
        tmpl.ref.ref[0] = 0;
        tmpl.ref.ref[1] = -1;
        tmpl.mv.mv[0].set(b.mv[0]);
        tmpl.bs = bs;
        tmpl.mf = 0;
        Dav1dRefMvs.splat_mv(t.rt, (t.by & 31) + 5, tmpl, t.bx, bw4, bh4);
    }

    private static void splat_tworef_mv(Dav1dTaskContext t, int bs, Av1Block b, int bw4, int bh4) {
        int mode = b.inter_mode;
        RefMvsBlock tmpl = new RefMvsBlock();
        tmpl.ref.ref[0] = (byte) (b.ref[0] + 1);
        tmpl.ref.ref[1] = (byte) (b.ref[1] + 1);
        tmpl.mv.mv[0].set(b.mv[0]);
        tmpl.mv.mv[1].set(b.mv[1]);
        tmpl.bs = bs;
        tmpl.mf = (mode == GLOBALMV_GLOBALMV ? 1 : 0) | ((((1 << mode) & 0xbc) != 0 ? 1 : 0) * 2);
        Dav1dRefMvs.splat_mv(t.rt, (t.by & 31) + 5, tmpl, t.bx, bw4, bh4);
    }

    private static void splat_intraref(Dav1dTaskContext t, int bs, int bw4, int bh4) {
        RefMvsBlock tmpl = new RefMvsBlock();
        tmpl.ref.ref[0] = 0;
        tmpl.ref.ref[1] = -1;
        tmpl.mv.mv[0].setInvalid();
        tmpl.bs = bs;
        tmpl.mf = 0;
        Dav1dRefMvs.splat_mv(t.rt, (t.by & 31) + 5, tmpl, t.bx, bw4, bh4);
    }

    private static int packDeltaLf(byte[] d) {
        return (d[0] & 0xFF) | ((d[1] & 0xFF) << 8) | ((d[2] & 0xFF) << 16) | ((d[3] & 0xFF) << 24);
    }

    private static RefMvsCandidate[] allocMvStack() {
        RefMvsCandidate[] s = new RefMvsCandidate[8];
        for (int i = 0; i < 8; i++) s[i] = new RefMvsCandidate();
        return s;
    }

    private static void assignCompMv(Dav1dFrameContext f, Dav1dTaskContext t, Dav1dTileState ts,
                                     Av1Block b, RefMvsCandidate[] mvstack, int[] im, int idx,
                                     int bw4, int bh4, boolean[] hasSubpelFilter) {
        switch (im[idx]) {
            case NEARMV:
            case NEARESTMV:
                b.mv[idx].set(mvstack[b.drl_idx].mv.mv[idx]);
                Dav1dEnv.fix_mv_precision(f.frame_hdr, b.mv[idx]);
                break;
            case GLOBALMV:
                if (f.frame_hdr.gmv[b.ref[idx]].type == DAV1D_WM_TYPE_TRANSLATION)
                    hasSubpelFilter[0] = true;
                b.mv[idx].set(Dav1dEnv.get_gmv_2d(f.frame_hdr.gmv[b.ref[idx]],
                        t.bx, t.by, bw4, bh4, f.frame_hdr));
                break;
            case NEWMV:
                b.mv[idx].set(mvstack[b.drl_idx].mv.mv[idx]);
                int mv_prec = f.frame_hdr.hp - f.frame_hdr.force_integer_mv;
                read_mv_residual(ts, b.mv[idx], mv_prec);
                break;
            default:
                break;
        }
    }

    private static int decode_b(Dav1dTaskContext t, int bl, int bs, int bp, int intra_edge_flags) {
        Dav1dTileState ts = t.ts;
        Dav1dFrameContext f = t.f;
        Av1Block b = new Av1Block();
        int[] b_dim = Dav1dTables.dav1d_block_dimensions[bs];
        int bx4 = t.bx & 31, by4 = t.by & 31;
        int ss_ver = f.cur.p.layout == DAV1D_PIXEL_LAYOUT_I420 ? 1 : 0;
        int ss_hor = f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I444 ? 1 : 0;
        int cbx4 = bx4 >> ss_hor, cby4 = by4 >> ss_ver;
        int bw4 = b_dim[0], bh4 = b_dim[1];
        int w4 = imin(bw4, f.bw - t.bx), h4 = imin(bh4, f.bh - t.by);
        int cbw4 = (bw4 + ss_hor) >> ss_hor, cbh4 = (bh4 + ss_ver) >> ss_ver;
        boolean have_left = t.bx > ts.tiling.col_start;
        boolean have_top = t.by > ts.tiling.row_start;
        boolean has_chroma = f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I400 &&
                (bw4 > ss_hor || (t.bx & 1) != 0) &&
                (bh4 > ss_ver || (t.by & 1) != 0);
        boolean has_lf_chroma = has_chroma &&
                (f.frame_hdr.loopfilter.level_u | f.frame_hdr.loopfilter.level_v) != 0;
        int cw4 = (w4 + ss_hor) >> ss_hor, ch4 = (h4 + ss_ver) >> ss_ver;

        b.bl = bl;
        b.bp = bp;
        b.bs = bs;

        Dav1dSegmentationData seg = null;

        // segment_id (if seg_feature for skip/ref/gmv is enabled)
        int seg_pred = 0;
        int[] seg_ctx_arr = new int[1];
        if (f.frame_hdr.segmentation.enabled != 0) {
            if (f.frame_hdr.segmentation.update_map == 0) {
                if (f.prev_segmap != null) {
                    int seg_id = get_prev_frame_segid(t.by, t.bx, w4, h4, f.prev_segmap, f.b4_stride);
                    if (seg_id >= 8) return -1;
                    b.seg_id = seg_id;
                } else {
                    b.seg_id = 0;
                }
                seg = f.frame_hdr.segmentation.seg_data.d[b.seg_id];
            } else if (f.frame_hdr.segmentation.seg_data.preskip != 0) {
                if (f.frame_hdr.segmentation.temporal != 0 &&
                    (seg_pred = Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac,
                            ts.cdf.m.seg_pred[(t.a.seg_pred[bx4] & 0xFF) + (t.l.seg_pred[by4] & 0xFF)])) != 0) {
                    if (f.prev_segmap != null) {
                        int seg_id = get_prev_frame_segid(t.by, t.bx, w4, h4, f.prev_segmap, f.b4_stride);
                        if (seg_id >= 8) return -1;
                        b.seg_id = seg_id;
                    } else {
                        b.seg_id = 0;
                    }
                } else {
                    int pred_seg_id = Dav1dEnv.get_cur_frame_segid(t.by, t.bx, have_top, have_left,
                            seg_ctx_arr, f.cur_segmap, f.b4_stride);
                    int diff = Dav1dMsac.dav1d_msac_decode_symbol_adapt8(ts.msac,
                            ts.cdf.m.seg_id[seg_ctx_arr[0]], DAV1D_MAX_SEGMENTS - 1);
                    int last_active_seg_id = f.frame_hdr.segmentation.seg_data.last_active_segid;
                    b.seg_id = neg_deinterleave(diff, pred_seg_id, last_active_seg_id + 1);
                    if (Integer.compareUnsigned(b.seg_id, last_active_seg_id) > 0) b.seg_id = 0;
                    if (b.seg_id >= DAV1D_MAX_SEGMENTS) b.seg_id = 0;
                }
                seg = f.frame_hdr.segmentation.seg_data.d[b.seg_id];
            }
        } else {
            b.seg_id = 0;
        }

        // skip_mode
        if ((seg == null || (seg.globalmv == 0 && seg.ref == -1 && seg.skip == 0)) &&
            f.frame_hdr.skip_mode_enabled != 0 && imin(bw4, bh4) > 1) {
            int smctx = (t.a.skip_mode[bx4] & 0xFF) + (t.l.skip_mode[by4] & 0xFF);
            b.skip_mode = Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.skip_mode[smctx]);
        } else {
            b.skip_mode = 0;
        }

        // skip
        if (b.skip_mode != 0 || (seg != null && seg.skip != 0)) {
            b.skip = 1;
        } else {
            int sctx = (t.a.skip[bx4] & 0xFF) + (t.l.skip[by4] & 0xFF);
            b.skip = Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.skip[sctx]);
        }

        // segment_id (post-skip)
        if (f.frame_hdr.segmentation.enabled != 0 &&
            f.frame_hdr.segmentation.update_map != 0 &&
            f.frame_hdr.segmentation.seg_data.preskip == 0) {
            if (b.skip == 0 && f.frame_hdr.segmentation.temporal != 0 &&
                (seg_pred = Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac,
                        ts.cdf.m.seg_pred[(t.a.seg_pred[bx4] & 0xFF) + (t.l.seg_pred[by4] & 0xFF)])) != 0) {
                if (f.prev_segmap != null) {
                    int seg_id = get_prev_frame_segid(t.by, t.bx, w4, h4, f.prev_segmap, f.b4_stride);
                    if (seg_id >= 8) return -1;
                    b.seg_id = seg_id;
                } else {
                    b.seg_id = 0;
                }
            } else {
                int pred_seg_id = Dav1dEnv.get_cur_frame_segid(t.by, t.bx, have_top, have_left,
                        seg_ctx_arr, f.cur_segmap, f.b4_stride);
                if (b.skip != 0) {
                    b.seg_id = pred_seg_id;
                } else {
                    int diff = Dav1dMsac.dav1d_msac_decode_symbol_adapt8(ts.msac,
                            ts.cdf.m.seg_id[seg_ctx_arr[0]], DAV1D_MAX_SEGMENTS - 1);
                    int last_active_seg_id = f.frame_hdr.segmentation.seg_data.last_active_segid;
                    b.seg_id = neg_deinterleave(diff, pred_seg_id, last_active_seg_id + 1);
                    if (Integer.compareUnsigned(b.seg_id, last_active_seg_id) > 0) b.seg_id = 0;
                }
                if (b.seg_id >= DAV1D_MAX_SEGMENTS) b.seg_id = 0;
            }
            seg = f.frame_hdr.segmentation.seg_data.d[b.seg_id];
        }

        // cdef index
        if (b.skip == 0) {
            int idx = t.cur_sb_cdef_idx + (f.seq_hdr.sb128 != 0 ? ((t.bx & 16) >> 4) + ((t.by & 16) >> 3) : 0);
            byte[] cdef_idx = t.cur_sb_cdef_filter.cdef_idx;
            if (cdef_idx[idx] == -1) {
                byte v = (byte) Dav1dMsac.dav1d_msac_decode_bools(ts.msac, f.frame_hdr.cdef.n_bits);
                cdef_idx[idx] = v;
                if (bw4 > 16) cdef_idx[idx + 1] = v;
                if (bh4 > 16) cdef_idx[idx + 2] = v;
                if (bw4 == 32 && bh4 == 32) cdef_idx[idx + 3] = v;
            }
        }

        // delta-q/lf
        if (((t.bx | t.by) & (31 >> (f.seq_hdr.sb128 == 0 ? 1 : 0))) == 0) {
            int prev_qidx = ts.last_qidx;
            boolean have_delta_q = f.frame_hdr.delta.q_present != 0 &&
                    (bs != (f.seq_hdr.sb128 != 0 ? BS_128x128 : BS_64x64) || b.skip == 0);
            int prev_delta_lf = packDeltaLf(ts.last_delta_lf);

            if (have_delta_q) {
                int delta_q = Dav1dMsac.dav1d_msac_decode_symbol_adapt4(ts.msac, ts.cdf.m.delta_q, 3);
                if (delta_q == 3) {
                    int n_bits = 1 + Dav1dMsac.dav1d_msac_decode_bools(ts.msac, 3);
                    delta_q = Dav1dMsac.dav1d_msac_decode_bools(ts.msac, n_bits) + 1 + (1 << n_bits);
                }
                if (delta_q != 0) {
                    if (Dav1dMsac.dav1d_msac_decode_bool_equi(ts.msac) != 0) delta_q = -delta_q;
                    delta_q *= 1 << f.frame_hdr.delta.q_res_log2;
                }
                ts.last_qidx = iclip(ts.last_qidx + delta_q, 1, 255);

                if (f.frame_hdr.delta.lf_present != 0) {
                    int n_lfs = f.frame_hdr.delta.lf_multi != 0
                            ? (f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I400 ? 4 : 2) : 1;
                    for (int i = 0; i < n_lfs; i++) {
                        int delta_lf = Dav1dMsac.dav1d_msac_decode_symbol_adapt4(ts.msac,
                                ts.cdf.m.delta_lf[i + f.frame_hdr.delta.lf_multi], 3);
                        if (delta_lf == 3) {
                            int n_bits = 1 + Dav1dMsac.dav1d_msac_decode_bools(ts.msac, 3);
                            delta_lf = Dav1dMsac.dav1d_msac_decode_bools(ts.msac, n_bits) + 1 + (1 << n_bits);
                        }
                        if (delta_lf != 0) {
                            if (Dav1dMsac.dav1d_msac_decode_bool_equi(ts.msac) != 0)
                                delta_lf = -delta_lf;
                            delta_lf *= 1 << f.frame_hdr.delta.lf_res_log2;
                        }
                        ts.last_delta_lf[i] = (byte) iclip(ts.last_delta_lf[i] + delta_lf, -63, 63);
                    }
                }
            }
            if (ts.last_qidx == f.frame_hdr.quant.yac) {
                ts.dq = f.dq;
            } else if (ts.last_qidx != prev_qidx) {
                init_quant_tables(f.seq_hdr, f.frame_hdr, ts.last_qidx, ts.dqmem);
                ts.dq = ts.dqmem;
            }
            int cur_delta_lf = packDeltaLf(ts.last_delta_lf);
            if (cur_delta_lf == 0) {
                ts.lflvl = f.lf.lvl;
            } else if (cur_delta_lf != prev_delta_lf) {
                ts.lflvl = ts.lflvlmem;
                Dav1dLfMask.dav1d_calc_lf_values(ts.lflvlmem, f.frame_hdr, ts.last_delta_lf);
            }
        }

        if (b.skip_mode != 0) {
            b.intra = 0;
        } else if (IS_INTER_OR_SWITCH(f.frame_hdr)) {
            if (seg != null && (seg.ref >= 0 || seg.globalmv != 0)) {
                b.intra = seg.ref == 0 ? 1 : 0;
            } else {
                int ictx = Dav1dEnv.get_intra_ctx(t.a, t.l, by4, bx4, have_top, have_left);
                b.intra = Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.intra[ictx]) == 0 ? 1 : 0;
            }
        } else if (f.frame_hdr.allow_intrabc != 0) {
            b.intra = Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.intrabc) == 0 ? 1 : 0;
        } else {
            b.intra = 1;
        }

        // intra/inter-specific stuff
        if (b.intra != 0) {
            int[] ymode_cdf = IS_INTER_OR_SWITCH(f.frame_hdr)
                    ? ts.cdf.m.y_mode[Dav1dTables.dav1d_ymode_size_context[bs]]
                    : ts.cdf.kfym[Dav1dTables.dav1d_intra_mode_context[t.a.mode[bx4] & 0xFF]]
                                 [Dav1dTables.dav1d_intra_mode_context[t.l.mode[by4] & 0xFF]];
            b.y_mode = Dav1dMsac.dav1d_msac_decode_symbol_adapt16(ts.msac, ymode_cdf, N_INTRA_PRED_MODES - 1);

            // angle delta
            if (b_dim[2] + b_dim[3] >= 2 && b.y_mode >= VERT_PRED && b.y_mode <= VERT_LEFT_PRED) {
                int[] acdf = ts.cdf.m.angle_delta[b.y_mode - VERT_PRED];
                b.y_angle = Dav1dMsac.dav1d_msac_decode_symbol_adapt8(ts.msac, acdf, 6) - 3;
            } else {
                b.y_angle = 0;
            }

            if (has_chroma) {
                int cfl_allowed = f.frame_hdr.segmentation.lossless[b.seg_id] != 0
                        ? ((cbw4 == 1 && cbh4 == 1) ? 1 : 0)
                        : ((Dav1dTables.cfl_allowed_mask & (1 << bs)) != 0 ? 1 : 0);
                int[] uvmode_cdf = ts.cdf.m.uv_mode[cfl_allowed][b.y_mode];
                b.uv_mode = Dav1dMsac.dav1d_msac_decode_symbol_adapt16(ts.msac, uvmode_cdf,
                        N_UV_INTRA_PRED_MODES - 1 - (cfl_allowed == 0 ? 1 : 0));

                b.uv_angle = 0;
                if (b.uv_mode == CFL_PRED) {
                    int sign = Dav1dMsac.dav1d_msac_decode_symbol_adapt8(ts.msac, ts.cdf.m.cfl_sign, 7) + 1;
                    int sign_u = (sign * 0x56) >> 8;
                    int sign_v = sign - sign_u * 3;
                    if (sign_u != 0) {
                        int ctx = (sign_u == 2 ? 3 : 0) + sign_v;
                        b.cfl_alpha[0] = Dav1dMsac.dav1d_msac_decode_symbol_adapt16(ts.msac, ts.cdf.m.cfl_alpha[ctx], 15) + 1;
                        if (sign_u == 1) b.cfl_alpha[0] = -b.cfl_alpha[0];
                    } else {
                        b.cfl_alpha[0] = 0;
                    }
                    if (sign_v != 0) {
                        int ctx = (sign_v == 2 ? 3 : 0) + sign_u;
                        b.cfl_alpha[1] = Dav1dMsac.dav1d_msac_decode_symbol_adapt16(ts.msac, ts.cdf.m.cfl_alpha[ctx], 15) + 1;
                        if (sign_v == 1) b.cfl_alpha[1] = -b.cfl_alpha[1];
                    } else {
                        b.cfl_alpha[1] = 0;
                    }
                } else if (b_dim[2] + b_dim[3] >= 2 && b.uv_mode >= VERT_PRED && b.uv_mode <= VERT_LEFT_PRED) {
                    int[] acdf = ts.cdf.m.angle_delta[b.uv_mode - VERT_PRED];
                    b.uv_angle = Dav1dMsac.dav1d_msac_decode_symbol_adapt8(ts.msac, acdf, 6) - 3;
                }
            }

            b.pal_sz[0] = b.pal_sz[1] = 0;
            if (f.frame_hdr.allow_screen_content_tools != 0 && imax(bw4, bh4) <= 16 && bw4 + bh4 >= 4) {
                int sz_ctx = b_dim[2] + b_dim[3] - 2;
                if (b.y_mode == DC_PRED) {
                    int pal_ctx = ((t.a.pal_sz[bx4] & 0xFF) > 0 ? 1 : 0) + ((t.l.pal_sz[by4] & 0xFF) > 0 ? 1 : 0);
                    int use_y_pal = Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.pal_y[sz_ctx][pal_ctx]);
                    if (use_y_pal != 0)
                        Dav1dRecon.dav1d_read_pal_plane(t, b, false, sz_ctx, bx4, by4);
                }

                if (has_chroma && b.uv_mode == DC_PRED) {
                    int pal_ctx = b.pal_sz[0] > 0 ? 1 : 0;
                    int use_uv_pal = Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.pal_uv[pal_ctx]);
                    if (use_uv_pal != 0)
                        Dav1dRecon.dav1d_read_pal_uv(t, b, sz_ctx, bx4, by4);
                }
            }

            if (b.y_mode == DC_PRED && b.pal_sz[0] == 0 &&
                imax(b_dim[2], b_dim[3]) <= 3 && f.seq_hdr.filter_intra != 0) {
                int is_filter = Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.use_filter_intra[bs]);
                if (is_filter != 0) {
                    b.y_mode = FILTER_PRED;
                    b.y_angle = Dav1dMsac.dav1d_msac_decode_symbol_adapt8(ts.msac, ts.cdf.m.filter_intra, 4);
                }
            }

            if (b.pal_sz[0] != 0) {
                read_pal_indices(t, t.pal_idx_y, b.pal_sz[0], 0, w4, h4, bw4, bh4);
            }
            if (has_chroma && b.pal_sz[1] != 0) {
                read_pal_indices(t, t.pal_idx_uv, b.pal_sz[1], 1, cw4, ch4, cbw4, cbh4);
            }

            TxfmInfo t_dim;
            if (f.frame_hdr.segmentation.lossless[b.seg_id] != 0) {
                b.tx = b.uvtx = TX_4X4;
                t_dim = Dav1dTables.dav1d_txfm_dimensions[TX_4X4];
            } else {
                b.tx = Dav1dTables.dav1d_max_txfm_size_for_bs[bs][0];
                b.uvtx = Dav1dTables.dav1d_max_txfm_size_for_bs[bs][f.cur.p.layout];
                t_dim = Dav1dTables.dav1d_txfm_dimensions[b.tx];
                if (f.frame_hdr.txfm_mode == DAV1D_TX_SWITCHABLE && t_dim.max() > TX_4X4) {
                    int tctx = Dav1dEnv.get_tx_ctx(t.a, t.l, t_dim, by4, bx4);
                    int[] tx_cdf = ts.cdf.m.txsz[t_dim.max() - 1][tctx];
                    int depth = Dav1dMsac.dav1d_msac_decode_symbol_adapt4(ts.msac, tx_cdf, imin(t_dim.max(), 2));
                    while (depth-- > 0) {
                        b.tx = t_dim.sub();
                        t_dim = Dav1dTables.dav1d_txfm_dimensions[b.tx];
                    }
                }
            }

            // reconstruction
            Dav1dRecon.dav1d_recon_b_intra(t, bs, intra_edge_flags, b);

            if (f.frame_hdr.loopfilter.level_y[0] != 0 || f.frame_hdr.loopfilter.level_y[1] != 0) {
                Dav1dLfMask.dav1d_create_lf_mask_intra(f.lf.mask[t.lf_mask_idx], f.lf.level,
                        f.b4_stride, ts.lflvl[b.seg_id], 0, 0,
                        t.bx, t.by, f.w4, f.h4, bs, b.tx, b.uvtx, f.cur.p.layout,
                        t.a.tx_lpf_y, bx4, t.l.tx_lpf_y, by4,
                        has_lf_chroma ? t.a.tx_lpf_uv : null, cbx4,
                        has_lf_chroma ? t.l.tx_lpf_uv : null, cby4);
            }

            // update contexts
            byte y_mode_nofilt = (byte) (b.y_mode == FILTER_PRED ? DC_PRED : b.y_mode);
            boolean isInterFrame = IS_INTER_OR_SWITCH(f.frame_hdr);
            for (int i = 0; i < 2; i++) {
                BlockContext edge = i == 0 ? t.a : t.l;
                int off = i == 0 ? bx4 : by4;
                int len = 1 << b_dim[2 + i];
                byte t_lsz = (byte) (i == 0 ? t_dim.lw() : t_dim.lh());
                Arrays.fill(edge.tx_intra, off, off + len, t_lsz);
                Arrays.fill(edge.tx, off, off + len, t_lsz);
                Arrays.fill(edge.mode, off, off + len, y_mode_nofilt);
                Arrays.fill(edge.pal_sz, off, off + len, (byte) b.pal_sz[0]);
                Arrays.fill(edge.seg_pred, off, off + len, (byte) seg_pred);
                Arrays.fill(edge.skip_mode, off, off + len, (byte) 0);
                Arrays.fill(edge.intra, off, off + len, (byte) 1);
                Arrays.fill(edge.skip, off, off + len, (byte) b.skip);
                Arrays.fill(t.pal_sz_uv[i], off, off + len, (byte) (has_chroma ? b.pal_sz[1] : 0));
                if (isInterFrame) {
                    Arrays.fill(edge.comp_type, off, off + len, (byte) COMP_INTER_NONE);
                    Arrays.fill(edge.ref[0], off, off + len, (byte) -1);
                    Arrays.fill(edge.ref[1], off, off + len, (byte) -1);
                    Arrays.fill(edge.filter[0], off, off + len, (byte) DAV1D_N_SWITCHABLE_FILTERS);
                    Arrays.fill(edge.filter[1], off, off + len, (byte) DAV1D_N_SWITCHABLE_FILTERS);
                }
            }
            if (b.pal_sz[0] != 0)
                copy_pal_block_y(t, bx4, by4, bw4, bh4);
            if (has_chroma) {
                Arrays.fill(t.a.uvmode, cbx4, cbx4 + cbw4, (byte) b.uv_mode);
                Arrays.fill(t.l.uvmode, cby4, cby4 + cbh4, (byte) b.uv_mode);
                if (b.pal_sz[1] != 0)
                    copy_pal_block_uv(t, bx4, by4, bw4, bh4);
            }
            if (isInterFrame || f.frame_hdr.allow_intrabc != 0)
                splat_intraref(t, bs, bw4, bh4);
        } else if (IS_KEY_OR_INTRA(f.frame_hdr)) {
            // intra block copy
            RefMvsCandidate[] mvstack = allocMvStack();
            int[] n_mvs = new int[1], ctx = new int[1];
            Dav1dRefMvs.dav1d_refmvs_find(t.rt, mvstack, n_mvs, ctx,
                    new RefMvsRefPair(0, -1), bs, intra_edge_flags, t.by, t.bx);

            if (mvstack[0].mv.mv[0].toInt() != 0) {
                b.mv[0].set(mvstack[0].mv.mv[0]);
            } else if (mvstack[1].mv.mv[0].toInt() != 0) {
                b.mv[0].set(mvstack[1].mv.mv[0]);
            } else {
                if (t.by - (16 << f.seq_hdr.sb128) < ts.tiling.row_start) {
                    b.mv[0].y = 0;
                    b.mv[0].x = (short) (-(512 << f.seq_hdr.sb128) - 2048);
                } else {
                    b.mv[0].y = (short) (-(512 << f.seq_hdr.sb128));
                    b.mv[0].x = 0;
                }
            }

            read_mv_residual(ts, b.mv[0], -1);

            // clip intrabc motion vector to decoded parts of current tile
            int border_left = ts.tiling.col_start * 4;
            int border_top = ts.tiling.row_start * 4;
            if (has_chroma) {
                if (bw4 < 2 && ss_hor != 0) border_left += 4;
                if (bh4 < 2 && ss_ver != 0) border_top += 4;
            }
            int src_left = t.bx * 4 + (b.mv[0].x >> 3);
            int src_top = t.by * 4 + (b.mv[0].y >> 3);
            int src_right = src_left + bw4 * 4;
            int src_bottom = src_top + bh4 * 4;
            int border_right = ((ts.tiling.col_end + (bw4 - 1)) & ~(bw4 - 1)) * 4;

            if (src_left < border_left) {
                src_right += border_left - src_left;
                src_left += border_left - src_left;
            } else if (src_right > border_right) {
                src_left -= src_right - border_right;
                src_right -= src_right - border_right;
            }
            if (src_top < border_top) {
                src_bottom += border_top - src_top;
                src_top += border_top - src_top;
            }

            int sbx = (t.bx >> (4 + f.seq_hdr.sb128)) << (6 + f.seq_hdr.sb128);
            int sby = (t.by >> (4 + f.seq_hdr.sb128)) << (6 + f.seq_hdr.sb128);
            int sb_size = 1 << (6 + f.seq_hdr.sb128);
            if (src_bottom > sby && src_right > sbx) {
                if (src_top - border_top >= src_bottom - sby) {
                    src_top -= src_bottom - sby;
                    src_bottom -= src_bottom - sby;
                } else if (src_left - border_left >= src_right - sbx) {
                    src_left -= src_right - sbx;
                    src_right -= src_right - sbx;
                }
            }
            if (src_bottom > sby + sb_size) {
                src_top -= src_bottom - (sby + sb_size);
                src_bottom -= src_bottom - (sby + sb_size);
            }
            if (src_bottom > sby && src_right > sbx)
                return -1;

            b.mv[0].x = (short) ((src_left - t.bx * 4) * 8);
            b.mv[0].y = (short) ((src_top - t.by * 4) * 8);

            read_vartx_tree(t, b, bs, bx4, by4);

            if (Dav1dRecon.dav1d_recon_b_inter(t, bs, b) != 0) return -1;

            splat_intrabc_mv(t, bs, b, bw4, bh4);
            for (int i = 0; i < 2; i++) {
                BlockContext edge = i == 0 ? t.a : t.l;
                int off = i == 0 ? bx4 : by4;
                int len = 1 << b_dim[2 + i];
                Arrays.fill(edge.tx_intra, off, off + len, (byte) b_dim[2 + i]);
                Arrays.fill(edge.mode, off, off + len, (byte) DC_PRED);
                Arrays.fill(edge.pal_sz, off, off + len, (byte) 0);
                Arrays.fill(t.pal_sz_uv[i], off, off + len, (byte) 0);
                Arrays.fill(edge.seg_pred, off, off + len, (byte) seg_pred);
                Arrays.fill(edge.skip_mode, off, off + len, (byte) 0);
                Arrays.fill(edge.intra, off, off + len, (byte) 0);
                Arrays.fill(edge.skip, off, off + len, (byte) b.skip);
            }
            if (has_chroma) {
                Arrays.fill(t.a.uvmode, cbx4, cbx4 + cbw4, (byte) DC_PRED);
                Arrays.fill(t.l.uvmode, cby4, cby4 + cbh4, (byte) DC_PRED);
            }
        } else {
            // inter-specific mode/mv coding
            boolean is_comp;
            boolean[] has_subpel_filter = { false };

            if (b.skip_mode != 0) {
                is_comp = true;
            } else if ((seg == null || (seg.ref == -1 && seg.globalmv == 0 && seg.skip == 0)) &&
                       f.frame_hdr.switchable_comp_refs != 0 && imin(bw4, bh4) > 1) {
                int ctx = Dav1dEnv.get_comp_ctx(t.a, t.l, by4, bx4, have_top, have_left);
                is_comp = Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.comp[ctx]) != 0;
            } else {
                is_comp = false;
            }

            if (b.skip_mode != 0) {
                b.ref[0] = (byte) f.frame_hdr.skip_mode_refs[0];
                b.ref[1] = (byte) f.frame_hdr.skip_mode_refs[1];
                b.comp_type = COMP_INTER_AVG;
                b.inter_mode = NEARESTMV_NEARESTMV;
                b.drl_idx = NEAREST_DRL;
                has_subpel_filter[0] = false;

                RefMvsCandidate[] mvstack = allocMvStack();
                int[] n_mvs = new int[1], ctx = new int[1];
                Dav1dRefMvs.dav1d_refmvs_find(t.rt, mvstack, n_mvs, ctx,
                        new RefMvsRefPair(b.ref[0] + 1, b.ref[1] + 1), bs, intra_edge_flags, t.by, t.bx);

                b.mv[0].set(mvstack[0].mv.mv[0]);
                b.mv[1].set(mvstack[0].mv.mv[1]);
                Dav1dEnv.fix_mv_precision(f.frame_hdr, b.mv[0]);
                Dav1dEnv.fix_mv_precision(f.frame_hdr, b.mv[1]);
            } else if (is_comp) {
                int dir_ctx = Dav1dEnv.get_comp_dir_ctx(t.a, t.l, by4, bx4, have_top, have_left);
                if (Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.comp_dir[dir_ctx]) != 0) {
                    // bidir - first reference (fw)
                    int ctx1 = Dav1dEnv.av1_get_fwd_ref_ctx(t.a, t.l, by4, bx4, have_top, have_left);
                    if (Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.comp_fwd_ref[0][ctx1]) != 0) {
                        int ctx2 = Dav1dEnv.av1_get_fwd_ref_2_ctx(t.a, t.l, by4, bx4, have_top, have_left);
                        b.ref[0] = (byte) (2 + Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.comp_fwd_ref[2][ctx2]));
                    } else {
                        int ctx2 = Dav1dEnv.av1_get_fwd_ref_1_ctx(t.a, t.l, by4, bx4, have_top, have_left);
                        b.ref[0] = (byte) Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.comp_fwd_ref[1][ctx2]);
                    }
                    // second reference (bw)
                    int ctx3 = Dav1dEnv.av1_get_bwd_ref_ctx(t.a, t.l, by4, bx4, have_top, have_left);
                    if (Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.comp_bwd_ref[0][ctx3]) != 0) {
                        b.ref[1] = 6;
                    } else {
                        int ctx4 = Dav1dEnv.av1_get_bwd_ref_1_ctx(t.a, t.l, by4, bx4, have_top, have_left);
                        b.ref[1] = (byte) (4 + Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.comp_bwd_ref[1][ctx4]));
                    }
                } else {
                    // unidir
                    int uctx_p = Dav1dEnv.av1_get_ref_ctx(t.a, t.l, by4, bx4, have_top, have_left);
                    if (Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.comp_uni_ref[0][uctx_p]) != 0) {
                        b.ref[0] = 4;
                        b.ref[1] = 6;
                    } else {
                        int uctx_p1 = Dav1dEnv.av1_get_uni_p1_ctx(t.a, t.l, by4, bx4, have_top, have_left);
                        b.ref[0] = 0;
                        b.ref[1] = (byte) (1 + Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.comp_uni_ref[1][uctx_p1]));
                        if (b.ref[1] == 2) {
                            int uctx_p2 = Dav1dEnv.av1_get_fwd_ref_2_ctx(t.a, t.l, by4, bx4, have_top, have_left);
                            b.ref[1] += (byte) Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.comp_uni_ref[2][uctx_p2]);
                        }
                    }
                }

                RefMvsCandidate[] mvstack = allocMvStack();
                int[] n_mvs_arr = new int[1], ctx_arr = new int[1];
                Dav1dRefMvs.dav1d_refmvs_find(t.rt, mvstack, n_mvs_arr, ctx_arr,
                        new RefMvsRefPair(b.ref[0] + 1, b.ref[1] + 1), bs, intra_edge_flags, t.by, t.bx);
                int n_mvs = n_mvs_arr[0];

                b.inter_mode = Dav1dMsac.dav1d_msac_decode_symbol_adapt8(ts.msac,
                        ts.cdf.m.comp_inter_mode[ctx_arr[0]], N_COMP_INTER_PRED_MODES - 1);

                int[] im = Dav1dTables.dav1d_comp_inter_pred_modes[b.inter_mode];
                b.drl_idx = NEAREST_DRL;
                if (b.inter_mode == NEWMV_NEWMV) {
                    if (n_mvs > 1) {
                        int drl_ctx_v1 = Dav1dEnv.get_drl_context(mvstack, 0);
                        b.drl_idx += Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.drl_bit[drl_ctx_v1]);
                        if (b.drl_idx == NEARER_DRL && n_mvs > 2) {
                            int drl_ctx_v2 = Dav1dEnv.get_drl_context(mvstack, 1);
                            b.drl_idx += Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.drl_bit[drl_ctx_v2]);
                        }
                    }
                } else if (im[0] == NEARMV || im[1] == NEARMV) {
                    b.drl_idx = NEARER_DRL;
                    if (n_mvs > 2) {
                        int drl_ctx_v2 = Dav1dEnv.get_drl_context(mvstack, 1);
                        b.drl_idx += Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.drl_bit[drl_ctx_v2]);
                        if (b.drl_idx == NEAR_DRL && n_mvs > 3) {
                            int drl_ctx_v3 = Dav1dEnv.get_drl_context(mvstack, 2);
                            b.drl_idx += Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.drl_bit[drl_ctx_v3]);
                        }
                    }
                }

                has_subpel_filter[0] = imin(bw4, bh4) == 1 || b.inter_mode != GLOBALMV_GLOBALMV;
                assignCompMv(f, t, ts, b, mvstack, im, 0, bw4, bh4, has_subpel_filter);
                assignCompMv(f, t, ts, b, mvstack, im, 1, bw4, bh4, has_subpel_filter);

                // jnt_comp vs. seg vs. wedge
                int is_segwedge = 0;
                if (f.seq_hdr.masked_compound != 0) {
                    int mask_ctx = Dav1dEnv.get_mask_comp_ctx(t.a, t.l, by4, bx4);
                    is_segwedge = Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.mask_comp[mask_ctx]);
                }

                if (is_segwedge == 0) {
                    if (f.seq_hdr.jnt_comp != 0) {
                        int jnt_ctx = Dav1dEnv.get_jnt_comp_ctx(f.seq_hdr.order_hint_n_bits,
                                f.cur.frame_hdr.frame_offset,
                                f.refp[b.ref[0]].p.frame_hdr.frame_offset,
                                f.refp[b.ref[1]].p.frame_hdr.frame_offset,
                                t.a, t.l, by4, bx4);
                        b.comp_type = COMP_INTER_WEIGHTED_AVG +
                                Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.jnt_comp[jnt_ctx]);
                    } else {
                        b.comp_type = COMP_INTER_AVG;
                    }
                } else {
                    if ((Dav1dTables.wedge_allowed_mask & (1 << bs)) != 0) {
                        int ctx = Dav1dTables.dav1d_wedge_ctx_lut[bs];
                        b.comp_type = COMP_INTER_WEDGE -
                                Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.wedge_comp[ctx]);
                        if (b.comp_type == COMP_INTER_WEDGE)
                            b.wedge_idx = Dav1dMsac.dav1d_msac_decode_symbol_adapt16(ts.msac, ts.cdf.m.wedge_idx[ctx], 15);
                    } else {
                        b.comp_type = COMP_INTER_SEG;
                    }
                    b.mask_sign = Dav1dMsac.dav1d_msac_decode_bool_equi(ts.msac);
                }
            } else {
                b.comp_type = COMP_INTER_NONE;

                // ref
                if (seg != null && seg.ref > 0) {
                    b.ref[0] = (byte) (seg.ref - 1);
                } else if (seg != null && (seg.globalmv != 0 || seg.skip != 0)) {
                    b.ref[0] = 0;
                } else {
                    int ctx1 = Dav1dEnv.av1_get_ref_ctx(t.a, t.l, by4, bx4, have_top, have_left);
                    if (Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.ref[0][ctx1]) != 0) {
                        int ctx2 = Dav1dEnv.av1_get_bwd_ref_ctx(t.a, t.l, by4, bx4, have_top, have_left);
                        if (Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.ref[1][ctx2]) != 0) {
                            b.ref[0] = 6;
                        } else {
                            int ctx3 = Dav1dEnv.av1_get_bwd_ref_1_ctx(t.a, t.l, by4, bx4, have_top, have_left);
                            b.ref[0] = (byte) (4 + Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.ref[5][ctx3]));
                        }
                    } else {
                        int ctx2 = Dav1dEnv.av1_get_fwd_ref_ctx(t.a, t.l, by4, bx4, have_top, have_left);
                        if (Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.ref[2][ctx2]) != 0) {
                            int ctx3 = Dav1dEnv.av1_get_fwd_ref_2_ctx(t.a, t.l, by4, bx4, have_top, have_left);
                            b.ref[0] = (byte) (2 + Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.ref[4][ctx3]));
                        } else {
                            int ctx3 = Dav1dEnv.av1_get_fwd_ref_1_ctx(t.a, t.l, by4, bx4, have_top, have_left);
                            b.ref[0] = (byte) Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.ref[3][ctx3]);
                        }
                    }
                }
                b.ref[1] = -1;

                RefMvsCandidate[] mvstack = allocMvStack();
                int[] n_mvs_arr = new int[1], ctx_arr = new int[1];
                Dav1dRefMvs.dav1d_refmvs_find(t.rt, mvstack, n_mvs_arr, ctx_arr,
                        new RefMvsRefPair(b.ref[0] + 1, -1), bs, intra_edge_flags, t.by, t.bx);
                int n_mvs = n_mvs_arr[0], ctx = ctx_arr[0];

                // mode parsing and mv derivation from ref_mvs
                if ((seg != null && (seg.skip != 0 || seg.globalmv != 0)) ||
                    Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.newmv_mode[ctx & 7]) != 0) {
                    if ((seg != null && (seg.skip != 0 || seg.globalmv != 0)) ||
                        Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.globalmv_mode[(ctx >> 3) & 1]) == 0) {
                        b.inter_mode = GLOBALMV;
                        b.mv[0].set(Dav1dEnv.get_gmv_2d(f.frame_hdr.gmv[b.ref[0]],
                                t.bx, t.by, bw4, bh4, f.frame_hdr));
                        has_subpel_filter[0] = imin(bw4, bh4) == 1 ||
                                f.frame_hdr.gmv[b.ref[0]].type == DAV1D_WM_TYPE_TRANSLATION;
                    } else {
                        has_subpel_filter[0] = true;
                        if (Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.refmv_mode[(ctx >> 4) & 15]) != 0) {
                            b.inter_mode = NEARMV;
                            b.drl_idx = NEARER_DRL;
                            if (n_mvs > 2) {
                                int drl_ctx_v2 = Dav1dEnv.get_drl_context(mvstack, 1);
                                b.drl_idx += Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.drl_bit[drl_ctx_v2]);
                                if (b.drl_idx == NEAR_DRL && n_mvs > 3) {
                                    int drl_ctx_v3 = Dav1dEnv.get_drl_context(mvstack, 2);
                                    b.drl_idx += Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.drl_bit[drl_ctx_v3]);
                                }
                            }
                        } else {
                            b.inter_mode = NEARESTMV;
                            b.drl_idx = NEAREST_DRL;
                        }
                        b.mv[0].set(mvstack[b.drl_idx].mv.mv[0]);
                        if (b.drl_idx < NEAR_DRL)
                            Dav1dEnv.fix_mv_precision(f.frame_hdr, b.mv[0]);
                    }
                } else {
                    has_subpel_filter[0] = true;
                    b.inter_mode = NEWMV;
                    b.drl_idx = NEAREST_DRL;
                    if (n_mvs > 1) {
                        int drl_ctx_v1 = Dav1dEnv.get_drl_context(mvstack, 0);
                        b.drl_idx += Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.drl_bit[drl_ctx_v1]);
                        if (b.drl_idx == NEARER_DRL && n_mvs > 2) {
                            int drl_ctx_v2 = Dav1dEnv.get_drl_context(mvstack, 1);
                            b.drl_idx += Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.drl_bit[drl_ctx_v2]);
                        }
                    }
                    if (n_mvs > 1) {
                        b.mv[0].set(mvstack[b.drl_idx].mv.mv[0]);
                    } else {
                        b.mv[0].set(mvstack[0].mv.mv[0]);
                        Dav1dEnv.fix_mv_precision(f.frame_hdr, b.mv[0]);
                    }
                    int mv_prec = f.frame_hdr.hp - f.frame_hdr.force_integer_mv;
                    read_mv_residual(ts, b.mv[0], mv_prec);
                }

                // interintra flags
                int ii_sz_grp = Dav1dTables.dav1d_ymode_size_context[bs];
                if (f.seq_hdr.inter_intra != 0 &&
                    (Dav1dTables.interintra_allowed_mask & (1 << bs)) != 0 &&
                    Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.interintra[ii_sz_grp]) != 0) {
                    b.interintra_mode = Dav1dMsac.dav1d_msac_decode_symbol_adapt4(ts.msac,
                            ts.cdf.m.interintra_mode[ii_sz_grp], N_INTER_INTRA_PRED_MODES - 1);
                    int wedge_ctx = Dav1dTables.dav1d_wedge_ctx_lut[bs];
                    b.interintra_type = INTER_INTRA_BLEND +
                            Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.interintra_wedge[wedge_ctx]);
                    if (b.interintra_type == INTER_INTRA_WEDGE)
                        b.wedge_idx = Dav1dMsac.dav1d_msac_decode_symbol_adapt16(ts.msac, ts.cdf.m.wedge_idx[wedge_ctx], 15);
                } else {
                    b.interintra_type = INTER_INTRA_NONE;
                }

                // motion variation
                if (f.frame_hdr.switchable_motion_mode != 0 &&
                    b.interintra_type == INTER_INTRA_NONE && imin(bw4, bh4) >= 2 &&
                    !(f.frame_hdr.force_integer_mv == 0 && b.inter_mode == GLOBALMV &&
                      f.frame_hdr.gmv[b.ref[0]].type > DAV1D_WM_TYPE_TRANSLATION) &&
                    ((have_left && findoddzero(t.l.intra, by4 + 1, h4 >> 1)) ||
                     (have_top && findoddzero(t.a.intra, bx4 + 1, w4 >> 1)))) {
                    long[] mask = new long[2];
                    find_matching_ref(t, intra_edge_flags, bw4, bh4, w4, h4,
                            have_left, have_top, b.ref[0], mask);
                    boolean allow_warp = f.svc[b.ref[0]][0].scale == 0 &&
                            f.frame_hdr.force_integer_mv == 0 &&
                            f.frame_hdr.warp_motion != 0 && (mask[0] | mask[1]) != 0;

                    b.motion_mode = allow_warp
                            ? Dav1dMsac.dav1d_msac_decode_symbol_adapt4(ts.msac, ts.cdf.m.motion_mode[bs], 2)
                            : Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac, ts.cdf.m.obmc[bs]);
                    if (b.motion_mode == MM_WARP) {
                        has_subpel_filter[0] = false;
                        derive_warpmv(t, bw4, bh4, mask, b.mv[0], t.warpmv);
                    }
                } else {
                    b.motion_mode = MM_TRANSLATION;
                }
            }

            // subpel filter
            int filter0, filter1;
            if (f.frame_hdr.subpel_filter_mode == DAV1D_FILTER_SWITCHABLE) {
                if (has_subpel_filter[0]) {
                    int comp = b.comp_type != COMP_INTER_NONE ? 1 : 0;
                    int ctx1 = Dav1dEnv.get_filter_ctx(t.a, t.l, comp, 0, b.ref[0], by4, bx4);
                    filter0 = Dav1dMsac.dav1d_msac_decode_symbol_adapt4(ts.msac,
                            ts.cdf.m.filter[0][ctx1], DAV1D_N_SWITCHABLE_FILTERS - 1);
                    if (f.seq_hdr.dual_filter != 0) {
                        int ctx2 = Dav1dEnv.get_filter_ctx(t.a, t.l, comp, 1, b.ref[0], by4, bx4);
                        filter1 = Dav1dMsac.dav1d_msac_decode_symbol_adapt4(ts.msac,
                                ts.cdf.m.filter[1][ctx2], DAV1D_N_SWITCHABLE_FILTERS - 1);
                    } else {
                        filter1 = filter0;
                    }
                } else {
                    filter0 = filter1 = DAV1D_FILTER_8TAP_REGULAR;
                }
            } else {
                filter0 = filter1 = f.frame_hdr.subpel_filter_mode;
            }
            b.filter2d = Dav1dTables.dav1d_filter_2d[filter1][filter0];

            read_vartx_tree(t, b, bs, bx4, by4);

            // reconstruction
            if (Dav1dRecon.dav1d_recon_b_inter(t, bs, b) != 0) return -1;

            if (f.frame_hdr.loopfilter.level_y[0] != 0 || f.frame_hdr.loopfilter.level_y[1] != 0) {
                boolean is_globalmv = b.inter_mode == (is_comp ? GLOBALMV_GLOBALMV : GLOBALMV);
                int[] tx_split = { b.tx_split0, b.tx_split1 };
                int ytx = b.max_ytx, uvtx = b.uvtx;
                if (f.frame_hdr.segmentation.lossless[b.seg_id] != 0) {
                    ytx = TX_4X4;
                    uvtx = TX_4X4;
                }
                Dav1dLfMask.dav1d_create_lf_mask_inter(t.txa, f.lf.mask[t.lf_mask_idx], f.lf.level,
                        f.b4_stride, ts.lflvl[b.seg_id], b.ref[0] + 1, is_globalmv ? 0 : 1,
                        t.bx, t.by, f.w4, f.h4, b.skip, bs, ytx, tx_split, uvtx, f.cur.p.layout,
                        t.a.tx_lpf_y, bx4, t.l.tx_lpf_y, by4,
                        has_lf_chroma ? t.a.tx_lpf_uv : null, cbx4,
                        has_lf_chroma ? t.l.tx_lpf_uv : null, cby4);
            }

            // context updates
            if (is_comp)
                splat_tworef_mv(t, bs, b, bw4, bh4);
            else
                splat_oneref_mv(t, bs, b, bw4, bh4);

            for (int i = 0; i < 2; i++) {
                BlockContext edge = i == 0 ? t.a : t.l;
                int off = i == 0 ? bx4 : by4;
                int len = 1 << b_dim[2 + i];
                Arrays.fill(edge.seg_pred, off, off + len, (byte) seg_pred);
                Arrays.fill(edge.skip_mode, off, off + len, (byte) b.skip_mode);
                Arrays.fill(edge.intra, off, off + len, (byte) 0);
                Arrays.fill(edge.skip, off, off + len, (byte) b.skip);
                Arrays.fill(edge.pal_sz, off, off + len, (byte) 0);
                Arrays.fill(t.pal_sz_uv[i], off, off + len, (byte) 0);
                Arrays.fill(edge.tx_intra, off, off + len, (byte) b_dim[2 + i]);
                Arrays.fill(edge.comp_type, off, off + len, (byte) b.comp_type);
                Arrays.fill(edge.filter[0], off, off + len, (byte) filter0);
                Arrays.fill(edge.filter[1], off, off + len, (byte) filter1);
                Arrays.fill(edge.mode, off, off + len, (byte) b.inter_mode);
                Arrays.fill(edge.ref[0], off, off + len, b.ref[0]);
                Arrays.fill(edge.ref[1], off, off + len, b.ref[1]);
            }
            if (has_chroma) {
                Arrays.fill(t.a.uvmode, cbx4, cbx4 + cbw4, (byte) DC_PRED);
                Arrays.fill(t.l.uvmode, cby4, cby4 + cbh4, (byte) DC_PRED);
            }
        }

        // update segmap & noskip_mask
        if (f.frame_hdr.segmentation.enabled != 0 && f.frame_hdr.segmentation.update_map != 0) {
            int seg_off = t.by * f.b4_stride + t.bx;
            int len = 1 << b_dim[2];
            for (int y = 0; y < bh4; y++, seg_off += f.b4_stride) {
                Arrays.fill(f.cur_segmap, seg_off, seg_off + len, (byte) b.seg_id);
            }
        }
        if (b.skip == 0) {
            short[][] noskip_mask = f.lf.mask[t.lf_mask_idx].noskip_mask;
            int mask = (-1 >>> (32 - bw4)) << (bx4 & 15);
            int bx_idx = (bx4 & 16) >> 4;
            int yIdx = by4 >> 1;
            for (int y = 0; y < bh4; y += 2, yIdx++) {
                noskip_mask[yIdx][bx_idx] |= (short) mask;
                if (bw4 == 32)
                    noskip_mask[yIdx][1] |= (short) mask;
            }
        }

        return 0;
    }

    private static int decode_sb(Dav1dTaskContext t, int bl, Dav1dIntraEdge.EdgeNode node) {
        Dav1dFrameContext f = t.f;
        Dav1dTileState ts = t.ts;
        int hsz = 16 >> bl;
        boolean have_h_split = f.bw > t.bx + hsz;
        boolean have_v_split = f.bh > t.by + hsz;

        if (!have_h_split && !have_v_split) {
            return decode_sb(t, bl + 1, ((Dav1dIntraEdge.EdgeBranch) node).split[0]);
        }

        int bx8 = (t.bx & 31) >> 1;
        int by8 = (t.by & 31) >> 1;
        int ctx = Dav1dEnv.get_partition_ctx(t.a, t.l, bl, by8, bx8);
        int[] pc = ts.cdf.m.partition[bl][ctx];
        int bp;

        if (have_h_split && have_v_split) {
            bp = Dav1dMsac.dav1d_msac_decode_symbol_adapt16(ts.msac, pc, Dav1dTables.dav1d_partition_type_count[bl]);
            if (f.cur.p.layout == DAV1D_PIXEL_LAYOUT_I422 &&
                (bp == PARTITION_V || bp == PARTITION_V4 ||
                 bp == PARTITION_T_LEFT_SPLIT || bp == PARTITION_T_RIGHT_SPLIT)) {
                return 1;
            }
            int[] b = Dav1dTables.dav1d_block_sizes[bl][bp];

            switch (bp) {
                case PARTITION_NONE:
                    if (decode_b(t, bl, b[0], PARTITION_NONE, node.o) != 0) return -1;
                    break;
                case PARTITION_H:
                    if (decode_b(t, bl, b[0], PARTITION_H, node.h[0]) != 0) return -1;
                    t.by += hsz;
                    if (decode_b(t, bl, b[0], PARTITION_H, node.h[1]) != 0) return -1;
                    t.by -= hsz;
                    break;
                case PARTITION_V:
                    if (decode_b(t, bl, b[0], PARTITION_V, node.v[0]) != 0) return -1;
                    t.bx += hsz;
                    if (decode_b(t, bl, b[0], PARTITION_V, node.v[1]) != 0) return -1;
                    t.bx -= hsz;
                    break;
                case PARTITION_SPLIT:
                    if (bl == BL_8X8) {
                        Dav1dIntraEdge.EdgeTip tip = (Dav1dIntraEdge.EdgeTip) node;
                        if (decode_b(t, bl, BS_4x4, PARTITION_SPLIT, EDGE_ALL_TR_AND_BL) != 0) return -1;
                        int tl_filter = t.tl_4x4_filter;
                        t.bx++;
                        if (decode_b(t, bl, BS_4x4, PARTITION_SPLIT, tip.split[0]) != 0) return -1;
                        t.bx--;
                        t.by++;
                        if (decode_b(t, bl, BS_4x4, PARTITION_SPLIT, tip.split[1]) != 0) return -1;
                        t.bx++;
                        t.tl_4x4_filter = tl_filter;
                        if (decode_b(t, bl, BS_4x4, PARTITION_SPLIT, tip.split[2]) != 0) return -1;
                        t.bx--;
                        t.by--;
                    } else {
                        Dav1dIntraEdge.EdgeBranch br = (Dav1dIntraEdge.EdgeBranch) node;
                        if (decode_sb(t, bl + 1, br.split[0]) != 0) return 1;
                        t.bx += hsz;
                        if (decode_sb(t, bl + 1, br.split[1]) != 0) return 1;
                        t.bx -= hsz;
                        t.by += hsz;
                        if (decode_sb(t, bl + 1, br.split[2]) != 0) return 1;
                        t.bx += hsz;
                        if (decode_sb(t, bl + 1, br.split[3]) != 0) return 1;
                        t.bx -= hsz;
                        t.by -= hsz;
                    }
                    break;
                case PARTITION_T_TOP_SPLIT:
                    if (decode_b(t, bl, b[0], PARTITION_T_TOP_SPLIT, EDGE_ALL_TR_AND_BL) != 0) return -1;
                    t.bx += hsz;
                    if (decode_b(t, bl, b[0], PARTITION_T_TOP_SPLIT, node.v[1]) != 0) return -1;
                    t.bx -= hsz;
                    t.by += hsz;
                    if (decode_b(t, bl, b[1], PARTITION_T_TOP_SPLIT, node.h[1]) != 0) return -1;
                    t.by -= hsz;
                    break;
                case PARTITION_T_BOTTOM_SPLIT:
                    if (decode_b(t, bl, b[0], PARTITION_T_BOTTOM_SPLIT, node.h[0]) != 0) return -1;
                    t.by += hsz;
                    if (decode_b(t, bl, b[1], PARTITION_T_BOTTOM_SPLIT, node.v[0]) != 0) return -1;
                    t.bx += hsz;
                    if (decode_b(t, bl, b[1], PARTITION_T_BOTTOM_SPLIT, 0) != 0) return -1;
                    t.bx -= hsz;
                    t.by -= hsz;
                    break;
                case PARTITION_T_LEFT_SPLIT:
                    if (decode_b(t, bl, b[0], PARTITION_T_LEFT_SPLIT, EDGE_ALL_TR_AND_BL) != 0) return -1;
                    t.by += hsz;
                    if (decode_b(t, bl, b[0], PARTITION_T_LEFT_SPLIT, node.h[1]) != 0) return -1;
                    t.by -= hsz;
                    t.bx += hsz;
                    if (decode_b(t, bl, b[1], PARTITION_T_LEFT_SPLIT, node.v[1]) != 0) return -1;
                    t.bx -= hsz;
                    break;
                case PARTITION_T_RIGHT_SPLIT:
                    if (decode_b(t, bl, b[0], PARTITION_T_RIGHT_SPLIT, node.v[0]) != 0) return -1;
                    t.bx += hsz;
                    if (decode_b(t, bl, b[1], PARTITION_T_RIGHT_SPLIT, node.h[0]) != 0) return -1;
                    t.by += hsz;
                    if (decode_b(t, bl, b[1], PARTITION_T_RIGHT_SPLIT, 0) != 0) return -1;
                    t.by -= hsz;
                    t.bx -= hsz;
                    break;
                case PARTITION_H4: {
                    Dav1dIntraEdge.EdgeBranch branch = (Dav1dIntraEdge.EdgeBranch) node;
                    if (decode_b(t, bl, b[0], PARTITION_H4, node.h[0]) != 0) return -1;
                    t.by += hsz >> 1;
                    if (decode_b(t, bl, b[0], PARTITION_H4, branch.h4) != 0) return -1;
                    t.by += hsz >> 1;
                    if (decode_b(t, bl, b[0], PARTITION_H4, EDGE_ALL_LEFT_HAS_BOTTOM) != 0) return -1;
                    t.by += hsz >> 1;
                    if (t.by < f.bh)
                        if (decode_b(t, bl, b[0], PARTITION_H4, node.h[1]) != 0) return -1;
                    t.by -= (hsz * 3) >> 1;
                    break;
                }
                case PARTITION_V4: {
                    Dav1dIntraEdge.EdgeBranch branch = (Dav1dIntraEdge.EdgeBranch) node;
                    if (decode_b(t, bl, b[0], PARTITION_V4, node.v[0]) != 0) return -1;
                    t.bx += hsz >> 1;
                    if (decode_b(t, bl, b[0], PARTITION_V4, branch.v4) != 0) return -1;
                    t.bx += hsz >> 1;
                    if (decode_b(t, bl, b[0], PARTITION_V4, EDGE_ALL_TOP_HAS_RIGHT) != 0) return -1;
                    t.bx += hsz >> 1;
                    if (t.bx < f.bw)
                        if (decode_b(t, bl, b[0], PARTITION_V4, node.v[1]) != 0) return -1;
                    t.bx -= (hsz * 3) >> 1;
                    break;
                }
                default:
                    return -1;
            }
        } else if (have_h_split) {
            int is_split = Dav1dMsac.dav1d_msac_decode_bool(ts.msac, Dav1dEnv.gather_top_partition_prob(pc, bl));
            if (is_split != 0) {
                bp = PARTITION_SPLIT;
                Dav1dIntraEdge.EdgeBranch br = (Dav1dIntraEdge.EdgeBranch) node;
                if (decode_sb(t, bl + 1, br.split[0]) != 0) return 1;
                t.bx += hsz;
                if (decode_sb(t, bl + 1, br.split[1]) != 0) return 1;
                t.bx -= hsz;
            } else {
                bp = PARTITION_H;
                if (decode_b(t, bl, Dav1dTables.dav1d_block_sizes[bl][PARTITION_H][0], PARTITION_H, node.h[0]) != 0)
                    return -1;
            }
        } else {
            int is_split = Dav1dMsac.dav1d_msac_decode_bool(ts.msac, Dav1dEnv.gather_left_partition_prob(pc, bl));
            if (f.cur.p.layout == DAV1D_PIXEL_LAYOUT_I422 && is_split == 0)
                return 1;
            if (is_split != 0) {
                bp = PARTITION_SPLIT;
                Dav1dIntraEdge.EdgeBranch br = (Dav1dIntraEdge.EdgeBranch) node;
                if (decode_sb(t, bl + 1, br.split[0]) != 0) return 1;
                t.by += hsz;
                if (decode_sb(t, bl + 1, br.split[2]) != 0) return 1;
                t.by -= hsz;
            } else {
                bp = PARTITION_V;
                if (decode_b(t, bl, Dav1dTables.dav1d_block_sizes[bl][PARTITION_V][0], PARTITION_V, node.v[0]) != 0)
                    return -1;
            }
        }

        if (bp != PARTITION_SPLIT || bl == BL_8X8) {
            Arrays.fill(t.a.partition, bx8, bx8 + hsz, (byte) Dav1dTables.dav1d_al_part_ctx[0][bl][bp]);
            Arrays.fill(t.l.partition, by8, by8 + hsz, (byte) Dav1dTables.dav1d_al_part_ctx[1][bl][bp]);
        }

        return 0;
    }

    private static void reset_context(BlockContext ctx, boolean keyframe) {
        Arrays.fill(ctx.intra, (byte) (keyframe ? 1 : 0));
        Arrays.fill(ctx.uvmode, (byte) DC_PRED);
        if (keyframe)
            Arrays.fill(ctx.mode, (byte) DC_PRED);

        Arrays.fill(ctx.partition, (byte) 0);
        Arrays.fill(ctx.skip, (byte) 0);
        Arrays.fill(ctx.skip_mode, (byte) 0);
        Arrays.fill(ctx.tx_lpf_y, (byte) 2);
        Arrays.fill(ctx.tx_lpf_uv, (byte) 1);
        Arrays.fill(ctx.tx_intra, (byte) -1);
        Arrays.fill(ctx.tx, (byte) TX_64X64);
        if (!keyframe) {
            Arrays.fill(ctx.ref[0], (byte) -1);
            Arrays.fill(ctx.ref[1], (byte) -1);
            Arrays.fill(ctx.comp_type, (byte) 0);
            Arrays.fill(ctx.mode, (byte) NEARESTMV);
        }
        Arrays.fill(ctx.lcoef, (byte) 0x40);
        Arrays.fill(ctx.ccoef[0], (byte) 0x40);
        Arrays.fill(ctx.ccoef[1], (byte) 0x40);
        Arrays.fill(ctx.filter[0], (byte) DAV1D_N_SWITCHABLE_FILTERS);
        Arrays.fill(ctx.filter[1], (byte) DAV1D_N_SWITCHABLE_FILTERS);
        Arrays.fill(ctx.seg_pred, (byte) 0);
        Arrays.fill(ctx.pal_sz, (byte) 0);
    }

    private static void setup_tile(Dav1dTileState ts, Dav1dFrameContext f,
                                   byte[] data, int dataOff, int sz,
                                   int tile_row, int tile_col) {
        int col_sb_start = f.frame_hdr.tiling.col_start_sb[tile_col];
        int col_sb128_start = col_sb_start >> (f.seq_hdr.sb128 == 0 ? 1 : 0);
        int col_sb_end = f.frame_hdr.tiling.col_start_sb[tile_col + 1];
        int row_sb_start = f.frame_hdr.tiling.row_start_sb[tile_row];
        int row_sb_end = f.frame_hdr.tiling.row_start_sb[tile_row + 1];
        int sb_shift = f.sb_shift;

        Dav1dCdf.dav1d_cdf_thread_copy(ts.cdf, f.in_cdf);
        ts.last_qidx = f.frame_hdr.quant.yac;
        Arrays.fill(ts.last_delta_lf, (byte) 0);

        Dav1dMsac.dav1d_msac_init(ts.msac, data, dataOff, sz, f.frame_hdr.disable_cdf_update != 0);

        ts.tiling.row = tile_row;
        ts.tiling.col = tile_col;
        ts.tiling.col_start = col_sb_start << sb_shift;
        ts.tiling.col_end = imin(col_sb_end << sb_shift, f.bw);
        ts.tiling.row_start = row_sb_start << sb_shift;
        ts.tiling.row_end = imin(row_sb_end << sb_shift, f.bh);

        // Reference Restoration Unit (used for exp coding)
        int sb_idx, unit_idx;
        if (f.frame_hdr.width[0] != f.frame_hdr.width[1]) {
            sb_idx = (ts.tiling.row_start >> 5) * f.sr_sb128w;
            unit_idx = (ts.tiling.row_start & 16) >> 3;
        } else {
            sb_idx = (ts.tiling.row_start >> 5) * f.sb128w + col_sb128_start;
            unit_idx = ((ts.tiling.row_start & 16) >> 3) + ((ts.tiling.col_start & 16) >> 4);
        }
        for (int p = 0; p < 3; p++) {
            if (((f.lf.restore_planes >>> p) & 1) == 0) continue;

            if (f.frame_hdr.width[0] != f.frame_hdr.width[1]) {
                int ss_hor = (p != 0 && f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I444) ? 1 : 0;
                int d = f.frame_hdr.super_res.width_scale_denominator;
                int unit_size_log2 = f.frame_hdr.restoration.unit_size[p != 0 ? 1 : 0];
                int rnd = (8 << unit_size_log2) - 1, shift = unit_size_log2 + 3;
                int x = (((4 * ts.tiling.col_start * d) >> ss_hor) + rnd) >> shift;
                int px_x = x << (unit_size_log2 + ss_hor);
                int u_idx = unit_idx + ((px_x & 64) >> 6);
                int sb128x = px_x >> 7;
                if (sb128x >= f.sr_sb128w) continue;
                ts.lr_ref[p] = f.lf.lr_mask[sb_idx + sb128x].lr[p][u_idx];
            } else {
                ts.lr_ref[p] = f.lf.lr_mask[sb_idx].lr[p][unit_idx];
            }

            ts.lr_ref[p].filter_v[0] = 3;
            ts.lr_ref[p].filter_v[1] = -7;
            ts.lr_ref[p].filter_v[2] = 15;
            ts.lr_ref[p].filter_h[0] = 3;
            ts.lr_ref[p].filter_h[1] = -7;
            ts.lr_ref[p].filter_h[2] = 15;
            ts.lr_ref[p].sgr_weights[0] = -32;
            ts.lr_ref[p].sgr_weights[1] = 31;
        }
    }

    private static void read_restoration_info(Dav1dTaskContext t, Av1RestorationUnit lr,
                                              int p, int frame_type) {
        Dav1dTileState ts = t.ts;
        Av1RestorationUnit lr_ref = ts.lr_ref[p];

        if (frame_type == DAV1D_RESTORATION_SWITCHABLE) {
            int filter = Dav1dMsac.dav1d_msac_decode_symbol_adapt4(ts.msac, ts.cdf.m.restore_switchable, 2);
            lr.type = filter + (filter != 0 ? 1 : 0);
        } else {
            int type = Dav1dMsac.dav1d_msac_decode_bool_adapt(ts.msac,
                    frame_type == DAV1D_RESTORATION_WIENER
                            ? ts.cdf.m.restore_wiener : ts.cdf.m.restore_sgrproj);
            lr.type = type != 0 ? frame_type : DAV1D_RESTORATION_NONE;
        }

        if (lr.type == DAV1D_RESTORATION_WIENER) {
            lr.filter_v[0] = (byte) (p != 0 ? 0
                    : Dav1dMsac.dav1d_msac_decode_subexp(ts.msac, lr_ref.filter_v[0] + 5, 16, 1) - 5);
            lr.filter_v[1] = (byte) (Dav1dMsac.dav1d_msac_decode_subexp(ts.msac, lr_ref.filter_v[1] + 23, 32, 2) - 23);
            lr.filter_v[2] = (byte) (Dav1dMsac.dav1d_msac_decode_subexp(ts.msac, lr_ref.filter_v[2] + 17, 64, 3) - 17);

            lr.filter_h[0] = (byte) (p != 0 ? 0
                    : Dav1dMsac.dav1d_msac_decode_subexp(ts.msac, lr_ref.filter_h[0] + 5, 16, 1) - 5);
            lr.filter_h[1] = (byte) (Dav1dMsac.dav1d_msac_decode_subexp(ts.msac, lr_ref.filter_h[1] + 23, 32, 2) - 23);
            lr.filter_h[2] = (byte) (Dav1dMsac.dav1d_msac_decode_subexp(ts.msac, lr_ref.filter_h[2] + 17, 64, 3) - 17);

            System.arraycopy(lr_ref.sgr_weights, 0, lr.sgr_weights, 0, 2);
            ts.lr_ref[p] = lr;
        } else if (lr.type == DAV1D_RESTORATION_SGRPROJ) {
            int idx = Dav1dMsac.dav1d_msac_decode_bools(ts.msac, 4);
            int[] sgr_params = Dav1dTables.dav1d_sgr_params[idx];
            lr.type += idx;
            lr.sgr_weights[0] = (byte) (sgr_params[0] != 0
                    ? Dav1dMsac.dav1d_msac_decode_subexp(ts.msac, lr_ref.sgr_weights[0] + 96, 128, 4) - 96 : 0);
            lr.sgr_weights[1] = (byte) (sgr_params[1] != 0
                    ? Dav1dMsac.dav1d_msac_decode_subexp(ts.msac, lr_ref.sgr_weights[1] + 32, 128, 4) - 32 : 95);
            System.arraycopy(lr_ref.filter_v, 0, lr.filter_v, 0, 3);
            System.arraycopy(lr_ref.filter_h, 0, lr.filter_h, 0, 3);
            ts.lr_ref[p] = lr;
        }
    }

    private static boolean check_trailing_bits_after_symbol_coder(Dav1dMsac.MsacContext msac) {
        int n_bits = -(msac.cnt + 14);
        int n_bytes = (n_bits + 7) >> 3;
        int p = msac.buf_pos + n_bytes;
        int pattern = 128 >> ((n_bits - 1) & 7);
        if (p - 1 < 0 || p - 1 >= msac.buf.length) return true;
        if (((msac.buf[p - 1] & 0xFF) & (2 * pattern - 1)) != pattern)
            return true;
        for (; p < msac.buf_end; p++) {
            if (msac.buf[p] != 0)
                return true;
        }
        return false;
    }

    public static int dav1d_decode_tile_sbrow(Dav1dTaskContext t) {
        Dav1dFrameContext f = t.f;
        int root_bl = f.seq_hdr.sb128 != 0 ? BL_128X128 : BL_64X64;
        Dav1dTileState ts = t.ts;
        Dav1dContext c = f.c;
        int sb_step = f.sb_step;
        int tile_row = ts.tiling.row, tile_col = ts.tiling.col;
        int col_sb_start = f.frame_hdr.tiling.col_start_sb[tile_col];
        int col_sb128_start = col_sb_start >> (f.seq_hdr.sb128 == 0 ? 1 : 0);

        if (IS_INTER_OR_SWITCH(f.frame_hdr) || f.frame_hdr.allow_intrabc != 0) {
            Dav1dRefMvs.dav1d_refmvs_tile_sbrow_init(t.rt, f.rf, ts.tiling.col_start,
                    ts.tiling.col_end, ts.tiling.row_start, ts.tiling.row_end,
                    t.by >> f.sb_shift);
        }

        reset_context(t.l, IS_KEY_OR_INTRA(f.frame_hdr));
        Arrays.fill(t.pal_sz_uv[1], (byte) 0);

        int sb128y = t.by >> 5;
        int aIdx = col_sb128_start + tile_row * f.sb128w;
        t.a_off = aIdx;
        t.a = f.a[aIdx];
        t.lf_mask_idx = sb128y * f.sb128w + col_sb128_start;

        for (t.bx = ts.tiling.col_start; t.bx < ts.tiling.col_end; t.bx += sb_step) {
            Av1Filter lfMask = f.lf.mask[t.lf_mask_idx];
            t.cur_sb_cdef_filter = lfMask;
            if (root_bl == BL_128X128) {
                t.cur_sb_cdef_idx = 0;
                lfMask.cdef_idx[0] = -1;
                lfMask.cdef_idx[1] = -1;
                lfMask.cdef_idx[2] = -1;
                lfMask.cdef_idx[3] = -1;
            } else {
                t.cur_sb_cdef_idx = ((t.bx & 16) >> 4) + ((t.by & 16) >> 3);
                lfMask.cdef_idx[t.cur_sb_cdef_idx] = -1;
            }

            // Restoration filter
            for (int p = 0; p < 3; p++) {
                if (((f.lf.restore_planes >>> p) & 1) == 0) continue;

                int ss_ver = (p != 0 && f.cur.p.layout == DAV1D_PIXEL_LAYOUT_I420) ? 1 : 0;
                int ss_hor = (p != 0 && f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I444) ? 1 : 0;
                int unit_size_log2 = f.frame_hdr.restoration.unit_size[p != 0 ? 1 : 0];
                int y = (t.by * 4) >> ss_ver;
                int h = (f.cur.p.h + ss_ver) >> ss_ver;

                int unit_size = 1 << unit_size_log2;
                int mask = unit_size - 1;
                if ((y & mask) != 0) continue;
                int half_unit = unit_size >> 1;
                if (y != 0 && y + half_unit > h) continue;

                int frame_type = f.frame_hdr.restoration.type[p];

                if (f.frame_hdr.width[0] != f.frame_hdr.width[1]) {
                    int w = (f.sr_cur.p.p.w + ss_hor) >> ss_hor;
                    int n_units = imax(1, (w + half_unit) >> unit_size_log2);

                    int d = f.frame_hdr.super_res.width_scale_denominator;
                    int rnd = unit_size * 8 - 1, shift = unit_size_log2 + 3;
                    int x0 = (((4 * t.bx * d) >> ss_hor) + rnd) >> shift;
                    int x1 = (((4 * (t.bx + sb_step) * d) >> ss_hor) + rnd) >> shift;

                    for (int x = x0; x < imin(x1, n_units); x++) {
                        int px_x = x << (unit_size_log2 + ss_hor);
                        int sb_idx = (t.by >> 5) * f.sr_sb128w + (px_x >> 7);
                        int unit_idx = ((t.by & 16) >> 3) + ((px_x & 64) >> 6);
                        Av1RestorationUnit lr = f.lf.lr_mask[sb_idx].lr[p][unit_idx];
                        read_restoration_info(t, lr, p, frame_type);
                    }
                } else {
                    int x = (4 * t.bx) >> ss_hor;
                    if ((x & mask) != 0) continue;
                    int w = (f.cur.p.w + ss_hor) >> ss_hor;
                    if (x != 0 && x + half_unit > w) continue;
                    int sb_idx = (t.by >> 5) * f.sr_sb128w + (t.bx >> 5);
                    int unit_idx = ((t.by & 16) >> 3) + ((t.bx & 16) >> 4);
                    Av1RestorationUnit lr = f.lf.lr_mask[sb_idx].lr[p][unit_idx];
                    read_restoration_info(t, lr, p, frame_type);
                }
            }

            if (decode_sb(t, root_bl, Dav1dIntraEdge.dav1d_intra_edge_tree[root_bl]) != 0)
                return 1;

            if ((t.bx & 16) != 0 || f.seq_hdr.sb128 != 0) {
                aIdx++;
                t.a_off = aIdx;
                if (aIdx < f.a.length) t.a = f.a[aIdx];
                t.lf_mask_idx++;
            }
        }

        // backup pre-loopfilter pixels for intra prediction of the next sbrow
        Dav1dRecon.dav1d_backup_ipred_edge(t);

        // backup t.l.tx_lpf_y/uv at tile boundaries
        int align_h = (f.bh + 31) & ~31;
        System.arraycopy(t.l.tx_lpf_y, t.by & 16, f.lf.tx_lpf_right_edge[0], align_h * tile_col + t.by, sb_step);
        int ss_ver = f.cur.p.layout == DAV1D_PIXEL_LAYOUT_I420 ? 1 : 0;
        align_h >>= ss_ver;
        System.arraycopy(t.l.tx_lpf_uv, (t.by & 16) >> ss_ver,
                f.lf.tx_lpf_right_edge[1], align_h * tile_col + (t.by >> ss_ver), sb_step >> ss_ver);

        // error out on symbol decoder overread
        if (ts.msac.cnt <= -15) return 1;

        return (c.strict_std_compliance != 0 &&
                (t.by >> f.sb_shift) + 1 >= f.frame_hdr.tiling.row_start_sb[tile_row + 1] &&
                check_trailing_bits_after_symbol_coder(ts.msac)) ? 1 : 0;
    }

    public static int dav1d_decode_frame_init(Dav1dFrameContext f) {
        Dav1dContext c = f.c;
        if (f.sbh > f.lf.start_of_tile_row_sz) {
            f.lf.start_of_tile_row = new byte[f.sbh];
            f.lf.start_of_tile_row_sz = f.sbh;
        }
        int sby = 0;
        for (int tile_row = 0; tile_row < f.frame_hdr.tiling.rows; tile_row++) {
            f.lf.start_of_tile_row[sby++] = (byte) tile_row;
            while (sby < f.frame_hdr.tiling.row_start_sb[tile_row + 1])
                f.lf.start_of_tile_row[sby++] = 0;
        }

        int n_ts = f.frame_hdr.tiling.cols * f.frame_hdr.tiling.rows;
        if (n_ts != f.n_ts) {
            f.ts = new Dav1dTileState[n_ts];
            for (int i = 0; i < n_ts; i++) f.ts[i] = new Dav1dTileState();
            f.n_ts = n_ts;
        }

        int a_sz = f.sb128w * f.frame_hdr.tiling.rows;
        if (a_sz != f.a_sz) {
            f.a = new BlockContext[a_sz];
            for (int i = 0; i < a_sz; i++) f.a[i] = new BlockContext();
            f.a_sz = a_sz;
        }

        int num_sb128 = f.sb128w * f.sb128h;

        // cdef_line buffers: 2 rows per toggle per plane
        int y_stride = f.cur.stride[0], uv_stride = f.cur.stride[1];
        if (y_stride * 2 != f.lf.cdef_buf_plane_sz[0] || uv_stride * 2 != f.lf.cdef_buf_plane_sz[1]) {
            f.lf.cdef_line[0][0] = new short[y_stride * 2];
            f.lf.cdef_line[1][0] = new short[y_stride * 2];
            f.lf.cdef_line[0][1] = new short[uv_stride * 2];
            f.lf.cdef_line[0][2] = new short[uv_stride * 2];
            f.lf.cdef_line[1][1] = new short[uv_stride * 2];
            f.lf.cdef_line[1][2] = new short[uv_stride * 2];
            f.lf.cdef_buf_plane_sz[0] = y_stride * 2;
            f.lf.cdef_buf_plane_sz[1] = uv_stride * 2;
            f.lf.cdef_buf_sbh = f.sbh;
        }

        // lr_lpf_line buffers: 12 rows per plane for n_tc == 1
        int num_lines = 12;
        int sr_y_stride = f.sr_cur.p.stride[0], sr_uv_stride = f.sr_cur.p.stride[1];
        if (sr_y_stride * num_lines != f.lf.lr_buf_plane_sz[0] ||
            sr_uv_stride * num_lines != f.lf.lr_buf_plane_sz[1]) {
            f.lf.lr_lpf_line[0] = new short[sr_y_stride * num_lines];
            f.lf.lr_lpf_line[1] = new short[sr_uv_stride * num_lines];
            f.lf.lr_lpf_line[2] = new short[sr_uv_stride * num_lines];
            f.lf.lr_buf_plane_sz[0] = sr_y_stride * num_lines;
            f.lf.lr_buf_plane_sz[1] = sr_uv_stride * num_lines;
        }

        // loopfilter masks & levels
        if (num_sb128 != f.lf.mask_sz) {
            f.lf.mask = new Av1Filter[num_sb128];
            for (int i = 0; i < num_sb128; i++) f.lf.mask[i] = new Av1Filter();
            int level_len = num_sb128 * 32 * 32 * 2;
            f.lf.level[0] = new byte[level_len];
            f.lf.mask_sz = num_sb128;
        }
        int ss_ver = f.cur.p.layout == DAV1D_PIXEL_LAYOUT_I420 ? 1 : 0;
        int ss_hor = f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I444 ? 1 : 0;
        int level_uv_len = f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I400
                ? num_sb128 * 32 * 32 * 2 >> (ss_ver + ss_hor) : 0;
        if (f.lf.level[1] == null || level_uv_len != f.lf.level[1].length) {
            f.lf.level[1] = new byte[level_uv_len];
        }

        f.sr_sb128w = (f.sr_cur.p.p.w + 127) >> 7;
        int lr_mask_sz = f.sr_sb128w * f.sb128h;
        if (lr_mask_sz != f.lf.lr_mask_sz) {
            f.lf.lr_mask = new Av1Restoration[lr_mask_sz];
            for (int i = 0; i < lr_mask_sz; i++) f.lf.lr_mask[i] = new Av1Restoration();
            f.lf.lr_mask_sz = lr_mask_sz;
        }

        int cdef_planes = 0;
        if ((c.inloop_filters & Dav1dRecon.DAV1D_INLOOPFILTER_CDEF) != 0) {
            for (int i = 0; i < (1 << f.frame_hdr.cdef.n_bits); i++) {
                cdef_planes |= (f.frame_hdr.cdef.y_strength[i] != 0 ? 1 : 0) |
                               (f.frame_hdr.cdef.uv_strength[i] != 0 ? 2 : 0);
            }
        }
        f.lf.cdef_planes = cdef_planes;
        f.lf.restore_planes =
                ((f.frame_hdr.restoration.type[0] != DAV1D_RESTORATION_NONE ? 1 : 0) << 0) |
                ((f.frame_hdr.restoration.type[1] != DAV1D_RESTORATION_NONE ? 1 : 0) << 1) |
                ((f.frame_hdr.restoration.type[2] != DAV1D_RESTORATION_NONE ? 1 : 0) << 2);

        if (f.frame_hdr.loopfilter.sharpness != f.lf.last_sharpness) {
            Dav1dLfMask.dav1d_calc_eih(f.lf.lim_lut, f.frame_hdr.loopfilter.sharpness);
            f.lf.last_sharpness = f.frame_hdr.loopfilter.sharpness;
        }
        Dav1dLfMask.dav1d_calc_lf_values(f.lf.lvl, f.frame_hdr, new byte[4]);
        for (int i = 0; i < num_sb128; i++) f.lf.mask[i].clear();

        int ipred_edge_sz = f.sbh * f.sb128w;
        if (ipred_edge_sz != f.ipred_edge_sz) {
            int len = ipred_edge_sz * 128;
            f.ipred_edge[0] = new short[len];
            f.ipred_edge[1] = new short[len];
            f.ipred_edge[2] = new short[len];
            f.ipred_edge_sz = ipred_edge_sz;
        }

        int re_sz = f.sb128h * f.frame_hdr.tiling.cols;
        if (re_sz != f.lf.re_sz) {
            f.lf.tx_lpf_right_edge[0] = new byte[re_sz * 32];
            f.lf.tx_lpf_right_edge[1] = new byte[re_sz * 32];
            f.lf.re_sz = re_sz;
        }

        // init ref mvs
        if (IS_INTER_OR_SWITCH(f.frame_hdr) || f.frame_hdr.allow_intrabc != 0) {
            int ret = Dav1dRefMvs.dav1d_refmvs_init_frame(f.rf, f.seq_hdr, f.frame_hdr,
                    f.refpoc, f.mvs, f.refrefpoc, f.ref_mvs);
            if (ret < 0) return ret;
        }

        // setup dequant tables
        init_quant_tables(f.seq_hdr, f.frame_hdr, f.frame_hdr.quant.yac, f.dq);
        if (f.frame_hdr.quant.qm != 0) {
            for (int i = 0; i < N_RECT_TX_SIZES; i++) {
                f.qm[i][0] = Dav1dQm.dav1d_qm_tbl[f.frame_hdr.quant.qm_y][0][i];
                f.qm[i][1] = Dav1dQm.dav1d_qm_tbl[f.frame_hdr.quant.qm_u][1][i];
                f.qm[i][2] = Dav1dQm.dav1d_qm_tbl[f.frame_hdr.quant.qm_v][1][i];
            }
        } else {
            for (int i = 0; i < N_RECT_TX_SIZES; i++) {
                f.qm[i][0] = f.qm[i][1] = f.qm[i][2] = null;
            }
        }

        // setup jnt_comp weights
        if (f.frame_hdr.switchable_comp_refs != 0) {
            for (int i = 0; i < 7; i++) {
                int ref0poc = f.refp[i].p.frame_hdr.frame_offset;
                for (int j = i + 1; j < 7; j++) {
                    int ref1poc = f.refp[j].p.frame_hdr.frame_offset;
                    int d1 = imin(Math.abs(Dav1dEnv.get_poc_diff(f.seq_hdr.order_hint_n_bits, ref0poc,
                            f.cur.frame_hdr.frame_offset)), 31);
                    int d0 = imin(Math.abs(Dav1dEnv.get_poc_diff(f.seq_hdr.order_hint_n_bits, ref1poc,
                            f.cur.frame_hdr.frame_offset)), 31);
                    int order = d0 <= d1 ? 1 : 0;

                    int k;
                    for (k = 0; k < 3; k++) {
                        int c0 = QUANT_DIST_WEIGHT[k][order];
                        int c1 = QUANT_DIST_WEIGHT[k][order ^ 1];
                        int d0_c0 = d0 * c0;
                        int d1_c1 = d1 * c1;
                        if ((d0 > d1 && d0_c0 < d1_c1) || (d0 <= d1 && d0_c0 > d1_c1)) break;
                    }
                    f.jnt_weights[i][j] = QUANT_DIST_LOOKUP_TABLE[k][order];
                }
            }
        }

        Arrays.fill(f.lf.p_off, 0);
        Arrays.fill(f.lf.sr_p_off, 0);
        return 0;
    }

    private static int dav1d_decode_frame_init_cdf(Dav1dFrameContext f, boolean[] updateSet) {
        if (f.frame_hdr.refresh_context != 0)
            Dav1dCdf.dav1d_cdf_thread_copy(f.out_cdf.cdf, f.in_cdf);

        int tile_row = 0, tile_col = 0;
        updateSet[0] = false;
        for (int i = 0; i < f.n_tile_data; i++) {
            byte[] data = f.tile[i].data.data;
            int dataOff = f.tile[i].data.offset;
            int size = f.tile[i].data.sz;

            for (int j = f.tile[i].start; j <= f.tile[i].end; j++) {
                int tile_sz;
                if (j == f.tile[i].end) {
                    tile_sz = size;
                } else {
                    if (f.frame_hdr.tiling.n_bytes > size) return DAV1D_ERR_EINVAL;
                    tile_sz = 0;
                    for (int k = 0; k < f.frame_hdr.tiling.n_bytes; k++)
                        tile_sz |= (data[dataOff++] & 0xFF) << (k * 8);
                    tile_sz++;
                    size -= f.frame_hdr.tiling.n_bytes;
                    if (Integer.compareUnsigned(tile_sz, size) > 0) return DAV1D_ERR_EINVAL;
                }

                setup_tile(f.ts[j], f, data, dataOff, tile_sz, tile_row, tile_col++);

                if (tile_col == f.frame_hdr.tiling.cols) {
                    tile_col = 0;
                    tile_row++;
                }
                if (j == f.frame_hdr.tiling.update && f.frame_hdr.refresh_context != 0)
                    updateSet[0] = true;
                dataOff += tile_sz;
                size -= tile_sz;
            }
        }

        return 0;
    }

    private static int decode_tile_sbrow(Dav1dTaskContext t, int tile_row, int tile_col, int sby) {
        Dav1dFrameContext f = t.f;
        t.by = sby << f.sb_shift;
        t.ts = f.ts[tile_row * f.frame_hdr.tiling.cols + tile_col];
        return dav1d_decode_tile_sbrow(t);
    }

    private static void load_tmvs_sbrow(Dav1dFrameContext f, int sby) {
        if (f.frame_hdr.use_ref_frame_mvs == 0) return;
        int by = sby << f.sb_shift;
        Dav1dRefMvs.load_tmvs(f.rf, 0, f.bw >> 1, by >> 1, (by + f.sb_step) >> 1);
    }

    private static void save_tmvs_sbrow(Dav1dFrameContext f, Dav1dTaskContext t, int sby) {
        if (f.seq_hdr.ref_frame_mvs == 0 || f.frame_hdr.refresh_frame_flags == 0 ||
            !IS_INTER_OR_SWITCH(f.frame_hdr)) return;
        int by = sby << f.sb_shift;
        // set the rows of this sbrow, t didn't necessarily decode any tile of it
        Dav1dRefMvs.dav1d_refmvs_tile_sbrow_init(t.rt, f.rf, 0, f.bw, 0, f.bh, sby);
        Dav1dRefMvs.dav1d_refmvs_save_tmvs(t.rt, 0, f.bw >> 1, by >> 1, (by + f.sb_step) >> 1);
    }

    /** Runs a decoding step, the exception is passed to the thread waiting for the result. */
    private static boolean run_step(CompletableFuture<Integer> result, IntSupplier step) {
        try {
            int res = step.getAsInt();
            result.complete(res);
            return res == 0;
        } catch (Throwable e) {
            result.completeExceptionally(e);
            return false;
        }
    }

    /** @throws RuntimeException or Error, the same one as thrown by the step */
    private static int join_step(CompletableFuture<Integer> result) {
        try {
            return result.join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException r) throw r;
            if (e.getCause() instanceof Error r) throw r;
            throw e;
        }
    }

    private static ForkJoinTask<?> fork(Runnable r) {
        return ForkJoinPool.commonPool().submit(r);
    }

    /** Decodes a superblock row of all tile columns, using up to n_threads threads. */
    private static int decode_sbrow_threads(Dav1dFrameContext f, int tile_row, int sby, int n_threads) {
        Dav1dTaskContext[] tc = f.c.worker_tc;
        int cols = f.frame_hdr.tiling.cols;

        List<CompletableFuture<Integer>> results = new ArrayList<>(cols);
        for (int i = 0; i < cols; i++) results.add(new CompletableFuture<>());
        AtomicInteger next = new AtomicInteger();
        IntConsumer worker = n -> {
            for (int col; (col = next.getAndIncrement()) < cols; ) {
                int tile_col = col;
                run_step(results.get(col), () -> decode_tile_sbrow(tc[n], tile_row, tile_col, sby));
            }
        };

        List<ForkJoinTask<?>> tasks = new ArrayList<>();
        for (int i = 1; i < imin(cols, n_threads); i++) {
            int n = i;
            tasks.add(fork(() -> worker.accept(n)));
        }
        worker.accept(0);
        for (ForkJoinTask<?> task : tasks) task.quietlyJoin();

        for (CompletableFuture<Integer> result : results) {
            int res = join_step(result);
            if (res != 0) return res;
        }
        return 0;
    }

    /**
     * Decodes tiles by worker threads, while this thread applies the in-loop filters to the superblock rows
     * already decoded. That is possible because decoding never refers to the rows above in the current frame
     * (except the copy in ipred_edge), and filtering never refers to the rows below.
     * <p>
     * Tiles of intra frames are completely independent. Inter frames (and ones using intrabc) share
     * the motion vector buffers, so those are decoded superblock row by superblock row.
     */
    private static int decode_frame_main_threads(Dav1dFrameContext f, int n_threads) {
        Dav1dContext c = f.c;
        int cols = f.frame_hdr.tiling.cols, rows = f.frame_hdr.tiling.rows;
        boolean independent = IS_KEY_OR_INTRA(f.frame_hdr) && f.frame_hdr.allow_intrabc == 0;
        int n_tiles = cols * rows;
        int n_workers = imin(independent ? n_tiles : cols, n_threads - 1); // this thread is for filters

        if (c.worker_tc.length < n_workers) {
            int n = c.worker_tc.length;
            c.worker_tc = Arrays.copyOf(c.worker_tc, n_workers);
            for (; n < n_workers; n++) {
                c.worker_tc[n] = new Dav1dTaskContext();
                c.worker_tc[n].c = c;
            }
        }
        for (int i = 0; i < n_workers; i++) c.worker_tc[i].f = f;

        // [column (always 0 unless independent)][sby]
        int n_cols = independent ? cols : 1;
        List<List<CompletableFuture<Integer>>> results = new ArrayList<>(n_cols);
        for (int i = 0; i < n_cols; i++) {
            List<CompletableFuture<Integer>> l = new ArrayList<>(f.sbh);
            for (int sby = 0; sby < f.sbh; sby++) l.add(new CompletableFuture<>());
            results.add(l);
        }

        AtomicBoolean stop = new AtomicBoolean();
        List<ForkJoinTask<?>> tasks = new ArrayList<>(n_workers);
        if (independent) {
            AtomicInteger next = new AtomicInteger();
            for (int i = 0; i < n_workers; i++) {
                Dav1dTaskContext t = c.worker_tc[i];
                tasks.add(fork(() -> {
                    for (int tile; (tile = next.getAndIncrement()) < n_tiles; ) {
                        int tile_row = tile / cols, tile_col = tile % cols;
                        int end = imin(f.frame_hdr.tiling.row_start_sb[tile_row + 1], f.sbh);
                        for (int y = f.frame_hdr.tiling.row_start_sb[tile_row]; y < end; y++) {
                            int sby = y;
                            if (stop.get()) return;
                            if (!run_step(results.get(tile_col).get(sby),
                                    () -> decode_tile_sbrow(t, tile_row, tile_col, sby))) break;
                        }
                    }
                }));
            }
        } else {
            tasks.add(fork(() -> {
                for (int tile_row = 0; tile_row < rows; tile_row++) {
                    int row = tile_row;
                    int end = imin(f.frame_hdr.tiling.row_start_sb[tile_row + 1], f.sbh);
                    for (int y = f.frame_hdr.tiling.row_start_sb[tile_row]; y < end; y++) {
                        int sby = y;
                        if (stop.get()) return;
                        if (!run_step(results.get(0).get(sby), () -> {
                            load_tmvs_sbrow(f, sby);
                            int res = decode_sbrow_threads(f, row, sby, n_workers);
                            if (res == 0) save_tmvs_sbrow(f, c.worker_tc[0], sby);
                            return res;
                        })) return;
                    }
                }
            }));
        }

        try {
            for (int sby = 0; sby < f.sbh; sby++) {
                for (int i = 0; i < n_cols; i++) {
                    if (join_step(results.get(i).get(sby)) != 0) return DAV1D_ERR_EINVAL;
                }
                // loopfilter + cdef + restoration
                Dav1dRecon.dav1d_filter_sbrow(f, sby);
            }
        } finally {
            // the frame must not be touched any more after returning
            stop.set(true);
            for (ForkJoinTask<?> task : tasks) task.quietlyJoin();
        }
        return 0;
    }

    public static int dav1d_decode_frame_main(Dav1dFrameContext f) {
        Dav1dContext c = f.c;
        Dav1dTaskContext t = c.tc;
        t.f = f;

        boolean keyframe = IS_KEY_OR_INTRA(f.frame_hdr);
        for (int n = 0; n < f.sb128w * f.frame_hdr.tiling.rows; n++)
            reset_context(f.a[n], keyframe);

        int n_threads = imin(c.n_threads, ForkJoinPool.commonPool().getParallelism() + 1);
        if (n_threads > 1 && f.sbh > 2)
            return decode_frame_main_threads(f, n_threads);

        for (int tile_row = 0; tile_row < f.frame_hdr.tiling.rows; tile_row++) {
            int sbh_end = imin(f.frame_hdr.tiling.row_start_sb[tile_row + 1], f.sbh);
            for (int sby = f.frame_hdr.tiling.row_start_sb[tile_row]; sby < sbh_end; sby++) {
                load_tmvs_sbrow(f, sby);
                for (int tile_col = 0; tile_col < f.frame_hdr.tiling.cols; tile_col++) {
                    if (decode_tile_sbrow(t, tile_row, tile_col, sby) != 0) return DAV1D_ERR_EINVAL;
                }
                save_tmvs_sbrow(f, t, sby);

                // loopfilter + cdef + restoration
                Dav1dRecon.dav1d_filter_sbrow(f, sby);
            }
        }

        return 0;
    }

    public static void dav1d_decode_frame_exit(Dav1dFrameContext f, int retval) {
        for (int i = 0; i < 7; i++) {
            if (f.refp[i].p.frame_hdr != null)
                f.refp[i].unref();
            f.ref_mvs[i] = null;
        }
        f.cur.unref();
        f.sr_cur.unref();
        Dav1dCdf.dav1d_cdf_thread_unref(f.in_cdf);
        if (f.frame_hdr != null && f.frame_hdr.refresh_context != 0) {
            Dav1dCdf.dav1d_cdf_thread_unref(f.out_cdf);
        }
        f.cur_segmap = null;
        f.prev_segmap = null;
        f.mvs = null;
        f.seq_hdr = null;
        f.frame_hdr = null;

        for (int i = 0; i < f.n_tile_data; i++)
            f.tile[i].data.unref();
    }

    public static int dav1d_decode_frame(Dav1dFrameContext f) {
        boolean[] updateSet = new boolean[1];
        int res = dav1d_decode_frame_init(f);
        if (res == 0) res = dav1d_decode_frame_init_cdf(f, updateSet);
        if (res == 0) {
            res = dav1d_decode_frame_main(f);
            if (res == 0 && f.frame_hdr.refresh_context != 0 && updateSet[0]) {
                Dav1dCdf.dav1d_cdf_thread_update(f.frame_hdr, f.out_cdf.cdf,
                        f.ts[f.frame_hdr.tiling.update].cdf);
            }
        }
        dav1d_decode_frame_exit(f, res);
        f.n_tile_data = 0;
        return res;
    }

    private static int scale_fac(int ref_sz, int this_sz) {
        return ((ref_sz << 14) + (this_sz >> 1)) / this_sz;
    }

    private static int get_upscale_x0(int in_w, int out_w, int step) {
        int err = out_w * step - (in_w << 14);
        int x0 = (-((out_w - in_w) << 13) + (out_w >> 1)) / out_w + 128 - (err / 2);
        return x0 & 0x3fff;
    }

    private static int submitError(Dav1dContext c, Dav1dFrameContext f, int res) {
        Dav1dCdf.dav1d_cdf_thread_unref(f.in_cdf);
        if (f.frame_hdr != null && f.frame_hdr.refresh_context != 0)
            Dav1dCdf.dav1d_cdf_thread_unref(f.out_cdf);
        for (int i = 0; i < 7; i++) {
            if (f.refp[i].p.frame_hdr != null)
                f.refp[i].unref();
            f.ref_mvs[i] = null;
        }
        c.out.unref();
        f.cur.unref();
        f.sr_cur.unref();
        f.mvs = null;
        f.seq_hdr = null;
        f.frame_hdr = null;
        for (int i = 0; i < f.n_tile_data; i++)
            f.tile[i].data.unref();
        f.n_tile_data = 0;
        return res;
    }

    public static int dav1d_submit_frame(Dav1dContext c) {
        Dav1dFrameContext f = c.fc;

        f.seq_hdr = c.seq_hdr;
        f.frame_hdr = c.frame_hdr;
        c.frame_hdr = null;

        int bpc = 8 + 2 * f.seq_hdr.hbd;
        if (bpc != 8 && bpc != 10 && bpc != 12) {
            return submitError(c, f, DAV1D_ERR_ENOPROTOOPT);
        }

        int[] ref_coded_width = new int[7];
        if (IS_INTER_OR_SWITCH(f.frame_hdr)) {
            if (f.frame_hdr.primary_ref_frame != DAV1D_PRIMARY_REF_NONE) {
                int pri_ref = f.frame_hdr.refidx[f.frame_hdr.primary_ref_frame];
                if (c.refs[pri_ref].p.p.data[0] == null) {
                    return submitError(c, f, DAV1D_ERR_EINVAL);
                }
            }
            for (int i = 0; i < 7; i++) {
                int refidx = f.frame_hdr.refidx[i];
                Dav1dPicture rp = c.refs[refidx].p.p;
                if (rp.data[0] == null ||
                    f.frame_hdr.width[0] * 2 < rp.p.w ||
                    f.frame_hdr.height * 2 < rp.p.h ||
                    f.frame_hdr.width[0] > rp.p.w * 16 ||
                    f.frame_hdr.height > rp.p.h * 16 ||
                    f.seq_hdr.layout != rp.p.layout ||
                    bpc != rp.p.bpc) {
                    return submitError(c, f, DAV1D_ERR_EINVAL);
                }
                f.refp[i].copyFrom(c.refs[refidx].p);
                ref_coded_width[i] = rp.frame_hdr.width[0];
                if (f.frame_hdr.width[0] != rp.p.w || f.frame_hdr.height != rp.p.h) {
                    f.svc[i][0].scale = scale_fac(rp.p.w, f.frame_hdr.width[0]);
                    f.svc[i][1].scale = scale_fac(rp.p.h, f.frame_hdr.height);
                    f.svc[i][0].step = (f.svc[i][0].scale + 8) >> 4;
                    f.svc[i][1].step = (f.svc[i][1].scale + 8) >> 4;
                } else {
                    f.svc[i][0].scale = f.svc[i][1].scale = 0;
                }
                f.gmv_warp_allowed[i] = (byte) ((f.frame_hdr.gmv[i].type > DAV1D_WM_TYPE_TRANSLATION &&
                        f.frame_hdr.force_integer_mv == 0 &&
                        Dav1dWarpMv.dav1d_get_shear_params(f.frame_hdr.gmv[i]) == 0 &&
                        f.svc[i][0].scale == 0) ? 1 : 0);
            }
        }

        // setup entropy
        if (f.frame_hdr.primary_ref_frame == DAV1D_PRIMARY_REF_NONE) {
            Dav1dCdf.dav1d_cdf_thread_init_static(f.in_cdf, f.frame_hdr.quant.yac);
        } else {
            int pri_ref = f.frame_hdr.refidx[f.frame_hdr.primary_ref_frame];
            Dav1dCdf.dav1d_cdf_thread_ref(f.in_cdf, c.cdf[pri_ref]);
        }
        if (f.frame_hdr.refresh_context != 0) {
            f.out_cdf.cdf = new CdfContext();
            f.out_cdf.qcat = 0;
        }

        if (f.n_tile_data_alloc < c.n_tile_data) {
            f.tile = new Dav1dTileGroup[c.n_tile_data];
            for (int i = 0; i < c.n_tile_data; i++) f.tile[i] = new Dav1dTileGroup();
            f.n_tile_data_alloc = c.n_tile_data;
        }
        for (int i = 0; i < c.n_tile_data; i++) {
            f.tile[i].data.data = c.tile[i].data.data;
            f.tile[i].data.offset = c.tile[i].data.offset;
            f.tile[i].data.sz = c.tile[i].data.sz;
            f.tile[i].data.m.copyFrom(c.tile[i].data.m);
            f.tile[i].start = c.tile[i].start;
            f.tile[i].end = c.tile[i].end;
            c.tile[i].data.unref();
            c.tile[i].start = c.tile[i].end = 0;
        }
        f.n_tile_data = c.n_tile_data;
        c.n_tile_data = 0;

        // allocate frame
        int res = dav1d_thread_picture_alloc(c, f, bpc);
        if (res < 0) return submitError(c, f, res);

        if (f.frame_hdr.width[0] != f.frame_hdr.width[1]) {
            res = dav1d_picture_alloc_copy(f.cur, f.frame_hdr.width[0], f.sr_cur.p);
            if (res < 0) return submitError(c, f, res);
        } else {
            f.cur.copyFrom(f.sr_cur.p);
        }

        if (f.frame_hdr.width[0] != f.frame_hdr.width[1]) {
            f.resize_step[0] = scale_fac(f.cur.p.w, f.sr_cur.p.p.w);
            int ss_hor = f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I444 ? 1 : 0;
            int in_cw = (f.cur.p.w + ss_hor) >> ss_hor;
            int out_cw = (f.sr_cur.p.p.w + ss_hor) >> ss_hor;
            f.resize_step[1] = scale_fac(in_cw, out_cw);
            f.resize_start[0] = get_upscale_x0(f.cur.p.w, f.sr_cur.p.p.w, f.resize_step[0]);
            f.resize_start[1] = get_upscale_x0(in_cw, out_cw, f.resize_step[1]);
        }

        // move f.sr_cur into output queue
        if (f.frame_hdr.show_frame != 0 || c.output_invisible_frames != 0) {
            c.out.copyFrom(f.sr_cur);
        }

        f.w4 = (f.frame_hdr.width[0] + 3) >> 2;
        f.h4 = (f.frame_hdr.height + 3) >> 2;
        f.bw = ((f.frame_hdr.width[0] + 7) >> 3) << 1;
        f.bh = ((f.frame_hdr.height + 7) >> 3) << 1;
        f.sb128w = (f.bw + 31) >> 5;
        f.sb128h = (f.bh + 31) >> 5;
        f.sb_shift = 4 + f.seq_hdr.sb128;
        f.sb_step = 16 << f.seq_hdr.sb128;
        f.sbh = (f.bh + f.sb_step - 1) >> f.sb_shift;
        f.b4_stride = (f.bw + 31) & ~31;
        f.bitdepth_max = (1 << f.cur.p.bpc) - 1;

        // ref_mvs
        if (IS_INTER_OR_SWITCH(f.frame_hdr) || f.frame_hdr.allow_intrabc != 0) {
            int mvsLen = f.sb128h * 16 * (f.b4_stride >> 1);
            f.mvs = new RefMvsTemporalBlock[mvsLen];
            for (int i = 0; i < mvsLen; i++) f.mvs[i] = new RefMvsTemporalBlock();
            if (f.frame_hdr.allow_intrabc == 0) {
                for (int i = 0; i < 7; i++)
                    f.refpoc[i] = f.refp[i].p.frame_hdr.frame_offset;
            } else {
                Arrays.fill(f.refpoc, 0);
            }
            if (f.frame_hdr.use_ref_frame_mvs != 0) {
                for (int i = 0; i < 7; i++) {
                    int refidx = f.frame_hdr.refidx[i];
                    int ref_w = ((ref_coded_width[i] + 7) >> 3) << 1;
                    int ref_h = ((f.refp[i].p.p.h + 7) >> 3) << 1;
                    if (c.refs[refidx].refmvs != null && ref_w == f.bw && ref_h == f.bh) {
                        f.ref_mvs[i] = c.refs[refidx].refmvs;
                    } else {
                        f.ref_mvs[i] = null;
                    }
                    System.arraycopy(c.refs[refidx].refpoc, 0, f.refrefpoc[i], 0, 7);
                }
            } else {
                Arrays.fill(f.ref_mvs, null);
            }
        } else {
            f.mvs = null;
            Arrays.fill(f.ref_mvs, null);
        }

        // segmap
        if (f.frame_hdr.segmentation.enabled != 0) {
            f.prev_segmap = null;
            if (f.frame_hdr.segmentation.temporal != 0 || f.frame_hdr.segmentation.update_map == 0) {
                int pri_ref = f.frame_hdr.primary_ref_frame;
                int ref_w = ((ref_coded_width[pri_ref] + 7) >> 3) << 1;
                int ref_h = ((f.refp[pri_ref].p.p.h + 7) >> 3) << 1;
                if (ref_w == f.bw && ref_h == f.bh) {
                    f.prev_segmap = c.refs[f.frame_hdr.refidx[pri_ref]].segmap;
                }
            }
            if (f.frame_hdr.segmentation.update_map != 0) {
                f.cur_segmap = new byte[f.b4_stride * 32 * f.sb128h];
            } else
                f.cur_segmap = Objects.requireNonNullElseGet(f.prev_segmap, () -> new byte[f.b4_stride * 32 * f.sb128h]);
        } else {
            f.cur_segmap = null;
            f.prev_segmap = null;
        }

        // update references
        int refresh_frame_flags = f.frame_hdr.refresh_frame_flags;
        for (int i = 0; i < 8; i++) {
            if ((refresh_frame_flags & (1 << i)) != 0) {
                if (c.refs[i].p.p.frame_hdr != null)
                    c.refs[i].p.unref();
                c.refs[i].p.copyFrom(f.sr_cur);

                Dav1dCdf.dav1d_cdf_thread_unref(c.cdf[i]);
                if (f.frame_hdr.refresh_context != 0) {
                    Dav1dCdf.dav1d_cdf_thread_ref(c.cdf[i], f.out_cdf);
                } else {
                    Dav1dCdf.dav1d_cdf_thread_ref(c.cdf[i], f.in_cdf);
                }

                c.refs[i].segmap = f.cur_segmap;
                c.refs[i].refmvs = f.frame_hdr.allow_intrabc == 0 ? f.mvs : null;
                System.arraycopy(f.refpoc, 0, c.refs[i].refpoc, 0, 7);
            }
        }

        if ((res = dav1d_decode_frame(f)) < 0) {
            c.out.unref();
            for (int i = 0; i < 8; i++) {
                if ((refresh_frame_flags & (1 << i)) != 0) {
                    if (c.refs[i].p.p.frame_hdr != null)
                        c.refs[i].p.unref();
                    Dav1dCdf.dav1d_cdf_thread_unref(c.cdf[i]);
                    c.refs[i].segmap = null;
                    c.refs[i].refmvs = null;
                }
            }
            return submitError(c, f, res);
        }

        return 0;
    }

    // ---- Public Decoder API (lib.c) ----

    public static void dav1d_default_settings(Dav1dSettings s) {
        s.n_threads = 1;
        s.max_frame_delay = 1;
        s.apply_grain = 0;
        s.operating_point = 0;
        s.all_layers = 1;
        s.frame_size_limit = 0;
        s.strict_std_compliance = 0;
        s.output_invisible_frames = 0;
        s.inloop_filters = 15; // DAV1D_INLOOPFILTER_ALL
        s.decode_frame_type = 0; // DAV1D_DECODEFRAMETYPE_ALL
    }

    public static Dav1dContext dav1d_open(Dav1dSettings s) {
        if (s == null) {
            s = new Dav1dSettings();
            dav1d_default_settings(s);
        }
        if (s.operating_point < 0 || s.operating_point > 31)
            return null;

        Dav1dContext c = new Dav1dContext();
        c.n_threads = imax(1, s.n_threads);
        c.apply_grain = s.apply_grain;
        c.operating_point = s.operating_point;
        c.all_layers = s.all_layers;
        c.frame_size_limit = s.frame_size_limit;
        c.strict_std_compliance = s.strict_std_compliance;
        c.output_invisible_frames = s.output_invisible_frames;
        c.inloop_filters = s.inloop_filters;
        c.decode_frame_type = s.decode_frame_type;

        c.fc = new Dav1dFrameContext();
        c.fc.c = c;
        c.fc.lf.last_sharpness = -1;

        c.tc = new Dav1dTaskContext();
        c.tc.c = c;
        c.tc.f = c.fc;

        return c;
    }

    private static void update_event_flags(Dav1dContext c, Dav1dPicture p) {
        Dav1dSequenceHeader prev = c.out_seq_hdr;
        if (p.seq_hdr == prev) return;
        if (!p.seq_hdr.equalsNonOperatingParamInfo(prev))
            c.event_flags |= DAV1D_EVENT_FLAG_NEW_SEQUENCE;
        else if (!p.seq_hdr.equalsOperatingParamInfo(prev))
            c.event_flags |= DAV1D_EVENT_FLAG_NEW_OP_PARAMS_INFO;
        c.out_seq_hdr = p.seq_hdr;
    }

    private static boolean cache_complete(Dav1dContext c) {
        // Invisible pictures don't replace the cached picture, and are output
        // before it unless the operating parameters have changed in between.
        return c.cache.p.data[0] != null &&
               (c.out.p.data[0] == null || c.out.temporal_unit != c.cache.temporal_unit ||
                (!c.out.visible && c.out.p.seq_hdr != c.cache.p.seq_hdr));
    }

    private static int output_image(Dav1dContext c, Dav1dPicture out) {
        Dav1dThreadPicture in = cache_complete(c) ? c.cache : c.out;
        out.copyFrom(in.p);
        in.unref();
        update_event_flags(c, out);
        return 0;
    }

    private static boolean output_picture_ready(Dav1dContext c, boolean drain) {
        if (c.cached_error != 0) return true;
        if (c.out.p.data[0] == null)
            return drain && c.cache.p.data[0] != null;
        if (c.all_layers != 0 || !c.out.visible || cache_complete(c))
            return true;

        c.cache.unref();
        if (c.out.highest_layer)
            return true;

        // wait for a higher spatial layer of the same temporal unit
        c.cache.copyFrom(c.out);
        c.out.unref();
        return false;
    }

    private static int gen_picture(Dav1dContext c) {
        Dav1dData in = c.in;
        if (output_picture_ready(c, false))
            return 0;

        while (in.sz > 0) {
            int res = Dav1dObu.dav1d_parse_obus(c, in, Dav1dDecode::dav1d_submit_frame);
            if (res < 0) {
                c.error_props.copyFrom(in.m);
                in.unref();
                return res;
            }
            in.sz -= res;
            in.offset += res;
            if (in.sz == 0) in.unref();
            if (output_picture_ready(c, false))
                break;
        }
        return 0;
    }

    public static int dav1d_send_data(Dav1dContext c, Dav1dData in) {
        if (c == null || in == null) return DAV1D_ERR_EINVAL;
        if (in.data != null) {
            if (in.sz <= 0) return DAV1D_ERR_EINVAL;
            c.drain = 0;
        }
        if (c.in.data != null)
            return DAV1D_ERR_EAGAIN;
        c.in.data = in.data;
        c.in.offset = in.offset;
        c.in.sz = in.sz;
        c.in.m.copyFrom(in.m);

        int res = gen_picture(c);
        if (res == 0)
            in.unref();
        return res;
    }

    public static int dav1d_get_picture(Dav1dContext c, Dav1dPicture out) {
        if (c == null || out == null) return DAV1D_ERR_EINVAL;
        boolean drain = c.drain != 0;
        c.drain = 1;

        int res = gen_picture(c);
        if (res < 0) return res;

        if (c.cached_error != 0) {
            int err = c.cached_error;
            c.cached_error = 0;
            c.error_props.copyFrom(c.cached_error_props);
            return err;
        }

        if (output_picture_ready(c, drain))
            return output_image(c, out);

        return DAV1D_ERR_EAGAIN;
    }

    public static void dav1d_flush(Dav1dContext c) {
        if (c == null) return;
        c.in.unref();
        if (c.out.p.frame_hdr != null)
            c.out.unref();
        if (c.cache.p.frame_hdr != null)
            c.cache.unref();

        c.drain = 0;
        c.cached_error = 0;
        c.tu_delimiter = false;

        for (int i = 0; i < 8; i++) {
            if (c.refs[i].p.p.frame_hdr != null)
                c.refs[i].p.unref();
            c.refs[i].segmap = null;
            c.refs[i].refmvs = null;
            Dav1dCdf.dav1d_cdf_thread_unref(c.cdf[i]);
        }
        Dav1dObu.dav1d_reset_frame(c);
        c.seq_hdr = null;
        c.out_seq_hdr = null;
        c.mastering_display = null;
        c.content_light = null;
        c.itut_t35 = null;
        c.n_itut_t35 = 0;
    }

    public static void dav1d_close(Dav1dContext c) {
        if (c == null) return;
        dav1d_flush(c);
        c.tile = new Dav1dTileGroup[0];
        c.n_tile_data_alloc = 0;
        c.fc = null;
        c.tc = null;
        c.worker_tc = new Dav1dTaskContext[0];
    }
}
