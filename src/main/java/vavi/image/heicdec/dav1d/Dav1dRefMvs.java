/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec.dav1d;

import static vavi.image.heicdec.dav1d.Dav1dHeaders.*;


/**
 * Dav1dRefMvs — Port of dav1d refmvs.h and refmvs.c.
 */
public final class Dav1dRefMvs {

    private Dav1dRefMvs() {}

    private static final int[] DIV_MULT = {
           0, 16384, 8192, 5461, 4096, 3276, 2730, 2340,
        2048,  1820, 1638, 1489, 1365, 1260, 1170, 1092,
        1024,   963,  910,  862,  819,  780,  744,  712,
         682,   655,  630,  606,  585,  564,  546,  528
    };

    private static void add_spatial_candidate(RefMvsCandidate[] mvstack, int[] cnt,
                                              int weight, RefMvsBlock b,
                                              RefMvsRefPair ref, Mv[] gmv,
                                              int[] have_newmv_match,
                                              int[] have_refmv_match) {
        if (b.mv.mv[0].isInvalid()) return;

        if (ref.ref[1] == -1) {
            for (int n = 0; n < 2; n++) {
                if (b.ref.ref[n] == ref.ref[0]) {
                    Mv cand_mv = ((b.mf & 1) != 0 && !gmv[0].isInvalid()) ? gmv[0] : b.mv.mv[n];
                    have_refmv_match[0] = 1;
                    have_newmv_match[0] |= b.mf >>> 1;

                    int last = cnt[0];
                    for (int m = 0; m < last; m++) {
                        if (mvstack[m].mv.mv[0].equalsMv(cand_mv)) {
                            mvstack[m].weight += weight;
                            return;
                        }
                    }
                    if (last < 8) {
                        mvstack[last].mv.mv[0].set(cand_mv);
                        mvstack[last].weight = weight;
                        cnt[0] = last + 1;
                    }
                    return;
                }
            }
        } else if (b.ref.equalsPair(ref)) {
            Mv c0 = ((b.mf & 1) != 0 && !gmv[0].isInvalid()) ? gmv[0] : b.mv.mv[0];
            Mv c1 = ((b.mf & 1) != 0 && !gmv[1].isInvalid()) ? gmv[1] : b.mv.mv[1];

            have_refmv_match[0] = 1;
            have_newmv_match[0] |= b.mf >>> 1;

            int last = cnt[0];
            for (int n = 0; n < last; n++) {
                if (mvstack[n].mv.mv[0].equalsMv(c0) && mvstack[n].mv.mv[1].equalsMv(c1)) {
                    mvstack[n].weight += weight;
                    return;
                }
            }
            if (last < 8) {
                mvstack[last].mv.mv[0].set(c0);
                mvstack[last].mv.mv[1].set(c1);
                mvstack[last].weight = weight;
                cnt[0] = last + 1;
            }
        }
    }

    private static int scan_row(RefMvsCandidate[] mvstack, int[] cnt,
                                RefMvsRefPair ref, Mv[] gmv,
                                RefMvsBlock[] rArr, int bOff, int bw4, int w4,
                                int max_rows, int step,
                                int[] have_newmv_match, int[] have_refmv_match) {
        RefMvsBlock cand_b = rArr[bOff];
        int[] first_cand_b_dim = Dav1dTables.dav1d_block_dimensions[cand_b.bs];
        int cand_bw4 = first_cand_b_dim[0];
        int len = imax(step, imin(bw4, cand_bw4));

        if (bw4 <= cand_bw4) {
            int weight = bw4 == 1 ? 2 : imax(2, imin(2 * max_rows, first_cand_b_dim[1]));
            add_spatial_candidate(mvstack, cnt, len * weight, cand_b, ref, gmv,
                    have_newmv_match, have_refmv_match);
            return weight >> 1;
        }

        for (int x = 0; ; ) {
            add_spatial_candidate(mvstack, cnt, len * 2, cand_b, ref, gmv,
                    have_newmv_match, have_refmv_match);
            x += len;
            if (x >= w4) return 1;
            cand_b = rArr[bOff + x];
            cand_bw4 = Dav1dTables.dav1d_block_dimensions[cand_b.bs][0];
            len = imax(step, cand_bw4);
        }
    }

