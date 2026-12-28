/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec.dav1d;

import java.util.Arrays;


/**
 * Dav1dHeaders — Port of dav1d headers.h, levels.h, dav1d.h, picture.h, data.h,
 * internal.h, cdf.h, lf_mask.h, looprestoration.h, refmvs.h, intops.h, and getbits.c.
 */
public final class Dav1dHeaders {

    private Dav1dHeaders() {}

    // Constants from headers.h
    public static final int DAV1D_MAX_CDEF_STRENGTHS = 8;
    public static final int DAV1D_MAX_OPERATING_POINTS = 32;
    public static final int DAV1D_MAX_TILE_COLS = 64;
    public static final int DAV1D_MAX_TILE_ROWS = 64;
    public static final int DAV1D_MAX_SEGMENTS = 8;
    public static final int DAV1D_NUM_REF_FRAMES = 8;
    public static final int DAV1D_PRIMARY_REF_NONE = 7;
    public static final int DAV1D_REFS_PER_FRAME = 7;
    public static final int DAV1D_TOTAL_REFS_PER_FRAME = DAV1D_REFS_PER_FRAME + 1;

    // Error codes
    public static final int DAV1D_OK = 0;
    public static final int DAV1D_ERR_EAGAIN = -11;
    public static final int DAV1D_ERR_EINVAL = -22;
    public static final int DAV1D_ERR_ENOMEM = -12;
    public static final int DAV1D_ERR_ENOPROTOOPT = -92;

    // Dav1dObuType
    public static final int DAV1D_OBU_SEQ_HDR = 1;
    public static final int DAV1D_OBU_TD = 2;
    public static final int DAV1D_OBU_FRAME_HDR = 3;
    public static final int DAV1D_OBU_TILE_GRP = 4;
    public static final int DAV1D_OBU_METADATA = 5;
    public static final int DAV1D_OBU_FRAME = 6;
    public static final int DAV1D_OBU_REDUNDANT_FRAME_HDR = 7;
    public static final int DAV1D_OBU_PADDING = 15;

    // ObuMetaType
    public static final int OBU_META_HDR_CLL = 1;
    public static final int OBU_META_HDR_MDCV = 2;
    public static final int OBU_META_SCALABILITY = 3;
    public static final int OBU_META_ITUT_T35 = 4;
    public static final int OBU_META_TIMECODE = 5;

    // Dav1dTxfmMode
    public static final int DAV1D_TX_4X4_ONLY = 0;
    public static final int DAV1D_TX_LARGEST = 1;
    public static final int DAV1D_TX_SWITCHABLE = 2;
    public static final int DAV1D_N_TX_MODES = 3;

    // Dav1dFilterMode
    public static final int DAV1D_FILTER_8TAP_REGULAR = 0;
    public static final int DAV1D_FILTER_8TAP_SMOOTH = 1;
    public static final int DAV1D_FILTER_8TAP_SHARP = 2;
    public static final int DAV1D_N_SWITCHABLE_FILTERS = 3;
    public static final int DAV1D_FILTER_BILINEAR = 3;
    public static final int DAV1D_N_FILTERS = 4;
    public static final int DAV1D_FILTER_SWITCHABLE = 4;

    // Dav1dAdaptiveBoolean
    public static final int DAV1D_OFF = 0;
    public static final int DAV1D_ON = 1;
    public static final int DAV1D_ADAPTIVE = 2;

    // Dav1dRestorationType
    public static final int DAV1D_RESTORATION_NONE = 0;
    public static final int DAV1D_RESTORATION_SWITCHABLE = 1;
    public static final int DAV1D_RESTORATION_WIENER = 2;
    public static final int DAV1D_RESTORATION_SGRPROJ = 3;

    // LrRestorePlanes
    public static final int LR_RESTORE_Y = 1 << 0;
    public static final int LR_RESTORE_U = 1 << 1;
    public static final int LR_RESTORE_V = 1 << 2;

    // LrEdgeFlags
    public static final int LR_HAVE_LEFT = 1 << 0;
    public static final int LR_HAVE_RIGHT = 1 << 1;
    public static final int LR_HAVE_TOP = 1 << 2;
    public static final int LR_HAVE_BOTTOM = 1 << 3;

    // Dav1dWarpedMotionType
    public static final int DAV1D_WM_TYPE_IDENTITY = 0;
    public static final int DAV1D_WM_TYPE_TRANSLATION = 1;
    public static final int DAV1D_WM_TYPE_ROT_ZOOM = 2;
    public static final int DAV1D_WM_TYPE_AFFINE = 3;

    // Dav1dPixelLayout
    public static final int DAV1D_PIXEL_LAYOUT_I400 = 0;
    public static final int DAV1D_PIXEL_LAYOUT_I420 = 1;
    public static final int DAV1D_PIXEL_LAYOUT_I422 = 2;
    public static final int DAV1D_PIXEL_LAYOUT_I444 = 3;

    // Dav1dFrameType
    public static final int DAV1D_FRAME_TYPE_KEY = 0;
    public static final int DAV1D_FRAME_TYPE_INTER = 1;
    public static final int DAV1D_FRAME_TYPE_INTRA = 2;
    public static final int DAV1D_FRAME_TYPE_SWITCH = 3;

    // Color primaries, transfer characteristics, matrix coefficients, chroma sample position
    public static final int DAV1D_COLOR_PRI_BT709 = 1;
    public static final int DAV1D_COLOR_PRI_UNKNOWN = 2;
    public static final int DAV1D_COLOR_PRI_BT470M = 4;
    public static final int DAV1D_COLOR_PRI_BT470BG = 5;
    public static final int DAV1D_COLOR_PRI_BT601 = 6;
    public static final int DAV1D_COLOR_PRI_SMPTE240 = 7;
    public static final int DAV1D_COLOR_PRI_FILM = 8;
    public static final int DAV1D_COLOR_PRI_BT2020 = 9;
    public static final int DAV1D_COLOR_PRI_XYZ = 10;
    public static final int DAV1D_COLOR_PRI_SMPTE431 = 11;
    public static final int DAV1D_COLOR_PRI_SMPTE432 = 12;
    public static final int DAV1D_COLOR_PRI_EBU3213 = 22;
    public static final int DAV1D_COLOR_PRI_RESERVED = 255;

    public static final int DAV1D_TRC_BT709 = 1;
    public static final int DAV1D_TRC_UNKNOWN = 2;
    public static final int DAV1D_TRC_BT470M = 4;
    public static final int DAV1D_TRC_BT470BG = 5;
    public static final int DAV1D_TRC_BT601 = 6;
    public static final int DAV1D_TRC_SMPTE240 = 7;
    public static final int DAV1D_TRC_LINEAR = 8;
    public static final int DAV1D_TRC_LOG100 = 9;
    public static final int DAV1D_TRC_LOG100_SQRT10 = 10;
    public static final int DAV1D_TRC_IEC61966 = 11;
    public static final int DAV1D_TRC_BT1361 = 12;
    public static final int DAV1D_TRC_SRGB = 13;
    public static final int DAV1D_TRC_BT2020_10BIT = 14;
    public static final int DAV1D_TRC_BT2020_12BIT = 15;
    public static final int DAV1D_TRC_SMPTE2084 = 16;
    public static final int DAV1D_TRC_SMPTE428 = 17;
    public static final int DAV1D_TRC_HLG = 18;
    public static final int DAV1D_TRC_RESERVED = 255;

    public static final int DAV1D_MC_IDENTITY = 0;
    public static final int DAV1D_MC_BT709 = 1;
    public static final int DAV1D_MC_UNKNOWN = 2;
    public static final int DAV1D_MC_FCC = 4;
    public static final int DAV1D_MC_BT470BG = 5;
    public static final int DAV1D_MC_BT601 = 6;
    public static final int DAV1D_MC_SMPTE240 = 7;
    public static final int DAV1D_MC_SMPTE_YCGCO = 8;
    public static final int DAV1D_MC_BT2020_NCL = 9;
    public static final int DAV1D_MC_BT2020_CL = 10;
    public static final int DAV1D_MC_SMPTE2085 = 11;
    public static final int DAV1D_MC_CHROMAT_NCL = 12;
    public static final int DAV1D_MC_CHROMAT_CL = 13;
    public static final int DAV1D_MC_ICTCP = 14;
    public static final int DAV1D_MC_RESERVED = 255;

