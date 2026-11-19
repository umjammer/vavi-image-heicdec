/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec.dav1d;

import static vavi.image.heicdec.dav1d.Dav1dHeaders.*;


/**
 * Dav1dFilterApply — Port of dav1d lf_apply_tmpl.c, cdef_apply_tmpl.c, and lr_apply_tmpl.c
 * (single-threaded n_tc == 1 path).
 */
public final class Dav1dFilterApply {

    private Dav1dFilterApply() {}

    // ---- lf_apply_tmpl.c ----

    private static void backup_lpf(Dav1dFrameContext f,
                                   short[] dst, int dstOff, int dst_stride,
                                   short[] src, int srcOff, int src_stride,
                                   int ss_ver, int sb128,
                                   int row, int row_h, int src_w,
                                   int h, int ss_hor, boolean lr_backup) {
        int cdef_backup = lr_backup ? 0 : 1;
        int dst_w = f.frame_hdr.super_res.enabled != 0
                ? (f.frame_hdr.width[1] + ss_hor) >> ss_hor : src_w;

        int stripe_h = ((64 << (cdef_backup & sb128)) - 8 * (row == 0 ? 1 : 0)) >> ss_ver;
        srcOff += (stripe_h - 2) * src_stride;

        if (row != 0) {
            int top = 4 << sb128;
            for (int i = 0; i < 4; i++) {
                System.arraycopy(dst, dstOff + (top + i) * dst_stride, dst, dstOff + i * dst_stride, dst_w);
            }
        }
        dstOff += 4 * dst_stride;

        if (lr_backup && (f.frame_hdr.width[0] != f.frame_hdr.width[1])) {
            while (row + stripe_h <= row_h) {
                int n_lines = 4 - (row + stripe_h + 1 == h ? 1 : 0);
                Dav1dMc.resize(dst, dstOff, dst_stride, src, srcOff, src_stride,
                        dst_w, n_lines, src_w, f.resize_step[ss_hor],
                        f.resize_start[ss_hor], f.bitdepth_max);
                row += stripe_h;
                stripe_h = 64 >> ss_ver;
                srcOff += stripe_h * src_stride;
                dstOff += n_lines * dst_stride;
                if (n_lines == 3) {
                    System.arraycopy(dst, dstOff - dst_stride, dst, dstOff, dst_w);
                    dstOff += dst_stride;
                }
            }
        } else {
            while (row + stripe_h <= row_h) {
                int n_lines = 4 - (row + stripe_h + 1 == h ? 1 : 0);
                for (int i = 0; i < 4; i++) {
                    if (i == n_lines) {
                        System.arraycopy(dst, dstOff - dst_stride, dst, dstOff, src_w);
                    } else {
                        System.arraycopy(src, srcOff, dst, dstOff, src_w);
                    }
                    dstOff += dst_stride;
                    srcOff += src_stride;
                }
                row += stripe_h;
                stripe_h = 64 >> ss_ver;
                srcOff += (stripe_h - 4) * src_stride;
            }
        }
    }

    public static void dav1d_copy_lpf(Dav1dFrameContext f, short[][] src, int[] srcOff, int sby) {
        boolean resize = f.frame_hdr.width[0] != f.frame_hdr.width[1];
        int offset = 8 * (sby != 0 ? 1 : 0);
        int[] src_stride = f.cur.stride;
        int[] lr_stride = f.sr_cur.p.stride;
        int restore_planes = f.lf.restore_planes;

        if (f.seq_hdr.cdef != 0 || (restore_planes & LR_RESTORE_Y) != 0) {
            int h = f.cur.p.h;
            int w = f.bw << 2;
            int row_h = imin((sby + 1) << (6 + f.seq_hdr.sb128), h - 1);
            int y_stripe = (sby << (6 + f.seq_hdr.sb128)) - offset;
            if ((restore_planes & LR_RESTORE_Y) != 0 || !resize) {
                backup_lpf(f, f.lf.lr_lpf_line[0], 0, lr_stride[0],
                        src[0], srcOff[0] - offset * src_stride[0], src_stride[0],
                        0, f.seq_hdr.sb128, y_stripe, row_h, w, h, 0, true);
            }
        }
        if ((f.seq_hdr.cdef != 0 || (restore_planes & (LR_RESTORE_U | LR_RESTORE_V)) != 0) &&
            f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I400) {
            int ss_ver = f.sr_cur.p.p.layout == DAV1D_PIXEL_LAYOUT_I420 ? 1 : 0;
            int ss_hor = f.sr_cur.p.p.layout != DAV1D_PIXEL_LAYOUT_I444 ? 1 : 0;
            int h = (f.cur.p.h + ss_ver) >> ss_ver;
            int w = f.bw << (2 - ss_hor);
            int row_h = imin((sby + 1) << ((6 - ss_ver) + f.seq_hdr.sb128), h - 1);
            int offset_uv = offset >> ss_ver;
            int y_stripe = (sby << ((6 - ss_ver) + f.seq_hdr.sb128)) - offset_uv;
            if (f.seq_hdr.cdef != 0 || (restore_planes & LR_RESTORE_U) != 0) {
                if ((restore_planes & LR_RESTORE_U) != 0 || !resize) {
                    backup_lpf(f, f.lf.lr_lpf_line[1], 0, lr_stride[1],
                            src[1], srcOff[1] - offset_uv * src_stride[1], src_stride[1],
                            ss_ver, f.seq_hdr.sb128, y_stripe, row_h, w, h, ss_hor, true);
                }
            }
            if (f.seq_hdr.cdef != 0 || (restore_planes & LR_RESTORE_V) != 0) {
                if ((restore_planes & LR_RESTORE_V) != 0 || !resize) {
                    backup_lpf(f, f.lf.lr_lpf_line[2], 0, lr_stride[1],
                            src[2], srcOff[2] - offset_uv * src_stride[1], src_stride[1],
                            ss_ver, f.seq_hdr.sb128, y_stripe, row_h, w, h, ss_hor, true);
                }
            }
        }
    }

