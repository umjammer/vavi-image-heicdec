/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec.dav1d;

import static vavi.image.heicdec.dav1d.Dav1dHeaders.*;


/**
 * Dav1dEnv — Port of dav1d env.h inline context helpers.
 */
public final class Dav1dEnv {

    private Dav1dEnv() {}

    public static int get_intra_ctx(BlockContext a, BlockContext l, int yb4, int xb4,
                                    boolean have_top, boolean have_left) {
        if (have_left) {
            if (have_top) {
                int ctx = (l.intra[yb4] & 0xFF) + (a.intra[xb4] & 0xFF);
                return ctx + (ctx == 2 ? 1 : 0);
            } else {
                return (l.intra[yb4] & 0xFF) * 2;
            }
        } else {
            return have_top ? (a.intra[xb4] & 0xFF) * 2 : 0;
        }
    }

    public static int get_tx_ctx(BlockContext a, BlockContext l, TxfmInfo max_tx, int yb4, int xb4) {
        return (l.tx_intra[yb4] >= max_tx.lh() ? 1 : 0) + (a.tx_intra[xb4] >= max_tx.lw() ? 1 : 0);
    }

    public static int get_partition_ctx(BlockContext a, BlockContext l, int bl, int yb8, int xb8) {
        return (((a.partition[xb8] & 0xFF) >> (4 - bl)) & 1) +
               ((((l.partition[yb8] & 0xFF) >> (4 - bl)) & 1) << 1);
    }

    public static int gather_left_partition_prob(int[] in, int bl) {
        int out = in[PARTITION_H - 1] - in[PARTITION_H];
        out += in[PARTITION_SPLIT - 1] - in[PARTITION_T_LEFT_SPLIT];
        if (bl != BL_128X128)
            out += in[PARTITION_H4 - 1] - in[PARTITION_H4];
        return out;
    }

    public static int gather_top_partition_prob(int[] in, int bl) {
        int out = in[PARTITION_V - 1] - in[PARTITION_T_TOP_SPLIT];
        out += in[PARTITION_T_LEFT_SPLIT - 1];
        if (bl != BL_128X128)
            out += in[PARTITION_V4 - 1] - in[PARTITION_T_RIGHT_SPLIT];
        return out;
    }

    public static int get_uv_inter_txtp(TxfmInfo uvt_dim, int ytxtp) {
        if (uvt_dim.max() == TX_32X32)
            return ytxtp == IDTX ? IDTX : DCT_DCT;
        if (uvt_dim.min() == TX_16X16 &&
            ((1 << ytxtp) & ((1 << H_FLIPADST) | (1 << V_FLIPADST) |
                             (1 << H_ADST) | (1 << V_ADST))) != 0) {
            return DCT_DCT;
        }
        return ytxtp;
    }

    public static int get_filter_ctx(BlockContext a, BlockContext l, int comp, int dir, int ref, int yb4, int xb4) {
        int a_filter = (a.ref[0][xb4] == ref || a.ref[1][xb4] == ref)
                ? (a.filter[dir][xb4] & 0xFF) : DAV1D_N_SWITCHABLE_FILTERS;
        int l_filter = (l.ref[0][yb4] == ref || l.ref[1][yb4] == ref)
                ? (l.filter[dir][yb4] & 0xFF) : DAV1D_N_SWITCHABLE_FILTERS;

        if (a_filter == l_filter) {
            return comp * 4 + a_filter;
        } else if (a_filter == DAV1D_N_SWITCHABLE_FILTERS) {
            return comp * 4 + l_filter;
        } else if (l_filter == DAV1D_N_SWITCHABLE_FILTERS) {
            return comp * 4 + a_filter;
        } else {
            return comp * 4 + DAV1D_N_SWITCHABLE_FILTERS;
        }
    }

    public static int get_comp_ctx(BlockContext a, BlockContext l, int yb4, int xb4,
                                   boolean have_top, boolean have_left) {
        if (have_top) {
            if (have_left) {
                if (a.comp_type[xb4] != 0) {
                    if (l.comp_type[yb4] != 0) {
                        return 4;
                    } else {
                        return 2 + (Integer.compareUnsigned(l.ref[0][yb4], 4) >= 0 ? 1 : 0);
                    }
                } else if (l.comp_type[yb4] != 0) {
                    return 2 + (Integer.compareUnsigned(a.ref[0][xb4], 4) >= 0 ? 1 : 0);
                } else {
                    return ((l.ref[0][yb4] >= 4) ^ (a.ref[0][xb4] >= 4)) ? 1 : 0;
                }
            } else {
                return a.comp_type[xb4] != 0 ? 3 : (a.ref[0][xb4] >= 4 ? 1 : 0);
            }
        } else if (have_left) {
            return l.comp_type[yb4] != 0 ? 3 : (l.ref[0][yb4] >= 4 ? 1 : 0);
        } else {
            return 1;
        }
    }