    public static final int DAV1D_CHR_UNKNOWN = 0;
    public static final int DAV1D_CHR_VERTICAL = 1;
    public static final int DAV1D_CHR_COLOCATED = 2;

    // TxfmSize & RectTxfmSize
    public static final int TX_4X4 = 0;
    public static final int TX_8X8 = 1;
    public static final int TX_16X16 = 2;
    public static final int TX_32X32 = 3;
    public static final int TX_64X64 = 4;
    public static final int N_TX_SIZES = 5;

    public static final int RTX_4X8 = 5;
    public static final int RTX_8X4 = 6;
    public static final int RTX_8X16 = 7;
    public static final int RTX_16X8 = 8;
    public static final int RTX_16X32 = 9;
    public static final int RTX_32X16 = 10;
    public static final int RTX_32X64 = 11;
    public static final int RTX_64X32 = 12;
    public static final int RTX_4X16 = 13;
    public static final int RTX_16X4 = 14;
    public static final int RTX_8X32 = 15;
    public static final int RTX_32X8 = 16;
    public static final int RTX_16X64 = 17;
    public static final int RTX_64X16 = 18;
    public static final int N_RECT_TX_SIZES = 19;

    // BlockLevel
    public static final int BL_128X128 = 0;
    public static final int BL_64X64 = 1;
    public static final int BL_32X32 = 2;
    public static final int BL_16X16 = 3;
    public static final int BL_8X8 = 4;
    public static final int N_BL_LEVELS = 5;

    // TxfmType
    public static final int DCT_DCT = 0;
    public static final int ADST_DCT = 1;
    public static final int DCT_ADST = 2;
    public static final int ADST_ADST = 3;
    public static final int FLIPADST_DCT = 4;
    public static final int DCT_FLIPADST = 5;
    public static final int FLIPADST_FLIPADST = 6;
    public static final int ADST_FLIPADST = 7;
    public static final int FLIPADST_ADST = 8;
    public static final int IDTX = 9;
    public static final int V_DCT = 10;
    public static final int H_DCT = 11;
    public static final int V_ADST = 12;
    public static final int H_ADST = 13;
    public static final int V_FLIPADST = 14;
    public static final int H_FLIPADST = 15;
    public static final int N_TX_TYPES = 16;
    public static final int WHT_WHT = 16;
    public static final int N_TX_TYPES_PLUS_LL = 17;

    // TxClass
    public static final int TX_CLASS_2D = 0;
    public static final int TX_CLASS_H = 1;
    public static final int TX_CLASS_V = 2;

    // IntraPredMode
    public static final int DC_PRED = 0;
    public static final int VERT_PRED = 1;
    public static final int HOR_PRED = 2;
    public static final int DIAG_DOWN_LEFT_PRED = 3;
    public static final int DIAG_DOWN_RIGHT_PRED = 4;
    public static final int VERT_RIGHT_PRED = 5;
    public static final int HOR_DOWN_PRED = 6;
    public static final int HOR_UP_PRED = 7;
    public static final int VERT_LEFT_PRED = 8;
    public static final int SMOOTH_PRED = 9;
    public static final int SMOOTH_V_PRED = 10;
    public static final int SMOOTH_H_PRED = 11;
    public static final int PAETH_PRED = 12;
    public static final int N_INTRA_PRED_MODES = 13;
    public static final int CFL_PRED = 13;
    public static final int N_UV_INTRA_PRED_MODES = 14;
    public static final int N_IMPL_INTRA_PRED_MODES = 14;
    public static final int LEFT_DC_PRED = 3;
    public static final int TOP_DC_PRED = 4;
    public static final int DC_128_PRED = 5;
    public static final int Z1_PRED = 6;
    public static final int Z2_PRED = 7;
    public static final int Z3_PRED = 8;
    public static final int FILTER_PRED = 13;

    // InterIntraPredMode
    public static final int II_DC_PRED = 0;
    public static final int II_VERT_PRED = 1;
    public static final int II_HOR_PRED = 2;
    public static final int II_SMOOTH_PRED = 3;
    public static final int N_INTER_INTRA_PRED_MODES = 4;

    // BlockPartition
    public static final int PARTITION_NONE = 0;
    public static final int PARTITION_H = 1;
    public static final int PARTITION_V = 2;
    public static final int PARTITION_SPLIT = 3;
    public static final int PARTITION_T_TOP_SPLIT = 4;
    public static final int PARTITION_T_BOTTOM_SPLIT = 5;
    public static final int PARTITION_T_LEFT_SPLIT = 6;
    public static final int PARTITION_T_RIGHT_SPLIT = 7;
    public static final int PARTITION_H4 = 8;
    public static final int PARTITION_V4 = 9;
    public static final int N_PARTITIONS = 10;
    public static final int N_SUB8X8_PARTITIONS = 4;

    // BlockSize
    public static final int BS_128x128 = 0;
    public static final int BS_128x64 = 1;
    public static final int BS_64x128 = 2;
    public static final int BS_64x64 = 3;
    public static final int BS_64x32 = 4;
    public static final int BS_64x16 = 5;
    public static final int BS_32x64 = 6;
    public static final int BS_32x32 = 7;
    public static final int BS_32x16 = 8;
    public static final int BS_32x8 = 9;
    public static final int BS_16x64 = 10;
    public static final int BS_16x32 = 11;
    public static final int BS_16x16 = 12;
    public static final int BS_16x8 = 13;
    public static final int BS_16x4 = 14;
    public static final int BS_8x32 = 15;
    public static final int BS_8x16 = 16;
    public static final int BS_8x8 = 17;
    public static final int BS_8x4 = 18;
    public static final int BS_4x16 = 19;
    public static final int BS_4x8 = 20;
    public static final int BS_4x4 = 21;
    public static final int N_BS_SIZES = 22;

    // Filter2d
    public static final int FILTER_2D_8TAP_REGULAR = 0;
    public static final int FILTER_2D_8TAP_REGULAR_SMOOTH = 1;
    public static final int FILTER_2D_8TAP_REGULAR_SHARP = 2;
    public static final int FILTER_2D_8TAP_SHARP_REGULAR = 3;
    public static final int FILTER_2D_8TAP_SHARP_SMOOTH = 4;
    public static final int FILTER_2D_8TAP_SHARP = 5;
    public static final int FILTER_2D_8TAP_SMOOTH_REGULAR = 6;
    public static final int FILTER_2D_8TAP_SMOOTH = 7;
    public static final int FILTER_2D_8TAP_SMOOTH_SHARP = 8;
    public static final int FILTER_2D_BILINEAR = 9;
    public static final int N_2D_FILTERS = 10;

    // MVJoint
    public static final int MV_JOINT_ZERO = 0;
    public static final int MV_JOINT_H = 1;
    public static final int MV_JOINT_V = 2;
    public static final int MV_JOINT_HV = 3;
    public static final int N_MV_JOINTS = 4;

    // InterPredMode
    public static final int NEARESTMV = 0;
    public static final int NEARMV = 1;
    public static final int GLOBALMV = 2;
    public static final int NEWMV = 3;
    public static final int N_INTER_PRED_MODES = 4;

    // DRL_PROXIMITY
    public static final int NEAREST_DRL = 0;
    public static final int NEARER_DRL = 1;
    public static final int NEAR_DRL = 2;
    public static final int NEARISH_DRL = 3;

    // CompInterPredMode
    public static final int NEARESTMV_NEARESTMV = 0;
    public static final int NEARMV_NEARMV = 1;
    public static final int NEARESTMV_NEWMV = 2;
    public static final int NEWMV_NEARESTMV = 3;
    public static final int NEARMV_NEWMV = 4;
    public static final int NEWMV_NEARMV = 5;
    public static final int GLOBALMV_GLOBALMV = 6;
    public static final int NEWMV_NEWMV = 7;
    public static final int N_COMP_INTER_PRED_MODES = 8;

    // CompInterType
    public static final int COMP_INTER_NONE = 0;
    public static final int COMP_INTER_WEIGHTED_AVG = 1;
    public static final int COMP_INTER_AVG = 2;
    public static final int COMP_INTER_SEG = 3;
    public static final int COMP_INTER_WEDGE = 4;

    // InterIntraType
    public static final int INTER_INTRA_NONE = 0;
    public static final int INTER_INTRA_BLEND = 1;
    public static final int INTER_INTRA_WEDGE = 2;

    // MotionMode
    public static final int MM_TRANSLATION = 0;
    public static final int MM_OBMC = 1;
    public static final int MM_WARP = 2;