    private static void filter_plane_cols_y(Dav1dFrameContext f, boolean have_left,
                                            byte[] lvl, int lvlOff, int b4_stride,
                                            short[][][] mask, short[] dst, int dstOff, int ls,
                                            int w, int starty4, int endy4) {
        int[] hmask = new int[4];
        for (int x = 0; x < w; x++) {
            if (!have_left && x == 0) continue;
            if (starty4 == 0) {
                hmask[0] = mask[x][0][0] & 0xFFFF;
                hmask[1] = mask[x][1][0] & 0xFFFF;
                hmask[2] = mask[x][2][0] & 0xFFFF;
                if (endy4 > 16) {
                    hmask[0] |= (mask[x][0][1] & 0xFFFF) << 16;
                    hmask[1] |= (mask[x][1][1] & 0xFFFF) << 16;
                    hmask[2] |= (mask[x][2][1] & 0xFFFF) << 16;
                }
            } else {
                hmask[0] = mask[x][0][1] & 0xFFFF;
                hmask[1] = mask[x][1][1] & 0xFFFF;
                hmask[2] = mask[x][2][1] & 0xFFFF;
            }
            Dav1dLoopFilter.loop_filter_h_sb128y(dst, dstOff + x * 4, ls, hmask,
                    lvl, lvlOff + x * 2, b4_stride, f.lf.lim_lut, endy4 - starty4, f.bitdepth_max);
        }
    }

    private static void filter_plane_rows_y(Dav1dFrameContext f, boolean have_top,
                                            byte[] lvl, int lvlOff, int b4_stride,
                                            short[][][] mask, short[] dst, int dstOff, int ls,
                                            int w, int starty4, int endy4) {
        int[] vmask = new int[4];
        for (int y = starty4; y < endy4; y++, dstOff += 4 * ls, lvlOff += b4_stride * 2) {
            if (!have_top && y == 0) continue;
            vmask[0] = (mask[y][0][0] & 0xFFFF) | ((mask[y][0][1] & 0xFFFF) << 16);
            vmask[1] = (mask[y][1][0] & 0xFFFF) | ((mask[y][1][1] & 0xFFFF) << 16);
            vmask[2] = (mask[y][2][0] & 0xFFFF) | ((mask[y][2][1] & 0xFFFF) << 16);
            Dav1dLoopFilter.loop_filter_v_sb128y(dst, dstOff, ls, vmask,
                    lvl, lvlOff + 1, b4_stride, f.lf.lim_lut, w, f.bitdepth_max);
        }
    }

    private static void filter_plane_cols_uv(Dav1dFrameContext f, boolean have_left,
                                             byte[] lvl, int lvlOff, int b4_stride,
                                             short[][][] mask, short[] u, int uOff, short[] v, int vOff,
                                             int ls, int w, int starty4, int endy4, int ss_ver) {
        int[] hmask = new int[3];
        for (int x = 0; x < w; x++) {
            if (!have_left && x == 0) continue;
            if (starty4 == 0) {
                hmask[0] = mask[x][0][0] & 0xFFFF;
                hmask[1] = mask[x][1][0] & 0xFFFF;
                if (endy4 > (16 >> ss_ver)) {
                    hmask[0] |= (mask[x][0][1] & 0xFFFF) << (16 >> ss_ver);
                    hmask[1] |= (mask[x][1][1] & 0xFFFF) << (16 >> ss_ver);
                }
            } else {
                hmask[0] = mask[x][0][1] & 0xFFFF;
                hmask[1] = mask[x][1][1] & 0xFFFF;
            }
            Dav1dLoopFilter.loop_filter_h_sb128uv(u, uOff + x * 4, ls, hmask,
                    lvl, lvlOff + x * 2, b4_stride, f.lf.lim_lut, endy4 - starty4, f.bitdepth_max);
            Dav1dLoopFilter.loop_filter_h_sb128uv(v, vOff + x * 4, ls, hmask,
                    lvl, lvlOff + x * 2 + 1, b4_stride, f.lf.lim_lut, endy4 - starty4, f.bitdepth_max);
        }
    }

