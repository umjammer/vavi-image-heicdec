/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec.dav1d;

import java.util.Arrays;

import static vavi.image.heicdec.dav1d.Dav1dHeaders.*;


/**
 * Dav1dLfMask — Port of dav1d lf_mask.h and lf_mask.c.
 */
public final class Dav1dLfMask {

    private Dav1dLfMask() {}

    private static void decomp_tx(byte[][][][] txa, int yBase, int xBase,
                                  int from, int depth, int y_off, int x_off,
                                  int[] tx_masks) {
        TxfmInfo t_dim = Dav1dTables.dav1d_txfm_dimensions[from];
        int is_split = (from == TX_4X4 || depth > 1) ? 0
                : ((tx_masks[depth] >>> (y_off * 4 + x_off)) & 1);

        if (is_split != 0) {
            int sub = t_dim.sub();
            int htw4 = t_dim.w() >> 1;
            int hth4 = t_dim.h() >> 1;

            decomp_tx(txa, yBase, xBase, sub, depth + 1, y_off * 2, x_off * 2, tx_masks);
            if (t_dim.w() >= t_dim.h()) {
                decomp_tx(txa, yBase, xBase + htw4, sub, depth + 1, y_off * 2, x_off * 2 + 1, tx_masks);
            }
            if (t_dim.h() >= t_dim.w()) {
                decomp_tx(txa, yBase + hth4, xBase, sub, depth + 1, y_off * 2 + 1, x_off * 2, tx_masks);
                if (t_dim.w() >= t_dim.h()) {
                    decomp_tx(txa, yBase + hth4, xBase + htw4, sub, depth + 1, y_off * 2 + 1, x_off * 2 + 1, tx_masks);
                }
            }
        } else {
            byte lw = (byte) imin(2, t_dim.lw());
            byte lh = (byte) imin(2, t_dim.lh());
            for (int y = 0; y < t_dim.h(); y++) {
                Arrays.fill(txa[0][0][yBase + y], xBase, xBase + t_dim.w(), lw);
                Arrays.fill(txa[1][0][yBase + y], xBase, xBase + t_dim.w(), lh);
                txa[0][1][yBase + y][xBase] = (byte) t_dim.w();
            }
            Arrays.fill(txa[1][1][yBase], xBase, xBase + t_dim.w(), (byte) t_dim.h());
        }
    }

    private static void mask_edges_inter(byte[][][][] txa, short[][][][] masks, int by4, int bx4,
                                         int w4, int h4, int skip,
                                         int max_tx, int[] tx_masks,
                                         byte[] a, int aOff, byte[] l, int lOff) {
        TxfmInfo t_dim = Dav1dTables.dav1d_txfm_dimensions[max_tx];
        for (int y_off = 0, y = 0; y < h4; y += t_dim.h(), y_off++) {
            for (int x_off = 0, x = 0; x < w4; x += t_dim.w(), x_off++) {
                decomp_tx(txa, y, x, max_tx, 0, y_off, x_off, tx_masks);
            }
        }

        // left block edge
        int mask = 1 << by4;
        for (int y = 0; y < h4; y++, mask <<= 1) {
            int sidx = (mask & 0xFFFF0000) != 0 ? 1 : 0;
            int smask = mask >>> (sidx << 4);
            masks[0][bx4][imin(txa[0][0][y][0] & 0xFF, l[lOff + y] & 0xFF)][sidx] |= (short) smask;
        }

        // top block edge
        mask = 1 << bx4;
        for (int x = 0; x < w4; x++, mask <<= 1) {
            int sidx = (mask & 0xFFFF0000) != 0 ? 1 : 0;
            int smask = mask >>> (sidx << 4);
            masks[1][by4][imin(txa[1][0][0][x] & 0xFF, a[aOff + x] & 0xFF)][sidx] |= (short) smask;
        }

        if (skip == 0) {
            // inner (tx) left|right edges
            mask = 1 << by4;
            for (int y = 0; y < h4; y++, mask <<= 1) {
                int sidx = (mask & 0xFFFF0000) != 0 ? 1 : 0;
                int smask = mask >>> (sidx << 4);
                int ltx = txa[0][0][y][0] & 0xFF;
                int step = txa[0][1][y][0] & 0xFF;
                for (int x = step; x < w4; x += step) {
                    int rtx = txa[0][0][y][x] & 0xFF;
                    masks[0][bx4 + x][imin(rtx, ltx)][sidx] |= (short) smask;
                    ltx = rtx;
                    step = txa[0][1][y][x] & 0xFF;
                }
            }

            // inner (tx) top/bottom edges
            mask = 1 << bx4;
            for (int x = 0; x < w4; x++, mask <<= 1) {
                int sidx = (mask & 0xFFFF0000) != 0 ? 1 : 0;
                int smask = mask >>> (sidx << 4);
                int ttx = txa[1][0][0][x] & 0xFF;
                int step = txa[1][1][0][x] & 0xFF;
                for (int y = step; y < h4; y += step) {
                    int btx = txa[1][0][y][x] & 0xFF;
                    masks[1][by4 + y][imin(ttx, btx)][sidx] |= (short) smask;
                    ttx = btx;
                    step = txa[1][1][y][x] & 0xFF;
                }
            }
        }

        for (int y = 0; y < h4; y++) {
            l[lOff + y] = txa[0][0][y][w4 - 1];
        }
        System.arraycopy(txa[1][0][h4 - 1], 0, a, aOff, w4);
    }