    private static boolean hasUniComp(BlockContext edge, int off) {
        return (edge.ref[0][off] < 4) == (edge.ref[1][off] < 4);
    }

    public static int get_comp_dir_ctx(BlockContext a, BlockContext l, int yb4, int xb4,
                                       boolean have_top, boolean have_left) {
        if (have_top && have_left) {
            boolean a_intra = a.intra[xb4] != 0;
            boolean l_intra = l.intra[yb4] != 0;
            if (a_intra && l_intra) return 2;
            if (a_intra || l_intra) {
                BlockContext edge = a_intra ? l : a;
                int off = a_intra ? yb4 : xb4;
                if ((edge.comp_type[off] & 0xFF) == COMP_INTER_NONE) return 2;
                return 1 + 2 * (hasUniComp(edge, off) ? 1 : 0);
            }
            boolean a_comp = (a.comp_type[xb4] & 0xFF) != COMP_INTER_NONE;
            boolean l_comp = (l.comp_type[yb4] & 0xFF) != COMP_INTER_NONE;
            int a_ref0 = a.ref[0][xb4];
            int l_ref0 = l.ref[0][yb4];

            if (!a_comp && !l_comp) {
                return 1 + 2 * ((a_ref0 >= 4) == (l_ref0 >= 4) ? 1 : 0);
            } else if (!a_comp || !l_comp) {
                BlockContext edge = a_comp ? a : l;
                int off = a_comp ? xb4 : yb4;
                if (!hasUniComp(edge, off)) return 1;
                return 3 + ((a_ref0 >= 4) == (l_ref0 >= 4) ? 1 : 0);
            } else {
                boolean a_uni = hasUniComp(a, xb4);
                boolean l_uni = hasUniComp(l, yb4);
                if (!a_uni && !l_uni) return 0;
                if (!a_uni || !l_uni) return 2;
                return 3 + ((a_ref0 == 4) == (l_ref0 == 4) ? 1 : 0);
            }
        } else if (have_top || have_left) {
            BlockContext edge = have_left ? l : a;
            int off = have_left ? yb4 : xb4;
            if (edge.intra[off] != 0) return 2;
            if ((edge.comp_type[off] & 0xFF) == COMP_INTER_NONE) return 2;
            return 4 * (hasUniComp(edge, off) ? 1 : 0);
        } else {
            return 2;
        }
    }

    public static int get_poc_diff(int order_hint_n_bits, int poc0, int poc1) {
        if (order_hint_n_bits == 0) return 0;
        int mask = 1 << (order_hint_n_bits - 1);
        int diff = poc0 - poc1;
        return (diff & (mask - 1)) - (diff & mask);
    }

    public static int get_jnt_comp_ctx(int order_hint_n_bits, int poc, int ref0poc, int ref1poc,
                                       BlockContext a, BlockContext l, int yb4, int xb4) {
        int d0 = Math.abs(get_poc_diff(order_hint_n_bits, ref0poc, poc));
        int d1 = Math.abs(get_poc_diff(order_hint_n_bits, poc, ref1poc));
        int offset = d0 == d1 ? 1 : 0;
        int a_ctx = ((a.comp_type[xb4] & 0xFF) >= COMP_INTER_AVG || a.ref[0][xb4] == 6) ? 1 : 0;
        int l_ctx = ((l.comp_type[yb4] & 0xFF) >= COMP_INTER_AVG || l.ref[0][yb4] == 6) ? 1 : 0;
        return 3 * offset + a_ctx + l_ctx;
    }

    public static int get_mask_comp_ctx(BlockContext a, BlockContext l, int yb4, int xb4) {
        int a_ctx = (a.comp_type[xb4] & 0xFF) >= COMP_INTER_SEG ? 1 : (a.ref[0][xb4] == 6 ? 3 : 0);
        int l_ctx = (l.comp_type[yb4] & 0xFF) >= COMP_INTER_SEG ? 1 : (l.ref[0][yb4] == 6 ? 3 : 0);
        return imin(a_ctx + l_ctx, 5);
    }

    public static int av1_get_ref_ctx(BlockContext a, BlockContext l, int yb4, int xb4,
                                      boolean have_top, boolean have_left) {
        int c0 = 0, c1 = 0;
        if (have_top && a.intra[xb4] == 0) {
            if (a.ref[0][xb4] >= 4) c1++; else c0++;
            if (a.comp_type[xb4] != 0) { if (a.ref[1][xb4] >= 4) c1++; else c0++; }
        }
        if (have_left && l.intra[yb4] == 0) {
            if (l.ref[0][yb4] >= 4) c1++; else c0++;
            if (l.comp_type[yb4] != 0) { if (l.ref[1][yb4] >= 4) c1++; else c0++; }
        }
        return c0 == c1 ? 1 : (c0 < c1 ? 0 : 2);
    }

