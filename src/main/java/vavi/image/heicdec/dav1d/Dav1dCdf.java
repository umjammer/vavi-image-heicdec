/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec.dav1d;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;

import static vavi.image.heicdec.dav1d.Dav1dHeaders.*;


/**
 * Dav1dCdf — Port of dav1d cdf.h and cdf.c.
 */
public final class Dav1dCdf {

    private Dav1dCdf() {}

    private static final CdfModeContext DEFAULT_MODE = new CdfModeContext();
    private static final CdfMvComponent DEFAULT_MV_COMP = new CdfMvComponent();
    private static final int[] DEFAULT_MV_JOINT = new int[N_MV_JOINTS];
    private static final int[][][] DEFAULT_KFYM = new int[5][5][N_INTRA_PRED_MODES + 3];
    private static final CdfCoefContext[] DEFAULT_COEF = {
            new CdfCoefContext(), new CdfCoefContext(), new CdfCoefContext(), new CdfCoefContext()
    };

    static {
        try (InputStream is = Dav1dCdf.class.getResourceAsStream("cdf.bin")) {
            if (is == null) throw new IllegalStateException("Missing dav1d cdf.bin resource");
            DataInputStream in = new DataInputStream(is);
            readCdfMode(in, DEFAULT_MODE);
            readCdfMvComp(in, DEFAULT_MV_COMP);
            readU16_1d(in, DEFAULT_MV_JOINT);
            readU16_3d(in, DEFAULT_KFYM);
            for (int qcat = 0; qcat < 4; qcat++) {
                readCdfCoef(in, DEFAULT_COEF[qcat]);
            }
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static void readU16_1d(DataInputStream in, int[] a) throws IOException {
        for (int i = 0; i < a.length; i++) a[i] = in.readUnsignedShort();
    }
    private static void readU16_2d(DataInputStream in, int[][] a) throws IOException {
        for (int[] r : a) readU16_1d(in, r);
    }
    private static void readU16_3d(DataInputStream in, int[][][] a) throws IOException {
        for (int[][] r : a) readU16_2d(in, r);
    }
    private static void readU16_4d(DataInputStream in, int[][][][] a) throws IOException {
        for (int[][][] r : a) readU16_3d(in, r);
    }

    private static void readCdfMode(DataInputStream in, CdfModeContext m) throws IOException {
        readU16_3d(in, m.uv_mode);
        readU16_3d(in, m.partition);
        readU16_2d(in, m.cfl_alpha);
        readU16_2d(in, m.txtp_inter1);
        readU16_1d(in, m.txtp_inter2);
        readU16_3d(in, m.txtp_intra1);
        readU16_3d(in, m.txtp_intra2);
        readU16_1d(in, m.cfl_sign);
        readU16_2d(in, m.angle_delta);
        readU16_1d(in, m.filter_intra);
        readU16_2d(in, m.seg_id);
        readU16_3d(in, m.pal_sz);
        readU16_4d(in, m.color_map);
        readU16_3d(in, m.txsz);
        readU16_1d(in, m.delta_q);
        readU16_2d(in, m.delta_lf);
        readU16_1d(in, m.restore_switchable);
        readU16_1d(in, m.restore_wiener);
        readU16_1d(in, m.restore_sgrproj);
        readU16_2d(in, m.txtp_inter3);
        readU16_2d(in, m.use_filter_intra);
        readU16_3d(in, m.txpart);
        readU16_2d(in, m.skip);
        readU16_3d(in, m.pal_y);
        readU16_2d(in, m.pal_uv);
        readU16_1d(in, m.intrabc);
        readU16_2d(in, m.y_mode);
        readU16_2d(in, m.wedge_idx);
        readU16_2d(in, m.comp_inter_mode);
        readU16_3d(in, m.filter);
        readU16_2d(in, m.interintra_mode);
        readU16_2d(in, m.motion_mode);
        readU16_2d(in, m.skip_mode);
        readU16_2d(in, m.newmv_mode);
        readU16_2d(in, m.globalmv_mode);
        readU16_2d(in, m.refmv_mode);
        readU16_2d(in, m.drl_bit);
        readU16_2d(in, m.intra);
        readU16_2d(in, m.comp);
        readU16_2d(in, m.comp_dir);
        readU16_2d(in, m.jnt_comp);
        readU16_2d(in, m.mask_comp);
        readU16_2d(in, m.wedge_comp);
        readU16_3d(in, m.ref);
        readU16_3d(in, m.comp_fwd_ref);
        readU16_3d(in, m.comp_bwd_ref);
        readU16_3d(in, m.comp_uni_ref);
        readU16_2d(in, m.seg_pred);
        readU16_2d(in, m.interintra);
        readU16_2d(in, m.interintra_wedge);
        readU16_2d(in, m.obmc);
    }

    private static void readCdfMvComp(DataInputStream in, CdfMvComponent c) throws IOException {
        readU16_1d(in, c.classes);
        readU16_1d(in, c.sign);
        readU16_1d(in, c.class0);
        readU16_2d(in, c.class0_fp);
        readU16_1d(in, c.class0_hp);
        readU16_2d(in, c.classN);
        readU16_1d(in, c.classN_fp);
        readU16_1d(in, c.classN_hp);
    }

    private static void readCdfCoef(DataInputStream in, CdfCoefContext c) throws IOException {
        readU16_3d(in, c.eob_bin_16);
        readU16_3d(in, c.eob_bin_32);
        readU16_3d(in, c.eob_bin_64);
        readU16_3d(in, c.eob_bin_128);
        readU16_3d(in, c.eob_bin_256);
        readU16_2d(in, c.eob_bin_512);
        readU16_2d(in, c.eob_bin_1024);
        readU16_4d(in, c.eob_base_tok);
        readU16_4d(in, c.base_tok);
        readU16_4d(in, c.br_tok);
        readU16_4d(in, c.eob_hi_bit);
        readU16_3d(in, c.skip);
        readU16_3d(in, c.dc_sign);
    }

    private static void copy1d(int[] d, int[] s) { System.arraycopy(s, 0, d, 0, s.length); }
    private static void copy2d(int[][] d, int[][] s) { for (int i = 0; i < d.length; i++) copy1d(d[i], s[i]); }
    private static void copy3d(int[][][] d, int[][][] s) { for (int i = 0; i < d.length; i++) copy2d(d[i], s[i]); }
    private static void copy4d(int[][][][] d, int[][][][] s) { for (int i = 0; i < d.length; i++) copy3d(d[i], s[i]); }

    private static void copyCoef(CdfCoefContext d, CdfCoefContext s) {
        copy3d(d.eob_bin_16, s.eob_bin_16);
        copy3d(d.eob_bin_32, s.eob_bin_32);
        copy3d(d.eob_bin_64, s.eob_bin_64);
        copy3d(d.eob_bin_128, s.eob_bin_128);
        copy3d(d.eob_bin_256, s.eob_bin_256);
        copy2d(d.eob_bin_512, s.eob_bin_512);
        copy2d(d.eob_bin_1024, s.eob_bin_1024);
        copy4d(d.eob_base_tok, s.eob_base_tok);
        copy4d(d.base_tok, s.base_tok);
        copy4d(d.br_tok, s.br_tok);
        copy4d(d.eob_hi_bit, s.eob_hi_bit);
        copy3d(d.skip, s.skip);
        copy3d(d.dc_sign, s.dc_sign);
    }

    private static void copyModePreIntrabc(CdfModeContext d, CdfModeContext s) {
        copy3d(d.uv_mode, s.uv_mode);
        copy3d(d.partition, s.partition);
        copy2d(d.cfl_alpha, s.cfl_alpha);
        copy2d(d.txtp_inter1, s.txtp_inter1);
        copy1d(d.txtp_inter2, s.txtp_inter2);
        copy3d(d.txtp_intra1, s.txtp_intra1);
        copy3d(d.txtp_intra2, s.txtp_intra2);
        copy1d(d.cfl_sign, s.cfl_sign);
        copy2d(d.angle_delta, s.angle_delta);
        copy1d(d.filter_intra, s.filter_intra);
        copy2d(d.seg_id, s.seg_id);
        copy3d(d.pal_sz, s.pal_sz);
        copy4d(d.color_map, s.color_map);
        copy3d(d.txsz, s.txsz);
        copy1d(d.delta_q, s.delta_q);
        copy2d(d.delta_lf, s.delta_lf);
        copy1d(d.restore_switchable, s.restore_switchable);
        copy1d(d.restore_wiener, s.restore_wiener);
        copy1d(d.restore_sgrproj, s.restore_sgrproj);
        copy2d(d.txtp_inter3, s.txtp_inter3);
        copy2d(d.use_filter_intra, s.use_filter_intra);
        copy3d(d.txpart, s.txpart);
        copy2d(d.skip, s.skip);
        copy3d(d.pal_y, s.pal_y);
        copy2d(d.pal_uv, s.pal_uv);
    }

    private static void copyModeInter(CdfModeContext d, CdfModeContext s) {
        copy2d(d.y_mode, s.y_mode);
        copy2d(d.wedge_idx, s.wedge_idx);
        copy2d(d.comp_inter_mode, s.comp_inter_mode);
        copy3d(d.filter, s.filter);
        copy2d(d.interintra_mode, s.interintra_mode);
        copy2d(d.motion_mode, s.motion_mode);
        copy2d(d.skip_mode, s.skip_mode);
        copy2d(d.newmv_mode, s.newmv_mode);
        copy2d(d.globalmv_mode, s.globalmv_mode);
        copy2d(d.refmv_mode, s.refmv_mode);
        copy2d(d.drl_bit, s.drl_bit);
        copy2d(d.intra, s.intra);
        copy2d(d.comp, s.comp);
        copy2d(d.comp_dir, s.comp_dir);
        copy2d(d.jnt_comp, s.jnt_comp);
        copy2d(d.mask_comp, s.mask_comp);
        copy2d(d.wedge_comp, s.wedge_comp);
        copy3d(d.ref, s.ref);
        copy3d(d.comp_fwd_ref, s.comp_fwd_ref);
        copy3d(d.comp_bwd_ref, s.comp_bwd_ref);
        copy3d(d.comp_uni_ref, s.comp_uni_ref);
        copy2d(d.seg_pred, s.seg_pred);
        copy2d(d.interintra, s.interintra);
        copy2d(d.interintra_wedge, s.interintra_wedge);
        copy2d(d.obmc, s.obmc);
    }

    private static void copyMvComp(CdfMvComponent d, CdfMvComponent s) {
        copy1d(d.classes, s.classes);
        copy1d(d.sign, s.sign);
        copy1d(d.class0, s.class0);
        copy2d(d.class0_fp, s.class0_fp);
        copy1d(d.class0_hp, s.class0_hp);
        copy2d(d.classN, s.classN);
        copy1d(d.classN_fp, s.classN_fp);
        copy1d(d.classN_hp, s.classN_hp);
    }

    private static void copyMv(CdfMvContext d, CdfMvContext s) {
        copyMvComp(d.comp[0], s.comp[0]);
        copyMvComp(d.comp[1], s.comp[1]);
        copy1d(d.joint, s.joint);
    }

    public static void copyCdf(CdfContext d, CdfContext s) {
        copyCoef(d.coef, s.coef);
        copyModePreIntrabc(d.m, s.m);
        copy1d(d.m.intrabc, s.m.intrabc);
        copyModeInter(d.m, s.m);
        copyMv(d.mv, s.mv);
        copy3d(d.kfym, s.kfym);
    }

    public static void dav1d_cdf_thread_init_static(CdfThreadContext cdf, int qidx) {
        cdf.cdf = null;
        cdf.qcat = (qidx > 20 ? 1 : 0) + (qidx > 60 ? 1 : 0) + (qidx > 120 ? 1 : 0);
    }

    public static void dav1d_cdf_thread_copy(CdfContext dst, CdfThreadContext src) {
        if (src.cdf != null) {
            copyCdf(dst, src.cdf);
        } else {
            copyCoef(dst.coef, DEFAULT_COEF[src.qcat]);
            copyModePreIntrabc(dst.m, DEFAULT_MODE);
            copy1d(dst.m.intrabc, DEFAULT_MODE.intrabc);
            copyModeInter(dst.m, DEFAULT_MODE);
            copyMvComp(dst.mv.comp[0], DEFAULT_MV_COMP);
            copyMvComp(dst.mv.comp[1], DEFAULT_MV_COMP);
            System.arraycopy(DEFAULT_MV_JOINT, 0, dst.mv.joint, 0, N_MV_JOINTS);
            copy3d(dst.kfym, DEFAULT_KFYM);
        }
    }

    public static void dav1d_cdf_thread_ref(CdfThreadContext dst, CdfThreadContext src) {
        dst.cdf = src.cdf;
        dst.qcat = src.qcat;
    }

    public static void dav1d_cdf_thread_unref(CdfThreadContext cdf) {
        cdf.cdf = null;
        cdf.qcat = 0;
    }

    public static void dav1d_cdf_thread_update(Dav1dFrameHeader hdr, CdfContext dst, CdfContext src) {
        copyCoef(dst.coef, src.coef);
        copyModePreIntrabc(dst.m, src.m);

        for (int k = 0; k < 2; k++) for (int j = 0; j < 2; j++) dst.coef.eob_bin_16[k][j][4] = 0;
        for (int k = 0; k < 2; k++) for (int j = 0; j < 2; j++) dst.coef.eob_bin_32[k][j][5] = 0;
        for (int k = 0; k < 2; k++) for (int j = 0; j < 2; j++) dst.coef.eob_bin_64[k][j][6] = 0;
        for (int k = 0; k < 2; k++) for (int j = 0; j < 2; j++) dst.coef.eob_bin_128[k][j][7] = 0;
        for (int k = 0; k < 2; k++) for (int j = 0; j < 2; j++) dst.coef.eob_bin_256[k][j][8] = 0;
        for (int j = 0; j < 2; j++) dst.coef.eob_bin_512[j][9] = 0;
        for (int j = 0; j < 2; j++) dst.coef.eob_bin_1024[j][10] = 0;
        for (int l = 0; l < N_TX_SIZES; l++) for (int k = 0; k < 2; k++) for (int j = 0; j < 4; j++) dst.coef.eob_base_tok[l][k][j][2] = 0;
        for (int l = 0; l < N_TX_SIZES; l++) for (int k = 0; k < 2; k++) for (int j = 0; j < 41; j++) dst.coef.base_tok[l][k][j][3] = 0;
        for (int l = 0; l < 4; l++) for (int k = 0; k < 2; k++) for (int j = 0; j < 21; j++) dst.coef.br_tok[l][k][j][3] = 0;
        for (int l = 0; l < N_TX_SIZES; l++) for (int k = 0; k < 2; k++) for (int j = 0; j < 9; j++) dst.coef.eob_hi_bit[l][k][j][1] = 0;
        for (int k = 0; k < N_TX_SIZES; k++) for (int j = 0; j < 13; j++) dst.coef.skip[k][j][1] = 0;
        for (int k = 0; k < 2; k++) for (int j = 0; j < 3; j++) dst.coef.dc_sign[k][j][1] = 0;

        for (int k = 0; k < 2; k++) for (int j = 0; j < N_INTRA_PRED_MODES; j++) dst.m.uv_mode[k][j][N_UV_INTRA_PRED_MODES - 1 - (k == 0 ? 1 : 0)] = 0;
        for (int j = 0; j < 4; j++) dst.m.partition[BL_128X128][j][N_PARTITIONS - 3] = 0;
        for (int k = BL_64X64; k < BL_8X8; k++) for (int j = 0; j < 4; j++) dst.m.partition[k][j][N_PARTITIONS - 1] = 0;
        for (int j = 0; j < 4; j++) dst.m.partition[BL_8X8][j][N_SUB8X8_PARTITIONS - 1] = 0;
        for (int j = 0; j < 6; j++) dst.m.cfl_alpha[j][15] = 0;
        for (int j = 0; j < 2; j++) dst.m.txtp_inter1[j][15] = 0;
        dst.m.txtp_inter2[11] = 0;
        for (int k = 0; k < 2; k++) for (int j = 0; j < N_INTRA_PRED_MODES; j++) dst.m.txtp_intra1[k][j][6] = 0;
        for (int k = 0; k < 3; k++) for (int j = 0; j < N_INTRA_PRED_MODES; j++) dst.m.txtp_intra2[k][j][4] = 0;
        dst.m.cfl_sign[7] = 0;
        for (int j = 0; j < 8; j++) dst.m.angle_delta[j][6] = 0;
        dst.m.filter_intra[4] = 0;
        for (int j = 0; j < 3; j++) dst.m.seg_id[j][DAV1D_MAX_SEGMENTS - 1] = 0;
        for (int k = 0; k < 2; k++) for (int j = 0; j < 7; j++) dst.m.pal_sz[k][j][6] = 0;
        for (int l = 0; l < 2; l++) for (int k = 0; k < 7; k++) for (int j = 0; j < 5; j++) dst.m.color_map[l][k][j][k + 1] = 0;
        for (int k = 0; k < N_TX_SIZES - 1; k++) for (int j = 0; j < 3; j++) dst.m.txsz[k][j][imin(k + 1, 2)] = 0;
        dst.m.delta_q[3] = 0;
        for (int j = 0; j < 5; j++) dst.m.delta_lf[j][3] = 0;
        dst.m.restore_switchable[2] = 0;
        dst.m.restore_wiener[1] = 0;
        dst.m.restore_sgrproj[1] = 0;
        for (int j = 0; j < 4; j++) dst.m.txtp_inter3[j][1] = 0;
        for (int j = 0; j < N_BS_SIZES; j++) dst.m.use_filter_intra[j][1] = 0;
        for (int k = 0; k < 7; k++) for (int j = 0; j < 3; j++) dst.m.txpart[k][j][1] = 0;
        for (int j = 0; j < 3; j++) dst.m.skip[j][1] = 0;
        for (int k = 0; k < 7; k++) for (int j = 0; j < 3; j++) dst.m.pal_y[k][j][1] = 0;
        for (int j = 0; j < 2; j++) dst.m.pal_uv[j][1] = 0;

        if (IS_KEY_OR_INTRA(hdr))
            return;

        copyModeInter(dst.m, src.m);
        copyMv(dst.mv, src.mv);

        for (int j = 0; j < 4; j++) dst.m.y_mode[j][N_INTRA_PRED_MODES - 1] = 0;
        for (int j = 0; j < 9; j++) dst.m.wedge_idx[j][15] = 0;
        for (int j = 0; j < 8; j++) dst.m.comp_inter_mode[j][N_COMP_INTER_PRED_MODES - 1] = 0;
        for (int k = 0; k < 2; k++) for (int j = 0; j < 8; j++) dst.m.filter[k][j][DAV1D_N_SWITCHABLE_FILTERS - 1] = 0;
        for (int j = 0; j < 4; j++) dst.m.interintra_mode[j][3] = 0;
        for (int j = 0; j < N_BS_SIZES; j++) dst.m.motion_mode[j][2] = 0;
        for (int j = 0; j < 3; j++) dst.m.skip_mode[j][1] = 0;
        for (int j = 0; j < 6; j++) dst.m.newmv_mode[j][1] = 0;
        for (int j = 0; j < 2; j++) dst.m.globalmv_mode[j][1] = 0;
        for (int j = 0; j < 6; j++) dst.m.refmv_mode[j][1] = 0;
        for (int j = 0; j < 3; j++) dst.m.drl_bit[j][1] = 0;
        for (int j = 0; j < 4; j++) dst.m.intra[j][1] = 0;
        for (int j = 0; j < 5; j++) dst.m.comp[j][1] = 0;
        for (int j = 0; j < 5; j++) dst.m.comp_dir[j][1] = 0;
        for (int j = 0; j < 6; j++) dst.m.jnt_comp[j][1] = 0;
        for (int j = 0; j < 6; j++) dst.m.mask_comp[j][1] = 0;
        for (int j = 0; j < 9; j++) dst.m.wedge_comp[j][1] = 0;
        for (int k = 0; k < 6; k++) for (int j = 0; j < 3; j++) dst.m.ref[k][j][1] = 0;
        for (int k = 0; k < 3; k++) for (int j = 0; j < 3; j++) dst.m.comp_fwd_ref[k][j][1] = 0;
        for (int k = 0; k < 2; k++) for (int j = 0; j < 3; j++) dst.m.comp_bwd_ref[k][j][1] = 0;
        for (int k = 0; k < 3; k++) for (int j = 0; j < 3; j++) dst.m.comp_uni_ref[k][j][1] = 0;
        for (int j = 0; j < 3; j++) dst.m.seg_pred[j][1] = 0;
        for (int j = 0; j < 4; j++) dst.m.interintra[j][1] = 0;
        for (int j = 0; j < 7; j++) dst.m.interintra_wedge[j][1] = 0;
        for (int j = 0; j < N_BS_SIZES; j++) dst.m.obmc[j][1] = 0;

        for (int k = 0; k < 2; k++) {
            dst.mv.comp[k].classes[10] = 0;
            dst.mv.comp[k].sign[1] = 0;
            dst.mv.comp[k].class0[1] = 0;
            for (int j = 0; j < 2; j++) dst.mv.comp[k].class0_fp[j][3] = 0;
            dst.mv.comp[k].class0_hp[1] = 0;
            for (int j = 0; j < 10; j++) dst.mv.comp[k].classN[j][1] = 0;
            dst.mv.comp[k].classN_fp[3] = 0;
            dst.mv.comp[k].classN_hp[1] = 0;
        }
        dst.mv.joint[N_MV_JOINTS - 1] = 0;
    }
}