    // SegLvl
    public static final int SEG_LVL_ALT_Q = 0;
    public static final int SEG_LVL_ALT_LF_Y_V = 1;
    public static final int SEG_LVL_ALT_LF_Y_H = 2;
    public static final int SEG_LVL_ALT_LF_U = 3;
    public static final int SEG_LVL_ALT_LF_V = 4;
    public static final int SEG_LVL_REF_FRAME = 5;
    public static final int SEG_LVL_SKIP = 6;
    public static final int SEG_LVL_GLOBALMV = 7;

    public static final int QINDEX_RANGE = 256;

    // EdgeFlags (intra_edge.h)
    public static final int EDGE_I444_TOP_HAS_RIGHT = 1 << 0;
    public static final int EDGE_I422_TOP_HAS_RIGHT = 1 << 1;
    public static final int EDGE_I420_TOP_HAS_RIGHT = 1 << 2;
    public static final int EDGE_I444_LEFT_HAS_BOTTOM = 1 << 3;
    public static final int EDGE_I422_LEFT_HAS_BOTTOM = 1 << 4;
    public static final int EDGE_I420_LEFT_HAS_BOTTOM = 1 << 5;
    public static final int EDGE_ALL_TOP_HAS_RIGHT =
            EDGE_I444_TOP_HAS_RIGHT | EDGE_I422_TOP_HAS_RIGHT | EDGE_I420_TOP_HAS_RIGHT;
    public static final int EDGE_ALL_LEFT_HAS_BOTTOM =
            EDGE_I444_LEFT_HAS_BOTTOM | EDGE_I422_LEFT_HAS_BOTTOM | EDGE_I420_LEFT_HAS_BOTTOM;
    public static final int EDGE_ALL_TR_AND_BL =
            EDGE_ALL_TOP_HAS_RIGHT | EDGE_ALL_LEFT_HAS_BOTTOM;

    // RefMVs constants
    public static final int INVALID_MV = 0x80008000;
    public static final int INVALID_REF2CUR = -32;

    // Film grain constants
    public static final int GRAIN_WIDTH = 82;
    public static final int GRAIN_HEIGHT = 73;
    public static final int BLOCK_SIZE = 32;

    // ---- Math & Bit Utilities (intops.h & bitdepth.h) ----

    public static int imax(int a, int b) {
        return Math.max(a, b);
    }

    public static int imin(int a, int b) {
        return Math.min(a, b);
    }

    public static int umax(int a, int b) {
        return Integer.compareUnsigned(a, b) > 0 ? a : b;
    }

    public static int umin(int a, int b) {
        return Integer.compareUnsigned(a, b) < 0 ? a : b;
    }

    public static int iclip(int v, int min, int max) {
        return v < min ? min : (Math.min(v, max));
    }

    public static int iclip_u8(int v) {
        return v < 0 ? 0 : (Math.min(v, 255));
    }

    public static int iclip_pixel(int v, int bitdepthMax) {
        return v < 0 ? 0 : (Math.min(v, bitdepthMax));
    }

    public static int bitdepth_from_max(int bitdepthMax) {
        return 32 - clz(bitdepthMax);
    }

    public static int apply_sign(int v, int s) {
        return s < 0 ? -v : v;
    }

    public static int apply_sign64(int v, long s) {
        return s < 0 ? -v : v;
    }

    public static int clz(int v) {
        return Integer.numberOfLeadingZeros(v);
    }

    public static int ctz(int v) {
        return Integer.numberOfTrailingZeros(v);
    }

    public static int clzll(long v) {
        return Long.numberOfLeadingZeros(v);
    }

    public static int ulog2(int v) {
        return 31 ^ Integer.numberOfLeadingZeros(v);
    }

    public static int u64log2(long v) {
        return 63 ^ Long.numberOfLeadingZeros(v);
    }

    public static int inv_recenter(int r, int v) {
        if (Integer.compareUnsigned(v, r << 1) > 0)
            return v;
        else if ((v & 1) == 0)
            return (v >>> 1) + r;
        else
            return r - ((v + 1) >>> 1);
    }

    public static boolean IS_KEY_OR_INTRA(Dav1dFrameHeader hdr) {
        return hdr.frame_type == DAV1D_FRAME_TYPE_KEY || hdr.frame_type == DAV1D_FRAME_TYPE_INTRA;
    }

    public static boolean IS_INTER_OR_SWITCH(Dav1dFrameHeader hdr) {
        return hdr.frame_type == DAV1D_FRAME_TYPE_INTER || hdr.frame_type == DAV1D_FRAME_TYPE_SWITCH;
    }

    // ---- GetBits (getbits.h / getbits.c) ----

    public static final class GetBits {
        public long state;
        public int bits_left;
        public int error;
        public byte[] data;
        public int ptr;
        public int ptr_start;
        public int ptr_end;
    }

    public static void dav1d_init_get_bits(GetBits c, byte[] data, int offset, int sz) {
        c.data = data;
        c.ptr = offset;
        c.ptr_start = offset;
        c.ptr_end = offset + sz;
        c.state = 0;
        c.bits_left = 0;
        c.error = 0;
    }

    public static int dav1d_get_bit(GetBits c) {
        if (c.bits_left == 0) {
            if (c.ptr >= c.ptr_end) {
                c.error = 1;
            } else {
                int state = c.data[c.ptr++] & 0xFF;
                c.bits_left = 7;
                c.state = ((long) state) << 57;
                return state >>> 7;
            }
        }
        long state = c.state;
        c.bits_left--;
        c.state = state << 1;
        return (int) (state >>> 63);
    }

    private static void refill(GetBits c, int n) {
        long state = 0;
        do {
            if (c.ptr >= c.ptr_end) {
                c.error = 1;
                if (state != 0) break;
                return;
            }
            state = (state << 8) | (c.data[c.ptr++] & 0xFFL);
            c.bits_left += 8;
        } while (n > c.bits_left);
        c.state |= state << (64 - c.bits_left);
    }

    public static int dav1d_get_bits(GetBits c, int n) {
        if (n == 0) return 0;
        if (Integer.compareUnsigned(n, c.bits_left) > 0)
            refill(c, n);
        long state = c.state;
        c.bits_left -= n;
        c.state = state << n;
        return (int) (state >>> (64 - n));
    }

    public static int dav1d_get_sbits(GetBits c, int n) {
        if (n == 0) return 0;
        if (Integer.compareUnsigned(n, c.bits_left) > 0)
            refill(c, n);
        long state = c.state;
        c.bits_left -= n;
        c.state = state << n;
        return (int) (state >> (64 - n));
    }

    public static int dav1d_get_uleb128(GetBits c) {
        long val = 0;
        int i = 0, more;
        do {
            int v = dav1d_get_bits(c, 8);
            more = v & 0x80;
            val |= ((long) (v & 0x7F)) << i;
            i += 7;
        } while (more != 0 && i < 56);

        if (val > 0xFFFF_FFFFL || more != 0) {
            c.error = 1;
            return 0;
        }
        return (int) val;
    }

    public static int dav1d_get_uniform(GetBits c, int max) {
        int l = ulog2(max) + 1;
        int m = (1 << l) - max;
        int v = dav1d_get_bits(c, l - 1);
        return Integer.compareUnsigned(v, m) < 0 ? v : (v << 1) - m + dav1d_get_bit(c);
    }

    public static int dav1d_get_vlc(GetBits c) {
        if (dav1d_get_bit(c) != 0)
            return 0;
        int n_bits = 0;
        do {
            if (++n_bits == 32)
                return -1; // UINT32_MAX
        } while (dav1d_get_bit(c) == 0);
        return ((1 << n_bits) - 1) + dav1d_get_bits(c, n_bits);
    }

    private static int get_bits_subexp_u(GetBits c, int ref, int n) {
        int v = 0;
        for (int i = 0; ; i++) {
            int b = i != 0 ? 3 + i - 1 : 3;
            if (Integer.compareUnsigned(n, v + 3 * (1 << b)) < 0) {
                v += dav1d_get_uniform(c, n - v + 1);
                break;
            }
            if (dav1d_get_bit(c) == 0) {
                v += dav1d_get_bits(c, b);
                break;
            }
            v += 1 << b;
        }
        return Integer.compareUnsigned(ref * 2, n) <= 0
                ? inv_recenter(ref, v)
                : n - inv_recenter(n - ref, v);
    }