    public static int av1_get_fwd_ref_ctx(BlockContext a, BlockContext l, int yb4, int xb4,
                                          boolean have_top, boolean have_left) {
        int[] cnt = new int[4];
        if (have_top && a.intra[xb4] == 0) {
            if (a.ref[0][xb4] < 4) cnt[a.ref[0][xb4]]++;
            if (a.comp_type[xb4] != 0 && a.ref[1][xb4] < 4) cnt[a.ref[1][xb4]]++;
        }
        if (have_left && l.intra[yb4] == 0) {
            if (l.ref[0][yb4] < 4) cnt[l.ref[0][yb4]]++;
            if (l.comp_type[yb4] != 0 && l.ref[1][yb4] < 4) cnt[l.ref[1][yb4]]++;
        }
        cnt[0] += cnt[1];
        cnt[2] += cnt[3];
        return cnt[0] == cnt[2] ? 1 : (cnt[0] < cnt[2] ? 0 : 2);
    }

    public static int av1_get_fwd_ref_1_ctx(BlockContext a, BlockContext l, int yb4, int xb4,
                                            boolean have_top, boolean have_left) {
        int[] cnt = new int[2];
        if (have_top && a.intra[xb4] == 0) {
            if (a.ref[0][xb4] < 2) cnt[a.ref[0][xb4]]++;
            if (a.comp_type[xb4] != 0 && a.ref[1][xb4] < 2) cnt[a.ref[1][xb4]]++;
        }
        if (have_left && l.intra[yb4] == 0) {
            if (l.ref[0][yb4] < 2) cnt[l.ref[0][yb4]]++;
            if (l.comp_type[yb4] != 0 && l.ref[1][yb4] < 2) cnt[l.ref[1][yb4]]++;
        }
        return cnt[0] == cnt[1] ? 1 : (cnt[0] < cnt[1] ? 0 : 2);
    }

    public static int av1_get_fwd_ref_2_ctx(BlockContext a, BlockContext l, int yb4, int xb4,
                                            boolean have_top, boolean have_left) {
        int[] cnt = new int[2];
        if (have_top && a.intra[xb4] == 0) {
            if (Integer.compareUnsigned(a.ref[0][xb4] ^ 2, 2) < 0) cnt[a.ref[0][xb4] - 2]++;
            if (a.comp_type[xb4] != 0 && Integer.compareUnsigned(a.ref[1][xb4] ^ 2, 2) < 0) cnt[a.ref[1][xb4] - 2]++;
        }
        if (have_left && l.intra[yb4] == 0) {
            if (Integer.compareUnsigned(l.ref[0][yb4] ^ 2, 2) < 0) cnt[l.ref[0][yb4] - 2]++;
            if (l.comp_type[yb4] != 0 && Integer.compareUnsigned(l.ref[1][yb4] ^ 2, 2) < 0) cnt[l.ref[1][yb4] - 2]++;
        }
        return cnt[0] == cnt[1] ? 1 : (cnt[0] < cnt[1] ? 0 : 2);
    }

    public static int av1_get_bwd_ref_ctx(BlockContext a, BlockContext l, int yb4, int xb4,
                                          boolean have_top, boolean have_left) {
        int[] cnt = new int[3];
        if (have_top && a.intra[xb4] == 0) {
            if (a.ref[0][xb4] >= 4) cnt[a.ref[0][xb4] - 4]++;
            if (a.comp_type[xb4] != 0 && a.ref[1][xb4] >= 4) cnt[a.ref[1][xb4] - 4]++;
        }
        if (have_left && l.intra[yb4] == 0) {
            if (l.ref[0][yb4] >= 4) cnt[l.ref[0][yb4] - 4]++;
            if (l.comp_type[yb4] != 0 && l.ref[1][yb4] >= 4) cnt[l.ref[1][yb4] - 4]++;
        }
        cnt[1] += cnt[0];
        return cnt[2] == cnt[1] ? 1 : (cnt[1] < cnt[2] ? 0 : 2);
    }

    public static int av1_get_bwd_ref_1_ctx(BlockContext a, BlockContext l, int yb4, int xb4,
                                            boolean have_top, boolean have_left) {
        int[] cnt = new int[3];
        if (have_top && a.intra[xb4] == 0) {
            if (a.ref[0][xb4] >= 4) cnt[a.ref[0][xb4] - 4]++;
            if (a.comp_type[xb4] != 0 && a.ref[1][xb4] >= 4) cnt[a.ref[1][xb4] - 4]++;
        }
        if (have_left && l.intra[yb4] == 0) {
            if (l.ref[0][yb4] >= 4) cnt[l.ref[0][yb4] - 4]++;
            if (l.comp_type[yb4] != 0 && l.ref[1][yb4] >= 4) cnt[l.ref[1][yb4] - 4]++;
        }
        return cnt[0] == cnt[1] ? 1 : (cnt[0] < cnt[1] ? 0 : 2);
    }

