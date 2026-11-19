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
 * Dav1dTables — Port of dav1d tables.h, tables.c, and dequant_tables.c.
 */
public final class Dav1dTables {

    private Dav1dTables() {}

    public static final int[][][] dav1d_al_part_ctx = new int[2][N_BL_LEVELS][N_PARTITIONS];
    public static final int[][][] dav1d_block_sizes = new int[N_BL_LEVELS][N_PARTITIONS][2];
    public static final int[][] dav1d_block_dimensions = new int[N_BS_SIZES][4];
    public static final TxfmInfo[] dav1d_txfm_dimensions = new TxfmInfo[N_RECT_TX_SIZES];
    public static final int[][] dav1d_max_txfm_size_for_bs = new int[N_BS_SIZES][4];
    public static final int[] dav1d_txtp_from_uvmode = new int[N_UV_INTRA_PRED_MODES];
    public static final int[][] dav1d_comp_inter_pred_modes = new int[N_COMP_INTER_PRED_MODES][2];
    public static final int[] dav1d_partition_type_count = new int[N_BL_LEVELS];
    public static final int[] dav1d_tx_types_per_set = new int[40];
    public static final int[] dav1d_filter_mode_to_y_mode = new int[5];
    public static final int[] dav1d_ymode_size_context = new int[N_BS_SIZES];
    public static final int[][][] dav1d_lo_ctx_offsets = new int[3][5][5];
    public static final int[][] dav1d_skip_ctx = new int[5][5];
    public static final int[] dav1d_tx_type_class = new int[N_TX_TYPES_PLUS_LL];
    public static final int[][] dav1d_filter_2d = new int[DAV1D_N_FILTERS][DAV1D_N_FILTERS];
    public static final int[][] dav1d_filter_dir = new int[N_2D_FILTERS][2];
    public static final int[] dav1d_intra_mode_context = new int[N_INTRA_PRED_MODES];
    public static final int[] dav1d_wedge_ctx_lut = new int[N_BS_SIZES];

    public static final int cfl_allowed_mask =
            (1 << BS_32x32) | (1 << BS_32x16) | (1 << BS_32x8) |
            (1 << BS_16x32) | (1 << BS_16x16) | (1 << BS_16x8) | (1 << BS_16x4) |
            (1 << BS_8x32) | (1 << BS_8x16) | (1 << BS_8x8) | (1 << BS_8x4) |
            (1 << BS_4x16) | (1 << BS_4x8) | (1 << BS_4x4);

    public static final int wedge_allowed_mask =
            (1 << BS_32x32) | (1 << BS_32x16) | (1 << BS_32x8) |
            (1 << BS_16x32) | (1 << BS_16x16) | (1 << BS_16x8) |
            (1 << BS_8x32) | (1 << BS_8x16) | (1 << BS_8x8);

    public static final int interintra_allowed_mask =
            (1 << BS_32x32) | (1 << BS_32x16) |
            (1 << BS_16x32) | (1 << BS_16x16) | (1 << BS_16x8) |
            (1 << BS_8x16) | (1 << BS_8x8);

    public static final Dav1dWarpedMotionParams dav1d_default_wm_params = new Dav1dWarpedMotionParams();

    public static final int[][] dav1d_cdef_directions = new int[12][2];
    public static final int[][] dav1d_sgr_params = new int[16][2];
    public static final int[] dav1d_sgr_x_by_x = new int[256];
    public static final int[][][] dav1d_mc_subpel_filters = new int[6][15][8];
    public static final int[][] dav1d_mc_warp_filter = new int[193][8];
    public static final int[][] dav1d_resize_filter = new int[64][8];
    public static final int[] dav1d_sm_weights = new int[128];
    public static final int[] dav1d_dr_intra_derivative = new int[44];
    public static final int[][] dav1d_filter_intra_taps = new int[5][64];
    public static final int[] dav1d_obmc_masks = new int[64];
    public static final int[] dav1d_gaussian_sequence = new int[2048];
    public static final int[][][] dav1d_dq_tbl = new int[3][QINDEX_RANGE][2];