    public static int dav1d_get_bits_subexp(GetBits c, int ref, int n) {
        return get_bits_subexp_u(c, ref + (1 << n), 2 << n) - (1 << n);
    }

    public static void dav1d_bytealign_get_bits(GetBits c) {
        c.bits_left = 0;
        c.state = 0;
    }

    public static int dav1d_get_bits_pos(GetBits c) {
        return (c.ptr - c.ptr_start) * 8 - c.bits_left;
    }

    // ---- Motion Vector (mv) ----

    public static final class Mv {
        public short y;
        public short x;

        public Mv() {}

        public Mv(int y, int x) {
            this.y = (short) y;
            this.x = (short) x;
        }

        public void set(Mv other) {
            this.y = other.y;
            this.x = other.x;
        }

        public void set(int y, int x) {
            this.y = (short) y;
            this.x = (short) x;
        }

        public void setZero() {
            this.y = 0;
            this.x = 0;
        }

        public void setInvalid() {
            this.y = (short) 0x8000;
            this.x = (short) 0x8000;
        }

        public boolean isZero() {
            return y == 0 && x == 0;
        }

        public boolean isInvalid() {
            return toInt() == INVALID_MV;
        }

        public int toInt() {
            return (y & 0xFFFF) | ((x & 0xFFFF) << 16);
        }

        public void fromInt(int n) {
            this.y = (short) (n & 0xFFFF);
            this.x = (short) (n >>> 16);
        }

        public boolean equalsMv(Mv other) {
            return this.y == other.y && this.x == other.x;
        }

        public Mv copy() {
            return new Mv(this.y, this.x);
        }
    }

    // ---- Structs from headers.h ----

    public static final class Dav1dWarpedMotionParams {
        public int type;
        public final int[] matrix = new int[6];
        public final short[] abcd = new short[4]; // [0]=alpha, [1]=beta, [2]=gamma, [3]=delta

        public short alpha() { return abcd[0]; }
        public short beta() { return abcd[1]; }
        public short gamma() { return abcd[2]; }
        public short delta() { return abcd[3]; }
        public void setAlpha(int v) { abcd[0] = (short) v; }
        public void setBeta(int v) { abcd[1] = (short) v; }
        public void setGamma(int v) { abcd[2] = (short) v; }
        public void setDelta(int v) { abcd[3] = (short) v; }

        public void copyFrom(Dav1dWarpedMotionParams src) {
            this.type = src.type;
            System.arraycopy(src.matrix, 0, this.matrix, 0, 6);
            System.arraycopy(src.abcd, 0, this.abcd, 0, 4);
        }
    }

    public static final class Dav1dContentLightLevel {
        public int max_content_light_level;
        public int max_frame_average_light_level;
    }

    public static final class Dav1dMasteringDisplay {
        public final int[][] primaries = new int[3][2];
        public final int[] white_point = new int[2];
        public int max_luminance;
        public int min_luminance;
    }

    public static final class Dav1dITUTT35 {
        public int country_code;
        public int country_code_extension_byte;
        public int payload_size;
        public byte[] payload;
    }

    public static final class Dav1dSequenceHeader {
        public int profile;
        public int max_width, max_height;
        public int layout;
        public int pri;
        public int trc;
        public int mtrx;
        public int chr;
        public int hbd;
        public int color_range;
        public int num_operating_points;

        public static final class OperatingPoint {
            public int major_level, minor_level;
            public int initial_display_delay;
            public int idc;
            public int tier;
            public int decoder_model_param_present;
            public int display_model_param_present;

            public void copyFrom(OperatingPoint s) {
                major_level = s.major_level;
                minor_level = s.minor_level;
                initial_display_delay = s.initial_display_delay;
                idc = s.idc;
                tier = s.tier;
                decoder_model_param_present = s.decoder_model_param_present;
                display_model_param_present = s.display_model_param_present;
            }

            public boolean equalsOp(OperatingPoint o) {
                return major_level == o.major_level && minor_level == o.minor_level &&
                       initial_display_delay == o.initial_display_delay && idc == o.idc &&
                       tier == o.tier && decoder_model_param_present == o.decoder_model_param_present &&
                       display_model_param_present == o.display_model_param_present;
            }
        }

        public final OperatingPoint[] operating_points = new OperatingPoint[DAV1D_MAX_OPERATING_POINTS];

        public int still_picture;
        public int reduced_still_picture_header;
        public int timing_info_present;
        public int num_units_in_tick;
        public int time_scale;
        public int equal_picture_interval;
        public int num_ticks_per_picture;
        public int decoder_model_info_present;
        public int encoder_decoder_buffer_delay_length;
        public int num_units_in_decoding_tick;
        public int buffer_removal_delay_length;
        public int frame_presentation_delay_length;
        public int display_model_info_present;
        public int width_n_bits, height_n_bits;
        public int frame_id_numbers_present;
        public int delta_frame_id_n_bits;
        public int frame_id_n_bits;
        public int sb128;
        public int filter_intra;
        public int intra_edge_filter;
        public int inter_intra;
        public int masked_compound;
        public int warped_motion;
        public int dual_filter;
        public int order_hint;
        public int jnt_comp;
        public int ref_frame_mvs;
        public int screen_content_tools;
        public int force_integer_mv;
        public int order_hint_n_bits;
        public int super_res;
        public int cdef;
        public int restoration;
        public int ss_hor, ss_ver, monochrome;
        public int color_description_present;
        public int separate_uv_delta_q;
        public int film_grain_present;

        public static final class OperatingParameterInfo {
            public int decoder_buffer_delay;
            public int encoder_buffer_delay;
            public int low_delay_mode;

            public void copyFrom(OperatingParameterInfo s) {
                decoder_buffer_delay = s.decoder_buffer_delay;
                encoder_buffer_delay = s.encoder_buffer_delay;
                low_delay_mode = s.low_delay_mode;
            }
        }

        public final OperatingParameterInfo[] operating_parameter_info =
                new OperatingParameterInfo[DAV1D_MAX_OPERATING_POINTS];

        public Dav1dSequenceHeader() {
            for (int i = 0; i < DAV1D_MAX_OPERATING_POINTS; i++) {
                operating_points[i] = new OperatingPoint();
                operating_parameter_info[i] = new OperatingParameterInfo();
            }
        }

        public boolean equalsOperatingParamInfo(Dav1dSequenceHeader o) {
            for (int i = 0; i < DAV1D_MAX_OPERATING_POINTS; i++) {
                OperatingParameterInfo a = operating_parameter_info[i], b = o.operating_parameter_info[i];
                if (a.decoder_buffer_delay != b.decoder_buffer_delay ||
                    a.encoder_buffer_delay != b.encoder_buffer_delay ||
                    a.low_delay_mode != b.low_delay_mode) return false;
            }
            return true;
        }

        public boolean equalsNonOperatingParamInfo(Dav1dSequenceHeader o) {
            if (o == null) return false;
            if (profile != o.profile || max_width != o.max_width || max_height != o.max_height ||
                layout != o.layout || pri != o.pri || trc != o.trc || mtrx != o.mtrx || chr != o.chr ||
                hbd != o.hbd || color_range != o.color_range || num_operating_points != o.num_operating_points ||
                still_picture != o.still_picture || reduced_still_picture_header != o.reduced_still_picture_header ||
                timing_info_present != o.timing_info_present || num_units_in_tick != o.num_units_in_tick ||
                time_scale != o.time_scale || equal_picture_interval != o.equal_picture_interval ||
                num_ticks_per_picture != o.num_ticks_per_picture ||
                decoder_model_info_present != o.decoder_model_info_present ||
                encoder_decoder_buffer_delay_length != o.encoder_decoder_buffer_delay_length ||
                num_units_in_decoding_tick != o.num_units_in_decoding_tick ||
                buffer_removal_delay_length != o.buffer_removal_delay_length ||
                frame_presentation_delay_length != o.frame_presentation_delay_length ||
                display_model_info_present != o.display_model_info_present ||
                width_n_bits != o.width_n_bits || height_n_bits != o.height_n_bits ||
                frame_id_numbers_present != o.frame_id_numbers_present ||
                delta_frame_id_n_bits != o.delta_frame_id_n_bits || frame_id_n_bits != o.frame_id_n_bits ||
                sb128 != o.sb128 || filter_intra != o.filter_intra || intra_edge_filter != o.intra_edge_filter ||
                inter_intra != o.inter_intra || masked_compound != o.masked_compound ||
                warped_motion != o.warped_motion || dual_filter != o.dual_filter || order_hint != o.order_hint ||
                jnt_comp != o.jnt_comp || ref_frame_mvs != o.ref_frame_mvs ||
                screen_content_tools != o.screen_content_tools || force_integer_mv != o.force_integer_mv ||
                order_hint_n_bits != o.order_hint_n_bits || super_res != o.super_res || cdef != o.cdef ||
                restoration != o.restoration || ss_hor != o.ss_hor || ss_ver != o.ss_ver ||
                monochrome != o.monochrome || color_description_present != o.color_description_present ||
                separate_uv_delta_q != o.separate_uv_delta_q || film_grain_present != o.film_grain_present) {
                return false;
            }
            for (int i = 0; i < DAV1D_MAX_OPERATING_POINTS; i++) {
                if (!operating_points[i].equalsOp(o.operating_points[i])) return false;
            }
            return true;
        }
    }