    private static int scan_col(RefMvsCandidate[] mvstack, int[] cnt,
                                RefMvsRefPair ref, Mv[] gmv,
                                RefMvsBlock[] rArr, int[] rOffs, int rIdxBase,
                                int bh4, int h4, int bx4, int max_cols, int step,
                                int[] have_newmv_match, int[] have_refmv_match) {
        RefMvsBlock cand_b = rArr[rOffs[rIdxBase] + bx4];
        int[] first_cand_b_dim = Dav1dTables.dav1d_block_dimensions[cand_b.bs];
        int cand_bh4 = first_cand_b_dim[1];
        int len = imax(step, imin(bh4, cand_bh4));

        if (bh4 <= cand_bh4) {
            int weight = bh4 == 1 ? 2 : imax(2, imin(2 * max_cols, first_cand_b_dim[0]));
            add_spatial_candidate(mvstack, cnt, len * weight, cand_b, ref, gmv,
                    have_newmv_match, have_refmv_match);
            return weight >> 1;
        }

        for (int y = 0; ; ) {
            add_spatial_candidate(mvstack, cnt, len * 2, cand_b, ref, gmv,
                    have_newmv_match, have_refmv_match);
            y += len;
            if (y >= h4) return 1;
            cand_b = rArr[rOffs[rIdxBase + y] + bx4];
            cand_bh4 = Dav1dTables.dav1d_block_dimensions[cand_b.bs][1];
            len = imax(step, cand_bh4);
        }
    }

    private static Mv mv_projection(Mv mv, int num, int den) {
        int frac = num * DIV_MULT[den];
        int y = mv.y * frac;
        int x = mv.x * frac;
        return new Mv(
                iclip((y + 8192 + (y >> 31)) >> 14, -0x3fff, 0x3fff),
                iclip((x + 8192 + (x >> 31)) >> 14, -0x3fff, 0x3fff)
        );
    }

    private static void add_temporal_candidate(RefMvsFrame rf,
                                               RefMvsCandidate[] mvstack, int[] cnt,
                                               RefMvsTemporalBlock rb,
                                               RefMvsRefPair ref, int[] globalmv_ctx,
                                               Mv[] gmv, int weight) {
        if (rb.mv.isInvalid()) return;

        Mv mv = mv_projection(rb.mv, rf.pocdiff[ref.ref[0] - 1], rb.ref);
        Dav1dEnv.fix_mv_precision(rf.frm_hdr, mv);

        int last = cnt[0];
        if (ref.ref[1] == -1) {
            if (globalmv_ctx != null) {
                globalmv_ctx[0] = (Math.abs(mv.x - gmv[0].x) | Math.abs(mv.y - gmv[0].y)) >= 16 ? 1 : 0;
            }
            for (int n = 0; n < last; n++) {
                if (mvstack[n].mv.mv[0].equalsMv(mv)) {
                    mvstack[n].weight += weight;
                    return;
                }
            }
            if (last < 8) {
                mvstack[last].mv.mv[0].set(mv);
                mvstack[last].weight = weight;
                cnt[0] = last + 1;
            }
        } else {
            Mv mv1 = mv_projection(rb.mv, rf.pocdiff[ref.ref[1] - 1], rb.ref);
            Dav1dEnv.fix_mv_precision(rf.frm_hdr, mv1);

            for (int n = 0; n < last; n++) {
                if (mvstack[n].mv.mv[0].equalsMv(mv) && mvstack[n].mv.mv[1].equalsMv(mv1)) {
                    mvstack[n].weight += weight;
                    return;
                }
            }
            if (last < 8) {
                mvstack[last].mv.mv[0].set(mv);
                mvstack[last].mv.mv[1].set(mv1);
                mvstack[last].weight = weight;
                cnt[0] = last + 1;
            }
        }
    }

    private static void add_compound_extended_candidate(RefMvsCandidate[] mvstack, int sameOff,
                                                        int[] same_count, RefMvsBlock cand_b,
                                                        int sign0, int sign1,
                                                        RefMvsRefPair ref, int[] sign_bias) {
        int diffOff = sameOff + 2;
        for (int n = 0; n < 2; n++) {
            int cand_ref = cand_b.ref.ref[n];
            if (cand_ref <= 0) break;

            int cy = cand_b.mv.mv[n].y;
            int cx = cand_b.mv.mv[n].x;
            if (cand_ref == ref.ref[0]) {
                if (same_count[0] < 2)
                    mvstack[sameOff + same_count[0]++].mv.mv[0].set(cy, cx);
                if (same_count[3] < 2) {
                    if ((sign1 ^ sign_bias[cand_ref - 1]) != 0) {
                        cy = -cy;
                        cx = -cx;
                    }
                    mvstack[diffOff + same_count[3]++].mv.mv[1].set(cy, cx);
                }
            } else if (cand_ref == ref.ref[1]) {
                if (same_count[1] < 2)
                    mvstack[sameOff + same_count[1]++].mv.mv[1].set(cy, cx);
                if (same_count[2] < 2) {
                    if ((sign0 ^ sign_bias[cand_ref - 1]) != 0) {
                        cy = -cy;
                        cx = -cx;
                    }
                    mvstack[diffOff + same_count[2]++].mv.mv[0].set(cy, cx);
                }
            } else {
                int icy = -cy, icx = -cx;
                if (same_count[2] < 2) {
                    if ((sign0 ^ sign_bias[cand_ref - 1]) != 0)
                        mvstack[diffOff + same_count[2]++].mv.mv[0].set(icy, icx);
                    else
                        mvstack[diffOff + same_count[2]++].mv.mv[0].set(cy, cx);
                }
                if (same_count[3] < 2) {
                    if ((sign1 ^ sign_bias[cand_ref - 1]) != 0)
                        mvstack[diffOff + same_count[3]++].mv.mv[1].set(icy, icx);
                    else
                        mvstack[diffOff + same_count[3]++].mv.mv[1].set(cy, cx);
                }
            }
        }
    }

