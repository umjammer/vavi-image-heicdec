/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec;

/**
 * HevcCabac.
 * <p>
 * Port of hevc_cabac.c, hevc_cabac_inline.h, and hevc_cabac_init.inc.
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-19 nsano initial version <br>
 */
public class HevcCabac {

    public static final int NUM_CONTEXTS = 174;

    public static final int CTX_SPLIT_CU_FLAG = 0;
    public static final int CTX_CU_TRANSQUANT_BYPASS_FLAG = 3;
    public static final int CTX_CU_SKIP_FLAG = 4;
    public static final int CTX_PRED_MODE_FLAG = 8;
    public static final int CTX_PART_MODE = 9;
    public static final int CTX_PREV_INTRA_LUMA_PRED_FLAG = 13;
    public static final int CTX_INTRA_CHROMA_PRED_MODE = 14;
    public static final int CTX_INTER_PRED_IDC = 15;
    public static final int CTX_MERGE_FLAG = 20;
    public static final int CTX_MERGE_IDX = 21;
    public static final int CTX_MVP_LX_FLAG = 22;
    public static final int CTX_REF_IDX = 23;
    public static final int CTX_ABS_MVD_GREATER0_FLAG = 25;
    public static final int CTX_RQT_ROOT_CBF = 27;
    public static final int CTX_SPLIT_TRANSFORM_FLAG = 28;
    public static final int CTX_CBF_LUMA = 31;
    public static final int CTX_CBF_CBCR = 33;
    public static final int CTX_TRANSFORM_SKIP_FLAG = 38;
    public static final int CTX_LAST_SIG_COEFF_X_PREFIX = 40;
    public static final int CTX_LAST_SIG_COEFF_Y_PREFIX = 58;
    public static final int CTX_CODED_SUB_BLOCK_FLAG = 76;
    public static final int CTX_SIG_COEFF_FLAG = 80;
    public static final int CTX_SIG_COEFF_FLAG_REXT = 122;
    public static final int CTX_COEFF_ABS_LEVEL_GREATER1 = 124;
    public static final int CTX_COEFF_ABS_LEVEL_GREATER2 = 148;
    public static final int CTX_SAO_MERGE_FLAG = 154;
    public static final int CTX_SAO_TYPE_IDX = 155;
    public static final int CTX_CU_QP_DELTA_ABS = 156;
    public static final int CTX_EXPLICIT_RDPCM_FLAG = 158;
    public static final int CTX_EXPLICIT_RDPCM_DIR = 160;
    public static final int CTX_LOG2_RES_SCALE_ABS_PLUS1 = 162;
    public static final int CTX_RES_SCALE_SIGN_FLAG = 170;
    public static final int CTX_CU_CHROMA_QP_OFFSET_FLAG = 172;
    public static final int CTX_CU_CHROMA_QP_OFFSET_IDX = 173;

    public static final int SLICE_B = 0;
    public static final int SLICE_P = 1;
    public static final int SLICE_I = 2;

    private static final int[][] LPS_TABLE = {
        {128, 176, 208, 240}, {128, 167, 197, 227}, {128, 158, 187, 216},
        {123, 150, 178, 205}, {116, 142, 169, 195}, {111, 135, 160, 185},
        {105, 128, 152, 175}, {100, 122, 144, 166}, {95, 116, 137, 158},
        {90, 110, 130, 150},  {85, 104, 123, 142},  {81, 99, 117, 135},
        {77, 94, 111, 128},   {73, 89, 105, 122},   {69, 85, 100, 116},
        {66, 80, 95, 110},    {62, 76, 90, 104},    {59, 72, 86, 99},
        {56, 69, 81, 94},     {53, 65, 77, 89},     {51, 62, 73, 85},
        {48, 59, 69, 80},     {46, 56, 66, 76},     {43, 53, 63, 72},
        {41, 50, 59, 69},     {39, 48, 56, 65},     {37, 45, 54, 62},
        {35, 43, 51, 59},     {33, 41, 48, 56},     {32, 39, 46, 53},
        {30, 37, 43, 50},     {29, 35, 41, 48},     {27, 33, 39, 45},
        {26, 31, 37, 43},     {24, 30, 35, 41},     {23, 28, 33, 39},
        {22, 27, 32, 37},     {21, 26, 30, 35},     {20, 24, 29, 33},
        {19, 23, 27, 31},     {18, 22, 26, 30},     {17, 21, 25, 28},
        {16, 20, 23, 27},     {15, 19, 22, 25},     {14, 18, 21, 24},
        {14, 17, 20, 23},     {13, 16, 19, 22},     {12, 15, 18, 21},
        {12, 14, 17, 20},     {11, 14, 16, 19},     {11, 13, 15, 18},
        {10, 12, 15, 17},     {10, 12, 14, 16},     {9, 11, 13, 15},
        {9, 11, 12, 14},      {8, 10, 12, 14},      {8, 9, 11, 13},
        {7, 9, 11, 12},       {7, 9, 10, 12},       {7, 8, 10, 11},
        {6, 8, 9, 11},        {6, 7, 9, 10},        {6, 7, 8, 9},
        {2, 2, 2, 2},
    };