    public static final class Dav1dSegmentationData {
        public short delta_q;
        public byte delta_lf_y_v, delta_lf_y_h, delta_lf_u, delta_lf_v;
        public byte ref;
        public int skip;
        public int globalmv;

        public void copyFrom(Dav1dSegmentationData s) {
            delta_q = s.delta_q;
            delta_lf_y_v = s.delta_lf_y_v;
            delta_lf_y_h = s.delta_lf_y_h;
            delta_lf_u = s.delta_lf_u;
            delta_lf_v = s.delta_lf_v;
            ref = s.ref;
            skip = s.skip;
            globalmv = s.globalmv;
        }
    }

    public static final class Dav1dSegmentationDataSet {
        public final Dav1dSegmentationData[] d = new Dav1dSegmentationData[DAV1D_MAX_SEGMENTS];
        public int preskip;
        public int last_active_segid;

        public Dav1dSegmentationDataSet() {
            for (int i = 0; i < DAV1D_MAX_SEGMENTS; i++) d[i] = new Dav1dSegmentationData();
        }

        public void copyFrom(Dav1dSegmentationDataSet s) {
            for (int i = 0; i < DAV1D_MAX_SEGMENTS; i++) d[i].copyFrom(s.d[i]);
            preskip = s.preskip;
            last_active_segid = s.last_active_segid;
        }
    }

    public static final class Dav1dLoopfilterModeRefDeltas {
        public final byte[] mode_delta = new byte[2];
        public final byte[] ref_delta = new byte[DAV1D_TOTAL_REFS_PER_FRAME];

        public void copyFrom(Dav1dLoopfilterModeRefDeltas s) {
            System.arraycopy(s.mode_delta, 0, mode_delta, 0, 2);
            System.arraycopy(s.ref_delta, 0, ref_delta, 0, DAV1D_TOTAL_REFS_PER_FRAME);
        }
    }

    public static final class Dav1dFilmGrainData {
        public int seed;
        public int num_y_points;
        public final int[][] y_points = new int[14][2];
        public int chroma_scaling_from_luma;
        public final int[] num_uv_points = new int[2];
        public final int[][][] uv_points = new int[2][10][2];
        public int scaling_shift;
        public int ar_coeff_lag;
        public final byte[] ar_coeffs_y = new byte[24];
        public final byte[][] ar_coeffs_uv = new byte[2][28];
        public long ar_coeff_shift;
        public int grain_scale_shift;
        public final int[] uv_mult = new int[2];
        public final int[] uv_luma_mult = new int[2];
        public final int[] uv_offset = new int[2];
        public int overlap_flag;
        public int clip_to_restricted_range;

        public void copyFrom(Dav1dFilmGrainData s) {
            seed = s.seed;
            num_y_points = s.num_y_points;
            for (int i = 0; i < 14; i++) System.arraycopy(s.y_points[i], 0, y_points[i], 0, 2);
            chroma_scaling_from_luma = s.chroma_scaling_from_luma;
            System.arraycopy(s.num_uv_points, 0, num_uv_points, 0, 2);
            for (int c = 0; c < 2; c++)
                for (int i = 0; i < 10; i++)
                    System.arraycopy(s.uv_points[c][i], 0, uv_points[c][i], 0, 2);
            scaling_shift = s.scaling_shift;
            ar_coeff_lag = s.ar_coeff_lag;
            System.arraycopy(s.ar_coeffs_y, 0, ar_coeffs_y, 0, 24);
            for (int c = 0; c < 2; c++)
                System.arraycopy(s.ar_coeffs_uv[c], 0, ar_coeffs_uv[c], 0, 28);
            ar_coeff_shift = s.ar_coeff_shift;
            grain_scale_shift = s.grain_scale_shift;
            System.arraycopy(s.uv_mult, 0, uv_mult, 0, 2);
            System.arraycopy(s.uv_luma_mult, 0, uv_luma_mult, 0, 2);
            System.arraycopy(s.uv_offset, 0, uv_offset, 0, 2);
            overlap_flag = s.overlap_flag;
            clip_to_restricted_range = s.clip_to_restricted_range;
        }
    }

    public static final class Dav1dFrameHeader {
        public static final class FilmGrain {
            public final Dav1dFilmGrainData data = new Dav1dFilmGrainData();
            public int present, update;
        }
        public final FilmGrain film_grain = new FilmGrain();
        public int frame_type;
        public final int[] width = new int[2];
        public int height;
        public int frame_offset;
        public int temporal_id;
        public int spatial_id;
        public int show_existing_frame;
        public int existing_frame_idx;
        public int frame_id;
        public int frame_presentation_delay;
        public int show_frame;
        public int showable_frame;
        public int error_resilient_mode;
        public int disable_cdf_update;
        public int allow_screen_content_tools;
        public int force_integer_mv;
        public int frame_size_override;
        public int primary_ref_frame;
        public int buffer_removal_time_present;
        public final int[] operating_points_buffer_removal_time = new int[DAV1D_MAX_OPERATING_POINTS];
        public int refresh_frame_flags;
        public int render_width, render_height;

        public static final class SuperRes {
            public int width_scale_denominator;
            public int enabled;
        }
        public final SuperRes super_res = new SuperRes();
        public int have_render_size;
        public int allow_intrabc;
        public int frame_ref_short_signaling;
        public final int[] refidx = new int[DAV1D_REFS_PER_FRAME];
        public int hp;
        public int subpel_filter_mode;
        public int switchable_motion_mode;
        public int use_ref_frame_mvs;
        public int refresh_context;

        public static final class Tiling {
            public int uniform;
            public int n_bytes;
            public int min_log2_cols, max_log2_cols, log2_cols, cols;
            public int min_log2_rows, max_log2_rows, log2_rows, rows;
            public final int[] col_start_sb = new int[DAV1D_MAX_TILE_COLS + 1];
            public final int[] row_start_sb = new int[DAV1D_MAX_TILE_ROWS + 1];
            public int update;
        }
        public final Tiling tiling = new Tiling();

        public static final class Quant {
            public int yac;
            public int ydc_delta;
            public int udc_delta, uac_delta, vdc_delta, vac_delta;
            public int qm, qm_y, qm_u, qm_v;
        }
        public final Quant quant = new Quant();

        public static final class Segmentation {
            public int enabled, update_map, temporal, update_data;
            public final Dav1dSegmentationDataSet seg_data = new Dav1dSegmentationDataSet();
            public final int[] lossless = new int[DAV1D_MAX_SEGMENTS];
            public final int[] qidx = new int[DAV1D_MAX_SEGMENTS];
        }
        public final Segmentation segmentation = new Segmentation();

        public static final class Delta {
            public int q_present;
            public int q_res_log2;
            public int lf_present;
            public int lf_res_log2;
            public int lf_multi;
        }
        public final Delta delta = new Delta();
        public int all_lossless;

        public static final class Loopfilter {
            public final int[] level_y = new int[2];
            public int level_u, level_v;
            public int mode_ref_delta_enabled;
            public int mode_ref_delta_update;
            public final Dav1dLoopfilterModeRefDeltas mode_ref_deltas = new Dav1dLoopfilterModeRefDeltas();
            public int sharpness;
        }
        public final Loopfilter loopfilter = new Loopfilter();

        public static final class Cdef {
            public int damping;
            public int n_bits;
            public final int[] y_strength = new int[DAV1D_MAX_CDEF_STRENGTHS];
            public final int[] uv_strength = new int[DAV1D_MAX_CDEF_STRENGTHS];
        }
        public final Cdef cdef = new Cdef();