    private static void add_single_extended_candidate(RefMvsCandidate[] mvstack, int[] cnt,
                                                      RefMvsBlock cand_b, int sign, int[] sign_bias) {
        for (int n = 0; n < 2; n++) {
            int cand_ref = cand_b.ref.ref[n];
            if (cand_ref <= 0) break;

            int cy = cand_b.mv.mv[n].y;
            int cx = cand_b.mv.mv[n].x;
            if ((sign ^ sign_bias[cand_ref - 1]) != 0) {
                cy = -cy;
                cx = -cx;
            }
            int candN = (cy & 0xFFFF) | ((cx & 0xFFFF) << 16);
            int last = cnt[0];
            int m;
            for (m = 0; m < last; m++) {
                if (mvstack[m].mv.mv[0].toInt() == candN) break;
            }
            if (m == last) {
                mvstack[m].mv.mv[0].set(cy, cx);
                mvstack[m].weight = 2;
                cnt[0] = last + 1;
            }
        }
    }

    public static void dav1d_refmvs_find(RefMvsTile rt,
                                         RefMvsCandidate[] mvstack, int[] cnt, int[] ctx,
                                         RefMvsRefPair ref, int bs, int edge_flags,
                                         int by4, int bx4) {
        RefMvsFrame rf = rt.rf;
        int[] b_dim = Dav1dTables.dav1d_block_dimensions[bs];
        int bw4 = b_dim[0], w4 = imin(imin(bw4, 16), rt.tile_col_end - bx4);
        int bh4 = b_dim[1], h4 = imin(imin(bh4, 16), rt.tile_row_end - by4);
        Mv[] gmv = { new Mv(), new Mv() };
        Mv[] tgmv = { new Mv(), new Mv() };

        cnt[0] = 0;
        if (ref.ref[0] > 0) {
            tgmv[0] = Dav1dEnv.get_gmv_2d(rf.frm_hdr.gmv[ref.ref[0] - 1], bx4, by4, bw4, bh4, rf.frm_hdr);
            if (rf.frm_hdr.gmv[ref.ref[0] - 1].type > DAV1D_WM_TYPE_TRANSLATION)
                gmv[0].set(tgmv[0]);
            else
                gmv[0].setInvalid();
        } else {
            tgmv[0].setZero();
            gmv[0].setInvalid();
        }
        if (ref.ref[1] > 0) {
            tgmv[1] = Dav1dEnv.get_gmv_2d(rf.frm_hdr.gmv[ref.ref[1] - 1], bx4, by4, bw4, bh4, rf.frm_hdr);
            if (rf.frm_hdr.gmv[ref.ref[1] - 1].type > DAV1D_WM_TYPE_TRANSLATION)
                gmv[1].set(tgmv[1]);
            else
                gmv[1].setInvalid();
        }

        int[] have_newmv = { 0 };
        int[] have_col_mvs = { 0 };
        int[] have_row_mvs = { 0 };
        int max_rows = 0, n_rows = -1;
        int b_top_off = -1;
        if (by4 > rt.tile_row_start) {
            max_rows = imin((by4 - rt.tile_row_start + 1) >> 1, 2 + (bh4 > 1 ? 1 : 0));
            b_top_off = rt.r_off[(by4 & 31) - 1 + 5] + bx4;
            n_rows = scan_row(mvstack, cnt, ref, gmv, rf.r, b_top_off,
                    bw4, w4, max_rows, bw4 >= 16 ? 4 : 1,
                    have_newmv, have_row_mvs);
        }

        int max_cols = 0, n_cols = -1;
        int b_left_base = (by4 & 31) + 5;
        if (bx4 > rt.tile_col_start) {
            max_cols = imin((bx4 - rt.tile_col_start + 1) >> 1, 2 + (bw4 > 1 ? 1 : 0));
            n_cols = scan_col(mvstack, cnt, ref, gmv, rf.r, rt.r_off, b_left_base,
                    bh4, h4, bx4 - 1, max_cols, bh4 >= 16 ? 4 : 1,
                    have_newmv, have_col_mvs);
        }

        // top/right
        if (n_rows != -1 && (edge_flags & EDGE_I444_TOP_HAS_RIGHT) != 0 &&
            imax(bw4, bh4) <= 16 && bw4 + bx4 < rt.tile_col_end) {
            add_spatial_candidate(mvstack, cnt, 4, rf.r[b_top_off + bw4], ref, gmv,
                    have_newmv, have_row_mvs);
        }

        int nearest_match = have_col_mvs[0] + have_row_mvs[0];
        int nearest_cnt = cnt[0];
        for (int n = 0; n < nearest_cnt; n++)
            mvstack[n].weight += 640;

        // temporal
        int[] globalmv_ctx = { rf.frm_hdr.use_ref_frame_mvs };
        if (rf.use_ref_frame_mvs != 0) {
            int stride = rf.rp_stride;
            int by8 = by4 >> 1, bx8 = bx4 >> 1;
            int rbi = rt.rp_proj_off + (by8 & 15) * stride + bx8;
            int rb = rbi;
            int step_h = bw4 >= 16 ? 2 : 1, step_v = bh4 >= 16 ? 2 : 1;
            int w8 = imin((w4 + 1) >> 1, 8), h8 = imin((h4 + 1) >> 1, 8);

            RefMvsTemporalBlock run = rf.rp_proj[rb];
            int run_len = 1;
            int[] run_gmv_ctx = globalmv_ctx;
            for (int y = 0; y < h8; y += step_v) {
                for (int x = y != 0 ? 0 : step_h; x < w8; x += step_h) {
                    RefMvsTemporalBlock cur = rf.rp_proj[rb + x];
                    int mvn = cur.mv.toInt();
                    if (mvn == run.mv.toInt() && (mvn == INVALID_MV || cur.ref == run.ref)) {
                        run_len++;
                        continue;
                    }
                    add_temporal_candidate(rf, mvstack, cnt, run, ref, run_gmv_ctx, tgmv, 2 * run_len);
                    run_gmv_ctx = null;
                    run = cur;
                    run_len = 1;
                }
                rb += stride * step_v;
            }
            add_temporal_candidate(rf, mvstack, cnt, run, ref, run_gmv_ctx, tgmv, 2 * run_len);

            if (imin(bw4, bh4) >= 2 && imax(bw4, bh4) < 16) {
                int bh8 = bh4 >> 1, bw8 = bw4 >> 1;
                rb = rbi + bh8 * stride;
                boolean has_bottom = by8 + bh8 < imin(rt.tile_row_end >> 1, (by8 & ~7) + 8);
                if (has_bottom && bx8 - 1 >= imax(rt.tile_col_start >> 1, bx8 & ~7)) {
                    add_temporal_candidate(rf, mvstack, cnt, rf.rp_proj[rb - 1], ref, null, null, 2);
                }
                if (bx8 + bw8 < imin(rt.tile_col_end >> 1, (bx8 & ~7) + 8)) {
                    if (has_bottom) {
                        add_temporal_candidate(rf, mvstack, cnt, rf.rp_proj[rb + bw8], ref, null, null, 2);
                    }
                    if (by8 + bh8 - 1 < imin(rt.tile_row_end >> 1, (by8 & ~7) + 8)) {
                        add_temporal_candidate(rf, mvstack, cnt, rf.rp_proj[rb + bw8 - stride], ref, null, null, 2);
                    }
                }
            }
        }

        // top/left
        int[] dummy_newmv = { 0 };
        if ((n_rows | n_cols) != -1) {
            add_spatial_candidate(mvstack, cnt, 4, rf.r[b_top_off - 1], ref, gmv,
                    dummy_newmv, have_row_mvs);
        }

        // secondary top & left edges
        for (int n = 2; n <= 3; n++) {
            if (Integer.compareUnsigned(n, n_rows) > 0 && Integer.compareUnsigned(n, max_rows) <= 0) {
                int rowIdx = (((by4 & 31) - 2 * n + 1) | 1) + 5;
                n_rows += scan_row(mvstack, cnt, ref, gmv, rf.r, rt.r_off[rowIdx] + (bx4 | 1),
                        bw4, w4, 1 + max_rows - n, bw4 >= 16 ? 4 : 2,
                        dummy_newmv, have_row_mvs);
            }
            if (Integer.compareUnsigned(n, n_cols) > 0 && Integer.compareUnsigned(n, max_cols) <= 0) {
                n_cols += scan_col(mvstack, cnt, ref, gmv, rf.r, rt.r_off, ((by4 & 31) | 1) + 5,
                        bh4, h4, (bx4 - n * 2 + 1) | 1, 1 + max_cols - n, bh4 >= 16 ? 4 : 2,
                        dummy_newmv, have_col_mvs);
            }
        }

        int ref_match_count = have_col_mvs[0] + have_row_mvs[0];
        int refmv_ctx, newmv_ctx;
        switch (nearest_match) {
            case 0:
                refmv_ctx = imin(2, ref_match_count);
                newmv_ctx = ref_match_count > 0 ? 1 : 0;
                break;
            case 1:
                refmv_ctx = imin(ref_match_count * 3, 4);
                newmv_ctx = 3 - have_newmv[0];
                break;
            default:
                refmv_ctx = 5;
                newmv_ctx = 5 - have_newmv[0];
                break;
        }

        // sort nearest
        int len = nearest_cnt;
        while (len > 0) {
            int last = 0;
            for (int n = 1; n < len; n++) {
                if (mvstack[n - 1].weight < mvstack[n].weight) {
                    RefMvsCandidate tmp = mvstack[n - 1];
                    mvstack[n - 1] = mvstack[n];
                    mvstack[n] = tmp;
                    last = n;
                }
            }
            len = last;
        }
        // sort secondary
        len = cnt[0];
        while (len > nearest_cnt) {
            int last = nearest_cnt;
            for (int n = nearest_cnt + 1; n < len; n++) {
                if (mvstack[n - 1].weight < mvstack[n].weight) {
                    RefMvsCandidate tmp = mvstack[n - 1];
                    mvstack[n - 1] = mvstack[n];
                    mvstack[n] = tmp;
                    last = n;
                }
            }
            len = last;
        }

        if (ref.ref[1] > 0) {
            if (cnt[0] < 2) {
                int sign0 = rf.sign_bias[ref.ref[0] - 1];
                int sign1 = rf.sign_bias[ref.ref[1] - 1];
                int sz4 = imin(w4, h4);
                int sameOff = cnt[0];
                int[] same_count = new int[4];

                if (n_rows != -1) {
                    for (int x = 0; x < sz4; ) {
                        RefMvsBlock cand_b = rf.r[b_top_off + x];
                        add_compound_extended_candidate(mvstack, sameOff, same_count, cand_b,
                                sign0, sign1, ref, rf.sign_bias);
                        x += Dav1dTables.dav1d_block_dimensions[cand_b.bs][0];
                    }
                }
                if (n_cols != -1) {
                    for (int y = 0; y < sz4; ) {
                        RefMvsBlock cand_b = rf.r[rt.r_off[b_left_base + y] + bx4 - 1];
                        add_compound_extended_candidate(mvstack, sameOff, same_count, cand_b,
                                sign0, sign1, ref, rf.sign_bias);
                        y += Dav1dTables.dav1d_block_dimensions[cand_b.bs][1];
                    }
                }

                int diffOff = sameOff + 2;
                for (int n = 0; n < 2; n++) {
                    int m = same_count[n];
                    if (m >= 2) continue;
                    int l = same_count[2 + n];
                    if (l != 0) {
                        mvstack[sameOff + m].mv.mv[n].set(mvstack[diffOff].mv.mv[n]);
                        if (++m == 2) continue;
                        if (l == 2) {
                            mvstack[sameOff + 1].mv.mv[n].set(mvstack[diffOff + 1].mv.mv[n]);
                            continue;
                        }
                    }
                    do {
                        mvstack[sameOff + m].mv.mv[n].set(tgmv[n]);
                    } while (++m < 2);
                }

                int n = cnt[0];
                if (n == 1 && mvstack[0].mv.equalsPair(mvstack[sameOff].mv)) {
                    mvstack[1].mv.set(mvstack[2].mv);
                }
                do {
                    mvstack[n].weight = 2;
                } while (++n < 2);
                cnt[0] = 2;
            }

            int left = -(bx4 + bw4 + 4) * 4 * 8;
            int right = (rf.iw4 - bx4 + 4) * 4 * 8;
            int top = -(by4 + bh4 + 4) * 4 * 8;
            int bottom = (rf.ih4 - by4 + 4) * 4 * 8;

            int n_refmvs = cnt[0];
            for (int n = 0; n < n_refmvs; n++) {
                mvstack[n].mv.mv[0].x = (short) iclip(mvstack[n].mv.mv[0].x, left, right);
                mvstack[n].mv.mv[0].y = (short) iclip(mvstack[n].mv.mv[0].y, top, bottom);
                mvstack[n].mv.mv[1].x = (short) iclip(mvstack[n].mv.mv[1].x, left, right);
                mvstack[n].mv.mv[1].y = (short) iclip(mvstack[n].mv.mv[1].y, top, bottom);
            }

            switch (refmv_ctx >> 1) {
                case 0: ctx[0] = imin(newmv_ctx, 1); break;
                case 1: ctx[0] = 1 + imin(newmv_ctx, 3); break;
                default: ctx[0] = iclip(3 + newmv_ctx, 4, 7); break;
            }
            return;
        } else if (cnt[0] < 2 && ref.ref[0] > 0) {
            int sign = rf.sign_bias[ref.ref[0] - 1];
            int sz4 = imin(w4, h4);
            if (n_rows != -1) {
                for (int x = 0; x < sz4 && cnt[0] < 2; ) {
                    RefMvsBlock cand_b = rf.r[b_top_off + x];
                    add_single_extended_candidate(mvstack, cnt, cand_b, sign, rf.sign_bias);
                    x += Dav1dTables.dav1d_block_dimensions[cand_b.bs][0];
                }
            }
            if (n_cols != -1) {
                for (int y = 0; y < sz4 && cnt[0] < 2; ) {
                    RefMvsBlock cand_b = rf.r[rt.r_off[b_left_base + y] + bx4 - 1];
                    add_single_extended_candidate(mvstack, cnt, cand_b, sign, rf.sign_bias);
                    y += Dav1dTables.dav1d_block_dimensions[cand_b.bs][1];
                }
            }
        }

        int n_refmvs = cnt[0];
        if (n_refmvs > 0) {
            int left = -(bx4 + bw4 + 4) * 4 * 8;
            int right = (rf.iw4 - bx4 + 4) * 4 * 8;
            int top = -(by4 + bh4 + 4) * 4 * 8;
            int bottom = (rf.ih4 - by4 + 4) * 4 * 8;
            for (int n = 0; n < n_refmvs; n++) {
                mvstack[n].mv.mv[0].x = (short) iclip(mvstack[n].mv.mv[0].x, left, right);
                mvstack[n].mv.mv[0].y = (short) iclip(mvstack[n].mv.mv[0].y, top, bottom);
            }
        }

        for (int n = cnt[0]; n < 2; n++)
            mvstack[n].mv.mv[0].set(tgmv[0]);

        ctx[0] = (refmv_ctx << 4) | (globalmv_ctx[0] << 3) | newmv_ctx;
    }