    public static int av1_get_uni_p1_ctx(BlockContext a, BlockContext l, int yb4, int xb4,
                                         boolean have_top, boolean have_left) {
        int[] cnt = new int[3];
        if (have_top && a.intra[xb4] == 0) {
            if (Integer.compareUnsigned(a.ref[0][xb4] - 1, 3) < 0) cnt[a.ref[0][xb4] - 1]++;
            if (a.comp_type[xb4] != 0 && Integer.compareUnsigned(a.ref[1][xb4] - 1, 3) < 0) cnt[a.ref[1][xb4] - 1]++;
        }
        if (have_left && l.intra[yb4] == 0) {
            if (Integer.compareUnsigned(l.ref[0][yb4] - 1, 3) < 0) cnt[l.ref[0][yb4] - 1]++;
            if (l.comp_type[yb4] != 0 && Integer.compareUnsigned(l.ref[1][yb4] - 1, 3) < 0) cnt[l.ref[1][yb4] - 1]++;
        }
        cnt[1] += cnt[2];
        return cnt[0] == cnt[1] ? 1 : (cnt[0] < cnt[1] ? 0 : 2);
    }

    public static int get_drl_context(RefMvsCandidate[] ref_mv_stack, int ref_idx) {
        if (ref_mv_stack[ref_idx].weight >= 640)
            return ref_mv_stack[ref_idx + 1].weight < 640 ? 1 : 0;
        return ref_mv_stack[ref_idx + 1].weight < 640 ? 2 : 0;
    }

    public static int get_cur_frame_segid(int by, int bx, boolean have_top, boolean have_left,
                                          int[] seg_ctx, byte[] cur_seg_map, int stride) {
        int idx = bx + by * stride;
        if (have_left && have_top) {
            int l = cur_seg_map[idx - 1] & 0xFF;
            int a = cur_seg_map[idx - stride] & 0xFF;
            int al = cur_seg_map[idx - stride - 1] & 0xFF;
            if (l == a && al == l) seg_ctx[0] = 2;
            else if (l == a || al == l || a == al) seg_ctx[0] = 1;
            else seg_ctx[0] = 0;
            return a == al ? a : l;
        } else {
            seg_ctx[0] = 0;
            return have_left ? (cur_seg_map[idx - 1] & 0xFF)
                    : (have_top ? (cur_seg_map[idx - stride] & 0xFF) : 0);
        }
    }

    public static void fix_int_mv_precision(Mv mv) {
        mv.x = (short) ((mv.x - (mv.x >> 15) + 3) & ~7);
        mv.y = (short) ((mv.y - (mv.y >> 15) + 3) & ~7);
    }

    public static void fix_mv_precision(Dav1dFrameHeader hdr, Mv mv) {
        if (hdr.force_integer_mv != 0) {
            fix_int_mv_precision(mv);
        } else if (hdr.hp == 0) {
            mv.x = (short) ((mv.x - (mv.x >> 15)) & ~1);
            mv.y = (short) ((mv.y - (mv.y >> 15)) & ~1);
        }
    }

    public static Mv get_gmv_2d(Dav1dWarpedMotionParams gmv, int bx4, int by4,
                                int bw4, int bh4, Dav1dFrameHeader hdr) {
        switch (gmv.type) {
            case DAV1D_WM_TYPE_ROT_ZOOM:
            case DAV1D_WM_TYPE_AFFINE:
            default: {
                int x = bx4 * 4 + bw4 * 2 - 1;
                int y = by4 * 4 + bh4 * 2 - 1;
                int xc = (gmv.matrix[2] - (1 << 16)) * x + gmv.matrix[3] * y + gmv.matrix[0];
                int yc = (gmv.matrix[5] - (1 << 16)) * y + gmv.matrix[4] * x + gmv.matrix[1];
                int hp0 = hdr.hp == 0 ? 1 : 0;
                int shift = 16 - (3 - hp0);
                int round = (1 << shift) >> 1;
                Mv res = new Mv(
                        apply_sign(((Math.abs(yc) + round) >> shift) << hp0, yc),
                        apply_sign(((Math.abs(xc) + round) >> shift) << hp0, xc)
                );
                if (hdr.force_integer_mv != 0)
                    fix_int_mv_precision(res);
                return res;
            }
            case DAV1D_WM_TYPE_TRANSLATION: {
                Mv res = new Mv(gmv.matrix[0] >> 13, gmv.matrix[1] >> 13);
                if (hdr.force_integer_mv != 0)
                    fix_int_mv_precision(res);
                return res;
            }
            case DAV1D_WM_TYPE_IDENTITY:
                return new Mv(0, 0);
        }
    }
}