    private static void filter_plane_rows_uv(Dav1dFrameContext f, boolean have_top,
                                             byte[] lvl, int lvlOff, int b4_stride,
                                             short[][][] mask, short[] u, int uOff, short[] v, int vOff,
                                             int ls, int w, int starty4, int endy4, int ss_hor) {
        int[] vmask = new int[3];
        int off_l = 0;
        for (int y = starty4; y < endy4; y++, off_l += 4 * ls, lvlOff += b4_stride * 2) {
            if (!have_top && y == 0) continue;
            vmask[0] = (mask[y][0][0] & 0xFFFF) | ((mask[y][0][1] & 0xFFFF) << (16 >> ss_hor));
            vmask[1] = (mask[y][1][0] & 0xFFFF) | ((mask[y][1][1] & 0xFFFF) << (16 >> ss_hor));
            Dav1dLoopFilter.loop_filter_v_sb128uv(u, uOff + off_l, ls, vmask,
                    lvl, lvlOff, b4_stride, f.lf.lim_lut, w, f.bitdepth_max);
            Dav1dLoopFilter.loop_filter_v_sb128uv(v, vOff + off_l, ls, vmask,
                    lvl, lvlOff + 1, b4_stride, f.lf.lim_lut, w, f.bitdepth_max);
        }
    }

    public static void dav1d_loopfilter_sbrow_cols(Dav1dFrameContext f, short[][] p, int[] pOff,
                                                   Av1Filter[] lflvl, int lflvlOff,
                                                   int sby, int start_of_tile_row) {
        int is_sb64 = f.seq_hdr.sb128 == 0 ? 1 : 0;
        int starty4 = (sby & is_sb64) << 4;
        int sbsz = 32 >> is_sb64;
        int sbl2 = 5 - is_sb64;
        int halign = (f.bh + 31) & ~31;
        int ss_ver = f.cur.p.layout == DAV1D_PIXEL_LAYOUT_I420 ? 1 : 0;
        int ss_hor = f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I444 ? 1 : 0;
        int vmask = 16 >> ss_ver, hmask = 16 >> ss_hor;
        int vmax = 1 << vmask, hmax = 1 << hmask;
        int endy4 = starty4 + imin(f.h4 - sby * sbsz, sbsz);
        int uv_endy4 = (endy4 + ss_ver) >> ss_ver;

        // fix lpf strength at tile col boundaries
        int lpf_y_off = sby << sbl2;
        int lpf_uv_off = sby << (sbl2 - ss_ver);
        for (int tile_col = 1; ; tile_col++) {
            int x = f.frame_hdr.tiling.col_start_sb[tile_col];
            if ((x << sbl2) >= f.bw) break;
            int bx4 = (x & is_sb64) != 0 ? 16 : 0;
            int cbx4 = bx4 >> ss_hor;
            x >>= is_sb64;

            short[][] y_hmask = lflvl[lflvlOff + x].filter_y[0][bx4];
            for (int y = starty4, mask = 1 << y; y < endy4; y++, mask <<= 1) {
                int sidx = (mask & 0xFFFF0000) != 0 ? 1 : 0;
                int smask = mask >>> (sidx << 4);
                int idx = 2 * ((y_hmask[2][sidx] & smask) != 0 ? 1 : 0) +
                              ((y_hmask[1][sidx] & smask) != 0 ? 1 : 0);
                y_hmask[2][sidx] &= (short) ~smask;
                y_hmask[1][sidx] &= (short) ~smask;
                y_hmask[0][sidx] &= (short) ~smask;
                y_hmask[imin(idx, f.lf.tx_lpf_right_edge[0][lpf_y_off + y - starty4] & 0xFF)][sidx] |= (short) smask;
            }

            if (f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I400) {
                short[][] uv_hmask = lflvl[lflvlOff + x].filter_uv[0][cbx4];
                for (int y = starty4 >> ss_ver, uv_mask = 1 << y; y < uv_endy4; y++, uv_mask <<= 1) {
                    int sidx = Integer.compareUnsigned(uv_mask, vmax) >= 0 ? 1 : 0;
                    int smask = uv_mask >>> (sidx << (4 - ss_ver));
                    int idx = (uv_hmask[1][sidx] & smask) != 0 ? 1 : 0;
                    uv_hmask[1][sidx] &= (short) ~smask;
                    uv_hmask[0][sidx] &= (short) ~smask;
                    uv_hmask[imin(idx, f.lf.tx_lpf_right_edge[1][lpf_uv_off + y - (starty4 >> ss_ver)] & 0xFF)][sidx] |= (short) smask;
                }
            }
            lpf_y_off += halign;
            lpf_uv_off += halign >> ss_ver;
        }

        // fix lpf strength at tile row boundaries
        if (start_of_tile_row != 0) {
            int aBase = f.sb128w * (start_of_tile_row - 1);
            for (int x = 0; x < f.sb128w; x++) {
                BlockContext a = f.a[aBase + x];
                short[][] y_vmask = lflvl[lflvlOff + x].filter_y[1][starty4];
                int w = imin(32, f.w4 - (x << 5));
                for (int mask = 1, i = 0; i < w; mask <<= 1, i++) {
                    int sidx = (mask & 0xFFFF0000) != 0 ? 1 : 0;
                    int smask = mask >>> (sidx << 4);
                    int idx = 2 * ((y_vmask[2][sidx] & smask) != 0 ? 1 : 0) +
                                  ((y_vmask[1][sidx] & smask) != 0 ? 1 : 0);
                    y_vmask[2][sidx] &= (short) ~smask;
                    y_vmask[1][sidx] &= (short) ~smask;
                    y_vmask[0][sidx] &= (short) ~smask;
                    y_vmask[imin(idx, a.tx_lpf_y[i] & 0xFF)][sidx] |= (short) smask;
                }
                if (f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I400) {
                    int cw = (w + ss_hor) >> ss_hor;
                    short[][] uv_vmask = lflvl[lflvlOff + x].filter_uv[1][starty4 >> ss_ver];
                    for (int uv_mask = 1, i = 0; i < cw; uv_mask <<= 1, i++) {
                        int sidx = Integer.compareUnsigned(uv_mask, hmax) >= 0 ? 1 : 0;
                        int smask = uv_mask >>> (sidx << (4 - ss_hor));
                        int idx = (uv_vmask[1][sidx] & smask) != 0 ? 1 : 0;
                        uv_vmask[1][sidx] &= (short) ~smask;
                        uv_vmask[0][sidx] &= (short) ~smask;
                        uv_vmask[imin(idx, a.tx_lpf_uv[i] & 0xFF)][sidx] |= (short) smask;
                    }
                }
            }
        }

        int lvlOff = f.b4_stride * sby * sbsz * 2;
        int ptrOff = pOff[0];
        boolean have_left = false;
        for (int x = 0; x < f.sb128w; x++, have_left = true, ptrOff += 128, lvlOff += 32 * 2) {
            filter_plane_cols_y(f, have_left, f.lf.level[0], lvlOff, f.b4_stride,
                    lflvl[lflvlOff + x].filter_y[0], p[0], ptrOff, f.cur.stride[0],
                    imin(32, f.w4 - x * 32), starty4, endy4);
        }

        if (f.frame_hdr.loopfilter.level_u == 0 && f.frame_hdr.loopfilter.level_v == 0)
            return;

        lvlOff = f.b4_stride * (sby * sbsz >> ss_ver) * 2;
        int uv_off = 0;
        have_left = false;
        for (int x = 0; x < f.sb128w; x++, have_left = true, uv_off += 128 >> ss_hor, lvlOff += (32 >> ss_hor) * 2) {
            filter_plane_cols_uv(f, have_left, f.lf.level[1], lvlOff, f.b4_stride,
                    lflvl[lflvlOff + x].filter_uv[0], p[1], pOff[1] + uv_off, p[2], pOff[2] + uv_off,
                    f.cur.stride[1], (imin(32, f.w4 - x * 32) + ss_hor) >> ss_hor,
                    starty4 >> ss_ver, uv_endy4, ss_ver);
        }
    }