    public static void dav1d_refmvs_tile_sbrow_init(RefMvsTile rt, RefMvsFrame rf,
                                                    int tile_col_start4, int tile_col_end4,
                                                    int tile_row_start4, int tile_row_end4,
                                                    int sby) {
        rt.rp_proj_off = 0;
        int r_stride = rf.rp_stride * 2;
        int r = 0;
        int sbsz = rf.sbsz;
        int off = (sbsz * sby) & 16;
        for (int i = 0; i < sbsz; i++, r += r_stride) {
            rt.r_off[off + 5 + i] = r;
            rt.r_valid[off + 5 + i] = true;
        }
        rt.r_off[off] = r; rt.r_valid[off] = true; r += r_stride;
        rt.r_off[off + 1] = -1; rt.r_valid[off + 1] = false;
        rt.r_off[off + 2] = r; rt.r_valid[off + 2] = true; r += r_stride;
        rt.r_off[off + 3] = -1; rt.r_valid[off + 3] = false;
        rt.r_off[off + 4] = r; rt.r_valid[off + 4] = true;
        if ((sby & 1) != 0) {
            swapRow(rt, off, off + sbsz);
            swapRow(rt, off + 2, off + sbsz + 2);
            swapRow(rt, off + 4, off + sbsz + 4);
        }

        rt.rf = rf;
        rt.tile_row_start = tile_row_start4;
        rt.tile_row_end = imin(tile_row_end4, rf.ih4);
        rt.tile_col_start = tile_col_start4;
        rt.tile_col_end = imin(tile_col_end4, rf.iw4);
    }