        public static final class Restoration {
            public final int[] type = new int[3];
            public final int[] unit_size = new int[2];
        }
        public final Restoration restoration = new Restoration();

        public int txfm_mode;
        public int switchable_comp_refs;
        public int skip_mode_allowed, skip_mode_enabled;
        public final int[] skip_mode_refs = new int[2];
        public int warp_motion;
        public int reduced_txtp_set;
        public final Dav1dWarpedMotionParams[] gmv = new Dav1dWarpedMotionParams[DAV1D_REFS_PER_FRAME];

        public Dav1dFrameHeader() {
            for (int i = 0; i < DAV1D_REFS_PER_FRAME; i++) {
                gmv[i] = new Dav1dWarpedMotionParams();
            }
        }
    }

    // ---- Picture & Data structs ----

    public static final class Dav1dPictureParameters {
        public int w;
        public int h;
        public int layout;
        public int bpc;

        public void copyFrom(Dav1dPictureParameters s) {
            w = s.w;
            h = s.h;
            layout = s.layout;
            bpc = s.bpc;
        }
    }

    public static final class Dav1dDataProps {
        public long timestamp;
        public long duration;
        public long offset;
        public int size;

        public void copyFrom(Dav1dDataProps s) {
            timestamp = s.timestamp;
            duration = s.duration;
            offset = s.offset;
            size = s.size;
        }
    }

    public static final class Dav1dPicture {
        public Dav1dSequenceHeader seq_hdr;
        public Dav1dFrameHeader frame_hdr;
        /**
         * Planes (Y, U, V) stored as unsigned 16-bit samples in short[] for both 8bpc and 10/12bpc.
         * Stride is in pixel units (not bytes)!
         */
        public final short[][] data = new short[3][];
        /** Stride in pixels for [0]=Y, [1]=UV. */
        public final int[] stride = new int[2];
        public final Dav1dPictureParameters p = new Dav1dPictureParameters();
        public final Dav1dDataProps m = new Dav1dDataProps();
        public Dav1dContentLightLevel content_light;
        public Dav1dMasteringDisplay mastering_display;
        public Dav1dITUTT35[] itut_t35;
        public int n_itut_t35;

        public void copyFrom(Dav1dPicture src) {
            seq_hdr = src.seq_hdr;
            frame_hdr = src.frame_hdr;
            System.arraycopy(src.data, 0, data, 0, 3);
            System.arraycopy(src.stride, 0, stride, 0, 2);
            p.copyFrom(src.p);
            m.copyFrom(src.m);
            content_light = src.content_light;
            mastering_display = src.mastering_display;
            itut_t35 = src.itut_t35;
            n_itut_t35 = src.n_itut_t35;
        }

        public void unref() {
            seq_hdr = null;
            frame_hdr = null;
            Arrays.fill(data, null);
            stride[0] = stride[1] = 0;
            p.w = p.h = p.layout = p.bpc = 0;
        }
    }

    public static final class Dav1dThreadPicture {
        public final Dav1dPicture p = new Dav1dPicture();
        public boolean visible;
        public boolean showable;
        public boolean highest_layer;
        public int temporal_unit;

        public void copyFrom(Dav1dThreadPicture src) {
            p.copyFrom(src.p);
            visible = src.visible;
            showable = src.showable;
            highest_layer = src.highest_layer;
            temporal_unit = src.temporal_unit;
        }

        public void unref() {
            p.unref();
            visible = false;
            showable = false;
            highest_layer = false;
            temporal_unit = 0;
        }
    }

    public static final class Dav1dData {
        public byte[] data;
        public int offset;
        public int sz;
        public final Dav1dDataProps m = new Dav1dDataProps();

        public void wrap(byte[] buf, int off, int len) {
            this.data = buf;
            this.offset = off;
            this.sz = len;
            this.m.size = len;
        }

        public void unref() {
            this.data = null;
            this.offset = 0;
            this.sz = 0;
        }
    }

    public static final class Dav1dSettings {
        public int n_threads = 1;
        public int max_frame_delay = 1;
        public int apply_grain = 1;
        public int operating_point = 0;
        public int all_layers = 1;
        public int frame_size_limit = 0;
        public int strict_std_compliance = 0;
        public int output_invisible_frames = 0;
        public int inloop_filters = 15; // DAV1D_INLOOPFILTER_ALL
        public int decode_frame_type = 0; // DAV1D_DECODEFRAMETYPE_ALL
    }

    // ---- Av1Block & BlockContext ----

    public static final class Av1Block {
        public int bl, bs, bp;
        public int intra, seg_id, skip_mode, skip, uvtx;
        // intra fields
        public int y_mode, uv_mode, tx;
        public final int[] pal_sz = new int[2];
        public int y_angle, uv_angle;
        public final int[] cfl_alpha = new int[2];
        // inter fields
        public final Mv[] mv = { new Mv(), new Mv() };
        public int wedge_idx, mask_sign, interintra_mode;
        public final Mv mv2d = new Mv();
        public final short[] matrix = new short[4];
        public int comp_type, inter_mode, motion_mode, drl_idx;
        public final byte[] ref = new byte[2];
        public int max_ytx, filter2d, interintra_type, tx_split0;
        public int tx_split1;
    }

    public static final class BlockContext {
        public final byte[] mode = new byte[32];
        public final byte[] lcoef = new byte[32];
        public final byte[][] ccoef = new byte[2][32];
        public final byte[] seg_pred = new byte[32];
        public final byte[] skip = new byte[32];
        public final byte[] skip_mode = new byte[32];
        public final byte[] intra = new byte[32];
        public final byte[] comp_type = new byte[32];
        public final byte[][] ref = new byte[2][32];
        public final byte[][] filter = new byte[2][32];
        public final byte[] tx_intra = new byte[32];
        public final byte[] tx = new byte[32];
        public final byte[] tx_lpf_y = new byte[32];
        public final byte[] tx_lpf_uv = new byte[32];
        public final byte[] partition = new byte[16];
        public final byte[] uvmode = new byte[32];
        public final byte[] pal_sz = new byte[32];
    }

    public record TxfmInfo(int w, int h, int lw, int lh, int min, int max, int sub, int ctx) {

    }

    // ---- Loop filter & Loop restoration structs ----

    public static final class Av1FilterLUT {
        public final int[] e = new int[64];
        public final int[] i = new int[64];
        public final long[] sharp = new long[2];
    }

    public static final class Av1RestorationUnit {
        public int type;
        public final byte[] filter_h = new byte[3];
        public final byte[] filter_v = new byte[3];
        public final byte[] sgr_weights = new byte[2];

        public void copyFrom(Av1RestorationUnit s) {
            type = s.type;
            System.arraycopy(s.filter_h, 0, filter_h, 0, 3);
            System.arraycopy(s.filter_v, 0, filter_v, 0, 3);
            System.arraycopy(s.sgr_weights, 0, sgr_weights, 0, 2);
        }
    }

    public static final class Av1Filter {
        public final short[][][][] filter_y = new short[2][32][3][2];
        public final short[][][][] filter_uv = new short[2][32][2][2];
        public final byte[] cdef_idx = { -1, -1, -1, -1 };
        public final short[][] noskip_mask = new short[16][2];

        public void clear() {
            for (int d = 0; d < 2; d++) {
                for (int i = 0; i < 32; i++) {
                    for (int j = 0; j < 3; j++) Arrays.fill(filter_y[d][i][j], (short) 0);
                    for (int j = 0; j < 2; j++) Arrays.fill(filter_uv[d][i][j], (short) 0);
                }
            }
            Arrays.fill(cdef_idx, (byte) -1);
            for (int i = 0; i < 16; i++) Arrays.fill(noskip_mask[i], (short) 0);
        }
    }

    public static final class Av1Restoration {
        public final Av1RestorationUnit[][] lr = new Av1RestorationUnit[3][4];

        public Av1Restoration() {
            for (int p = 0; p < 3; p++)
                for (int i = 0; i < 4; i++)
                    lr[p][i] = new Av1RestorationUnit();
        }
    }

    public static final class LooprestorationParams {
        public final short[][] filter = new short[2][8];
        public int s0, s1;
        public short w0, w1;
    }

    // ---- RefMVs structs ----

    public static final class RefMvsTemporalBlock {
        public final Mv mv = new Mv();
        public int ref;