    private static void mask_edges_intra(short[][][][] masks, int by4, int bx4,
                                         int w4, int h4, int tx,
                                         byte[] a, int aOff, byte[] l, int lOff) {
        TxfmInfo t_dim = Dav1dTables.dav1d_txfm_dimensions[tx];
        int twl4c = imin(2, t_dim.lw());
        int thl4c = imin(2, t_dim.lh());

        // left block edge
        int mask = 1 << by4;
        for (int y = 0; y < h4; y++, mask <<= 1) {
            int sidx = (mask & 0xFFFF0000) != 0 ? 1 : 0;
            int smask = mask >>> (sidx << 4);
            masks[0][bx4][imin(twl4c, l[lOff + y] & 0xFF)][sidx] |= (short) smask;
        }

        // top block edge
        mask = 1 << bx4;
        for (int x = 0; x < w4; x++, mask <<= 1) {
            int sidx = (mask & 0xFFFF0000) != 0 ? 1 : 0;
            int smask = mask >>> (sidx << 4);
            masks[1][by4][imin(thl4c, a[aOff + x] & 0xFF)][sidx] |= (short) smask;
        }

        // inner (tx) left|right edges
        int hstep = t_dim.w();
        long t = 1L << by4;
        int inner = (int) ((t << h4) - t);
        int inner1 = inner & 0xFFFF;
        int inner2 = inner >>> 16;
        for (int x = hstep; x < w4; x += hstep) {
            if (inner1 != 0) masks[0][bx4 + x][twl4c][0] |= (short) inner1;
            if (inner2 != 0) masks[0][bx4 + x][twl4c][1] |= (short) inner2;
        }

        // inner (tx) top/bottom edges
        int vstep = t_dim.h();
        t = 1L << bx4;
        inner = (int) ((t << w4) - t);
        inner1 = inner & 0xFFFF;
        inner2 = inner >>> 16;
        for (int y = vstep; y < h4; y += vstep) {
            if (inner1 != 0) masks[1][by4 + y][thl4c][0] |= (short) inner1;
            if (inner2 != 0) masks[1][by4 + y][thl4c][1] |= (short) inner2;
        }

        Arrays.fill(a, aOff, aOff + w4, (byte) thl4c);
        Arrays.fill(l, lOff, lOff + h4, (byte) twl4c);
    }