    private static void swapRow(RefMvsTile rt, int a, int b) {
        int to = rt.r_off[a]; rt.r_off[a] = rt.r_off[b]; rt.r_off[b] = to;
        boolean tv = rt.r_valid[a]; rt.r_valid[a] = rt.r_valid[b]; rt.r_valid[b] = tv;
    }

    public static void load_tmvs(RefMvsFrame rf, int col_start8, int col_end8,
                                 int row_start8, int row_end8) {
        row_end8 = imin(row_end8, rf.ih8);
        int col_start8i = imax(col_start8 - 8, 0);
        int col_end8i = imin(col_end8 + 8, rf.iw8);

        int stride = rf.rp_stride;
        int rp_proj = (row_start8 & 15) * stride;
        for (int y = row_start8; y < row_end8; y++) {
            for (int x = col_start8; x < col_end8; x++)
                rf.rp_proj[rp_proj + x].mv.setInvalid();
            rp_proj += stride;
        }

        for (int n = 0; n < rf.n_mfmvs; n++) {
            int ref2cur = rf.mfmv_ref2cur[n];
            if (ref2cur == INVALID_REF2CUR) continue;

            int ref = rf.mfmv_ref[n];
            int ref_sign = ref - 4;
            RefMvsTemporalBlock[] refArr = rf.rp_ref[ref];
            int r = row_start8 * stride;
            for (int y = row_start8; y < row_end8; y++) {
                int y_sb_align = y & ~7;
                int y_proj_start = imax(y_sb_align, row_start8);
                int y_proj_end = imin(y_sb_align + 8, row_end8);
                for (int x = col_start8i; x < col_end8i; x++) {
                    int rbIdx = r + x;
                    RefMvsTemporalBlock rb = refArr[rbIdx];
                    int b_ref = rb.ref;
                    if (b_ref == 0) continue;
                    int ref2ref = rf.mfmv_ref2ref[n][b_ref - 1];
                    if (ref2ref == 0) continue;
                    Mv b_mv = rb.mv;
                    int b_mv_n = b_mv.toInt();
                    Mv offset = mv_projection(b_mv, ref2cur, ref2ref);
                    int pos_x = x + apply_sign(Math.abs(offset.x) >> 6, offset.x ^ ref_sign);
                    int pos_y = y + apply_sign(Math.abs(offset.y) >> 6, offset.y ^ ref_sign);
                    if (pos_y >= y_proj_start && pos_y < y_proj_end) {
                        int pos = (pos_y & 15) * stride;
                        for (;;) {
                            int x_sb_align = x & ~7;
                            if (pos_x >= imax(x_sb_align - 8, col_start8) &&
                                pos_x < imin(x_sb_align + 16, col_end8)) {
                                rf.rp_proj[pos + pos_x].mv.set(refArr[rbIdx].mv);
                                rf.rp_proj[pos + pos_x].ref = ref2ref;
                            }
                            if (++x >= col_end8i) break;
                            rbIdx++;
                            if (refArr[rbIdx].ref != b_ref || refArr[rbIdx].mv.toInt() != b_mv_n) break;
                            pos_x++;
                        }
                    } else {
                        for (;;) {
                            if (++x >= col_end8i) break;
                            rbIdx++;
                            if (refArr[rbIdx].ref != b_ref || refArr[rbIdx].mv.toInt() != b_mv_n) break;
                        }
                    }
                    x--;
                }
                r += stride;
            }
        }
    }