    private static final int[] STATE_TRANS_MPS = {
        1,  2,  3,  4,  5,  6,  7,  8,  9,  10, 11, 12, 13, 14, 15, 16,
        17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32,
        33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47, 48,
        49, 50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 62, 63,
    };

    private static final int[] STATE_TRANS_LPS = {
        0,  0,  1,  2,  2,  4,  4,  5,  6,  7,  8,  9,  9,  11, 11, 12,
        13, 13, 15, 15, 16, 16, 18, 18, 19, 19, 21, 21, 22, 22, 23, 24,
        24, 25, 26, 26, 27, 27, 28, 29, 29, 30, 30, 30, 31, 32, 32, 33,
        33, 33, 34, 34, 35, 35, 35, 36, 36, 36, 37, 37, 37, 38, 38, 63,
    };

    private static final int[] RENORM_SHIFT = {
        6, 5, 4, 4, 3, 3, 3, 3, 2, 2, 2, 2, 2, 2, 2, 2,
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
    };

    private static final int[] CABAC_INIT_I = {
        139, 141, 157, 154, 197, 185, 201, 154, 149, 184, 154, 139, 154, 184,  63,  95,
         79,  63,  31,  31, 110, 122, 168, 153, 153, 140, 198, 140, 153, 138, 138, 111,
        141,  94, 138, 182, 154, 154, 139, 139, 110, 110, 124, 125, 140, 153, 125, 127,
        140, 109, 111, 143, 127, 111,  79, 108, 123,  63, 110, 110, 124, 125, 140, 153,
        125, 127, 140, 109, 111, 143, 127, 111,  79, 108, 123,  63,  91, 171, 134, 141,
        111, 111, 125, 110, 110,  94, 124, 108, 124, 107, 125, 141, 179, 153, 125, 107,
        125, 141, 179, 153, 125, 107, 125, 141, 179, 153, 125, 140, 139, 182, 182, 152,
        136, 152, 136, 153, 136, 139, 111, 136, 139, 111, 155, 154, 140,  92, 137, 138,
        140, 152, 138, 139, 153,  74, 149,  92, 139, 107, 122, 152, 140, 179, 166, 182,
        140, 227, 122, 197, 138, 153, 136, 167, 152, 152, 153, 200, 154, 154, 154, 154,
        154, 154, 154, 154, 154, 154, 154, 154, 154, 154,   0,   0,   0,   0
    };

    private static final int[] CABAC_INIT_P = {
        107, 139, 126, 154, 197, 185, 201, 154, 149, 154, 139, 154, 154, 154, 152,  95,
         79,  63,  31,  31, 110, 122, 168, 153, 153, 140, 198,  79, 124, 138,  94, 153,
        111, 149, 107, 167, 154, 154, 139, 139, 125, 110,  94, 110,  95,  79, 125, 111,
        110,  78, 110, 111, 111,  95,  94, 108, 123, 108, 125, 110,  94, 110,  95,  79,
        125, 111, 110,  78, 110, 111, 111,  95,  94, 108, 123, 108, 121, 140,  61, 154,
        155, 154, 139, 153, 139, 123, 123,  63, 153, 166, 183, 140, 136, 153, 154, 166,
        183, 140, 136, 153, 154, 166, 183, 140, 136, 153, 154, 170, 153, 123, 123, 107,
        121, 107, 121, 167, 151, 183, 140, 151, 183, 140, 140, 140, 154, 196, 196, 167,
        154, 152, 167, 182, 182, 134, 149, 136, 153, 121, 136, 137, 169, 194, 166, 167,
        154, 167, 137, 182, 107, 167,  91, 122, 107, 167, 153, 185, 154, 154, 154, 154,
        154, 154, 154, 154, 154, 154, 154, 154, 154, 154,   0,   0,   0,   0
    };