        public void copyFrom(RefMvsTemporalBlock s) {
            mv.set(s.mv);
            ref = s.ref;
        }
    }

    public static final class RefMvsRefPair {
        public final byte[] ref = new byte[2];

        public RefMvsRefPair() {}

        public RefMvsRefPair(int r0, int r1) {
            this.ref[0] = (byte) r0;
            this.ref[1] = (byte) r1;
        }

        public void set(int r0, int r1) {
            this.ref[0] = (byte) r0;
            this.ref[1] = (byte) r1;
        }

        public void set(RefMvsRefPair o) {
            this.ref[0] = o.ref[0];
            this.ref[1] = o.ref[1];
        }

        public boolean equalsPair(RefMvsRefPair o) {
            return this.ref[0] == o.ref[0] && this.ref[1] == o.ref[1];
        }
    }

    public static final class RefMvsMvPair {
        public final Mv[] mv = { new Mv(), new Mv() };

        public void set(RefMvsMvPair o) {
            this.mv[0].set(o.mv[0]);
            this.mv[1].set(o.mv[1]);
        }

        public boolean equalsPair(RefMvsMvPair o) {
            return this.mv[0].equalsMv(o.mv[0]) && this.mv[1].equalsMv(o.mv[1]);
        }
    }

    public static final class RefMvsBlock {
        public final RefMvsMvPair mv = new RefMvsMvPair();
        public final RefMvsRefPair ref = new RefMvsRefPair();
        public int bs;
        public int mf;

        public void copyFrom(RefMvsBlock s) {
            this.mv.set(s.mv);
            this.ref.set(s.ref);
            this.bs = s.bs;
            this.mf = s.mf;
        }
    }

    public static final class RefMvsFrame {
        public Dav1dFrameHeader frm_hdr;
        public int iw4, ih4, iw8, ih8;
        public int sbsz;
        public int use_ref_frame_mvs;
        public final int[] sign_bias = new int[7];
        public final int[] mfmv_sign = new int[7];
        public final int[] pocdiff = new int[7];
        public final int[] mfmv_ref = new int[3];
        public final int[] mfmv_ref2cur = new int[3];
        public final int[][] mfmv_ref2ref = new int[3][7];
        public int n_mfmvs;
        public int n_blocks;
        public RefMvsTemporalBlock[] rp;
        public RefMvsTemporalBlock[][] rp_ref = new RefMvsTemporalBlock[7][];
        public RefMvsTemporalBlock[] rp_proj;
        public int rp_stride;
        public RefMvsBlock[] r;
        public int r_stride;
        public int n_tile_threads = 1;
        public int n_frame_threads = 1;
    }

    public static final class RefMvsTile {
        public RefMvsFrame rf;
        /** Row offsets into rf.r (or null if out-of-bounds). */
        public final int[] r_off = new int[32 + 5];
        public final boolean[] r_valid = new boolean[32 + 5];
        public int rp_proj_off;
        public int tile_col_start, tile_col_end;
        public int tile_row_start, tile_row_end;
    }

    public static final class RefMvsCandidate {
        public final RefMvsMvPair mv = new RefMvsMvPair();
        public int weight;
    }

    // ---- CDF structs (using int[] for innermost CDF rows) ----

    public static final class CdfModeContext {
        public final int[][][] uv_mode = new int[2][N_INTRA_PRED_MODES][N_UV_INTRA_PRED_MODES + 2];
        public final int[][][] partition = new int[N_BL_LEVELS][4][N_PARTITIONS + 6];
        public final int[][] cfl_alpha = new int[6][16];
        public final int[][] txtp_inter1 = new int[2][16];
        public final int[] txtp_inter2 = new int[16];
        public final int[][][] txtp_intra1 = new int[2][N_INTRA_PRED_MODES][8];
        public final int[][][] txtp_intra2 = new int[3][N_INTRA_PRED_MODES][8];
        public final int[] cfl_sign = new int[8];
        public final int[][] angle_delta = new int[8][8];
        public final int[] filter_intra = new int[8];
        public final int[][] seg_id = new int[3][DAV1D_MAX_SEGMENTS];
        public final int[][][] pal_sz = new int[2][7][8];
        public final int[][][][] color_map = new int[2][7][5][8];
        public final int[][][] txsz = new int[N_TX_SIZES - 1][3][4];
        public final int[] delta_q = new int[4];
        public final int[][] delta_lf = new int[5][4];
        public final int[] restore_switchable = new int[4];
        public final int[] restore_wiener = new int[2];
        public final int[] restore_sgrproj = new int[2];
        public final int[][] txtp_inter3 = new int[4][2];
        public final int[][] use_filter_intra = new int[N_BS_SIZES][2];
        public final int[][][] txpart = new int[7][3][2];
        public final int[][] skip = new int[3][2];
        public final int[][][] pal_y = new int[7][3][2];
        public final int[][] pal_uv = new int[2][2];
        public final int[] intrabc = new int[2];
        public final int[][] y_mode = new int[4][N_INTRA_PRED_MODES + 3];
        public final int[][] wedge_idx = new int[9][16];
        public final int[][] comp_inter_mode = new int[8][N_COMP_INTER_PRED_MODES];
        public final int[][][] filter = new int[2][8][DAV1D_N_SWITCHABLE_FILTERS + 1];
        public final int[][] interintra_mode = new int[4][4];
        public final int[][] motion_mode = new int[N_BS_SIZES][4];
        public final int[][] skip_mode = new int[3][2];
        public final int[][] newmv_mode = new int[6][2];
        public final int[][] globalmv_mode = new int[2][2];
        public final int[][] refmv_mode = new int[6][2];
        public final int[][] drl_bit = new int[3][2];
        public final int[][] intra = new int[4][2];
        public final int[][] comp = new int[5][2];
        public final int[][] comp_dir = new int[5][2];
        public final int[][] jnt_comp = new int[6][2];
        public final int[][] mask_comp = new int[6][2];
        public final int[][] wedge_comp = new int[9][2];
        public final int[][][] ref = new int[6][3][2];
        public final int[][][] comp_fwd_ref = new int[3][3][2];
        public final int[][][] comp_bwd_ref = new int[2][3][2];
        public final int[][][] comp_uni_ref = new int[3][3][2];
        public final int[][] seg_pred = new int[3][2];
        public final int[][] interintra = new int[7][2];
        public final int[][] interintra_wedge = new int[7][2];
        public final int[][] obmc = new int[N_BS_SIZES][2];
    }

    public static final class CdfCoefContext {
        public final int[][][] eob_bin_16 = new int[2][2][8];
        public final int[][][] eob_bin_32 = new int[2][2][8];
        public final int[][][] eob_bin_64 = new int[2][2][8];
        public final int[][][] eob_bin_128 = new int[2][2][8];
        public final int[][][] eob_bin_256 = new int[2][2][16];
        public final int[][] eob_bin_512 = new int[2][16];
        public final int[][] eob_bin_1024 = new int[2][16];
        public final int[][][][] eob_base_tok = new int[N_TX_SIZES][2][4][4];
        public final int[][][][] base_tok = new int[N_TX_SIZES][2][41][4];
        public final int[][][][] br_tok = new int[4][2][21][4];
        public final int[][][][] eob_hi_bit = new int[N_TX_SIZES][2][9][2];
        public final int[][][] skip = new int[N_TX_SIZES][13][2];
        public final int[][][] dc_sign = new int[2][3][2];
    }

    public static final class CdfMvComponent {
        public final int[] classes = new int[16];
        public final int[] sign = new int[2];
        public final int[] class0 = new int[2];
        public final int[][] class0_fp = new int[2][4];
        public final int[] class0_hp = new int[2];
        public final int[][] classN = new int[10][2];
        public final int[] classN_fp = new int[4];
        public final int[] classN_hp = new int[2];
    }

    public static final class CdfMvContext {
        public final CdfMvComponent[] comp = { new CdfMvComponent(), new CdfMvComponent() };
        public final int[] joint = new int[N_MV_JOINTS + 4];
    }

    public static final class CdfContext {
        public final CdfCoefContext coef = new CdfCoefContext();
        public final CdfModeContext m = new CdfModeContext();
        public final CdfMvContext mv = new CdfMvContext();
        public final int[][][] kfym = new int[5][5][N_INTRA_PRED_MODES + 3];
    }

    public static final class CdfThreadContext {
        public CdfContext cdf;
        public int qcat;
    }

    // ---- Decoder Contexts ----