    public static void dav1d_refmvs_save_tmvs(RefMvsTile rt, int col_start8, int col_end8,
                                              int row_start8, int row_end8) {
        RefMvsFrame rf = rt.rf;
        row_end8 = imin(row_end8, rf.ih8);
        col_end8 = imin(col_end8, rf.iw8);

        int stride = rf.rp_stride;
        int[] ref_sign = rf.mfmv_sign;
        int rpOff = row_start8 * stride;
        for (int y = row_start8; y < row_end8; y++) {
            int bOff = rt.r_off[6 + (y & 15) * 2];
            for (int x = col_start8; x < col_end8; ) {
                RefMvsBlock cand_b = rf.r[bOff + x * 2 + 1];
                int bw8 = (Dav1dTables.dav1d_block_dimensions[cand_b.bs][0] + 1) >> 1;
                if (cand_b.ref.ref[1] > 0 && ref_sign[cand_b.ref.ref[1] - 1] != 0 &&
                    (Math.abs(cand_b.mv.mv[1].y) | Math.abs(cand_b.mv.mv[1].x)) < 4096) {
                    for (int n = 0; n < bw8; n++, x++) {
                        rf.rp[rpOff + x].mv.set(cand_b.mv.mv[1]);
                        rf.rp[rpOff + x].ref = cand_b.ref.ref[1];
                    }
                } else if (cand_b.ref.ref[0] > 0 && ref_sign[cand_b.ref.ref[0] - 1] != 0 &&
                           (Math.abs(cand_b.mv.mv[0].y) | Math.abs(cand_b.mv.mv[0].x)) < 4096) {
                    for (int n = 0; n < bw8; n++, x++) {
                        rf.rp[rpOff + x].mv.set(cand_b.mv.mv[0]);
                        rf.rp[rpOff + x].ref = cand_b.ref.ref[0];
                    }
                } else {
                    for (int n = 0; n < bw8; n++, x++) {
                        rf.rp[rpOff + x].mv.setZero();
                        rf.rp[rpOff + x].ref = 0;
                    }
                }
            }
            rpOff += stride;
        }
    }