    private static void mask_edges_chroma(short[][][][] masks, int cby4, int cbx4,
                                          int cw4, int ch4, int skip_inter,
                                          int tx, byte[] a, int aOff, byte[] l, int lOff,
                                          int ss_hor, int ss_ver) {
        TxfmInfo t_dim = Dav1dTables.dav1d_txfm_dimensions[tx];
        int twl4c = t_dim.lw() != 0 ? 1 : 0;
        int thl4c = t_dim.lh() != 0 ? 1 : 0;
        int vbits = 4 - ss_ver, hbits = 4 - ss_hor;
        int vmask = 16 >> ss_ver, hmask = 16 >> ss_hor;
        int vmax = 1 << vmask, hmax = 1 << hmask;

        // left block edge
        int mask = 1 << cby4;
        for (int y = 0; y < ch4; y++, mask <<= 1) {
            int sidx = Integer.compareUnsigned(mask, vmax) >= 0 ? 1 : 0;
            int smask = mask >>> (sidx << vbits);
            masks[0][cbx4][imin(twl4c, l[lOff + y] & 0xFF)][sidx] |= (short) smask;
        }

        // top block edge
        mask = 1 << cbx4;
        for (int x = 0; x < cw4; x++, mask <<= 1) {
            int sidx = Integer.compareUnsigned(mask, hmax) >= 0 ? 1 : 0;
            int smask = mask >>> (sidx << hbits);
            masks[1][cby4][imin(thl4c, a[aOff + x] & 0xFF)][sidx] |= (short) smask;
        }

        if (skip_inter == 0) {
            int hstep = t_dim.w();
            long t = 1L << cby4;
            int inner = (int) ((t << ch4) - t);
            int inner1 = inner & ((1 << vmask) - 1);
            int inner2 = inner >>> vmask;
            for (int x = hstep; x < cw4; x += hstep) {
                if (inner1 != 0) masks[0][cbx4 + x][twl4c][0] |= (short) inner1;
                if (inner2 != 0) masks[0][cbx4 + x][twl4c][1] |= (short) inner2;
            }

            int vstep = t_dim.h();
            t = 1L << cbx4;
            inner = (int) ((t << cw4) - t);
            inner1 = inner & ((1 << hmask) - 1);
            inner2 = inner >>> hmask;
            for (int y = vstep; y < ch4; y += vstep) {
                if (inner1 != 0) masks[1][cby4 + y][thl4c][0] |= (short) inner1;
                if (inner2 != 0) masks[1][cby4 + y][thl4c][1] |= (short) inner2;
            }
        }

        Arrays.fill(a, aOff, aOff + cw4, (byte) thl4c);
        Arrays.fill(l, lOff, lOff + ch4, (byte) twl4c);
    }

    public static void fill_levelcache_block(byte[] level_cache, int off, int b_stride,
                                             int bw, int bh, int v0, int v1) {
        byte b0 = (byte) v0;
        byte b1 = (byte) v1;
        for (int y = 0; y < bh; y++) {
            int row = off + y * b_stride * 2;
            for (int x = 0; x < bw; x++) {
                level_cache[row + x * 2] = b0;
                level_cache[row + x * 2 + 1] = b1;
            }
        }
    }