    private static final int[] CABAC_INIT_B = {
        107, 139, 126, 154, 197, 185, 201, 154, 134, 154, 139, 154, 154, 183, 152,  95,
         79,  63,  31,  31, 154, 137, 168, 153, 153, 169, 198,  79, 224, 167, 122, 153,
        111, 149,  92, 167, 154, 154, 139, 139, 125, 110, 124, 110,  95,  94, 125, 111,
        111,  79, 125, 126, 111, 111,  79, 108, 123,  93, 125, 110, 124, 110,  95,  94,
        125, 111, 111,  79, 125, 126, 111, 111,  79, 108, 123,  93, 121, 140,  61, 154,
        170, 154, 139, 153, 139, 123, 123,  63, 124, 166, 183, 140, 136, 153, 154, 166,
        183, 140, 136, 153, 154, 166, 183, 140, 136, 153, 154, 170, 153, 138, 138, 122,
        121, 122, 121, 167, 151, 183, 140, 151, 183, 140, 140, 140, 154, 196, 167, 167,
        154, 152, 167, 182, 182, 134, 149, 136, 153, 121, 136, 122, 169, 208, 166, 167,
        154, 152, 167, 182, 107, 167,  91, 107, 107, 167, 153, 160, 154, 154, 154, 154,
        154, 154, 154, 154, 154, 154, 154, 154, 154, 154,   0,   0,   0,   0
    };

    public static class CtxModel {
        public int state; // 0..63
        public int mps;   // 0 or 1

        public CtxModel() {}

        public CtxModel(int state, int mps) {
            this.state = state;
            this.mps = mps;
        }

        public void init(int initValue, int sliceQp) {
            int slopeIdx = (initValue >> 4) & 15;
            int offsetIdx = initValue & 15;
            int mm = slopeIdx * 5 - 45;
            int nn = (offsetIdx << 3) - 16;
            int qp = Math.max(0, Math.min(51, sliceQp));
            int initState = ((mm * qp) >> 4) + nn;
            if (initState < 1) initState = 1;
            if (initState > 126) initState = 126;
            if (initState >= 64) {
                this.state = initState - 64;
                this.mps = 1;
            } else {
                this.state = 63 - initState;
                this.mps = 0;
            }
        }

        public void copyFrom(CtxModel src) {
            this.state = src.state;
            this.mps = src.mps;
        }
    }

    private static final int CABAC_TAB_I = 0;
    private static final int CABAC_TAB_P = 1;
    private static final int CABAC_TAB_B = 2;
    private static final int CABAC_TAB_P_SWAP = 3;
    private static final int CABAC_TAB_B_SWAP = 4;
    private static final int CABAC_TAB_N = 5;

    private static final CtxModel[][][] CABAC_INIT_TAB = new CtxModel[CABAC_TAB_N][52][NUM_CONTEXTS];

    static {
        for (int t = 0; t < CABAC_TAB_N; t++) {
            for (int qp = 0; qp < 52; qp++) {
                for (int i = 0; i < NUM_CONTEXTS; i++) {
                    CABAC_INIT_TAB[t][qp][i] = new CtxModel();
                }
            }
        }
        for (int qp = 0; qp <= 51; qp++) {
            fillTable(CABAC_INIT_TAB[CABAC_TAB_I][qp], CABAC_INIT_I, SLICE_I, qp);
            fillTable(CABAC_INIT_TAB[CABAC_TAB_P][qp], CABAC_INIT_P, SLICE_P, qp);
            fillTable(CABAC_INIT_TAB[CABAC_TAB_B][qp], CABAC_INIT_B, SLICE_B, qp);
            fillTable(CABAC_INIT_TAB[CABAC_TAB_P_SWAP][qp], CABAC_INIT_B, SLICE_P, qp);
            fillTable(CABAC_INIT_TAB[CABAC_TAB_B_SWAP][qp], CABAC_INIT_P, SLICE_B, qp);
        }
    }