    static {
        dav1d_default_wm_params.type = DAV1D_WM_TYPE_IDENTITY;
        dav1d_default_wm_params.matrix[2] = 0x10000;
        dav1d_default_wm_params.matrix[5] = 0x10000;

        try (InputStream is = Dav1dTables.class.getResourceAsStream("tables.bin")) {
            if (is == null) throw new IllegalStateException("Missing dav1d tables.bin resource");
            DataInputStream in = new DataInputStream(is);
            readU8_3d(in, dav1d_al_part_ctx);
            readU8_3d(in, dav1d_block_sizes);
            readU8_2d(in, dav1d_block_dimensions);
            for (int i = 0; i < N_RECT_TX_SIZES; i++) {
                dav1d_txfm_dimensions[i] = new TxfmInfo(
                        in.readUnsignedByte(), in.readUnsignedByte(),
                        in.readUnsignedByte(), in.readUnsignedByte(),
                        in.readUnsignedByte(), in.readUnsignedByte(),
                        in.readUnsignedByte(), in.readUnsignedByte()
                );
            }
            readU8_2d(in, dav1d_max_txfm_size_for_bs);
            readU8_1d(in, dav1d_txtp_from_uvmode);
            readU8_2d(in, dav1d_comp_inter_pred_modes);
            readU8_1d(in, dav1d_partition_type_count);
            readU8_1d(in, dav1d_tx_types_per_set);
            readU8_1d(in, dav1d_filter_mode_to_y_mode);
            readU8_1d(in, dav1d_ymode_size_context);
            readU8_3d(in, dav1d_lo_ctx_offsets);
            readU8_2d(in, dav1d_skip_ctx);
            readU8_1d(in, dav1d_tx_type_class);
            readU8_2d(in, dav1d_filter_2d);
            readU8_2d(in, dav1d_filter_dir);
            readU8_1d(in, dav1d_intra_mode_context);
            readU8_1d(in, dav1d_wedge_ctx_lut);
            readI8_2d(in, dav1d_cdef_directions);
            readU16_2d(in, dav1d_sgr_params);
            readU8_1d(in, dav1d_sgr_x_by_x);
            readI8_3d(in, dav1d_mc_subpel_filters);
            readI8_2d(in, dav1d_mc_warp_filter);
            readI8_2d(in, dav1d_resize_filter);
            readU8_1d(in, dav1d_sm_weights);
            readU16_1d(in, dav1d_dr_intra_derivative);
            readI8_2d(in, dav1d_filter_intra_taps);
            readU8_1d(in, dav1d_obmc_masks);
            readI16_1d(in, dav1d_gaussian_sequence);
            readU16_3d(in, dav1d_dq_tbl);
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static void readU8_1d(DataInputStream in, int[] a) throws IOException {
        for (int i = 0; i < a.length; i++) a[i] = in.readUnsignedByte();
    }
    private static void readU8_2d(DataInputStream in, int[][] a) throws IOException {
        for (int[] r : a) readU8_1d(in, r);
    }
    private static void readU8_3d(DataInputStream in, int[][][] a) throws IOException {
        for (int[][] r : a) readU8_2d(in, r);
    }
    private static void readI8_1d(DataInputStream in, int[] a) throws IOException {
        for (int i = 0; i < a.length; i++) a[i] = in.readByte();
    }
    private static void readI8_2d(DataInputStream in, int[][] a) throws IOException {
        for (int[] r : a) readI8_1d(in, r);
    }
    private static void readI8_3d(DataInputStream in, int[][][] a) throws IOException {
        for (int[][] r : a) readI8_2d(in, r);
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
    private static void readI16_1d(DataInputStream in, int[] a) throws IOException {
        for (int i = 0; i < a.length; i++) a[i] = in.readShort();
    }
}