    public static void dav1d_create_lf_mask_intra(Av1Filter lflvl, byte[][] level_cache, int b4_stride,
                                                  int[][][] filter_level, int refIdx, int isGmv,
                                                  int bx, int by, int iw, int ih, int bs,
                                                  int ytx, int uvtx, int layout,
                                                  byte[] ay, int ayOff, byte[] ly, int lyOff,
                                                  byte[] auv, int auvOff, byte[] luv, int luvOff) {
        int[] b_dim = Dav1dTables.dav1d_block_dimensions[bs];
        int bw4 = imin(iw - bx, b_dim[0]);
        int bh4 = imin(ih - by, b_dim[1]);
        int bx4 = bx & 31;
        int by4 = by & 31;

        if (bw4 > 0 && bh4 > 0) {
            fill_levelcache_block(level_cache[0], (by * b4_stride + bx) * 2, b4_stride, bw4, bh4,
                    filter_level[0][refIdx][isGmv], filter_level[1][refIdx][isGmv]);
            mask_edges_intra(lflvl.filter_y, by4, bx4, bw4, bh4, ytx, ay, ayOff, ly, lyOff);
        }

        if (auv == null) return;

        int ss_ver = layout == DAV1D_PIXEL_LAYOUT_I420 ? 1 : 0;
        int ss_hor = layout != DAV1D_PIXEL_LAYOUT_I444 ? 1 : 0;
        int cbw4 = imin(((iw + ss_hor) >> ss_hor) - (bx >> ss_hor), (b_dim[0] + ss_hor) >> ss_hor);
        int cbh4 = imin(((ih + ss_ver) >> ss_ver) - (by >> ss_ver), (b_dim[1] + ss_ver) >> ss_ver);
        if (cbw4 <= 0 || cbh4 <= 0) return;

        int cbx4 = bx4 >> ss_hor;
        int cby4 = by4 >> ss_ver;
        int uv_b4_stride = b4_stride >> ss_hor;
        fill_levelcache_block(level_cache[1], ((by >> ss_ver) * uv_b4_stride + (bx >> ss_hor)) * 2, uv_b4_stride, cbw4, cbh4,
                filter_level[2][refIdx][isGmv], filter_level[3][refIdx][isGmv]);
        mask_edges_chroma(lflvl.filter_uv, cby4, cbx4, cbw4, cbh4, 0, uvtx, auv, auvOff, luv, luvOff, ss_hor, ss_ver);
    }

    public static void dav1d_create_lf_mask_inter(byte[][][][] txa, Av1Filter lflvl, byte[][] level_cache, int b4_stride,
                                                  int[][][] filter_level, int refIdx, int isGmv,
                                                  int bx, int by, int iw, int ih, int skip, int bs,
                                                  int max_ytx, int[] tx_masks, int uvtx, int layout,
                                                  byte[] ay, int ayOff, byte[] ly, int lyOff,
                                                  byte[] auv, int auvOff, byte[] luv, int luvOff) {
        int[] b_dim = Dav1dTables.dav1d_block_dimensions[bs];
        int bw4 = imin(iw - bx, b_dim[0]);
        int bh4 = imin(ih - by, b_dim[1]);
        int bx4 = bx & 31;
        int by4 = by & 31;

        if (bw4 > 0 && bh4 > 0) {
            fill_levelcache_block(level_cache[0], (by * b4_stride + bx) * 2, b4_stride, bw4, bh4,
                    filter_level[0][refIdx][isGmv], filter_level[1][refIdx][isGmv]);
            mask_edges_inter(txa, lflvl.filter_y, by4, bx4, bw4, bh4, skip, max_ytx, tx_masks, ay, ayOff, ly, lyOff);
        }

        if (auv == null) return;

        int ss_ver = layout == DAV1D_PIXEL_LAYOUT_I420 ? 1 : 0;
        int ss_hor = layout != DAV1D_PIXEL_LAYOUT_I444 ? 1 : 0;
        int cbw4 = imin(((iw + ss_hor) >> ss_hor) - (bx >> ss_hor), (b_dim[0] + ss_hor) >> ss_hor);
        int cbh4 = imin(((ih + ss_ver) >> ss_ver) - (by >> ss_ver), (b_dim[1] + ss_ver) >> ss_ver);
        if (cbw4 <= 0 || cbh4 <= 0) return;

        int cbx4 = bx4 >> ss_hor;
        int cby4 = by4 >> ss_ver;
        int uv_b4_stride = b4_stride >> ss_hor;
        fill_levelcache_block(level_cache[1], ((by >> ss_ver) * uv_b4_stride + (bx >> ss_hor)) * 2, uv_b4_stride, cbw4, cbh4,
                filter_level[2][refIdx][isGmv], filter_level[3][refIdx][isGmv]);
        mask_edges_chroma(lflvl.filter_uv, cby4, cbx4, cbw4, cbh4, skip, uvtx, auv, auvOff, luv, luvOff, ss_hor, ss_ver);
    }