    public static void dav1d_loopfilter_sbrow_rows(Dav1dFrameContext f, short[][] p, int[] pOff,
                                                   Av1Filter[] lflvl, int lflvlOff, int sby) {
        boolean have_top = sby > 0;
        int is_sb64 = f.seq_hdr.sb128 == 0 ? 1 : 0;
        int starty4 = (sby & is_sb64) << 4;
        int sbsz = 32 >> is_sb64;
        int ss_ver = f.cur.p.layout == DAV1D_PIXEL_LAYOUT_I420 ? 1 : 0;
        int ss_hor = f.cur.p.layout != DAV1D_PIXEL_LAYOUT_I444 ? 1 : 0;
        int endy4 = starty4 + imin(f.h4 - sby * sbsz, sbsz);
        int uv_endy4 = (endy4 + ss_ver) >> ss_ver;

        int lvlOff = f.b4_stride * sby * sbsz * 2;
        int ptrOff = pOff[0];
        for (int x = 0; x < f.sb128w; x++, ptrOff += 128, lvlOff += 32 * 2) {
            filter_plane_rows_y(f, have_top, f.lf.level[0], lvlOff, f.b4_stride,
                    lflvl[lflvlOff + x].filter_y[1], p[0], ptrOff, f.cur.stride[0],
                    imin(32, f.w4 - x * 32), starty4, endy4);
        }

        if (f.frame_hdr.loopfilter.level_u == 0 && f.frame_hdr.loopfilter.level_v == 0)
            return;

        lvlOff = f.b4_stride * (sby * sbsz >> ss_ver) * 2;
        int uv_off = 0;
        for (int x = 0; x < f.sb128w; x++, uv_off += 128 >> ss_hor, lvlOff += (32 >> ss_hor) * 2) {
            filter_plane_rows_uv(f, have_top, f.lf.level[1], lvlOff, f.b4_stride,
                    lflvl[lflvlOff + x].filter_uv[1], p[1], pOff[1] + uv_off, p[2], pOff[2] + uv_off,
                    f.cur.stride[1], (imin(32, f.w4 - x * 32) + ss_hor) >> ss_hor,
                    starty4 >> ss_ver, uv_endy4, ss_hor);
        }
    }