    private static void fillTable(CtxModel[] dst, int[] table, int sliceType, int sliceQp) {
        for (int i = 0; i < NUM_CONTEXTS; i++) {
            dst[i].init(table[i], sliceQp);
        }
        dst[CTX_SIG_COEFF_FLAG_REXT].init(sliceType == SLICE_I ? 141 : 140, sliceQp);
        dst[CTX_SIG_COEFF_FLAG_REXT + 1].init(sliceType == SLICE_I ? 111 : 140, sliceQp);
        for (int i = CTX_EXPLICIT_RDPCM_FLAG; i < CTX_EXPLICIT_RDPCM_DIR + 2; i++) {
            dst[i].init(139, sliceQp);
        }
        for (int i = CTX_LOG2_RES_SCALE_ABS_PLUS1; i < CTX_RES_SCALE_SIGN_FLAG + 2; i++) {
            dst[i].init(154, sliceQp);
        }
        dst[CTX_CU_CHROMA_QP_OFFSET_FLAG].init(154, sliceQp);
        dst[CTX_CU_CHROMA_QP_OFFSET_IDX].init(154, sliceQp);
    }

    public static void initContexts(CtxModel[] ctx, int sliceType, boolean cabacInitFlag, int sliceQp) {
        if (ctx == null) return;
        int qp = Math.max(0, Math.min(51, sliceQp));
        int tab;
        if (sliceType == SLICE_I) {
            tab = CABAC_TAB_I;
        } else if (sliceType == SLICE_P) {
            tab = cabacInitFlag ? CABAC_TAB_P_SWAP : CABAC_TAB_P;
        } else {
            tab = cabacInitFlag ? CABAC_TAB_B_SWAP : CABAC_TAB_B;
        }
        CtxModel[] src = CABAC_INIT_TAB[tab][qp];
        for (int i = 0; i < NUM_CONTEXTS; i++) {
            if (ctx[i] == null) ctx[i] = new CtxModel();
            ctx[i].copyFrom(src[i]);
        }
    }

    public static CtxModel[] createContextArray() {
        CtxModel[] arr = new CtxModel[NUM_CONTEXTS];
        for (int i = 0; i < NUM_CONTEXTS; i++) {
            arr[i] = new CtxModel();
        }
        return arr;
    }

    public static void copyContextArray(CtxModel[] dst, CtxModel[] src) {
        for (int i = 0; i < NUM_CONTEXTS; i++) {
            dst[i].copyFrom(src[i]);
        }
    }

    public byte[] data;
    public int len;
    public int bytePos;
    public int range;
    public int value;
    public int bitsNeeded;
    public int overreadBytes;
    public boolean error;

    public int init(byte[] data, int off, int len) {
        this.data = data;
        this.len = off + len;
        this.bytePos = off;
        this.range = 510;
        this.value = 0;
        this.bitsNeeded = -8;
        this.overreadBytes = 0;
        this.error = false;
        if (data == null || len < 2) return -1;
        if (this.bytePos < this.len) {
            this.value = data[this.bytePos++] & 0xFF;
        }
        this.value <<= 8;
        this.bitsNeeded = 0;
        if (this.bytePos < this.len) {
            this.value |= data[this.bytePos++] & 0xFF;
            this.bitsNeeded = -8;
        }
        return 0;
    }

    public int init(byte[] data, int len) {
        return init(data, 0, len);
    }

    public void seek(int pos) {
        this.bytePos = Math.min(pos, this.len);
        this.overreadBytes = 0;
    }

    public void reinit() {
        this.range = 510;
        this.bitsNeeded = 8;
        this.value = 0;
        this.overreadBytes = 0;
        int remaining = this.len > this.bytePos ? this.len - this.bytePos : 0;
        if (remaining > 0) {
            this.value = (this.data[this.bytePos++] & 0xFF) << 8;
            this.bitsNeeded -= 8;
        }
        if (remaining > 1) {
            this.value |= (this.data[this.bytePos++] & 0xFF);
            this.bitsNeeded -= 8;
        }
    }

    public boolean overread() {
        int slack = this.len + 256;
        return this.overreadBytes > slack;
    }

    private void readBit() {
        this.value <<= 1;
        this.bitsNeeded += 1;
        if (this.bitsNeeded >= 0) {
            if (this.bytePos < this.len) {
                this.bitsNeeded = -8;
                this.value |= (this.data[this.bytePos++] & 0xFF);
            } else {
                this.bitsNeeded = -8;
                this.overreadBytes++;
            }
        }
    }