    public static void splat_mv(RefMvsTile rt, int rStartIdx, RefMvsBlock rmv,
                                int bx4, int bw4, int bh4) {
        RefMvsBlock[] rArr = rt.rf.r;
        for (int y = 0; y < bh4; y++) {
            int rowOff = rt.r_off[rStartIdx + y] + bx4;
            for (int x = 0; x < bw4; x++) {
                rArr[rowOff + x].copyFrom(rmv);
            }
        }
    }

    public static int dav1d_refmvs_init_frame(RefMvsFrame rf,
                                              Dav1dSequenceHeader seq_hdr,
                                              Dav1dFrameHeader frm_hdr,
                                              int[] ref_poc,
                                              RefMvsTemporalBlock[] rp,
                                              int[][] ref_ref_poc,
                                              RefMvsTemporalBlock[][] rp_ref) {
        int rp_stride = ((frm_hdr.width[0] + 127) & ~127) >> 3;
        int n_blocks = rp_stride;

        rf.sbsz = 16 << seq_hdr.sb128;
        rf.frm_hdr = frm_hdr;
        rf.iw8 = (frm_hdr.width[0] + 7) >> 3;
        rf.ih8 = (frm_hdr.height + 7) >> 3;
        rf.iw4 = rf.iw8 << 1;
        rf.ih4 = rf.ih8 << 1;
        rf.rp = rp;
        rf.rp_stride = rp_stride;
        rf.r_stride = rp_stride * 2;
        rf.n_tile_threads = 1;
        rf.n_frame_threads = 1;

        if (n_blocks != rf.n_blocks) {
            int rLen = 35 * 2 * n_blocks;
            rf.r = new RefMvsBlock[rLen];
            for (int i = 0; i < rLen; i++) rf.r[i] = new RefMvsBlock();
            int rpProjLen = 16 * n_blocks;
            rf.rp_proj = new RefMvsTemporalBlock[rpProjLen];
            for (int i = 0; i < rpProjLen; i++) rf.rp_proj[i] = new RefMvsTemporalBlock();
            rf.n_blocks = n_blocks;
        }

        int poc = frm_hdr.frame_offset;
        for (int i = 0; i < 7; i++) {
            int poc_diff = Dav1dEnv.get_poc_diff(seq_hdr.order_hint_n_bits, ref_poc[i], poc);
            rf.sign_bias[i] = poc_diff > 0 ? 1 : 0;
            rf.mfmv_sign[i] = poc_diff < 0 ? 1 : 0;
            rf.pocdiff[i] = iclip(Dav1dEnv.get_poc_diff(seq_hdr.order_hint_n_bits, poc, ref_poc[i]), -31, 31);
        }

        rf.n_mfmvs = 0;
        for (int i = 0; i < 7; i++) rf.rp_ref[i] = rp_ref[i];
        if (frm_hdr.use_ref_frame_mvs != 0 && seq_hdr.order_hint_n_bits != 0) {
            int total = 2;
            if (rp_ref[0] != null && ref_ref_poc[0][6] != ref_poc[3]) {
                rf.mfmv_ref[rf.n_mfmvs++] = 0;
                total = 3;
            }
            if (rp_ref[4] != null && Dav1dEnv.get_poc_diff(seq_hdr.order_hint_n_bits, ref_poc[4], frm_hdr.frame_offset) > 0) {
                rf.mfmv_ref[rf.n_mfmvs++] = 4;
            }
            if (rp_ref[5] != null && Dav1dEnv.get_poc_diff(seq_hdr.order_hint_n_bits, ref_poc[5], frm_hdr.frame_offset) > 0) {
                rf.mfmv_ref[rf.n_mfmvs++] = 5;
            }
            if (rf.n_mfmvs < total && rp_ref[6] != null &&
                Dav1dEnv.get_poc_diff(seq_hdr.order_hint_n_bits, ref_poc[6], frm_hdr.frame_offset) > 0) {
                rf.mfmv_ref[rf.n_mfmvs++] = 6;
            }
            if (rf.n_mfmvs < total && rp_ref[1] != null) {
                rf.mfmv_ref[rf.n_mfmvs++] = 1;
            }

            for (int n = 0; n < rf.n_mfmvs; n++) {
                int rpoc = ref_poc[rf.mfmv_ref[n]];
                int diff1 = Dav1dEnv.get_poc_diff(seq_hdr.order_hint_n_bits, rpoc, frm_hdr.frame_offset);
                if (Math.abs(diff1) > 31) {
                    rf.mfmv_ref2cur[n] = INVALID_REF2CUR;
                } else {
                    rf.mfmv_ref2cur[n] = rf.mfmv_ref[n] < 4 ? -diff1 : diff1;
                    for (int m = 0; m < 7; m++) {
                        int rrpoc = ref_ref_poc[rf.mfmv_ref[n]][m];
                        int diff2 = Dav1dEnv.get_poc_diff(seq_hdr.order_hint_n_bits, rpoc, rrpoc);
                        rf.mfmv_ref2ref[n][m] = Integer.compareUnsigned(diff2, 31) > 0 ? 0 : diff2;
                    }
                }
            }
        }
        rf.use_ref_frame_mvs = rf.n_mfmvs > 0 ? 1 : 0;
        return 0;
    }
}