    // ---- cdef_apply_tmpl.c ----

    private static void backup2lines(short[][] dst, short[][] src, int[] srcOff, int[] stride, int layout) {
        int y_stride = stride[0];
        System.arraycopy(src[0], srcOff[0] + 6 * y_stride, dst[0], 0, 2 * y_stride);
        if (layout != DAV1D_PIXEL_LAYOUT_I400) {
            int uv_stride = stride[1];
            int uv_off = layout == DAV1D_PIXEL_LAYOUT_I420 ? 2 : 6;
            System.arraycopy(src[1], srcOff[1] + uv_off * uv_stride, dst[1], 0, 2 * uv_stride);
            System.arraycopy(src[2], srcOff[2] + uv_off * uv_stride, dst[2], 0, 2 * uv_stride);
        }
    }

    private static void backup2x8(short[][][] dst, short[][] src, int[] srcOff, int[] src_stride,
                                  int x_off, int layout, int flag) {
        if ((flag & 1) != 0) {
            int y_stride = src_stride[0];
            int s0 = srcOff[0] + x_off - 2;
            for (int y = 0; y < 8; y++, s0 += y_stride) {
                dst[0][y][0] = src[0][s0];
                dst[0][y][1] = src[0][s0 + 1];
            }
        }
        if (layout == DAV1D_PIXEL_LAYOUT_I400 || (flag & 2) == 0) return;

        int ss_ver = layout == DAV1D_PIXEL_LAYOUT_I420 ? 1 : 0;
        int ss_hor = layout != DAV1D_PIXEL_LAYOUT_I444 ? 1 : 0;
        x_off >>= ss_hor;
        int uv_stride = src_stride[1];
        int s1 = srcOff[1] + x_off - 2;
        int s2 = srcOff[2] + x_off - 2;
        for (int y = 0; y < (8 >> ss_ver); y++, s1 += uv_stride, s2 += uv_stride) {
            dst[1][y][0] = src[1][s1];
            dst[1][y][1] = src[1][s1 + 1];
            dst[2][y][0] = src[2][s2];
            dst[2][y][1] = src[2][s2 + 1];
        }
    }

    private static int adjust_strength(int strength, int var) {
        if (var == 0) return 0;
        int i = (var >>> 6) != 0 ? imin(ulog2(var >>> 6), 12) : 0;
        return (strength * (4 + i) + 8) >> 4;
    }

    private static final int[][] UV_DIRS = { { 0, 1, 2, 3, 4, 5, 6, 7 }, { 7, 0, 2, 4, 5, 6, 6, 6 } };