    public static final class Dav1dTileGroup {
        public final Dav1dData data = new Dav1dData();
        public int start, end;
    }

    public static final class ScalableMotionParams {
        public int scale;
        public int step;
    }

    public static final class Dav1dContext {
        public Dav1dFrameContext fc;
        public Dav1dTaskContext tc;
        /** maximum number of threads, 1: decode by the caller's thread only */
        public int n_threads = 1;
        /** contexts for worker threads, allocated when needed */
        public Dav1dTaskContext[] worker_tc = new Dav1dTaskContext[0];

        public Dav1dTileGroup[] tile = new Dav1dTileGroup[0];
        public int n_tile_data_alloc;
        public int n_tile_data;
        public int n_tiles;

        public Dav1dSequenceHeader seq_hdr;
        public Dav1dFrameHeader frame_hdr;
        public final Dav1dDataProps frame_hdr_props = new Dav1dDataProps();
        public Dav1dContentLightLevel content_light;
        public Dav1dMasteringDisplay mastering_display;
        public Dav1dITUTT35[] itut_t35;
        public int n_itut_t35;

        public final Dav1dData in = new Dav1dData();
        public final Dav1dThreadPicture out = new Dav1dThreadPicture();
        public final Dav1dThreadPicture cache = new Dav1dThreadPicture();

        public static final class RefSlot {
            public final Dav1dThreadPicture p = new Dav1dThreadPicture();
            public byte[] segmap;
            public RefMvsTemporalBlock[] refmvs;
            public final int[] refpoc = new int[7];
        }

        public final RefSlot[] refs = new RefSlot[8];
        public final CdfThreadContext[] cdf = new CdfThreadContext[8];

        public int apply_grain;
        public int operating_point;
        public int operating_point_idc;
        public int all_layers;
        public int max_spatial_id;
        public int frame_size_limit;
        public int strict_std_compliance;
        public int output_invisible_frames;
        public int inloop_filters;
        public int decode_frame_type;
        public int drain;
        public int event_flags;
        /** sequence header of the last returned picture */
        public Dav1dSequenceHeader out_seq_hdr;
        public int temporal_unit;
        public long tu_timestamp;
        public boolean tu_delimiter;
        /** lowest spatial_id that can follow in the temporal unit */
        public int tu_spatial_id;
        public final Dav1dDataProps cached_error_props = new Dav1dDataProps();
        public final Dav1dDataProps error_props = new Dav1dDataProps();
        public int cached_error;

        public Dav1dContext() {
            for (int i = 0; i < 8; i++) {
                refs[i] = new RefSlot();
                cdf[i] = new CdfThreadContext();
            }
        }
    }

    public static final class Dav1dFrameContext {
        public Dav1dSequenceHeader seq_hdr;
        public Dav1dFrameHeader frame_hdr;
        public final Dav1dThreadPicture[] refp = new Dav1dThreadPicture[7];
        public final Dav1dPicture cur = new Dav1dPicture();
        public final Dav1dThreadPicture sr_cur = new Dav1dThreadPicture();
        public RefMvsTemporalBlock[] mvs;
        public final RefMvsTemporalBlock[][] ref_mvs = new RefMvsTemporalBlock[7][];
        public byte[] cur_segmap;
        public byte[] prev_segmap;
        public final int[] refpoc = new int[7];
        public final int[][] refrefpoc = new int[7][7];
        public final byte[] gmv_warp_allowed = new byte[7];
        public final CdfThreadContext in_cdf = new CdfThreadContext();
        public final CdfThreadContext out_cdf = new CdfThreadContext();
        public Dav1dTileGroup[] tile = new Dav1dTileGroup[0];
        public int n_tile_data_alloc;
        public int n_tile_data;

        public final ScalableMotionParams[][] svc = new ScalableMotionParams[7][2];
        public final int[] resize_step = new int[2];
        public final int[] resize_start = new int[2];

        public Dav1dContext c;
        public Dav1dTileState[] ts = new Dav1dTileState[0];
        public int n_ts;

        public int ipred_edge_sz;
        public final short[][] ipred_edge = new short[3][];
        public int b4_stride;
        public int w4, h4, bw, bh, sb128w, sb128h, sbh, sb_shift, sb_step, sr_sb128w;
        public final int[][][] dq = new int[DAV1D_MAX_SEGMENTS][3][2];
        public final byte[][][] qm = new byte[N_RECT_TX_SIZES][3][];
        public BlockContext[] a = new BlockContext[0];
        public int a_sz;
        public final RefMvsFrame rf = new RefMvsFrame();
        public final int[][] jnt_weights = new int[7][7];
        public int bitdepth_max;

        // loopfilter state
        public static final class LfState {
            /** [luma, chroma][b4_idx * 2], chroma uses a stride of b4_stride >> ss_hor */
            public final byte[][] level = new byte[2][];
            public Av1Filter[] mask;
            public Av1Restoration[] lr_mask;
            public int mask_sz, lr_mask_sz;
            public final int[] cdef_buf_plane_sz = new int[2];
            public int cdef_buf_sbh;
            public final int[] lr_buf_plane_sz = new int[2];
            public int re_sz;
            public final Av1FilterLUT lim_lut = new Av1FilterLUT();
            public final int[][][][] lvl = new int[8][4][8][2];
            public int last_sharpness = -1;
            public final byte[][] tx_lpf_right_edge = new byte[2][];
            public final short[][][] cdef_line = new short[2][3][]; // [pre/post][plane]
            public final short[][] lr_lpf_line = new short[3][];
            public byte[] start_of_tile_row;
            public int start_of_tile_row_sz;
            public int need_cdef_lpf_copy;
            public final int[] p_off = new int[3];
            public final int[] sr_p_off = new int[3];
            public int restore_planes;
            /** planes with active CDEF, bit 0: luma, bit 1: chroma */
            public int cdef_planes;
        }
        public final LfState lf = new LfState();

        public Dav1dFrameContext() {
            for (int i = 0; i < 7; i++) {
                refp[i] = new Dav1dThreadPicture();
                svc[i][0] = new ScalableMotionParams();
                svc[i][1] = new ScalableMotionParams();
            }
        }
    }

    public static final class Dav1dTileState {
        public final CdfContext cdf = new CdfContext();
        public final Dav1dMsac.MsacContext msac = new Dav1dMsac.MsacContext();

        public static final class Tiling {
            public int col_start, col_end, row_start, row_end;
            public int col, row;
        }
        public final Tiling tiling = new Tiling();

        public final int[][][] dqmem = new int[DAV1D_MAX_SEGMENTS][3][2];
        public int[][][] dq;
        public int last_qidx;
        public final byte[] last_delta_lf = new byte[4];
        public final int[][][][] lflvlmem = new int[8][4][8][2];
        public int[][][][] lflvl;
        public final Av1RestorationUnit[] lr_ref = new Av1RestorationUnit[3];
    }

    public static final class Dav1dTaskContext {
        public Dav1dContext c;
        public Dav1dFrameContext f;
        public Dav1dTileState ts;
        public int bx, by;
        public final BlockContext l = new BlockContext();
        public BlockContext a; // points into f.a[a_idx]
        public int a_off;
        public final RefMvsTile rt = new RefMvsTile();
        public final int[] cf = new int[32 * 32];
        public final short[][][][] al_pal = new short[2][32][3][8];
        public final byte[][] pal_sz_uv = new byte[2][32];

        // scratch buffers
        public final short[] lap = new short[128 * 32];
        public final short[][] compinter = new short[2][128 * 128];
        public final byte[] seg_mask = new byte[128 * 128];
        public final byte[][][][] txa = new byte[2][2][32][32];
        public final short[] emu_edge = new short[320 * (256 + 7)];
        public final byte[] levels = new byte[32 * 34];
        public final short[] ac = new short[32 * 32];
        public final byte[] txtp_map = new byte[32 * 32];
        public final byte[] pal_idx_y = new byte[32 * 64];
        public final byte[] pal_idx_uv = new byte[64 * 64];
        public final short[] interintra = new short[64 * 64];
        public final short[] edge = new short[257];
        public final short[][] pal = new short[3][8];

        public final Dav1dWarpedMotionParams warpmv = new Dav1dWarpedMotionParams();
        public int lf_mask_idx;
        public int top_pre_cdef_toggle;
        public int cur_sb_cdef_idx;
        public Av1Filter cur_sb_cdef_filter;
        public int tl_4x4_filter;
    }
}