    public static void dav1d_calc_eih(Av1FilterLUT lim_lut, int filter_sharpness) {
        int sharp = filter_sharpness;
        for (int level = 0; level < 64; level++) {
            int limit = level;
            if (sharp > 0) {
                limit >>= (sharp + 3) >> 2;
                limit = imin(limit, 9 - sharp);
            }
            limit = imax(limit, 1);
            lim_lut.i[level] = limit;
            lim_lut.e[level] = 2 * (level + 2) + limit;
        }
        lim_lut.sharp[0] = (sharp + 3) >> 2;
        lim_lut.sharp[1] = sharp != 0 ? 9 - sharp : 0xff;
    }

    private static void calc_lf_value(int[][] lflvl_values, int base_lvl, int lf_delta, int seg_delta,
                                      Dav1dLoopfilterModeRefDeltas mr_delta) {
        int base = iclip(iclip(base_lvl + lf_delta, 0, 63) + seg_delta, 0, 63);
        if (mr_delta == null) {
            for (int r = 0; r < 8; r++) {
                lflvl_values[r][0] = base;
                lflvl_values[r][1] = base;
            }
        } else {
            int sh = base >= 32 ? 1 : 0;
            lflvl_values[0][0] = lflvl_values[0][1] =
                    iclip(base + (mr_delta.ref_delta[0] * (1 << sh)), 0, 63);
            for (int r = 1; r < 8; r++) {
                for (int m = 0; m < 2; m++) {
                    int delta = mr_delta.mode_delta[m] + mr_delta.ref_delta[r];
                    lflvl_values[r][m] = iclip(base + (delta * (1 << sh)), 0, 63);
                }
            }
        }
    }

    private static void calc_lf_value_chroma(int[][] lflvl_values, int base_lvl, int lf_delta, int seg_delta,
                                             Dav1dLoopfilterModeRefDeltas mr_delta) {
        if (base_lvl == 0) {
            for (int r = 0; r < 8; r++) {
                lflvl_values[r][0] = 0;
                lflvl_values[r][1] = 0;
            }
        } else {
            calc_lf_value(lflvl_values, base_lvl, lf_delta, seg_delta, mr_delta);
        }
    }

    public static void dav1d_calc_lf_values(int[][][][] lflvl_values, Dav1dFrameHeader hdr, byte[] lf_delta) {
        int n_seg = hdr.segmentation.enabled != 0 ? 8 : 1;
        if (hdr.loopfilter.level_y[0] == 0 && hdr.loopfilter.level_y[1] == 0) {
            for (int s = 0; s < n_seg; s++)
                for (int d = 0; d < 4; d++)
                    for (int r = 0; r < 8; r++)
                        lflvl_values[s][d][r][0] = lflvl_values[s][d][r][1] = 0;
            return;
        }
        Dav1dLoopfilterModeRefDeltas mr_deltas = hdr.loopfilter.mode_ref_delta_enabled != 0
                ? hdr.loopfilter.mode_ref_deltas : null;
        for (int s = 0; s < n_seg; s++) {
            Dav1dSegmentationData segd = hdr.segmentation.enabled != 0 ? hdr.segmentation.seg_data.d[s] : null;
            calc_lf_value(lflvl_values[s][0], hdr.loopfilter.level_y[0], lf_delta[0],
                    segd != null ? segd.delta_lf_y_v : 0, mr_deltas);
            calc_lf_value(lflvl_values[s][1], hdr.loopfilter.level_y[1],
                    lf_delta[hdr.delta.lf_multi != 0 ? 1 : 0],
                    segd != null ? segd.delta_lf_y_h : 0, mr_deltas);
            calc_lf_value_chroma(lflvl_values[s][2], hdr.loopfilter.level_u,
                    lf_delta[hdr.delta.lf_multi != 0 ? 2 : 0],
                    segd != null ? segd.delta_lf_u : 0, mr_deltas);
            calc_lf_value_chroma(lflvl_values[s][3], hdr.loopfilter.level_v,
                    lf_delta[hdr.delta.lf_multi != 0 ? 3 : 0],
                    segd != null ? segd.delta_lf_v : 0, mr_deltas);
        }
    }
}