    public static void dav1d_cdef_brow(Dav1dTaskContext tc, short[][] p, int[] pOff,
                                       Av1Filter[] lflvl, int lflvlOff,
                                       int by_start, int by_end) {
        Dav1dFrameContext f = tc.f;
        int bitdepth_min_8 = f.cur.p.bpc - 8;
        int edges = Dav1dCdef.CDEF_HAVE_BOTTOM | (by_start > 0 ? Dav1dCdef.CDEF_HAVE_TOP : 0);
        int[] ptrs = { pOff[0], pOff[1], pOff[2] };
        int sbsz = 16;
        int sb64w = f.sb128w << 1;
        int damping = f.frame_hdr.cdef.damping + bitdepth_min_8;
        int layout = f.cur.p.layout;
        int uv_idx = DAV1D_PIXEL_LAYOUT_I444 - layout;
        int ss_ver = layout == DAV1D_PIXEL_LAYOUT_I420 ? 1 : 0;
        int ss_hor = layout != DAV1D_PIXEL_LAYOUT_I444 ? 1 : 0;
        int[] uv_dir = UV_DIRS[layout == DAV1D_PIXEL_LAYOUT_I422 ? 1 : 0];
        int y_stride = f.cur.stride[0];
        int uv_stride = f.cur.stride[1];
        short[][][][] lr_bak = new short[2][3][8][2];
        int[] varOut = new int[1];

        for (int bit = 0, by = by_start; by < by_end; by += 2, edges |= Dav1dCdef.CDEF_HAVE_TOP) {
            int tf = tc.top_pre_cdef_toggle;
            int by_idx = (by & 30) >> 1;
            if (by + 2 >= f.bh) edges &= ~Dav1dCdef.CDEF_HAVE_BOTTOM;

            if ((edges & Dav1dCdef.CDEF_HAVE_BOTTOM) != 0) {
                backup2lines(f.lf.cdef_line[tf ^ 1], p, ptrs, f.cur.stride, layout);
            }

            int[] iptrs = { ptrs[0], ptrs[1], ptrs[2] };
            edges &= ~Dav1dCdef.CDEF_HAVE_LEFT;
            edges |= Dav1dCdef.CDEF_HAVE_RIGHT;
            int prev_flag = 0;

            for (int sbx = 0; sbx < sb64w; sbx++, edges |= Dav1dCdef.CDEF_HAVE_LEFT) {
                int sb128x = sbx >> 1;
                int sb64_idx = ((by & sbsz) >> 3) + (sbx & 1);
                int cdef_idx = lflvl[lflvlOff + sb128x].cdef_idx[sb64_idx];
                if (cdef_idx == -1 ||
                    (f.frame_hdr.cdef.y_strength[cdef_idx] == 0 &&
                     f.frame_hdr.cdef.uv_strength[cdef_idx] == 0)) {
                    prev_flag = 0;
                } else {
                    short[] noskip_row = lflvl[lflvlOff + sb128x].noskip_mask[by_idx];
                    int noskip_mask = ((noskip_row[1] & 0xFFFF) << 16) | (noskip_row[0] & 0xFFFF);

                    int y_lvl = f.frame_hdr.cdef.y_strength[cdef_idx];
                    int uv_lvl = f.frame_hdr.cdef.uv_strength[cdef_idx];
                    int flag = (y_lvl != 0 ? 1 : 0) + (uv_lvl != 0 ? 2 : 0);

                    int y_pri_lvl = (y_lvl >> 2) << bitdepth_min_8;
                    int y_sec_lvl = y_lvl & 3;
                    if (y_sec_lvl == 3) y_sec_lvl++;
                    y_sec_lvl <<= bitdepth_min_8;

                    int uv_pri_lvl = (uv_lvl >> 2) << bitdepth_min_8;
                    int uv_sec_lvl = uv_lvl & 3;
                    if (uv_sec_lvl == 3) uv_sec_lvl++;
                    uv_sec_lvl <<= bitdepth_min_8;

                    int[] bptrs = { iptrs[0], iptrs[1], iptrs[2] };
                    for (int bx = sbx * sbsz; bx < imin((sbx + 1) * sbsz, f.bw);
                         bx += 2, edges |= Dav1dCdef.CDEF_HAVE_LEFT) {
                        if (bx + 2 >= f.bw) edges &= ~Dav1dCdef.CDEF_HAVE_RIGHT;

                        int bx_mask = 3 << (bx & 30);
                        if ((noskip_mask & bx_mask) == 0) {
                            prev_flag = 0;
                        } else {
                            int do_left = (prev_flag ^ flag) & flag;
                            prev_flag = flag;
                            if (do_left != 0 && (edges & Dav1dCdef.CDEF_HAVE_LEFT) != 0) {
                                backup2x8(lr_bak[bit], p, bptrs, f.cur.stride, 0, layout, do_left);
                            }
                            if ((edges & Dav1dCdef.CDEF_HAVE_RIGHT) != 0) {
                                backup2x8(lr_bak[bit ^ 1], p, bptrs, f.cur.stride, 8, layout, flag);
                            }

                            int dir = 0;
                            varOut[0] = 0;
                            if (y_pri_lvl != 0 || uv_pri_lvl != 0) {
                                dir = Dav1dCdef.cdef_find_dir(p[0], bptrs[0], y_stride, varOut, f.bitdepth_max);
                            }

                            short[] topY = f.lf.cdef_line[tf][0];
                            int topYOff = bx * 4;
                            int botYOff = bptrs[0] + 8 * y_stride;

                            if (y_pri_lvl != 0) {
                                int adj_y_pri_lvl = adjust_strength(y_pri_lvl, varOut[0]);
                                if (adj_y_pri_lvl != 0 || y_sec_lvl != 0) {
                                    Dav1dCdef.cdef_filter_block(0, p[0], bptrs[0], y_stride,
                                            lr_bak[bit][0], 0, topY, topYOff, p[0], botYOff,
                                            adj_y_pri_lvl, y_sec_lvl, dir, damping, edges, f.bitdepth_max);
                                }
                            } else if (y_sec_lvl != 0) {
                                Dav1dCdef.cdef_filter_block(0, p[0], bptrs[0], y_stride,
                                        lr_bak[bit][0], 0, topY, topYOff, p[0], botYOff,
                                        0, y_sec_lvl, 0, damping, edges, f.bitdepth_max);
                            }

                            if (uv_lvl != 0) {
                                int uvdir = uv_pri_lvl != 0 ? uv_dir[dir] : 0;
                                for (int pl = 1; pl <= 2; pl++) {
                                    short[] topUv = f.lf.cdef_line[tf][pl];
                                    int topUvOff = bx * 4 >> ss_hor;
                                    int botUvOff = bptrs[pl] + (8 >> ss_ver) * uv_stride;
                                    Dav1dCdef.cdef_filter_block(uv_idx, p[pl], bptrs[pl], uv_stride,
                                            lr_bak[bit][pl], 0, topUv, topUvOff, p[pl], botUvOff,
                                            uv_pri_lvl, uv_sec_lvl, uvdir, damping - 1, edges, f.bitdepth_max);
                                }
                            }
                            bit ^= 1;
                        }
                        bptrs[0] += 8;
                        bptrs[1] += 8 >> ss_hor;
                        bptrs[2] += 8 >> ss_hor;
                    }
                }
                iptrs[0] += sbsz * 4;
                iptrs[1] += sbsz * 4 >> ss_hor;
                iptrs[2] += sbsz * 4 >> ss_hor;
            }

            ptrs[0] += 8 * y_stride;
            ptrs[1] += (8 * uv_stride) >> ss_ver;
            ptrs[2] += (8 * uv_stride) >> ss_ver;
            tc.top_pre_cdef_toggle ^= 1;
        }
    }