    private int renorm() {
        int iters = 0;
        while (this.range < 256) {
            this.range <<= 1;
            readBit();
            iters++;
            if (iters > 16) {
                this.error = true;
                return -1;
            }
        }
        return 0;
    }

    public int decodeBin(CtxModel ctx) {
        if (this.error) return 0;
        int qRangeIdx = (this.range >>> 6) & 3;
        int lpsRange = LPS_TABLE[ctx.state][qRangeIdx];
        this.range -= lpsRange;
        int scaledRange = this.range << 7;
        int binVal;
        if (Integer.compareUnsigned(this.value, scaledRange) < 0) {
            binVal = ctx.mps;
            ctx.state = STATE_TRANS_MPS[ctx.state];
            if (this.range < 256) {
                this.range <<= 1;
                this.value <<= 1;
                this.bitsNeeded++;
                if (this.bitsNeeded >= 0) {
                    this.bitsNeeded -= 8;
                    if (this.bytePos < this.len) {
                        this.value |= (this.data[this.bytePos++] & 0xFF);
                    } else {
                        this.overreadBytes++;
                    }
                }
            }
        } else {
            binVal = 1 - ctx.mps;
            this.value -= scaledRange;
            if (ctx.state == 0) ctx.mps = 1 - ctx.mps;
            ctx.state = STATE_TRANS_LPS[ctx.state];
            int shift = RENORM_SHIFT[lpsRange >>> 3];
            while ((lpsRange << shift) < 256) shift++;
            this.range = lpsRange << shift;
            this.value <<= shift;
            this.bitsNeeded += shift;
            if (this.bitsNeeded >= 0) {
                if (this.bytePos < this.len) {
                    this.value |= (this.data[this.bytePos++] & 0xFF) << this.bitsNeeded;
                } else {
                    this.overreadBytes++;
                }
                this.bitsNeeded -= 8;
            }
        }
        return binVal;
    }

    public int decodeBypass() {
        if (this.error) return 0;
        this.value <<= 1;
        this.bitsNeeded += 1;
        if (this.bitsNeeded >= 0) {
            if (this.bytePos < this.len) {
                this.bitsNeeded = -8;
                this.value |= (this.data[this.bytePos++] & 0xFF);
            } else {
                this.bitsNeeded = -8;
                this.overreadBytes++;
            }
        }
        int scaledRange = this.range << 7;
        if (Integer.compareUnsigned(this.value, scaledRange) >= 0) {
            this.value -= scaledRange;
            return 1;
        }
        return 0;
    }

    public int decodeBypassBits(int n) {
        int result = 0;
        if (this.error || n <= 0) return 0;
        while (n > 0) {
            int chunk = Math.min(n, 8);
            this.value <<= chunk;
            this.bitsNeeded += chunk;
            if (this.bitsNeeded >= 0) {
                if (this.bytePos < this.len) {
                    this.value |= (this.data[this.bytePos++] & 0xFF) << this.bitsNeeded;
                } else {
                    this.overreadBytes++;
                }
                this.bitsNeeded -= 8;
            }
            long scaledRange = (this.range & 0xFFFFFFFFL) << 7;
            long valU = this.value & 0xFFFFFFFFL;
            long bits = valU / scaledRange;
            long maxBits = (1L << chunk) - 1L;
            if (bits > maxBits) bits = maxBits;
            this.value = (int) (valU - bits * scaledRange);
            result = (result << chunk) | (int) bits;
            n -= chunk;
        }
        return result;
    }

    public int decodeTerminate() {
        if (this.error) return 1;
        this.range -= 2;
        int scaledRange = this.range << 7;
        if (Integer.compareUnsigned(this.value, scaledRange) >= 0) return 1;
        renorm();
        return 0;
    }

    public int decodeEgk(int k) {
        int base = 0;
        int n = k;
        for (;;) {
            int bit = decodeBypass();
            if (bit == 0) break;
            if (n >= 31) {
                this.error = true;
                return 0;
            }
            base += 1 << n;
            n++;
            if (n >= k + 32) {
                this.error = true;
                return 0;
            }
        }
        return base + decodeBypassBits(n);
    }

    public void alignBypass() {
        if (!this.error) this.range = 256;
    }
}