    // ---- lr_apply_tmpl.c ----

    private static void lr_stripe(Dav1dFrameContext f, short[] p, int pOff,
                                  short[][] left, int leftOff, int x, int y,
                                  int plane, int unit_w, int row_h,
                                  Av1RestorationUnit lr, int edges) {
        int chroma = plane != 0 ? 1 : 0;
        int ss_ver = (chroma != 0 && f.sr_cur.p.p.layout == DAV1D_PIXEL_LAYOUT_I420) ? 1 : 0;
        int stride = f.sr_cur.p.stride[chroma];
        int sby = (y + (y != 0 ? (8 << ss_ver) : 0)) >> (6 - ss_ver + f.seq_hdr.sb128);
        short[] lpf = f.lf.lr_lpf_line[plane];
        int lpfOff = x;

        int stripe_h = imin((64 - 8 * (y == 0 ? 1 : 0)) >> ss_ver, row_h - y);

        LooprestorationParams params = new LooprestorationParams();
        boolean isWiener = lr.type == DAV1D_RESTORATION_WIENER;
        int fnIdx;
        if (isWiener) {
            short[][] filter = params.filter;
            filter[0][0] = filter[0][6] = lr.filter_h[0];
            filter[0][1] = filter[0][5] = lr.filter_h[1];
            filter[0][2] = filter[0][4] = lr.filter_h[2];
            filter[0][3] = (short) (-(filter[0][0] + filter[0][1] + filter[0][2]) * 2);
            if (f.bitdepth_max != 255) {
                filter[0][3] += 128;
            }
            filter[1][0] = filter[1][6] = lr.filter_v[0];
            filter[1][1] = filter[1][5] = lr.filter_v[1];
            filter[1][2] = filter[1][4] = lr.filter_v[2];
            filter[1][3] = (short) (128 - (filter[1][0] + filter[1][1] + filter[1][2]) * 2);
            fnIdx = (filter[0][0] == 0 && filter[1][0] == 0) ? 1 : 0;
        } else {
            int sgr_idx = lr.type - DAV1D_RESTORATION_SGRPROJ;
            int[] sgr_params = Dav1dTables.dav1d_sgr_params[sgr_idx];
            params.s0 = sgr_params[0];
            params.s1 = sgr_params[1];
            params.w0 = lr.sgr_weights[0];
            params.w1 = (short) (128 - (lr.sgr_weights[0] + lr.sgr_weights[1]));
            fnIdx = (sgr_params[0] != 0 ? 1 : 0) + (sgr_params[1] != 0 ? 2 : 0) - 1;
        }

        while (y + stripe_h <= row_h) {
            boolean hasBottom = (sby + 1 != f.sbh) || (y + stripe_h != row_h);
            if (hasBottom) edges |= LR_HAVE_BOTTOM; else edges &= ~LR_HAVE_BOTTOM;

            if (isWiener) {
                Dav1dLoopRestoration.wiener(fnIdx, p, pOff, stride, left, leftOff, lpf, lpfOff,
                        unit_w, stripe_h, params, edges, f.bitdepth_max);
            } else {
                Dav1dLoopRestoration.sgr(fnIdx, p, pOff, stride, left, leftOff, lpf, lpfOff,
                        unit_w, stripe_h, params, edges, f.bitdepth_max);
            }

            leftOff += stripe_h;
            y += stripe_h;
            pOff += stripe_h * stride;
            edges |= LR_HAVE_TOP;
            stripe_h = imin(64 >> ss_ver, row_h - y);
            if (stripe_h == 0) break;
            lpfOff += 4 * stride;
        }
    }

    private static void backup4xU(short[][] dst, short[] src, int srcOff, int src_stride, int u) {
        for (int i = 0; i < u; i++, srcOff += src_stride) {
            dst[i][0] = src[srcOff];
            dst[i][1] = src[srcOff + 1];
            dst[i][2] = src[srcOff + 2];
            dst[i][3] = src[srcOff + 3];
        }
    }

    private static void lr_sbrow(Dav1dFrameContext f, short[] p, int pOff, int y,
                                 int w, int h, int row_h, int plane) {
        int chroma = plane != 0 ? 1 : 0;
        int ss_ver = (chroma != 0 && f.sr_cur.p.p.layout == DAV1D_PIXEL_LAYOUT_I420) ? 1 : 0;
        int ss_hor = (chroma != 0 && f.sr_cur.p.p.layout != DAV1D_PIXEL_LAYOUT_I444) ? 1 : 0;
        int p_stride = f.sr_cur.p.stride[chroma];

        int unit_size_log2 = f.frame_hdr.restoration.unit_size[chroma];
        int unit_size = 1 << unit_size_log2;
        int half_unit_size = unit_size >> 1;
        int max_unit_size = unit_size + half_unit_size;

        int row_y = y + ((8 >> ss_ver) * (y != 0 ? 1 : 0));
        int shift_hor = 7 - ss_hor;

        short[][][] pre_lr_border = new short[2][128 + 8][4];
        Av1RestorationUnit[] lr = new Av1RestorationUnit[2];
        int edges = (y > 0 ? LR_HAVE_TOP : 0) | LR_HAVE_RIGHT;

        int aligned_unit_pos = row_y & ~(unit_size - 1);
        if (aligned_unit_pos != 0 && aligned_unit_pos + half_unit_size > h)
            aligned_unit_pos -= unit_size;
        aligned_unit_pos <<= ss_ver;
        int sb_idx = (aligned_unit_pos >> 7) * f.sr_sb128w;
        int unit_idx = ((aligned_unit_pos >> 6) & 1) << 1;
        lr[0] = f.lf.lr_mask[sb_idx].lr[plane][unit_idx];
        boolean restore = lr[0].type != DAV1D_RESTORATION_NONE;
        int x = 0, bit = 0;
        int backup_h = row_h - y;

        for (; x + max_unit_size <= w; pOff += unit_size, edges |= LR_HAVE_LEFT, bit ^= 1) {
            int next_x = x + unit_size;
            int next_u_idx = unit_idx + ((next_x >> (shift_hor - 1)) & 1);
            lr[bit ^ 1] = f.lf.lr_mask[sb_idx + (next_x >> shift_hor)].lr[plane][next_u_idx];
            boolean restore_next = lr[bit ^ 1].type != DAV1D_RESTORATION_NONE;
            if (restore_next) {
                backup4xU(pre_lr_border[bit], p, pOff + unit_size - 4, p_stride, backup_h);
            }
            if (restore) {
                lr_stripe(f, p, pOff, pre_lr_border[bit ^ 1], 0, x, y, plane, unit_size, row_h, lr[bit], edges);
            }
            x = next_x;
            restore = restore_next;
        }
        if (restore) {
            edges &= ~LR_HAVE_RIGHT;
            int unit_w = w - x;
            lr_stripe(f, p, pOff, pre_lr_border[bit ^ 1], 0, x, y, plane, unit_w, row_h, lr[bit], edges);
        }
    }

    public static void dav1d_lr_sbrow(Dav1dFrameContext f, short[][] dst, int[] dstOff, int sby) {
        int offset_y = 8 * (sby != 0 ? 1 : 0);
        int[] dst_stride = f.sr_cur.p.stride;
        int restore_planes = f.lf.restore_planes;
        int sb128 = f.seq_hdr.sb128;
        int not_last = (sby + 1 < f.sbh) ? 1 : 0;

        if ((restore_planes & LR_RESTORE_Y) != 0) {
            int h = f.sr_cur.p.p.h;
            int w = f.sr_cur.p.p.w;
            int next_row_y = (sby + 1) << (6 + sb128);
            int row_h = imin(next_row_y - 8 * not_last, h);
            int y_stripe = (sby << (6 + sb128)) - offset_y;
            lr_sbrow(f, dst[0], dstOff[0] - offset_y * dst_stride[0], y_stripe, w, h, row_h, 0);
        }
        if ((restore_planes & (LR_RESTORE_U | LR_RESTORE_V)) != 0) {
            int ss_ver = f.sr_cur.p.p.layout == DAV1D_PIXEL_LAYOUT_I420 ? 1 : 0;
            int ss_hor = f.sr_cur.p.p.layout != DAV1D_PIXEL_LAYOUT_I444 ? 1 : 0;
            int h = (f.sr_cur.p.p.h + ss_ver) >> ss_ver;
            int w = (f.sr_cur.p.p.w + ss_hor) >> ss_hor;
            int next_row_y = (sby + 1) << ((6 - ss_ver) + sb128);
            int row_h = imin(next_row_y - (8 >> ss_ver) * not_last, h);
            int offset_uv = offset_y >> ss_ver;
            int y_stripe = (sby << ((6 - ss_ver) + sb128)) - offset_uv;
            if ((restore_planes & LR_RESTORE_U) != 0) {
                lr_sbrow(f, dst[1], dstOff[1] - offset_uv * dst_stride[1], y_stripe, w, h, row_h, 1);
            }
            if ((restore_planes & LR_RESTORE_V) != 0) {
                lr_sbrow(f, dst[2], dstOff[2] - offset_uv * dst_stride[1], y_stripe, w, h, row_h, 2);
            }
        }
    }
}
