package vavi.image.heicdec;

import java.util.Arrays;

/**
 * hevc_ctu.c -- I-slice CTU / CU / transform tree (port of imazen/heic ctu.rs).
 */
public final class HevcCtu {

    private HevcCtu() {}

    public static final int HEIC_PART_2NX2N = 0;
    public static final int HEIC_PART_2NXN  = 1;
    public static final int HEIC_PART_NX2N  = 2;
    public static final int HEIC_PART_NXN   = 3;
    public static final int HEIC_PART_2NXNU = 4;
    public static final int HEIC_PART_2NXND = 5;
    public static final int HEIC_PART_NLX2N = 6;
    public static final int HEIC_PART_NRX2N = 7;

    public static final class SliceCtx {
        public HeicContext hctx;
        public HevcParams.Sps sps;
        public HevcParams.Pps pps;
        public HevcSlice.SliceHeader sh;
        public HevcCabac cabac = new HevcCabac();
        public HevcCabac.CtxModel[] models = HevcCabac.createContextArray();
        public Heic.Frame frame;

        public int ctbX, ctbY;
        public int qpY, qpCb, qpCr;
        public boolean isCuQpDeltaCoded;
        public int cuQpDelta;
        public boolean isCuChromaQpOffsetCoded;
        public int cuQpOffsetCb, cuQpOffsetCr;
        public boolean cuTransquantBypass;
        public int cuBaseX, cuBaseY;
        public int cuLog2Size;

        public byte[] ctDepthMap;
        public int ctDepthStride;
        public int ctDepthN;
        public byte[] intraModeMap;
        public byte[] intraChromaModeMap;
        public byte[] predModeMap;
        public Heic.PbMotion[] mvInfo;
        public int intraModeStride;
        public int intraModeN;
        public Heic.Frame[][] refs = new Heic.Frame[2][Heic.MAX_REF_PICS];
        public int[] nRefs = new int[2];
        public int cuPredMode;
        public byte[] qpMap;
        public int qpMapStride;
        public int qpMapN;
        public int currentQpy;
        public int lastQpyInPrevQg;
        public int currentQgX, currentQgY;

        public HevcSao.SaoInfo[] saoMap;
        public int saoStride; /* pic_width_in_ctbs */
        public HevcIntra.CtbFilterInfo[] filterMap;

        /* Deblock maps at 4x4 luma granularity */
        public byte[] deblockFlags;
        public byte[] cbfMap;
        public byte[] pcmMap;
        public boolean hasFilterExclusions;
        public byte[] deblockQp;
        public int deblockStride;
        public int deblockN;

        public short[] residualBuf; /* MAX_COEFF */
        public int[] lumaResidual;  /* current luma TU for RExt cross-component prediction */
        public int lumaResidualLog2;
        public HevcResidual.CoeffBuf coeff;
        public int[] mcScratch;     /* max 64x(64+8), shared by luma/chroma MC */
        public short[] mcInternal;  /* two lists of internal-precision Y + Cb + Cr */
        public int[] statCoeff = new int[4]; /* RExt persistent Rice adaptation state */
    }

    public static final class PbCoding {
        public boolean mergeFlag;
        public int mergeIdx;
        public int interPredIdc; /* 1=L0, 2=L1, 3=bi */
        public int[] refIdx = new int[] {-1, -1};
        public short[][] mvd = new short[2][2];
        public int[] mvpFlag = new int[2];
    }

    public static final class Pu {
        public int x, y, w, h;

        public Pu() {}

        public Pu(int x, int y, int w, int h) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }
    }

    public static final class SliceWork {
        public HeicContext ctx;
        public SliceCtx sc = new SliceCtx();
        public int[] colBd = new int[65];
        public int[] rowBd = new int[65];
        public int[] entryCum = new int[4096];
        public HevcCabac.CtxModel[] wppSaved = HevcCabac.createContextArray();
        public int[] wppStatCoeff = new int[4];
        public int[] tileScan;
        public byte[] ctbDecoded;
        public int tileScanN;
        public int nCols, nRows;
        public boolean wppHaveSaved;
        public int decodedCtbs;
        public boolean haveSegment;
        public boolean finished;
        public HevcSlice.SliceHeader sh;
        public HevcSlice.SliceHeader filterSh;
    }

    public static final class HevcPicture {
        public final SliceWork work = new SliceWork();
    }

    private static int bitDepthY(HevcParams.Sps s) { return 8 + s.bitDepthLumaMinus8; }
    private static int bitDepthC(HevcParams.Sps s) { return 8 + s.bitDepthChromaMinus8; }
    private static int ctbSizePx(HevcParams.Sps s) { return 1 << s.log2CtbSize; }
    private static int minPuSize(HevcParams.Sps s) {
        int m = (1 << s.log2MinCbSize) / 2;
        return m != 0 ? m : 1;
    }

    private static int chromaArrayType(HevcParams.Sps s) {
        return s.separateColourPlaneFlag ? 0 : s.chromaFormatIdc;
    }

    private static int predictIntraBlock(SliceCtx sc, int x, int y,
                                         int log2Size, int mode, int cIdx,
                                         int strongIntraSmoothing) {
        byte[] predModeMap = sc.pps.constrainedIntraPredFlag ? sc.predModeMap : null;
        return HevcIntra.predictIntra(
            sc.frame, x, y, log2Size, mode, cIdx, strongIntraSmoothing,
            sc.sh.sliceAddress, sc.sps.picWidthInCtbs,
            ctbSizePx(sc.sps), sc.filterMap,
            predModeMap, sc.intraModeStride,
            sc.intraModeN, minPuSize(sc.sps));
    }

    private static final int[] CHROMA_QP_TAB = {29, 30, 31, 32, 33, 33, 34, 34, 35, 35, 36, 36, 37};

    private static int chromaQpFromLuma(int qpi, int chromaArrayType) {
        if (chromaArrayType != 1) {
            return Math.min(qpi, 51);
        }
        if (qpi < 30) return qpi;
        if (qpi >= 43) return qpi - 6;
        return CHROMA_QP_TAB[qpi - 30];
    }

    private static boolean neighborAvail(SliceCtx sc, int x, int y) {
        if (x < 0 || y < 0) return false;
        if (x >= sc.sps.picWidthInLumaSamples) return false;
        if (y >= sc.sps.picHeightInLumaSamples) return false;
        int ctb = ctbSizePx(sc.sps);
        int addr = (y / ctb) * sc.sps.picWidthInCtbs + x / ctb;
        int current = sc.ctbY * sc.sps.picWidthInCtbs + sc.ctbX;
        HevcIntra.CtbFilterInfo currentInfo = sc.filterMap[current];
        HevcIntra.CtbFilterInfo neighborInfo = sc.filterMap[addr];
        if (neighborInfo.sliceAddress != currentInfo.sliceAddress ||
            neighborInfo.tileId != currentInfo.tileId)
            return false;
        return true;
    }

    private static int getCtDepth(SliceCtx sc, int x, int y) {
        int minCb = 1 << sc.sps.log2MinCbSize;
        int mx = x / minCb, my = y / minCb;
        if (mx >= sc.ctDepthStride) return 0xFF;
        int idx = my * sc.ctDepthStride + mx;
        if (idx >= sc.ctDepthN) return 0xFF;
        return sc.ctDepthMap[idx] & 0xFF;
    }

    private static void setCtDepth(SliceCtx sc, int x0, int y0, int log2Cb, int depth) {
        int minCb = 1 << sc.sps.log2MinCbSize;
        int cb = 1 << log2Cb;
        int sx = x0 / minCb, sy = y0 / minCb, n = cb / minCb;
        for (int dy = 0; dy < n; dy++) {
            for (int dx = 0; dx < n; dx++) {
                int mx = sx + dx, my = sy + dy;
                if (mx >= sc.ctDepthStride) continue;
                int idx = my * sc.ctDepthStride + mx;
                if (idx >= sc.ctDepthN) continue;
                sc.ctDepthMap[idx] = (byte) depth;
            }
        }
    }

    private static void storeIntraMode(SliceCtx sc, int x0, int y0, int log2Size, int mode, boolean chroma) {
        int mpu = minPuSize(sc.sps);
        int count = (1 << log2Size) / mpu;
        int sx = x0 / mpu, sy = y0 / mpu;
        byte[] map = chroma ? sc.intraChromaModeMap : sc.intraModeMap;
        if (count == 0) count = 1;
        for (int dy = 0; dy < count; dy++) {
            for (int dx = 0; dx < count; dx++) {
                int idx = (sy + dy) * sc.intraModeStride + (sx + dx);
                if (idx < sc.intraModeN) map[idx] = (byte) mode;
            }
        }
    }

    private static int getIntraMode(SliceCtx sc, int x, int y, boolean chroma) {
        int mpu = minPuSize(sc.sps);
        byte[] map = chroma ? sc.intraChromaModeMap : sc.intraModeMap;
        if (!neighborAvail(sc, x, y)) return 1;
        int idx = (y / mpu) * sc.intraModeStride + (x / mpu);
        if (idx >= sc.intraModeN) return 1; /* DC */
        return map[idx] & 0xFF;
    }

    private static int getPredMode(SliceCtx sc, int x, int y) {
        if (sc.predModeMap == null || !neighborAvail(sc, x, y))
            return HevcIntra.PRED_UNAVAILABLE;
        int mpu = minPuSize(sc.sps);
        int idx = (y / mpu) * sc.intraModeStride + (x / mpu);
        return idx < sc.intraModeN ? (sc.predModeMap[idx] & 0xFF) : HevcIntra.PRED_UNAVAILABLE;
    }

    private static void storePredMode(SliceCtx sc, int x0, int y0, int w, int h, int mode) {
        if (sc.predModeMap == null) return;
        int mpu = minPuSize(sc.sps);
        int sx = x0 / mpu, sy = y0 / mpu;
        int nx = (w + mpu - 1) / mpu, ny = (h + mpu - 1) / mpu;
        for (int dy = 0; dy < ny; dy++) {
            for (int dx = 0; dx < nx; dx++) {
                int idx = (sy + dy) * sc.intraModeStride + sx + dx;
                if (idx < sc.intraModeN) sc.predModeMap[idx] = (byte) mode;
            }
        }
    }

    private static Heic.PbMotion getMotion(SliceCtx sc, int x, int y) {
        Heic.PbMotion none = new Heic.PbMotion();
        none.refIdx[0] = none.refIdx[1] = -1;
        if (sc.mvInfo == null || sc.predModeMap == null) return none;
        int pm = getPredMode(sc, x, y);
        if (pm != HevcIntra.PRED_INTER && pm != HevcIntra.PRED_SKIP)
            return none;
        int mpu = minPuSize(sc.sps);
        int idx = (y / mpu) * sc.intraModeStride + (x / mpu);
        if (idx < sc.intraModeN && sc.mvInfo[idx] != null) {
            return sc.mvInfo[idx].copy();
        }
        return none;
    }

    private static void storeMotion(SliceCtx sc, int x0, int y0, int w, int h, Heic.PbMotion motion) {
        if (sc.mvInfo == null) return;
        int mpu = minPuSize(sc.sps);
        int sx = x0 / mpu, sy = y0 / mpu;
        int nx = (w + mpu - 1) / mpu, ny = (h + mpu - 1) / mpu;
        for (int dy = 0; dy < ny; dy++) {
            for (int dx = 0; dx < nx; dx++) {
                int idx = (sy + dy) * sc.intraModeStride + sx + dx;
                if (idx < sc.intraModeN) sc.mvInfo[idx] = motion.copy();
            }
        }
    }

    private static void storeCbf(SliceCtx sc, int x0, int y0, int size, boolean hasCoeff) {
        if (sc.cbfMap == null) return;
        int sx = x0 / 4, sy = y0 / 4;
        int n = (size + 3) / 4;
        for (int dy = 0; dy < n; dy++) {
            for (int dx = 0; dx < n; dx++) {
                int idx = (sy + dy) * sc.deblockStride + sx + dx;
                if (idx < sc.deblockN)
                    sc.cbfMap[idx] = (byte) (hasCoeff ? 1 : 0);
            }
        }
    }

    private static int neighborIntraLeft(SliceCtx sc, int x0, int y0) {
        if (x0 == 0 || !neighborAvail(sc, x0 - 1, y0))
            return 1; /* DC */
        return getIntraMode(sc, x0 - 1, y0, false);
    }

    private static int neighborIntraAbove(SliceCtx sc, int x0, int y0) {
        int ctb = ctbSizePx(sc.sps);
        if (y0 == 0 || !neighborAvail(sc, x0, y0 - 1))
            return 1;
        int ctbY0 = (y0 / ctb) * ctb;
        if (y0 - 1 < ctbY0) return 1;
        return getIntraMode(sc, x0, y0 - 1, false);
    }

    private static void storeQpy(SliceCtx sc, int x0, int y0, int log2Cb, int qpy) {
        int minTb = 1 << sc.sps.log2MinTbSize;
        int count = (1 << log2Cb) / minTb;
        int sx = x0 / minTb, sy = y0 / minTb;
        if (count == 0) count = 1;
        for (int dy = 0; dy < count; dy++) {
            for (int dx = 0; dx < count; dx++) {
                int idx = (sy + dy) * sc.qpMapStride + (sx + dx);
                if (idx < sc.qpMapN) sc.qpMap[idx] = (byte) qpy;
            }
        }
    }

    private static int getQpyAt(SliceCtx sc, int x, int y) {
        int minTb = 1 << sc.sps.log2MinTbSize;
        int idx = (y / minTb) * sc.qpMapStride + (x / minTb);
        if (idx >= sc.qpMapN) return sc.sh.sliceQpY;
        return sc.qpMap[idx];
    }

    private static boolean tileAxisStartsAt(int pos, int size, int count,
                                            boolean uniform, int[] widthMinus1) {
        if (pos == 0) return true;
        int boundary = 0;
        for (int i = 1; i < count; i++) {
            if (uniform)
                boundary = (i * size) / count;
            else if (widthMinus1 != null)
                boundary += widthMinus1[i - 1] + 1;
            if (pos == boundary) return true;
            if (pos < boundary) break;
        }
        return false;
    }

    private static boolean firstQgInTile(SliceCtx sc, int xQg, int yQg) {
        int ctbMask = (1 << sc.sps.log2CtbSize) - 1;
        if (!sc.pps.tilesEnabledFlag
            || (xQg & ctbMask) != 0
            || (yQg & ctbMask) != 0)
            return false;
        int x = xQg >>> sc.sps.log2CtbSize;
        int y = yQg >>> sc.sps.log2CtbSize;
        int cols = sc.pps.numTileColumnsMinus1 + 1;
        int rows = sc.pps.numTileRowsMinus1 + 1;
        return tileAxisStartsAt(
                   x, sc.sps.picWidthInCtbs, cols,
                   sc.pps.uniformSpacingFlag,
                   sc.pps.columnWidthMinus1)
            && tileAxisStartsAt(
                   y, sc.sps.picHeightInCtbs, rows,
                   sc.pps.uniformSpacingFlag,
                   sc.pps.rowHeightMinus1);
    }

    private static void decodeQuantParams(SliceCtx sc, int x0, int xCu, int yCu) {
        int log2MinQg = sc.sps.log2CtbSize > sc.pps.diffCuQpDeltaDepth
            ? (sc.sps.log2CtbSize - sc.pps.diffCuQpDeltaDepth)
            : 0;
        int qgMask = (1 << log2MinQg) - 1;
        int xQg = xCu & ~qgMask;
        int yQg = yCu & ~qgMask;
        int ctbMask = (1 << sc.sps.log2CtbSize) - 1;

        if (xQg != sc.currentQgX || yQg != sc.currentQgY) {
            sc.lastQpyInPrevQg = sc.currentQpy;
            sc.currentQgX = xQg;
            sc.currentQgY = yQg;
        }

        boolean firstInCtbRow = (xQg == 0 && (yQg & ctbMask) == 0);
        int sliceSx = (sc.sh.sliceAddress % sc.sps.picWidthInCtbs) * ctbSizePx(sc.sps);
        int sliceSy = (sc.sh.sliceAddress / sc.sps.picWidthInCtbs) * ctbSizePx(sc.sps);
        boolean firstQgInSlice = (sliceSx == xQg && sliceSy == yQg);

        int qpYPred;
        if (firstQgInSlice || firstQgInTile(sc, xQg, yQg)
            || (firstInCtbRow && sc.pps.entropyCodingSyncEnabledFlag))
            qpYPred = sc.sh.sliceQpY;
        else
            qpYPred = sc.lastQpyInPrevQg;

        int qpYA;
        if (xQg > 0) {
            int lx = xQg - 1, ly = yQg;
            int ctb = ctbSizePx(sc.sps);
            if (lx / ctb == sc.ctbX)
                qpYA = getQpyAt(sc, lx, ly);
            else
                qpYA = qpYPred;
        } else {
            qpYA = qpYPred;
        }
        int qpYB;
        if (yQg > 0) {
            int ax = xQg, ay = yQg - 1;
            int ctb = ctbSizePx(sc.sps);
            if (ay / ctb == sc.ctbY)
                qpYB = getQpyAt(sc, ax, ay);
            else
                qpYB = qpYPred;
        } else {
            qpYB = qpYPred;
        }
        qpYPred = (qpYA + qpYB + 1) >> 1;

        int qpBdY = 6 * (bitDepthY(sc.sps) - 8);
        int qpy = ((qpYPred + sc.cuQpDelta + 52 + 2 * qpBdY) % (52 + qpBdY)) - qpBdY;
        sc.qpY = qpy + qpBdY;
        if (sc.qpY < 0) sc.qpY = 0;

        int qpBdC = 6 * (bitDepthC(sc.sps) - 8);
        int qpiCb = qpy + sc.pps.ppsCbQpOffset + sc.sh.sliceCbQpOffset + sc.cuQpOffsetCb;
        int qpiCr = qpy + sc.pps.ppsCrQpOffset + sc.sh.sliceCrQpOffset + sc.cuQpOffsetCr;
        if (qpiCb < -qpBdC) qpiCb = -qpBdC;
        if (qpiCb > 57) qpiCb = 57;
        if (qpiCr < -qpBdC) qpiCr = -qpBdC;
        if (qpiCr > 57) qpiCr = 57;

        int cat = chromaArrayType(sc.sps);
        sc.qpCb = chromaQpFromLuma(qpiCb, cat) + qpBdC;
        sc.qpCr = chromaQpFromLuma(qpiCr, cat) + qpBdC;
        sc.currentQpy = qpy;
    }

    private static boolean decodeSplitCu(SliceCtx sc, int x0, int y0, int ctDepth) {
        int condL = 0, condA = 0;
        if (neighborAvail(sc, x0 - 1, y0)) {
            int d = getCtDepth(sc, x0 - 1, y0);
            if (d != 0xFF && d > ctDepth) condL = 1;
        }
        if (neighborAvail(sc, x0, y0 - 1)) {
            int d = getCtDepth(sc, x0, y0 - 1);
            if (d != 0xFF && d > ctDepth) condA = 1;
        }
        int ctxIdx = HevcCabac.CTX_SPLIT_CU_FLAG + condL + condA;
        int bin = sc.cabac.decodeBin(sc.models[ctxIdx]);
        return bin != 0;
    }

    private static int decodePartModeIntra(SliceCtx sc, int log2Cb) {
        int bin = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_PART_MODE]);
        if (bin != 0) return 0; /* 2Nx2N */
        if (log2Cb == sc.sps.log2MinCbSize) return 1; /* NxN */
        return -1;
    }

    private static boolean decodeCuSkip(SliceCtx sc, int x0, int y0) {
        int inc = 0;
        if (getPredMode(sc, x0 - 1, y0) == HevcIntra.PRED_SKIP)
            inc++;
        if (getPredMode(sc, x0, y0 - 1) == HevcIntra.PRED_SKIP)
            inc++;
        return sc.cabac.decodeBin(sc.models[HevcCabac.CTX_CU_SKIP_FLAG + inc]) != 0;
    }

    private static int decodePartModeInter(SliceCtx sc, int log2Cb) {
        int b0 = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_PART_MODE]);
        if (b0 != 0) return HEIC_PART_2NX2N;
        if (log2Cb == sc.sps.log2MinCbSize) {
            int b1 = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_PART_MODE + 1]);
            if (b1 != 0) return HEIC_PART_2NXN;
            if (log2Cb > 3) {
                int b2 = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_PART_MODE + 2]);
                return b2 != 0 ? HEIC_PART_NX2N : HEIC_PART_NXN;
            }
            return HEIC_PART_NX2N;
        }
        if (sc.sps.ampEnabledFlag) {
            int b1 = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_PART_MODE + 1]);
            int b3 = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_PART_MODE + 3]);
            if (b1 != 0) {
                if (b3 != 0) return HEIC_PART_2NXN;
                return sc.cabac.decodeBypass() != 0 ? HEIC_PART_2NXND : HEIC_PART_2NXNU;
            }
            if (b3 != 0) return HEIC_PART_NX2N;
            return sc.cabac.decodeBypass() != 0 ? HEIC_PART_NRX2N : HEIC_PART_NLX2N;
        }
        return sc.cabac.decodeBin(sc.models[HevcCabac.CTX_PART_MODE + 1]) != 0
            ? HEIC_PART_2NXN
            : HEIC_PART_NX2N;
    }

    private static int partitionToPus(int mode, int x, int y, int n, Pu[] pu) {
        int h = n / 2, q = n / 4;
        switch (mode) {
        case HEIC_PART_2NX2N:
            pu[0] = new Pu(x, y, n, n);
            return 1;
        case HEIC_PART_2NXN:
            pu[0] = new Pu(x, y, n, h);
            pu[1] = new Pu(x, y + h, n, h);
            return 2;
        case HEIC_PART_NX2N:
            pu[0] = new Pu(x, y, h, n);
            pu[1] = new Pu(x + h, y, h, n);
            return 2;
        case HEIC_PART_NXN:
            pu[0] = new Pu(x, y, h, h);
            pu[1] = new Pu(x + h, y, h, h);
            pu[2] = new Pu(x, y + h, h, h);
            pu[3] = new Pu(x + h, y + h, h, h);
            return 4;
        case HEIC_PART_2NXNU:
            pu[0] = new Pu(x, y, n, q);
            pu[1] = new Pu(x, y + q, n, n - q);
            return 2;
        case HEIC_PART_2NXND:
            pu[0] = new Pu(x, y, n, n - q);
            pu[1] = new Pu(x, y + n - q, n, q);
            return 2;
        case HEIC_PART_NLX2N:
            pu[0] = new Pu(x, y, q, n);
            pu[1] = new Pu(x + q, y, n - q, n);
            return 2;
        case HEIC_PART_NRX2N:
            pu[0] = new Pu(x, y, n - q, n);
            pu[1] = new Pu(x + n - q, y, q, n);
            return 2;
        default:
            return 0;
        }
    }

    private static int decodeMergeIdx(SliceCtx sc) {
        if (sc.sh.maxNumMergeCand <= 1) return 0;
        if (sc.cabac.decodeBin(sc.models[HevcCabac.CTX_MERGE_IDX]) == 0)
            return 0;
        int idx = 1;
        while (idx < sc.sh.maxNumMergeCand - 1) {
            if (sc.cabac.decodeBypass() == 0) break;
            idx++;
        }
        return idx;
    }

    private static short decodeMvdComponent(SliceCtx sc, boolean gt0, boolean gt1) {
        if (!gt0) return 0;
        int v = gt1 ? sc.cabac.decodeEgk(1) + 2 : 1;
        if (v > Short.MAX_VALUE) {
            sc.cabac.error = true;
            return 0;
        }
        int sign = sc.cabac.decodeBypass();
        return (short) (sign != 0 ? -v : v);
    }

    private static void decodeMvd(SliceCtx sc, short[] mvdRow) {
        boolean gx = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_ABS_MVD_GREATER0_FLAG]) != 0;
        boolean gy = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_ABS_MVD_GREATER0_FLAG]) != 0;
        boolean g1x = gx && (sc.cabac.decodeBin(sc.models[HevcCabac.CTX_ABS_MVD_GREATER0_FLAG + 1]) != 0);
        boolean g1y = gy && (sc.cabac.decodeBin(sc.models[HevcCabac.CTX_ABS_MVD_GREATER0_FLAG + 1]) != 0);
        mvdRow[0] = decodeMvdComponent(sc, gx, g1x);
        mvdRow[1] = decodeMvdComponent(sc, gy, g1y);
    }

    private static int decodeRefIdx(SliceCtx sc, int nActive) {
        if (nActive <= 1) return 0;
        int cMax = nActive - 1;
        int first = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_REF_IDX]);
        if (first == 0) return 0;
        if (cMax == 1) return 1;
        int second = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_REF_IDX + 1]);
        if (second == 0) return 1;
        int idx = 2;
        while (idx < cMax && sc.cabac.decodeBypass() != 0) idx++;
        return idx;
    }

    private static int decodeInterPredIdc(SliceCtx sc, int ctDepth, int w, int h) {
        if (w + h == 12) {
            int bin = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_INTER_PRED_IDC + 4]);
            return bin != 0 ? 2 : 1;
        }
        int bin = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_INTER_PRED_IDC + Math.min(ctDepth, 3)]);
        if (bin != 0) return 3;
        bin = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_INTER_PRED_IDC + 4]);
        return bin != 0 ? 2 : 1;
    }

    private static PbCoding decodeInterPu(SliceCtx sc, boolean skip, int ctDepth, int w, int h) {
        PbCoding c = new PbCoding();
        c.refIdx[0] = c.refIdx[1] = -1;
        if (skip) {
            c.mergeFlag = true;
            c.mergeIdx = decodeMergeIdx(sc);
            return c;
        }
        c.mergeFlag = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_MERGE_FLAG]) != 0;
        if (c.mergeFlag) {
            c.mergeIdx = decodeMergeIdx(sc);
            return c;
        }
        c.interPredIdc = sc.sh.sliceType == HevcCabac.SLICE_B
            ? decodeInterPredIdc(sc, ctDepth, w, h) : 1;
        boolean usesL0 = c.interPredIdc == 1 || c.interPredIdc == 3;
        boolean usesL1 = c.interPredIdc == 2 || c.interPredIdc == 3;
        if (usesL0) {
            c.refIdx[0] = decodeRefIdx(sc, sc.sh.numRefIdxL0Active);
            decodeMvd(sc, c.mvd[0]);
            c.mvpFlag[0] = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_MVP_LX_FLAG]);
        }
        if (usesL1) {
            c.refIdx[1] = decodeRefIdx(sc, sc.sh.numRefIdxL1Active);
            if (!sc.sh.mvdL1ZeroFlag || c.interPredIdc != 3)
                decodeMvd(sc, c.mvd[1]);
            c.mvpFlag[1] = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_MVP_LX_FLAG]);
        }
        return c;
    }

    private static boolean sameRefPicture(SliceCtx sc, int listA, int refA, int listB, int refB) {
        if (listA < 0 || listA > 1 || listB < 0 || listB > 1 ||
            refA < 0 || refA >= sc.nRefs[listA] ||
            refB < 0 || refB >= sc.nRefs[listB])
            return false;
        Heic.Frame a = sc.refs[listA][refA];
        Heic.Frame b = sc.refs[listB][refB];
        if (a == null || b == null) return false;
        return a == b || (a.pocValid && b.pocValid && a.poc == b.poc);
    }

    private static boolean motionEq(SliceCtx sc, Heic.PbMotion a, Heic.PbMotion b) {
        if (a.predFlag[0] != b.predFlag[0] || a.predFlag[1] != b.predFlag[1])
            return false;
        for (int list = 0; list < 2; list++) {
            if (a.predFlag[list] == 0) continue;
            if (!sameRefPicture(sc, list, a.refIdx[list], list, b.refIdx[list]) ||
                a.mv[list].x != b.mv[list].x ||
                a.mv[list].y != b.mv[list].y)
                return false;
        }
        return true;
    }

    private static boolean sameMergeRegion(SliceCtx sc, int x, int y, int nx, int ny) {
        int shift = sc.pps.log2ParallelMergeLevelMinus2 + 2;
        if (nx < 0 || ny < 0) return false;
        return (x >> shift) == (nx >> shift) && (y >> shift) == (ny >> shift);
    }

    private static boolean interAt(SliceCtx sc, int x, int y) {
        int p = getPredMode(sc, x, y);
        return p == HevcIntra.PRED_INTER || p == HevcIntra.PRED_SKIP;
    }

    private static boolean predBlockAvailable(SliceCtx sc, int cbX, int cbY, int cbSize,
                                              Pu pu, int partIdx, int x, int y) {
        if (!interAt(sc, x, y)) return false;
        boolean sameCb = x >= cbX && x < (cbX + cbSize) && y >= cbY && y < (cbY + cbSize);
        if (sameCb && pu.w * 2 == cbSize && pu.h * 2 == cbSize &&
            partIdx == 1 && y >= (cbY + pu.h) && x < (cbX + pu.w))
            return false;
        return true;
    }

    private static Heic.PbMotion zeroMotion() {
        Heic.PbMotion m = new Heic.PbMotion();
        m.predFlag[0] = 1;
        m.refIdx[0] = 0;
        m.refIdx[1] = -1;
        return m;
    }

    private static Heic.PbMotion zeroMergeMotion(SliceCtx sc, int index) {
        Heic.PbMotion m = zeroMotion();
        int n = sc.nRefs[0];
        if (sc.sh.sliceType == HevcCabac.SLICE_B && sc.nRefs[1] < n)
            n = sc.nRefs[1];
        int ref = index < n ? index : 0;
        m.refIdx[0] = (byte) ref;
        if (sc.sh.sliceType == HevcCabac.SLICE_B && sc.nRefs[1] > 0) {
            m.predFlag[1] = 1;
            m.refIdx[1] = (byte) ref;
        }
        return m;
    }

    private static int clipInt(int v, int lo, int hi) {
        if (v < lo) return lo;
        return Math.min(v, hi);
    }

    private static Heic.Mv scaleMv(Heic.Mv mv, int distSrc, int distDst) {
        if (distSrc == 0 || distSrc == distDst) return mv.copy();
        Heic.Mv out = new Heic.Mv();
        int td = clipInt(distSrc, -128, 127);
        int tb = clipInt(distDst, -128, 127);
        int tx = (16384 + (td < 0 ? -td : td) / 2) / td;
        int scale = clipInt((tb * tx + 32) >> 6, -4096, 4095);
        int vx = scale * mv.x;
        int vy = scale * mv.y;
        out.x = (short) clipInt((vx + 127 + (vx < 0 ? 1 : 0)) >> 8, Short.MIN_VALUE, Short.MAX_VALUE);
        out.y = (short) clipInt((vy + 127 + (vy < 0 ? 1 : 0)) >> 8, Short.MIN_VALUE, Short.MAX_VALUE);
        return out;
    }

    private static boolean activeRefIsLongTerm(SliceCtx sc, int list, int refIdx) {
        HevcParams.StRps rps = sc.sh.hasInlineShortTermRps
            ? sc.sh.inlineShortTermRps
            : sc.sps.shortTermRps[sc.sh.shortTermRefPicSetIdx];
        if (list < 0 || list > 1 || refIdx < 0 || refIdx >= sc.nRefs[list])
            return false;
        int nShort = 0, nLong = 0;
        for (int i = 0; i < rps.numNegativePics; i++)
            if (rps.usedByCurrPicS0[i] != 0) nShort++;
        for (int i = 0; i < rps.numPositivePics; i++)
            if (rps.usedByCurrPicS1[i] != 0) nShort++;
        for (int i = 0; i < sc.sh.numLongTermSps + sc.sh.numLongTermPics; i++)
            if (sc.sh.usedByCurrPicLtFlag[i] != 0) nLong++;
        int total = nShort + nLong;
        if (total <= 0) return false;
        int entry;
        if (list == 0 && sc.sh.refPicListModificationFlagL0)
            entry = sc.sh.listEntryL0[refIdx] & 0xFF;
        else if (list == 1 && sc.sh.refPicListModificationFlagL1)
            entry = sc.sh.listEntryL1[refIdx] & 0xFF;
        else
            entry = refIdx % total;
        return entry >= nShort;
    }

    private static boolean deriveTemporalMv(SliceCtx sc, Pu pu, int targetList, int targetRefIdx, Heic.Mv out) {
        int colList = sc.sh.collocatedFromL0Flag ? 0 : 1;
        if (!sc.sh.sliceTemporalMvpEnabledFlag || out == null
            || targetList < 0 || targetList > 1
            || sc.sh.collocatedRefIdx >= sc.nRefs[colList]
            || targetRefIdx < 0
            || targetRefIdx >= sc.nRefs[targetList])
            return false;
        Heic.Frame col = sc.refs[colList][sc.sh.collocatedRefIdx];
        if (col == null || col.motion == null || col.motionPredMode == null
            || col.motionMinPu == 0 || !col.pocValid
            || sc.refs[targetList][targetRefIdx] == null
            || !sc.refs[targetList][targetRefIdx].pocValid)
            return false;

        int[][] pos = new int[2][2];
        int nPos = 0;
        int brX = pu.x + pu.w;
        int brY = pu.y + pu.h;
        int ctb = ctbSizePx(sc.sps);
        if (brX < sc.sps.picWidthInLumaSamples
            && brY < sc.sps.picHeightInLumaSamples
            && brY / ctb == pu.y / ctb) {
            pos[nPos][0] = (brX >> 4) << 4;
            pos[nPos++][1] = (brY >> 4) << 4;
        }
        pos[nPos][0] = ((pu.x + (pu.w >> 1)) >> 4) << 4;
        pos[nPos++][1] = ((pu.y + (pu.h >> 1)) >> 4) << 4;

        for (int i = 0; i < nPos; i++) {
            int mx = pos[i][0] / col.motionMinPu;
            int my = pos[i][1] / col.motionMinPu;
            int idx = my * col.motionStride + mx;
            if (idx >= col.motionN
                || ((col.motionPredMode[idx] & 0xFF) != HevcIntra.PRED_INTER
                    && (col.motionPredMode[idx] & 0xFF) != HevcIntra.PRED_SKIP))
                continue;
            Heic.PbMotion m = col.motion[idx];
            if (m == null) continue;
            boolean noBackward = true;
            for (int lx = 0; lx < 2; lx++) {
                for (int ri = 0; ri < sc.nRefs[lx]; ri++) {
                    if (sc.refs[lx][ri] != null && sc.refs[lx][ri].pocValid
                            && sc.refs[lx][ri].poc > sc.frame.poc) {
                        noBackward = false;
                        break;
                    }
                }
            }
            int list;
            if (m.predFlag[0] == 0) list = 1;
            else if (m.predFlag[1] == 0) list = 0;
            else if (noBackward) list = targetList;
            else list = sc.sh.collocatedFromL0Flag ? 1 : 0;
            int refIdx = m.refIdx[list];
            if (refIdx < 0 || refIdx >= Heic.MAX_REF_PICS) continue;
            int colRefPoc = col.refPoc[list][refIdx];
            int targetRefPoc = sc.refs[targetList][targetRefIdx].poc;
            boolean colLongTerm = col.refLongTerm[list][refIdx] != 0;
            boolean targetLongTerm = activeRefIsLongTerm(sc, targetList, targetRefIdx);
            if (colLongTerm != targetLongTerm) continue;
            if (targetLongTerm) {
                out.x = m.mv[list].x;
                out.y = m.mv[list].y;
            } else {
                Heic.Mv scaled = scaleMv(m.mv[list], col.poc - colRefPoc, sc.frame.poc - targetRefPoc);
                out.x = scaled.x;
                out.y = scaled.y;
            }
            return true;
        }
        return false;
    }

    private static final int[][] COMB_TABLE = {
        {0,1},{1,0},{0,2},{2,0},{1,2},{2,1},
        {0,3},{3,0},{1,3},{3,1},{2,3},{3,2}
    };

    private static Heic.PbMotion deriveMerge(SliceCtx sc, Pu pu, int cbX, int cbY,
                                             int cbSize, int partIdx, int partMode, int wanted) {
        Heic.PbMotion[] cand = new Heic.PbMotion[5];
        int count = 0, max = sc.sh.maxNumMergeCand;
        if (sc.pps.log2ParallelMergeLevelMinus2 > 0 && cbSize == 8) {
            pu = new Pu(cbX, cbY, cbSize, cbSize);
            partIdx = 0;
            partMode = HEIC_PART_2NX2N;
        }
        int ax = pu.x - 1;
        int ay = pu.y + pu.h - 1;
        int b1x = pu.x + pu.w - 1;
        int b1y = pu.y - 1;
        int b0x = pu.x + pu.w;
        int b0y = b1y;
        int a0x = ax;
        int a0y = pu.y + pu.h;
        int b2x = ax;
        int b2y = b1y;
        int a1Idx = -1, b1Idx = -1;
        if (max < 1) max = 1;
        if (max > 5) max = 5;
        boolean a1Avail = predBlockAvailable(sc, cbX, cbY, cbSize, pu, partIdx, ax, ay) &&
                          !sameMergeRegion(sc, pu.x, pu.y, ax, ay) &&
                          !(partIdx == 1 &&
                            (partMode == HEIC_PART_NX2N ||
                             partMode == HEIC_PART_NLX2N ||
                             partMode == HEIC_PART_NRX2N));
        if (a1Avail && count < max) {
            a1Idx = count;
            cand[count++] = getMotion(sc, ax, ay);
        }

        boolean b1Avail = predBlockAvailable(sc, cbX, cbY, cbSize, pu, partIdx, b1x, b1y) &&
                          !sameMergeRegion(sc, pu.x, pu.y, b1x, b1y) &&
                          !(partIdx == 1 &&
                            (partMode == HEIC_PART_2NXN ||
                             partMode == HEIC_PART_2NXNU ||
                             partMode == HEIC_PART_2NXND));
        if (b1Avail && count < max) {
            Heic.PbMotion m = getMotion(sc, b1x, b1y);
            if (a1Idx >= 0 && motionEq(sc, cand[a1Idx], m)) {
                b1Idx = a1Idx;
            } else {
                b1Idx = count;
                cand[count++] = m;
            }
        }
        if (predBlockAvailable(sc, cbX, cbY, cbSize, pu, partIdx, b0x, b0y) &&
            !sameMergeRegion(sc, pu.x, pu.y, b0x, b0y) && count < max) {
            Heic.PbMotion m = getMotion(sc, b0x, b0y);
            if (b1Idx < 0 || !motionEq(sc, cand[b1Idx], m))
                cand[count++] = m;
        }
        if (predBlockAvailable(sc, cbX, cbY, cbSize, pu, partIdx, a0x, a0y) &&
            !sameMergeRegion(sc, pu.x, pu.y, a0x, a0y) && count < max) {
            Heic.PbMotion m = getMotion(sc, a0x, a0y);
            if (a1Idx < 0 || !motionEq(sc, cand[a1Idx], m))
                cand[count++] = m;
        }
        if (count < 4 && count < max &&
            predBlockAvailable(sc, cbX, cbY, cbSize, pu, partIdx, b2x, b2y) &&
            !sameMergeRegion(sc, pu.x, pu.y, b2x, b2y)) {
            Heic.PbMotion m = getMotion(sc, b2x, b2y);
            boolean dup = a1Idx >= 0 && motionEq(sc, cand[a1Idx], m);
            if (!dup && b1Idx >= 0)
                dup = motionEq(sc, cand[b1Idx], m);
            if (!dup) cand[count++] = m;
        }
        if (count < max) {
            Heic.PbMotion m = new Heic.PbMotion();
            m.refIdx[0] = m.refIdx[1] = -1;
            Heic.Mv tmv = new Heic.Mv();
            boolean have = false;
            if (deriveTemporalMv(sc, pu, 0, 0, tmv)) {
                m.predFlag[0] = 1;
                m.refIdx[0] = 0;
                m.mv[0].x = tmv.x;
                m.mv[0].y = tmv.y;
                have = true;
            }
            if (sc.sh.sliceType == HevcCabac.SLICE_B && deriveTemporalMv(sc, pu, 1, 0, tmv)) {
                m.predFlag[1] = 1;
                m.refIdx[1] = 0;
                m.mv[1].x = tmv.x;
                m.mv[1].y = tmv.y;
                have = true;
            }
            if (have) cand[count++] = m;
        }
        if (sc.sh.sliceType == HevcCabac.SLICE_B && count > 1 && count < max) {
            int orig = count;
            for (int ci = 0; ci < 12 && count < max; ci++) {
                int a = COMB_TABLE[ci][0], b = COMB_TABLE[ci][1];
                if (a >= orig || b >= orig
                    || cand[a].predFlag[0] == 0 || cand[b].predFlag[1] == 0)
                    continue;
                if (sameRefPicture(sc, 0, cand[a].refIdx[0], 1, cand[b].refIdx[1])
                    && cand[a].mv[0].x == cand[b].mv[1].x
                    && cand[a].mv[0].y == cand[b].mv[1].y)
                    continue;
                Heic.PbMotion m = new Heic.PbMotion();
                m.predFlag[0] = m.predFlag[1] = 1;
                m.refIdx[0] = cand[a].refIdx[0];
                m.refIdx[1] = cand[b].refIdx[1];
                m.mv[0].x = cand[a].mv[0].x;
                m.mv[0].y = cand[a].mv[0].y;
                m.mv[1].x = cand[b].mv[1].x;
                m.mv[1].y = cand[b].mv[1].y;
                cand[count++] = m;
            }
        }
        int zeroIdx = 0;
        while (count < max) {
            cand[count++] = zeroMergeMotion(sc, zeroIdx++);
        }
        if (wanted < 0 || wanted >= max) wanted = 0;
        return cand[wanted];
    }

    private static boolean motionRefInfo(SliceCtx sc, Heic.PbMotion m, int list,
                                         int[] outPoc, boolean[] outLongTerm) {
        int ref = m.refIdx[list];
        if (m.predFlag[list] == 0 || ref < 0 || ref >= sc.nRefs[list])
            return false;
        Heic.Frame f = sc.refs[list][ref];
        if (f == null || !f.pocValid) return false;
        outPoc[0] = f.poc;
        if (outLongTerm != null)
            outLongTerm[0] = activeRefIsLongTerm(sc, list, ref);
        return true;
    }

    private static boolean unscaledSpatialMv(SliceCtx sc, Heic.PbMotion m,
                                             int targetList, int targetPoc, Heic.Mv mv) {
        int[] order = {targetList, 1 - targetList};
        int[] poc = new int[1];
        for (int i = 0; i < 2; i++) {
            int list = order[i];
            if (motionRefInfo(sc, m, list, poc, null) && poc[0] == targetPoc) {
                mv.x = m.mv[list].x;
                mv.y = m.mv[list].y;
                return true;
            }
        }
        return false;
    }

    private static boolean scaledSpatialMv(SliceCtx sc, Heic.PbMotion m,
                                           int targetList, int targetPoc,
                                           boolean targetLongTerm, Heic.Mv mv) {
        int[] order = {targetList, 1 - targetList};
        int[] poc = new int[1];
        boolean[] longTerm = new boolean[1];
        for (int i = 0; i < 2; i++) {
            int list = order[i];
            if (motionRefInfo(sc, m, list, poc, longTerm) && longTerm[0] == targetLongTerm) {
                if (targetLongTerm) {
                    mv.x = m.mv[list].x;
                    mv.y = m.mv[list].y;
                } else {
                    Heic.Mv scaled = scaleMv(m.mv[list], sc.frame.poc - poc[0], sc.frame.poc - targetPoc);
                    mv.x = scaled.x;
                    mv.y = scaled.y;
                }
                return true;
            }
        }
        return false;
    }

    private static void deriveAmvp(SliceCtx sc, Pu pu, int cbX, int cbY, int cbSize,
                                   int partIdx, int list, int refIdx, Heic.Mv[] mvp) {
        int[][] apos = {
            {pu.x - 1, pu.y + pu.h},
            {pu.x - 1, pu.y + pu.h - 1}
        };
        int[][] bpos = {
            {pu.x + pu.w, pu.y - 1},
            {pu.x + pu.w - 1, pu.y - 1},
            {pu.x - 1, pu.y - 1}
        };
        Heic.Mv a = new Heic.Mv(), b = new Heic.Mv();
        mvp[0].x = mvp[0].y = mvp[1].x = mvp[1].y = 0;
        if (refIdx < 0 || refIdx >= sc.nRefs[list]) return;
        Heic.Frame target = sc.refs[list][refIdx];
        if (target == null || !target.pocValid) return;
        int targetPoc = target.poc;
        boolean targetLongTerm = activeRefIsLongTerm(sc, list, refIdx);

        boolean a0Avail = predBlockAvailable(sc, cbX, cbY, cbSize, pu, partIdx, apos[0][0], apos[0][1]);
        boolean a1Avail = predBlockAvailable(sc, cbX, cbY, cbSize, pu, partIdx, apos[1][0], apos[1][1]);
        boolean isScaled = a0Avail || a1Avail;
        boolean haveA = false, haveB = false;
        int count = 0;

        for (int i = 0; i < 2 && !haveA; i++) {
            if (predBlockAvailable(sc, cbX, cbY, cbSize, pu, partIdx, apos[i][0], apos[i][1])) {
                Heic.PbMotion m = getMotion(sc, apos[i][0], apos[i][1]);
                haveA = unscaledSpatialMv(sc, m, list, targetPoc, a);
            }
        }
        for (int i = 0; i < 2 && !haveA; i++) {
            if (predBlockAvailable(sc, cbX, cbY, cbSize, pu, partIdx, apos[i][0], apos[i][1])) {
                Heic.PbMotion m = getMotion(sc, apos[i][0], apos[i][1]);
                haveA = scaledSpatialMv(sc, m, list, targetPoc, targetLongTerm, a);
            }
        }
        for (int i = 0; i < 3 && !haveB; i++) {
            if (predBlockAvailable(sc, cbX, cbY, cbSize, pu, partIdx, bpos[i][0], bpos[i][1])) {
                Heic.PbMotion m = getMotion(sc, bpos[i][0], bpos[i][1]);
                haveB = unscaledSpatialMv(sc, m, list, targetPoc, b);
            }
        }
        if (!isScaled && haveB) {
            a.x = b.x;
            a.y = b.y;
            haveA = true;
        }
        if (!isScaled) {
            haveB = false;
            for (int i = 0; i < 3 && !haveB; i++) {
                if (predBlockAvailable(sc, cbX, cbY, cbSize, pu, partIdx, bpos[i][0], bpos[i][1])) {
                    Heic.PbMotion m = getMotion(sc, bpos[i][0], bpos[i][1]);
                    haveB = scaledSpatialMv(sc, m, list, targetPoc, targetLongTerm, b);
                }
            }
        }
        if (haveA) {
            mvp[count].x = a.x;
            mvp[count++].y = a.y;
            if (haveB && (a.x != b.x || a.y != b.y)) {
                mvp[count].x = b.x;
                mvp[count++].y = b.y;
            }
        } else if (haveB) {
            mvp[count].x = b.x;
            mvp[count++].y = b.y;
        }
        if (count < 2 && !(haveA && haveB && (a.x != b.x || a.y != b.y))) {
            Heic.Mv tmv = new Heic.Mv();
            if (deriveTemporalMv(sc, pu, list, refIdx, tmv)
                && (count == 0 || tmv.x != mvp[0].x || tmv.y != mvp[0].y)) {
                mvp[count].x = tmv.x;
                mvp[count].y = tmv.y;
            }
        }
    }

    private static Heic.PbMotion resolveMotion(SliceCtx sc, PbCoding coding,
                                               Pu pu, int cbX, int cbY, int cbSize,
                                               int partIdx, int partMode) {
        if (coding.mergeFlag) {
            Heic.PbMotion out = deriveMerge(sc, pu, cbX, cbY, cbSize, partIdx, partMode, coding.mergeIdx);
            if (pu.w + pu.h == 12 && out.predFlag[0] != 0 && out.predFlag[1] != 0) {
                out.predFlag[1] = 0;
                out.refIdx[1] = -1;
            }
            return out;
        }
        Heic.PbMotion out = new Heic.PbMotion();
        out.refIdx[0] = out.refIdx[1] = -1;
        Heic.Mv[] mvp = {new Heic.Mv(), new Heic.Mv()};
        for (int list = 0; list < 2; list++) {
            if (coding.refIdx[list] < 0) continue;
            deriveAmvp(sc, pu, cbX, cbY, cbSize, partIdx, list, coding.refIdx[list], mvp);
            out.predFlag[list] = 1;
            out.refIdx[list] = (byte) coding.refIdx[list];
            out.mv[list].x = (short) (mvp[coding.mvpFlag[list]].x + coding.mvd[list][0]);
            out.mv[list].y = (short) (mvp[coding.mvpFlag[list]].y + coding.mvd[list][1]);
        }
        return out;
    }

    private static int predictInternalFromList(SliceCtx sc, Pu pu, Heic.PbMotion motion, int list) {
        int predOff = list * 3 * 64 * 64;
        int idx = motion.refIdx[list];
        if (motion.predFlag[list] == 0 || idx < 0 || idx >= sc.nRefs[list])
            return -1;
        Heic.Frame ref = sc.refs[list][idx];
        if (ref == null) return -1;
        if (HevcInter.mcLumaInternal(ref, motion.mv[list],
                                     pu.x, pu.y, pu.w, pu.h,
                                     sc.mcInternal, predOff, 64, sc.mcScratch, 72 * 72) != 0)
            return -1;
        if (HevcInter.mcChromaInternal(ref, motion.mv[list],
                                       pu.x, pu.y, pu.w, pu.h,
                                       sc.mcInternal, predOff + 64 * 64,
                                       sc.mcInternal, predOff + 2 * 64 * 64, 64,
                                       sc.mcScratch, 72 * 72) != 0)
            return -1;
        return 0;
    }

    private static void putUnweightedInternal(SliceCtx sc, Pu pu, int list) {
        int predOff = list * 3 * 64 * 64;
        int bdY = bitDepthY(sc.sps);
        int shiftY = 14 - bdY;
        int maxY = (1 << bdY) - 1;
        if (shiftY < 2) shiftY = 2;
        for (int y = 0; y < pu.h && pu.y + y < sc.frame.height; y++) {
            for (int x = 0; x < pu.w && pu.x + x < sc.frame.width; x++) {
                int pos = (pu.y + y) * sc.frame.yStride + pu.x + x;
                int v = (sc.mcInternal[predOff + y * 64 + x] + (1 << (shiftY - 1))) >> shiftY;
                sc.frame.y[pos] = (short) clipInt(v, 0, maxY);
            }
        }
        if (sc.frame.chromaFormat != 0) {
            int subX = sc.frame.chromaFormat == 3 ? 1 : 2;
            int subY = sc.frame.chromaFormat == 1 ? 2 : 1;
            int cx = pu.x / subX;
            int cy = pu.y / subY;
            int cw = pu.w / subX;
            int ch = pu.h / subY;
            int bdC = bitDepthC(sc.sps);
            int shiftC = 14 - bdC;
            int maxC = (1 << bdC) - 1;
            short[][] planes = {sc.frame.cb, sc.frame.cr};
            if (shiftC < 2) shiftC = 2;
            for (int c = 0; c < 2; c++) {
                int srcOff = predOff + (c + 1) * 64 * 64;
                for (int y = 0; y < ch && cy + y < sc.frame.cHeight; y++) {
                    for (int x = 0; x < cw && cx + x < sc.frame.cWidth; x++) {
                        int pos = (cy + y) * sc.frame.cStride + cx + x;
                        int v = (sc.mcInternal[srcOff + y * 64 + x] + (1 << (shiftC - 1))) >> shiftC;
                        planes[c][pos] = (short) clipInt(v, 0, maxC);
                    }
                }
            }
        }
    }

    private static void blendInternalBlock(SliceCtx sc, Pu pu) {
        int p0Off = 0;
        int p1Off = 3 * 64 * 64;
        int shiftY = 15 - bitDepthY(sc.sps);
        int maxY = (1 << bitDepthY(sc.sps)) - 1;
        if (shiftY < 3) shiftY = 3;
        for (int y = 0; y < pu.h && pu.y + y < sc.frame.height; y++) {
            for (int x = 0; x < pu.w && pu.x + x < sc.frame.width; x++) {
                int pos = (pu.y + y) * sc.frame.yStride + pu.x + x;
                int v = (sc.mcInternal[p0Off + y * 64 + x] + sc.mcInternal[p1Off + y * 64 + x]
                         + (1 << (shiftY - 1))) >> shiftY;
                sc.frame.y[pos] = (short) clipInt(v, 0, maxY);
            }
        }
        if (sc.frame.chromaFormat != 0) {
            int subX = sc.frame.chromaFormat == 3 ? 1 : 2;
            int subY = sc.frame.chromaFormat == 1 ? 2 : 1;
            int cx = pu.x / subX;
            int cy = pu.y / subY;
            int cw = pu.w / subX;
            int ch = pu.h / subY;
            int shiftC = 15 - bitDepthC(sc.sps);
            int maxC = (1 << bitDepthC(sc.sps)) - 1;
            short[][] planes = {sc.frame.cb, sc.frame.cr};
            if (shiftC < 3) shiftC = 3;
            for (int c = 0; c < 2; c++) {
                int aOff = p0Off + (c + 1) * 64 * 64;
                int bOff = p1Off + (c + 1) * 64 * 64;
                for (int y = 0; y < ch && cy + y < sc.frame.cHeight; y++) {
                    for (int x = 0; x < cw && cx + x < sc.frame.cWidth; x++) {
                        int pos = (cy + y) * sc.frame.cStride + cx + x;
                        int v = (sc.mcInternal[aOff + y * 64 + x] + sc.mcInternal[bOff + y * 64 + x]
                                 + (1 << (shiftC - 1))) >> shiftC;
                        planes[c][pos] = (short) clipInt(v, 0, maxC);
                    }
                }
            }
        }
    }

    private static int weightedUniValue(int sample, int weight, int offset,
                                        int denom, int bitDepth, boolean highPrecision) {
        int shift = 14 - bitDepth;
        int offsetScale = highPrecision ? 1 : 1 << (bitDepth - 8);
        int maxVal = (1 << bitDepth) - 1;
        if (shift < 2) shift = 2;
        shift += denom;
        long round = 1L << (shift - 1);
        long v = ((long) sample * weight + round) >> shift;
        v += (long) offset * offsetScale;
        return clipInt((int) v, 0, maxVal);
    }

    private static int weightedBiValue(int a, int b, int w0, int w1,
                                       int o0, int o1, int denom, int bitDepth,
                                       boolean highPrecision) {
        int shift = 14 - bitDepth;
        int offsetScale = highPrecision ? 1 : 1 << (bitDepth - 8);
        int maxVal = (1 << bitDepth) - 1;
        if (shift < 2) shift = 2;
        shift += denom;
        o0 *= offsetScale;
        o1 *= offsetScale;
        long round = (long) (o0 + o1 + 1) * (1L << shift);
        long v = ((long) a * w0 + (long) b * w1 + round) >> (shift + 1);
        return clipInt((int) v, 0, maxVal);
    }

    private static void applyInternalWeight(SliceCtx sc, Pu pu, Heic.PbMotion motion) {
        HevcSlice.SliceHeader sh = sc.sh;
        boolean highPrecision = sc.sps.highPrecisionOffsetsEnabledFlag;
        boolean bi = motion.predFlag[0] != 0 && motion.predFlag[1] != 0;
        int list = motion.predFlag[0] != 0 ? 0 : 1;
        int ref0 = motion.refIdx[0], ref1 = motion.refIdx[1];
        int p0Off = 0;
        int p1Off = 3 * 64 * 64;
        int predOff = list != 0 ? p1Off : p0Off;
        int bdY = bitDepthY(sc.sps);
        for (int y = 0; y < pu.h && pu.y + y < sc.frame.height; y++) {
            for (int x = 0; x < pu.w && pu.x + x < sc.frame.width; x++) {
                int pos = (pu.y + y) * sc.frame.yStride + pu.x + x;
                int v;
                if (bi)
                    v = weightedBiValue(
                        sc.mcInternal[p0Off + y * 64 + x], sc.mcInternal[p1Off + y * 64 + x],
                        sh.lumaWeight[0][ref0], sh.lumaWeight[1][ref1],
                        sh.lumaOffset[0][ref0], sh.lumaOffset[1][ref1],
                        sh.lumaLog2WeightDenom, bdY, highPrecision);
                else
                    v = weightedUniValue(
                        sc.mcInternal[predOff + y * 64 + x], sh.lumaWeight[list][motion.refIdx[list]],
                        sh.lumaOffset[list][motion.refIdx[list]],
                        sh.lumaLog2WeightDenom, bdY, highPrecision);
                sc.frame.y[pos] = (short) v;
            }
        }
        if (sc.frame.chromaFormat != 0) {
            int subX = sc.frame.chromaFormat == 3 ? 1 : 2;
            int subY = sc.frame.chromaFormat == 1 ? 2 : 1;
            int cx = pu.x / subX;
            int cy = pu.y / subY;
            int cw = pu.w / subX;
            int ch = pu.h / subY;
            int bdC = bitDepthC(sc.sps);
            short[][] planes = {sc.frame.cb, sc.frame.cr};
            for (int c = 0; c < 2; c++) {
                int aOff = p0Off + (c + 1) * 64 * 64;
                int bOff = p1Off + (c + 1) * 64 * 64;
                int srcOff = list != 0 ? bOff : aOff;
                for (int y = 0; y < ch && cy + y < sc.frame.cHeight; y++) {
                    for (int x = 0; x < cw && cx + x < sc.frame.cWidth; x++) {
                        int pos = (cy + y) * sc.frame.cStride + cx + x;
                        int v;
                        if (bi)
                            v = weightedBiValue(
                                sc.mcInternal[aOff + y * 64 + x], sc.mcInternal[bOff + y * 64 + x],
                                sh.chromaWeight[0][ref0][c], sh.chromaWeight[1][ref1][c],
                                sh.chromaOffset[0][ref0][c], sh.chromaOffset[1][ref1][c],
                                sh.chromaLog2WeightDenom, bdC, highPrecision);
                        else
                            v = weightedUniValue(
                                sc.mcInternal[srcOff + y * 64 + x],
                                sh.chromaWeight[list][motion.refIdx[list]][c],
                                sh.chromaOffset[list][motion.refIdx[list]][c],
                                sh.chromaLog2WeightDenom, bdC, highPrecision);
                        planes[c][pos] = (short) v;
                    }
                }
            }
        }
    }

    private static int applyMotion(SliceCtx sc, Pu pu, Heic.PbMotion motion) {
        int list = motion.predFlag[0] != 0 ? 0 : 1;
        if (motion.predFlag[0] == 0 && motion.predFlag[1] == 0) return -1;
        if (sc.sh.hasPredWeightTable) {
            if (motion.predFlag[0] != 0 && predictInternalFromList(sc, pu, motion, 0) != 0)
                return -1;
            if (motion.predFlag[1] != 0 && predictInternalFromList(sc, pu, motion, 1) != 0)
                return -1;
            applyInternalWeight(sc, pu, motion);
            return 0;
        }
        if (motion.predFlag[0] != 0 && motion.predFlag[1] != 0) {
            if (predictInternalFromList(sc, pu, motion, 0) != 0 ||
                predictInternalFromList(sc, pu, motion, 1) != 0)
                return -1;
            blendInternalBlock(sc, pu);
            return 0;
        }
        if (predictInternalFromList(sc, pu, motion, list) != 0) return -1;
        putUnweightedInternal(sc, pu, list);
        return 0;
    }

    private static boolean decodeRqtRootCbf(SliceCtx sc) {
        return sc.cabac.decodeBin(sc.models[HevcCabac.CTX_RQT_ROOT_CBF]) != 0;
    }

    private static void markInterPbBoundaries(SliceCtx sc, int mode, int x, int y, int n) {
        int h = n / 2, q = n / 4;
        if (sc.deblockFlags == null) return;
        if (mode == HEIC_PART_NX2N || mode == HEIC_PART_NXN)
            HevcDeblock.markPbBoundary(sc.deblockFlags, sc.deblockStride, sc.deblockN, x + h, y, n, n, true);
        if (mode == HEIC_PART_2NXN || mode == HEIC_PART_NXN)
            HevcDeblock.markPbBoundary(sc.deblockFlags, sc.deblockStride, sc.deblockN, x, y + h, n, n, false);
        if (mode == HEIC_PART_NLX2N)
            HevcDeblock.markPbBoundary(sc.deblockFlags, sc.deblockStride, sc.deblockN, x + q, y, n, n, true);
        if (mode == HEIC_PART_NRX2N)
            HevcDeblock.markPbBoundary(sc.deblockFlags, sc.deblockStride, sc.deblockN, x + n - q, y, n, n, true);
        if (mode == HEIC_PART_2NXNU)
            HevcDeblock.markPbBoundary(sc.deblockFlags, sc.deblockStride, sc.deblockN, x, y + q, n, n, false);
        if (mode == HEIC_PART_2NXND)
            HevcDeblock.markPbBoundary(sc.deblockFlags, sc.deblockStride, sc.deblockN, x, y + n - q, n, n, false);
    }

    private static boolean decodePrevIntraFlag(SliceCtx sc) {
        return sc.cabac.decodeBin(sc.models[HevcCabac.CTX_PREV_INTRA_LUMA_PRED_FLAG]) != 0;
    }

    private static int decodeMpmIdx(SliceCtx sc) {
        if (sc.cabac.decodeBypass() == 0) return 0;
        if (sc.cabac.decodeBypass() == 0) return 1;
        return 2;
    }

    private static int decodeRemIntra(SliceCtx sc) {
        int v = 0;
        for (int i = 0; i < 5; i++)
            v = (v << 1) | sc.cabac.decodeBypass();
        return v;
    }

    private static int mapRemMode(int rem, int[] mpm) {
        int[] sorted = {mpm[0], mpm[1], mpm[2]};
        for (int i = 0; i < 2; i++) {
            for (int j = i + 1; j < 3; j++) {
                if (sorted[i] > sorted[j]) {
                    int t = sorted[i];
                    sorted[i] = sorted[j];
                    sorted[j] = t;
                }
            }
        }
        int mode = rem;
        for (int i = 0; i < 3; i++)
            if (mode >= sorted[i]) mode++;
        return mode;
    }

    private static int deriveIntraLuma(SliceCtx sc, int x0, int y0, boolean prevFlag) {
        int candA = neighborIntraLeft(sc, x0, y0);
        int candB = neighborIntraAbove(sc, x0, y0);
        int[] mpm = new int[3];
        HevcIntra.fillMpm(candA, candB, mpm);
        if (prevFlag) return mpm[decodeMpmIdx(sc)];
        return mapRemMode(decodeRemIntra(sc), mpm);
    }

    private static final int[] CHROMA_MODE_422_TAB = {
        0,  1,  2,  2,  2,  2,  3,  5,  7,  8, 10, 12, 13, 15, 17, 18, 19, 20,
        21, 22, 23, 23, 24, 24, 25, 25, 26, 27, 27, 28, 28, 29, 29, 30, 31
    };

    private static int mapChromaMode422(int mode) {
        return mode >= 0 && mode < 35 ? CHROMA_MODE_422_TAB[mode] : mode;
    }

    private static int decodeIntraChroma(SliceCtx sc, int luma) {
        if (chromaArrayType(sc.sps) == 0) return luma;
        int first = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_INTRA_CHROMA_PRED_MODE]);
        int cand;
        if (first == 0) {
            cand = luma; /* DM */
        } else {
            int modeIdx = sc.cabac.decodeBypassBits(2);
            if (modeIdx == 0) cand = 0;
            else if (modeIdx == 1) cand = 26;
            else if (modeIdx == 2) cand = 10;
            else cand = 1;
            if (cand == luma) cand = 34;
        }
        if (chromaArrayType(sc.sps) == 2)
            cand = mapChromaMode422(cand);
        return cand;
    }

    private static int decodeCuQpDeltaAbs(SliceCtx sc) {
        int first = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_CU_QP_DELTA_ABS]);
        if (first == 0) return 0;
        int prefix = 1;
        for (int i = 0; i < 4; i++) {
            int bin = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_CU_QP_DELTA_ABS + 1]);
            if (bin == 0) break;
            prefix++;
        }
        if (prefix == 5) {
            int suffix = sc.cabac.decodeEgk(0);
            return suffix + 5;
        }
        return prefix;
    }

    private static int decodeCrossComponentScale(SliceCtx sc, int cIdx) {
        int chroma = cIdx - 1;
        int log2AbsPlus1 = 0;
        for (int bin = 0; bin < 4; bin++) {
            int ctx = HevcCabac.CTX_LOG2_RES_SCALE_ABS_PLUS1 + chroma * 4 + bin;
            if (sc.cabac.decodeBin(sc.models[ctx]) == 0) break;
            log2AbsPlus1++;
        }
        if (log2AbsPlus1 == 0) return 0;
        return (1 << (log2AbsPlus1 - 1))
               * (1 - 2 * sc.cabac.decodeBin(sc.models[HevcCabac.CTX_RES_SCALE_SIGN_FLAG + chroma]));
    }

    private static void saveLumaResidual16(SliceCtx sc, short[] residual, int size) {
        if (sc.lumaResidual == null) return;
        int num = size * size;
        for (int i = 0; i < num; i++) sc.lumaResidual[i] = residual[i];
        int log2Size = 0;
        while ((1 << log2Size) < size) log2Size++;
        sc.lumaResidualLog2 = log2Size;
    }

    private static void saveLumaResidual32(SliceCtx sc, int[] residual, int size) {
        if (sc.lumaResidual == null) return;
        System.arraycopy(residual, 0, sc.lumaResidual, 0, size * size);
        int log2Size = 0;
        while ((1 << log2Size) < size) log2Size++;
        sc.lumaResidualLog2 = log2Size;
    }

    private static int crossComponentResidual(SliceCtx sc, int x, int y, int resScale) {
        int subX = sc.frame.chromaFormat == 3 ? 1 : 2;
        int subY = sc.frame.chromaFormat == 1 ? 2 : 1;
        int lumaSize = 1 << sc.lumaResidualLog2;
        int lx = x * subX;
        int ly = y * subY;
        if (sc.lumaResidual == null || lx >= lumaSize || ly >= lumaSize) return 0;
        int r = sc.lumaResidual[ly * lumaSize + lx];
        int bdC = bitDepthC(sc.sps);
        int bdY = bitDepthY(sc.sps);
        if (bdC > bdY)
            r <<= (bdC - bdY);
        else if (bdY > bdC)
            r >>= (bdY - bdC);
        long v = (long) resScale * (long) r;
        return (int) (v >> 3);
    }

    private static int applyCrossComponentOnly(SliceCtx sc, int x0, int y0, int log2Size, int cIdx, int resScale) {
        short[] plane = cIdx == 1 ? sc.frame.cb : sc.frame.cr;
        int size = 1 << log2Size;
        int stride = sc.frame.cStride;
        int maxVal = (1 << bitDepthC(sc.sps)) - 1;
        if (plane == null || resScale == 0) return 0;
        for (int py = 0; py < size && y0 + py < sc.frame.cHeight; py++) {
            for (int px = 0; px < size && x0 + px < sc.frame.cWidth; px++) {
                int p = (y0 + py) * stride + x0 + px;
                int v = (plane[p] & 0xFFFF)
                        + crossComponentResidual(sc, px, py, resScale);
                if (v < 0) v = 0;
                if (v > maxVal) v = maxVal;
                plane[p] = (short) v;
            }
        }
        return 0;
    }

    private static int decodeAndApplyResidual(SliceCtx sc, int x0, int y0,
                                              int log2Size, int cIdx, int scanOrder,
                                              int intraMode, int resScale) {
        HevcResidual.CoeffBuf coeff = sc.coeff;
        if (coeff == null) return -1;
        int qp, bd, stride, planeW, planeH;
        short[] plane;
        if (cIdx == 0) {
            qp = sc.qpY;
            bd = bitDepthY(sc.sps);
            plane = sc.frame.y;
            stride = sc.frame.yStride;
            planeW = sc.frame.width;
            planeH = sc.frame.height;
        } else if (cIdx == 1) {
            qp = sc.qpCb;
            bd = bitDepthC(sc.sps);
            plane = sc.frame.cb;
            stride = sc.frame.cStride;
            planeW = sc.frame.cWidth;
            planeH = sc.frame.cHeight;
        } else {
            qp = sc.qpCr;
            bd = bitDepthC(sc.sps);
            plane = sc.frame.cr;
            stride = sc.frame.cStride;
            planeW = sc.frame.cWidth;
            planeH = sc.frame.cHeight;
        }
        boolean extended = sc.sps.extendedPrecisionProcessingFlag;
        int maxTransformRange = extended ? Math.max(15, bd + 6) : 15;
        boolean[] outTransformSkip = new boolean[1];
        int[] outRdpcmMode = new int[1];
        if (HevcResidual.decodeResidual(sc.cabac, sc.models, log2Size, cIdx, scanOrder,
                                        sc.pps.signDataHidingEnabledFlag,
                                        sc.cuTransquantBypass,
                                        sc.pps.transformSkipEnabledFlag,
                                        sc.pps.log2MaxTransformSkipBlockSize,
                                        sc.sps.transformSkipContextEnabledFlag,
                                        sc.sps.implicitRdpcmEnabledFlag,
                                        sc.sps.explicitRdpcmEnabledFlag,
                                        sc.sps.persistentRiceAdaptationEnabledFlag,
                                        sc.sps.cabacBypassAlignmentEnabledFlag,
                                        extended, maxTransformRange,
                                        sc.statCoeff,
                                        sc.cuPredMode == HevcIntra.PRED_INTRA, intraMode,
                                        coeff, outTransformSkip, outRdpcmMode) != 0)
            return -1;
        boolean transformSkip = outTransformSkip[0];
        int rdpcmMode = outRdpcmMode[0];

        if (coeff.numNonzero == 0) {
            if (cIdx != 0 && resScale != 0)
                return applyCrossComponentOnly(sc, x0, y0, log2Size, cIdx, resScale);
            return 0;
        }

        int size = 1 << log2Size;
        int num = size * size;
        if (plane == null) return 0;
        int maxVal = (1 << bd) - 1;

        if (sc.sps.transformSkipRotationEnabledFlag
            && sc.cuPredMode == HevcIntra.PRED_INTRA && log2Size == 2
            && (sc.cuTransquantBypass || transformSkip)) {
            for (int i = 0; i < num / 2; i++) {
                if (extended) {
                    int t = coeff.coeffs[i];
                    coeff.coeffs[i] = coeff.coeffs[num - 1 - i];
                    coeff.coeffs[num - 1 - i] = t;
                } else {
                    short t = coeff.narrow[i];
                    coeff.narrow[i] = coeff.narrow[num - 1 - i];
                    coeff.narrow[num - 1 - i] = t;
                }
            }
        }

        if (sc.cuTransquantBypass) {
            int[] rdpcm = sc.mcScratch;
            if (rdpcmMode != 0) {
                if (rdpcmMode == 1) {
                    for (int py = 0; py < size; py++) {
                        int sum = 0;
                        for (int px = 0; px < size; px++) {
                            int pos = py * size + px;
                            sum += extended ? coeff.coeffs[pos] : coeff.narrow[pos];
                            rdpcm[py * size + px] = sum;
                        }
                    }
                } else {
                    for (int px = 0; px < size; px++) {
                        int sum = 0;
                        for (int py = 0; py < size; py++) {
                            int pos = py * size + px;
                            sum += extended ? coeff.coeffs[pos] : coeff.narrow[pos];
                            rdpcm[py * size + px] = sum;
                        }
                    }
                }
            }
            if (cIdx == 0) {
                if (rdpcmMode != 0)
                    saveLumaResidual32(sc, rdpcm, size);
                else if (extended)
                    saveLumaResidual32(sc, coeff.coeffs, size);
                else
                    saveLumaResidual16(sc, coeff.narrow, size);
            }
            for (int py = 0; py < size; py++) {
                if (y0 + py >= planeH) break;
                for (int px = 0; px < size; px++) {
                    if (x0 + px >= planeW) break;
                    int p = (y0 + py) * stride + x0 + px;
                    int v = (plane[p] & 0xFFFF)
                            + (rdpcmMode != 0 ? rdpcm[py * size + px]
                                              : (extended ? coeff.coeffs[py * size + px]
                                                          : coeff.narrow[py * size + px]))
                            + (cIdx != 0 ? crossComponentResidual(sc, px, py, resScale) : 0);
                    if (v < 0) v = 0;
                    if (v > maxVal) v = maxVal;
                    plane[p] = (short) v;
                }
            }
            return 0;
        }

        if (sc.sps.scalingListEnabledFlag && !(transformSkip && log2Size > 2)) {
            HevcParams.ScalingList list = sc.pps.ppsScalingListDataPresentFlag
                ? sc.pps.scalingList
                : sc.sps.scalingList;
            int matrixId = cIdx + (sc.cuPredMode == HevcIntra.PRED_INTRA ? 0 : 3);
            if (extended) {
                HevcTransform.dequantizeScaledExtended(
                    coeff.coeffs, num, qp, bd, log2Size, maxTransformRange, list, matrixId);
            } else {
                HevcTransform.dequantizeScaled(coeff.narrow, num, qp, bd, log2Size, list, matrixId);
            }
        } else {
            if (extended) {
                HevcTransform.dequantizeExtended(coeff.coeffs, num, qp, bd, log2Size, maxTransformRange);
            } else {
                HevcTransform.dequantize(coeff.narrow, num, qp, bd, log2Size);
            }
        }

        if (transformSkip) {
            int bdShift = Math.max(20 - bd, extended ? 11 : 0);
            int tsShift = (extended ? Math.min(5, bdShift - 2) : 5) + log2Size;
            int rnd = bdShift > 0 ? (1 << (bdShift - 1)) : 0;
            if (rdpcmMode == 0) {
                for (int i = 0; i < num; i++) {
                    long c = (long) (extended ? coeff.coeffs[i] : coeff.narrow[i]) * (1L << tsShift);
                    if (extended)
                        sc.mcScratch[i] = (int) ((c + rnd) >> bdShift);
                    else
                        sc.residualBuf[i] = (short) ((c + rnd) >> bdShift);
                }
            } else {
                int[] rdpcm = sc.mcScratch;
                if (rdpcmMode == 1) {
                    for (int py = 0; py < size; py++) {
                        int sum = 0;
                        for (int px = 0; px < size; px++) {
                            int pos = py * size + px;
                            long c = (long) (extended ? coeff.coeffs[pos] : coeff.narrow[pos]) * (1L << tsShift);
                            sum += (int) ((c + rnd) >> bdShift);
                            rdpcm[pos] = sum;
                        }
                    }
                } else {
                    for (int px = 0; px < size; px++) {
                        int sum = 0;
                        for (int py = 0; py < size; py++) {
                            int pos = py * size + px;
                            long c = (long) (extended ? coeff.coeffs[pos] : coeff.narrow[pos]) * (1L << tsShift);
                            sum += (int) ((c + rnd) >> bdShift);
                            rdpcm[pos] = sum;
                        }
                    }
                }
                if (cIdx == 0) saveLumaResidual32(sc, rdpcm, size);
                for (int py = 0; py < size; py++) {
                    if (y0 + py >= planeH) break;
                    for (int px = 0; px < size; px++) {
                        if (x0 + px >= planeW) break;
                        int p = (y0 + py) * stride + x0 + px;
                        int v = (plane[p] & 0xFFFF)
                                + rdpcm[py * size + px]
                                + (cIdx != 0 ? crossComponentResidual(sc, px, py, resScale) : 0);
                        if (v < 0) v = 0;
                        if (v > maxVal) v = maxVal;
                        plane[p] = (short) v;
                    }
                }
                return 0;
            }
        } else {
            boolean isIntra4x4 = (log2Size == 2 && cIdx == 0 && sc.cuPredMode == HevcIntra.PRED_INTRA);
            if (extended) {
                HevcTransform.inverseTransformExtended(
                    coeff.coeffs, sc.mcScratch, size, bd, maxTransformRange, isIntra4x4);
            } else {
                HevcTransform.inverseTransformNnz(
                    coeff.narrow, sc.residualBuf, size, bd, isIntra4x4, coeff.numNonzero);
            }
        }

        if (extended) {
            if (cIdx == 0) saveLumaResidual32(sc, sc.mcScratch, size);
            for (int py = 0; py < size; py++) {
                if (y0 + py >= planeH) break;
                for (int px = 0; px < size; px++) {
                    if (x0 + px >= planeW) break;
                    int p = (y0 + py) * stride + x0 + px;
                    long v = (plane[p] & 0xFFFFL)
                             + sc.mcScratch[py * size + px]
                             + (cIdx != 0 ? crossComponentResidual(sc, px, py, resScale) : 0);
                    if (v < 0) v = 0;
                    if (v > maxVal) v = maxVal;
                    plane[p] = (short) v;
                }
            }
            return 0;
        }

        if (cIdx == 0) saveLumaResidual16(sc, sc.residualBuf, size);

        if (resScale == 0 && x0 + size <= planeW && y0 + size <= planeH) {
            HevcTransform.addResidual(plane, stride, x0, y0, sc.residualBuf, size, maxVal);
        } else {
            for (int py = 0; py < size; py++) {
                if (y0 + py >= planeH) break;
                for (int px = 0; px < size; px++) {
                    if (x0 + px >= planeW) break;
                    int p = (y0 + py) * stride + x0 + px;
                    int v = (plane[p] & 0xFFFF)
                            + sc.residualBuf[py * size + px]
                            + (cIdx != 0 ? crossComponentResidual(sc, px, py, resScale) : 0);
                    if (v < 0) v = 0;
                    if (v > maxVal) v = maxVal;
                    plane[p] = (short) v;
                }
            }
        }
        return 0;
    }

    private static int decodeChromaBlock(SliceCtx sc, int cx, int cy,
                                         int clog2, int cIdx, boolean cbfBit,
                                         int cscan, int chromaMode, int sis,
                                         int resScale) {
        if (sc.cuPredMode == HevcIntra.PRED_INTRA &&
            predictIntraBlock(sc, cx, cy, clog2, chromaMode, cIdx, sis) != 0)
            return -1;
        if (cbfBit) {
            if (decodeAndApplyResidual(sc, cx, cy, clog2, cIdx, cscan, chromaMode, resScale) != 0)
                return -1;
        } else if (applyCrossComponentOnly(sc, cx, cy, clog2, cIdx, resScale) != 0)
            return -1;
        return 0;
    }

    private static int decodeChromaForTu(SliceCtx sc, int x0, int y0,
                                         int log2Size, int cbfCb, int cbfCr,
                                         boolean cbfLuma, int lumaMode, int sis) {
        int cat = chromaArrayType(sc.sps);
        if (cat == 0) return 0;
        boolean is444 = cat == 3;
        boolean is422 = cat == 2;
        int clog2, cx, cy, yOff;
        if (is444) {
            clog2 = log2Size;
            cx = x0;
            cy = y0;
            yOff = 0;
        } else {
            if (log2Size < 2) return -1;
            clog2 = (log2Size == 2 ? 2 : log2Size - 1);
            cx = x0 / 2;
            cy = is422 ? y0 : y0 / 2;
            yOff = is422 ? (1 << clog2) : 0;
        }
        int chromaMode = getIntraMode(sc, x0, y0, true);
        int cscan = sc.cuPredMode == HevcIntra.PRED_INTRA
            ? HevcResidual.getScanOrder(clog2, chromaMode, 1, is444)
            : HevcResidual.SCAN_DIAG;
        boolean doCrossComponent =
            sc.pps.crossComponentPredictionEnabledFlag && cbfLuma
            && (sc.cuPredMode != HevcIntra.PRED_INTRA || chromaMode == lumaMode);

        int resScale = doCrossComponent ? decodeCrossComponentScale(sc, 1) : 0;
        if (sc.cabac.error) return -1;
        if (decodeChromaBlock(sc, cx, cy, clog2, 1, (cbfCb & 1) != 0, cscan, chromaMode, sis, resScale) != 0)
            return -1;
        if (is422) {
            if (decodeChromaBlock(sc, cx, cy + yOff, clog2, 1, ((cbfCb >> 1) & 1) != 0, cscan, chromaMode, sis, resScale) != 0)
                return -1;
        }

        resScale = doCrossComponent ? decodeCrossComponentScale(sc, 2) : 0;
        if (sc.cabac.error) return -1;
        if (decodeChromaBlock(sc, cx, cy, clog2, 2, (cbfCr & 1) != 0, cscan, chromaMode, sis, resScale) != 0)
            return -1;
        if (is422) {
            if (decodeChromaBlock(sc, cx, cy + yOff, clog2, 2, ((cbfCr >> 1) & 1) != 0, cscan, chromaMode, sis, resScale) != 0)
                return -1;
        }
        return 0;
    }

    private static int decodeCbfChromaFlags(SliceCtx sc, int log2Size,
                                            int trafoDepth, boolean split, int cat,
                                            int parent, int[] outCbf) {
        int cbf = 0;
        int ctx = HevcCabac.CTX_CBF_CBCR + trafoDepth;
        if (trafoDepth == 0 || parent != 0) {
            cbf = sc.cabac.decodeBin(sc.models[ctx]) != 0 ? 1 : 0;
            if (cat == 2 && (!split || log2Size == 3)) {
                if (sc.cabac.decodeBin(sc.models[ctx]) != 0)
                    cbf |= 2;
            }
        }
        outCbf[0] = cbf;
        return sc.cabac.error ? -1 : 0;
    }

    private static int decodeTuLeaf(SliceCtx sc, int x0, int y0,
                                    int log2Size, int trafoDepth, int cbfCb, int cbfCr) {
        boolean cbfLuma;
        if (sc.cuPredMode == HevcIntra.PRED_INTRA || trafoDepth != 0 || cbfCb != 0 || cbfCr != 0) {
            int ctxOff = trafoDepth == 0 ? 1 : 0;
            int ctxIdx = HevcCabac.CTX_CBF_LUMA + ctxOff;
            cbfLuma = sc.cabac.decodeBin(sc.models[ctxIdx]) != 0;
        } else {
            cbfLuma = true;
        }

        if ((cbfLuma || cbfCb != 0 || cbfCr != 0) && sc.pps.cuQpDeltaEnabledFlag
            && !sc.isCuQpDeltaCoded) {
            int absd = decodeCuQpDeltaAbs(sc);
            int sign = 0;
            if (absd != 0) sign = sc.cabac.decodeBypass();
            sc.isCuQpDeltaCoded = true;
            long delta = (long) absd * (1 - 2L * sign);
            long qpBd = 6L * (bitDepthY(sc.sps) - 8);
            if (delta < -(26 + qpBd / 2) || delta > 25 + qpBd / 2) return -1;
            sc.cuQpDelta = (int) delta;
            decodeQuantParams(sc, x0, sc.cuBaseX, sc.cuBaseY);
            storeQpy(sc, sc.cuBaseX, sc.cuBaseY, sc.cuLog2Size, sc.currentQpy);
            HevcDeblock.storeDeblockQp(
                sc.deblockQp, sc.deblockStride, sc.deblockN,
                sc.cuBaseX, sc.cuBaseY, 1 << sc.cuLog2Size,
                (byte) sc.currentQpy);
        }

        if (sc.sh.cuChromaQpOffsetEnabledFlag && (cbfCb != 0 || cbfCr != 0)
            && !sc.cuTransquantBypass
            && !sc.isCuChromaQpOffsetCoded) {
            boolean enabled = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_CU_CHROMA_QP_OFFSET_FLAG]) != 0;
            int idx = 0;
            if (enabled && sc.pps.chromaQpOffsetListLen > 1) {
                while (idx < 5 && sc.cabac.decodeBin(sc.models[HevcCabac.CTX_CU_CHROMA_QP_OFFSET_IDX]) != 0)
                    idx++;
            }
            if (idx >= sc.pps.chromaQpOffsetListLen) return -1;
            sc.isCuChromaQpOffsetCoded = true;
            sc.cuQpOffsetCb = enabled ? sc.pps.cbQpOffsetList[idx] : 0;
            sc.cuQpOffsetCr = enabled ? sc.pps.crQpOffsetList[idx] : 0;
            decodeQuantParams(sc, x0, sc.cuBaseX, sc.cuBaseY);
        }

        int lumaMode = getIntraMode(sc, x0, y0, false);
        int sis = sc.sps.intraSmoothingDisabledFlag
            ? -1 : (sc.sps.strongIntraSmoothingEnabledFlag ? 1 : 0);
        if (sc.cuPredMode == HevcIntra.PRED_INTRA &&
            predictIntraBlock(sc, x0, y0, log2Size, lumaMode, 0, sis) != 0)
            return -1;
        int scan = sc.cuPredMode == HevcIntra.PRED_INTRA
            ? HevcResidual.getScanOrder(log2Size, lumaMode, 0, false)
            : HevcResidual.SCAN_DIAG;
        if (cbfLuma) {
            if (decodeAndApplyResidual(sc, x0, y0, log2Size, 0, scan, lumaMode, 0) != 0)
                return -1;
        } else if (sc.lumaResidual != null) {
            sc.lumaResidualLog2 = 0;
            sc.lumaResidual[0] = 0;
        }

        int tuSize = 1 << log2Size;
        HevcDeblock.markTuBoundary(sc.deblockFlags, sc.deblockStride, sc.deblockN, x0, y0, tuSize);
        HevcDeblock.storeDeblockQp(sc.deblockQp, sc.deblockStride, sc.deblockN, x0, y0, tuSize, (byte) sc.currentQpy);
        storeCbf(sc, x0, y0, tuSize, cbfLuma);

        boolean is444 = sc.frame.chromaFormat == 3;
        boolean chromaHere = is444 || log2Size >= 3;
        if (chromaHere && chromaArrayType(sc.sps) != 0) {
            if (decodeChromaForTu(sc, x0, y0, log2Size, cbfCb, cbfCr, cbfLuma, lumaMode, sis) != 0)
                return -1;
        }
        return 0;
    }

    private static int decodeTtInner(SliceCtx sc, int x0, int y0,
                                     int log2Size, int trafoDepth,
                                     boolean intraSplit, boolean interSplit,
                                     int cbfCbParent, int cbfCrParent) {
        int maxDepth = sc.cuPredMode == HevcIntra.PRED_INTRA
            ? (sc.sps.maxTransformHierarchyDepthIntra + (intraSplit ? 1 : 0))
            : sc.sps.maxTransformHierarchyDepthInter;
        int log2Min = sc.sps.log2MinTbSize;
        int log2Max = sc.sps.log2MaxTbSize;

        if (log2Size < 2 || log2Size > 6 || trafoDepth > 8) return -1;
        if (log2Min < 2) log2Min = 2;
        if (log2Max > 5) log2Max = 5;
        if (log2Max < log2Min) log2Max = log2Min;

        boolean split;
        if (log2Size <= log2Max && log2Size > log2Min && trafoDepth < maxDepth
            && !(intraSplit && trafoDepth == 0)) {
            int ctx = HevcCabac.CTX_SPLIT_TRANSFORM_FLAG + Math.min(5 - log2Size, 2);
            if (ctx < HevcCabac.CTX_SPLIT_TRANSFORM_FLAG) ctx = HevcCabac.CTX_SPLIT_TRANSFORM_FLAG;
            split = sc.cabac.decodeBin(sc.models[ctx]) != 0;
        } else if ((log2Size > log2Max || (intraSplit && trafoDepth == 0) || (interSplit && trafoDepth == 0))
                   && log2Size > log2Min) {
            split = true;
        } else {
            split = false;
        }

        int cat = chromaArrayType(sc.sps);
        int cbfCb, cbfCr;
        int[] outCbf = new int[1];
        if (cat == 0) {
            cbfCb = 0;
            cbfCr = 0;
        } else if (log2Size > 2 || cat == 3) {
            if (decodeCbfChromaFlags(sc, log2Size, trafoDepth, split, cat, cbfCbParent, outCbf) != 0)
                return -1;
            cbfCb = outCbf[0];
            if (decodeCbfChromaFlags(sc, log2Size, trafoDepth, split, cat, cbfCrParent, outCbf) != 0)
                return -1;
            cbfCr = outCbf[0];
        } else {
            cbfCb = cbfCbParent;
            cbfCr = cbfCrParent;
        }

        if (split) {
            int half = 1 << (log2Size - 1);
            int nd = trafoDepth + 1;
            int nl = log2Size - 1;
            if (decodeTtInner(sc, x0, y0, nl, nd, intraSplit, interSplit, cbfCb, cbfCr) != 0)
                return -1;
            if (decodeTtInner(sc, x0 + half, y0, nl, nd, intraSplit, interSplit, cbfCb, cbfCr) != 0)
                return -1;
            if (decodeTtInner(sc, x0, y0 + half, nl, nd, intraSplit, interSplit, cbfCb, cbfCr) != 0)
                return -1;
            if (decodeTtInner(sc, x0 + half, y0 + half, nl, nd, intraSplit, interSplit, cbfCb, cbfCr) != 0)
                return -1;

            if (log2Size == 3 && sc.frame.chromaFormat != 3 && cat != 0) {
                int sis = sc.sps.intraSmoothingDisabledFlag
                    ? -1 : (sc.sps.strongIntraSmoothingEnabledFlag ? 1 : 0);
                int lm = getIntraMode(sc, x0, y0, false);
                if (decodeChromaForTu(sc, x0, y0, 2, cbfCb, cbfCr, false, lm, sis) != 0)
                    return -1;
            }
        } else {
            if (decodeTuLeaf(sc, x0, y0, log2Size, trafoDepth, cbfCb, cbfCr) != 0)
                return -1;
        }
        return 0;
    }

    private static int pcmReadBits(HevcCabac c, int[] bitPos, int n, short[] out) {
        if (c == null || bitPos == null || out == null || n < 1 || n > 16)
            return -1;
        int totalBits = c.len * 8;
        if (bitPos[0] > totalBits || n > totalBits - bitPos[0])
            return -1;
        int v = 0;
        for (int i = 0; i < n; i++) {
            int p = bitPos[0] + i;
            v = (v << 1) | (((c.data[p >> 3] & 0xFF) >> (7 - (p & 7))) & 1);
        }
        bitPos[0] += n;
        out[0] = (short) v;
        return 0;
    }

    private static short pcmScaleSample(short sample, int pcmDepth, int frameDepth) {
        int s = sample & 0xFFFF;
        if (pcmDepth < frameDepth)
            return (short) (s << (frameDepth - pcmDepth));
        if (pcmDepth > frameDepth)
            return (short) (s >>> (pcmDepth - frameDepth));
        return sample;
    }

    private static int decodePcmPlane(SliceCtx sc, short[] plane, int stride,
                                      int planeW, int planeH, int x0, int y0,
                                      int width, int height, int pcmDepth,
                                      int frameDepth, int[] bitPos) {
        short[] sample = new short[1];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                if (pcmReadBits(sc.cabac, bitPos, pcmDepth, sample) != 0)
                    return -1;
                if (plane != null && x0 + x < planeW && y0 + y < planeH)
                    plane[(y0 + y) * stride + x0 + x] = pcmScaleSample(sample[0], pcmDepth, frameDepth);
            }
        }
        return 0;
    }

    private static void markFilterExclusion(SliceCtx sc, int x0, int y0, int size) {
        int bx = x0 / 4;
        int by = y0 / 4;
        int n4 = size / 4;
        sc.hasFilterExclusions = true;
        for (int dy = 0; dy < n4; dy++) {
            for (int dx = 0; dx < n4; dx++) {
                int idx = (by + dy) * sc.deblockStride + bx + dx;
                if (idx < sc.deblockN) sc.pcmMap[idx] = 1;
            }
        }
    }

    private static int decodePcmCu(SliceCtx sc, int x0, int y0, int log2Cb) {
        Heic.Frame f = sc.frame;
        int cbSize = 1 << log2Cb;
        int pcmYDepth = sc.sps.pcmSampleBitDepthLumaMinus1 + 1;
        int pcmCDepth = sc.sps.pcmSampleBitDepthChromaMinus1 + 1;
        int subX = 1, subY = 1;

        if (pcmYDepth < 1 || pcmYDepth > 16 || pcmCDepth < 1 || pcmCDepth > 16)
            return -1;
        int[] bitPos = {sc.cabac.bytePos * 8};
        if (decodePcmPlane(sc, f.y, f.yStride, f.width, f.height,
                           x0, y0, cbSize, cbSize, pcmYDepth,
                           bitDepthY(sc.sps), bitPos) != 0) {
            sc.hctx.error(Heic.Severity.ERROR, "truncated HEVC PCM samples");
            return -1;
        }

        if (f.chromaFormat != 0) {
            if (f.chromaFormat == 1 || f.chromaFormat == 2) subX = 2;
            if (f.chromaFormat == 1) subY = 2;
            if (decodePcmPlane(sc, f.cb, f.cStride, f.cWidth, f.cHeight,
                               x0 / subX, y0 / subY,
                               cbSize / subX, cbSize / subY, pcmCDepth,
                               bitDepthC(sc.sps), bitPos) != 0 ||
                decodePcmPlane(sc, f.cr, f.cStride, f.cWidth, f.cHeight,
                               x0 / subX, y0 / subY,
                               cbSize / subX, cbSize / subY, pcmCDepth,
                               bitDepthC(sc.sps), bitPos) != 0) {
                sc.hctx.error(Heic.Severity.ERROR, "truncated HEVC PCM samples");
                return -1;
            }
        }

        sc.cabac.seek((bitPos[0] + 7) / 8);
        sc.cabac.reinit();

        storeIntraMode(sc, x0, y0, log2Cb, 1, false);
        storeIntraMode(sc, x0, y0, log2Cb, 1, true);
        HevcDeblock.markTuBoundary(sc.deblockFlags, sc.deblockStride, sc.deblockN, x0, y0, cbSize);
        HevcDeblock.storeDeblockQp(sc.deblockQp, sc.deblockStride, sc.deblockN, x0, y0, cbSize, (byte) sc.currentQpy);
        if (sc.sps.pcmLoopFilterDisabledFlag)
            markFilterExclusion(sc, x0, y0, cbSize);
        return 0;
    }

    private static int decodeCodingUnit(SliceCtx sc, int x0, int y0, int log2Cb, int ctDepth) {
        int cbSize = 1 << log2Cb;
        boolean partNxn = false;
        boolean isIntraSlice = sc.sh.sliceType == HevcCabac.SLICE_I;
        boolean cuSkip = false;

        sc.cuBaseX = x0;
        sc.cuBaseY = y0;
        sc.cuLog2Size = log2Cb;
        decodeQuantParams(sc, x0, x0, y0);
        storeQpy(sc, x0, y0, log2Cb, sc.currentQpy);
        setCtDepth(sc, x0, y0, log2Cb, ctDepth);

        sc.cuTransquantBypass = false;
        if (sc.pps.transquantBypassEnabledFlag)
            sc.cuTransquantBypass = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_CU_TRANSQUANT_BYPASS_FLAG]) != 0;
        if (sc.cuTransquantBypass)
            markFilterExclusion(sc, x0, y0, cbSize);

        if (!isIntraSlice) cuSkip = decodeCuSkip(sc, x0, y0);
        if (cuSkip) {
            Pu pu = new Pu(x0, y0, cbSize, cbSize);
            sc.cuPredMode = HevcIntra.PRED_SKIP;
            storePredMode(sc, x0, y0, cbSize, cbSize, HevcIntra.PRED_SKIP);
            PbCoding coding = decodeInterPu(sc, true, ctDepth, cbSize, cbSize);
            Heic.PbMotion motion = resolveMotion(sc, coding, pu, x0, y0, cbSize, 0, HEIC_PART_2NX2N);
            storeMotion(sc, x0, y0, cbSize, cbSize, motion);
            if (applyMotion(sc, pu, motion) != 0) return -1;
            HevcDeblock.markTuBoundary(sc.deblockFlags, sc.deblockStride, sc.deblockN, x0, y0, cbSize);
            HevcDeblock.storeDeblockQp(sc.deblockQp, sc.deblockStride, sc.deblockN, x0, y0, cbSize, (byte) sc.currentQpy);
            return 0;
        }

        if (!isIntraSlice) {
            sc.cuPredMode = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_PRED_MODE_FLAG]) != 0
                ? HevcIntra.PRED_INTRA
                : HevcIntra.PRED_INTER;
        } else {
            sc.cuPredMode = HevcIntra.PRED_INTRA;
        }
        storePredMode(sc, x0, y0, cbSize, cbSize, sc.cuPredMode);

        if (sc.cuPredMode == HevcIntra.PRED_INTRA && log2Cb == sc.sps.log2MinCbSize) {
            int pm = decodePartModeIntra(sc, log2Cb);
            if (pm < 0) return -1;
            partNxn = (pm != 0);
        }

        if (sc.cuPredMode == HevcIntra.PRED_INTRA && sc.sps.pcmEnabledFlag) {
            int log2Min = sc.sps.log2MinPcmLumaCodingBlockSizeMinus3 + 3;
            int log2Max = log2Min + sc.sps.log2DiffMaxMinPcmLumaCodingBlockSize;
            if (!partNxn && log2Min >= 3 && log2Max <= 6 && log2Cb >= log2Min && log2Cb <= log2Max) {
                if (sc.cabac.decodeTerminate() != 0) {
                    return decodePcmCu(sc, x0, y0, log2Cb);
                }
            }
        }

        if (sc.cuPredMode == HevcIntra.PRED_INTRA) {
            if (!partNxn) {
                boolean prev = decodePrevIntraFlag(sc);
                int luma0 = deriveIntraLuma(sc, x0, y0, prev);
                storeIntraMode(sc, x0, y0, log2Cb, luma0, false);
                int chroma = decodeIntraChroma(sc, luma0);
                storeIntraMode(sc, x0, y0, log2Cb, chroma, true);
            } else {
                int half = cbSize / 2;
                int log2Pu = log2Cb - 1;
                boolean[] pf = new boolean[4];
                int[] lm = new int[4];
                for (int i = 0; i < 4; i++) pf[i] = decodePrevIntraFlag(sc);
                lm[0] = deriveIntraLuma(sc, x0, y0, pf[0]);
                storeIntraMode(sc, x0, y0, log2Pu, lm[0], false);
                lm[1] = deriveIntraLuma(sc, x0 + half, y0, pf[1]);
                storeIntraMode(sc, x0 + half, y0, log2Pu, lm[1], false);
                lm[2] = deriveIntraLuma(sc, x0, y0 + half, pf[2]);
                storeIntraMode(sc, x0, y0 + half, log2Pu, lm[2], false);
                lm[3] = deriveIntraLuma(sc, x0 + half, y0 + half, pf[3]);
                storeIntraMode(sc, x0 + half, y0 + half, log2Pu, lm[3], false);
                if (chromaArrayType(sc.sps) == 3) {
                    int cm;
                    cm = decodeIntraChroma(sc, lm[0]);
                    storeIntraMode(sc, x0, y0, log2Pu, cm, true);
                    cm = decodeIntraChroma(sc, lm[1]);
                    storeIntraMode(sc, x0 + half, y0, log2Pu, cm, true);
                    cm = decodeIntraChroma(sc, lm[2]);
                    storeIntraMode(sc, x0, y0 + half, log2Pu, cm, true);
                    cm = decodeIntraChroma(sc, lm[3]);
                    storeIntraMode(sc, x0 + half, y0 + half, log2Pu, cm, true);
                } else {
                    int chroma = decodeIntraChroma(sc, lm[0]);
                    storeIntraMode(sc, x0, y0, log2Cb, chroma, true);
                }
                if (sc.deblockFlags != null) {
                    HevcDeblock.markPbBoundary(sc.deblockFlags, sc.deblockStride, sc.deblockN, x0 + half, y0, half, cbSize, true);
                    HevcDeblock.markPbBoundary(sc.deblockFlags, sc.deblockStride, sc.deblockN, x0, y0 + half, cbSize, half, false);
                }
            }
            return decodeTtInner(sc, x0, y0, log2Cb, 0, partNxn, false, 1, 1);
        }

        int partMode = decodePartModeInter(sc, log2Cb);
        Pu[] pus = new Pu[4];
        int nPu = partitionToPus(partMode, x0, y0, cbSize, pus);
        if (nPu <= 0) return -1;
        boolean anyMerge = false;
        for (int i = 0; i < nPu; i++) {
            PbCoding coding = decodeInterPu(sc, false, ctDepth, pus[i].w, pus[i].h);
            Heic.PbMotion motion = resolveMotion(sc, coding, pus[i], x0, y0, cbSize, i, partMode);
            anyMerge |= coding.mergeFlag;
            storeMotion(sc, pus[i].x, pus[i].y, pus[i].w, pus[i].h, motion);
            if (applyMotion(sc, pus[i], motion) != 0) return -1;
        }
        markInterPbBoundaries(sc, partMode, x0, y0, cbSize);
        boolean hasResidual = (partMode == HEIC_PART_2NX2N && anyMerge) ? true : decodeRqtRootCbf(sc);
        if (hasResidual) {
            boolean interSplit = sc.sps.maxTransformHierarchyDepthInter == 0 && partMode != HEIC_PART_2NX2N;
            return decodeTtInner(sc, x0, y0, log2Cb, 0, false, interSplit, 1, 1);
        }
        HevcDeblock.markTuBoundary(sc.deblockFlags, sc.deblockStride, sc.deblockN, x0, y0, cbSize);
        HevcDeblock.storeDeblockQp(sc.deblockQp, sc.deblockStride, sc.deblockN, x0, y0, cbSize, (byte) sc.currentQpy);
        return 0;
    }

    private static int decodeCqt(SliceCtx sc, int x0, int y0, int log2Cb, int ctDepth) {
        int pw = sc.sps.picWidthInLumaSamples;
        int ph = sc.sps.picHeightInLumaSamples;
        int log2Min = sc.sps.log2MinCbSize;

        if (log2Cb < 3 || log2Cb > 6 || log2Cb < log2Min || ctDepth > 6)
            return -1;
        int cb = 1 << log2Cb;

        boolean split;
        if (x0 + cb <= pw && y0 + cb <= ph && log2Cb > log2Min)
            split = decodeSplitCu(sc, x0, y0, ctDepth);
        else if (log2Cb > log2Min)
            split = true;
        else
            split = false;

        int log2Qg = sc.sps.log2CtbSize > sc.pps.diffCuQpDeltaDepth
            ? (sc.sps.log2CtbSize - sc.pps.diffCuQpDeltaDepth)
            : 0;
        if (sc.pps.cuQpDeltaEnabledFlag && log2Cb >= log2Qg) {
            sc.isCuQpDeltaCoded = false;
            sc.cuQpDelta = 0;
        }
        int log2ChromaQg = sc.sps.log2CtbSize > sc.pps.diffCuChromaQpOffsetDepth
            ? (sc.sps.log2CtbSize - sc.pps.diffCuChromaQpOffsetDepth)
            : 0;
        if (sc.sh.cuChromaQpOffsetEnabledFlag && log2Cb >= log2ChromaQg)
            sc.isCuChromaQpOffsetCoded = false;

        if (split) {
            int half = cb / 2;
            int x1 = x0 + half, y1 = y0 + half;
            int child = log2Cb - 1;
            int nd = ctDepth + 1;
            if (decodeCqt(sc, x0, y0, child, nd) != 0) return -1;
            if (x1 < pw && decodeCqt(sc, x1, y0, child, nd) != 0) return -1;
            if (y1 < ph && decodeCqt(sc, x0, y1, child, nd) != 0) return -1;
            if (x1 < pw && y1 < ph && decodeCqt(sc, x1, y1, child, nd) != 0) return -1;
        } else {
            if (decodeCodingUnit(sc, x0, y0, log2Cb, ctDepth) != 0) return -1;
        }
        return 0;
    }

    private static int decodeSaoTypeIdx(SliceCtx sc) {
        int b0 = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_SAO_TYPE_IDX]);
        if (b0 == 0) return 0;
        return sc.cabac.decodeBypass() == 0 ? 1 : 2;
    }

    private static int decodeTuBypass(SliceCtx sc, int cMax) {
        for (int i = 0; i < cMax; i++) {
            if (sc.cabac.decodeBypass() == 0) return i;
        }
        return cMax;
    }

    private static int decodeSao(SliceCtx sc, int xCtbPx, int yCtbPx) {
        int ctb = ctbSizePx(sc.sps);
        int xCtb = xCtbPx / ctb, yCtb = yCtbPx / ctb;
        boolean mergeLeft = false, mergeUp = false;
        HevcSao.SaoInfo info = new HevcSao.SaoInfo();
        int picW = sc.sps.picWidthInCtbs;
        int addrRs = yCtb * picW + xCtb;
        HevcIntra.CtbFilterInfo current = sc.filterMap[addrRs];

        if (xCtb > 0) {
            HevcIntra.CtbFilterInfo left = sc.filterMap[addrRs - 1];
            if (left.sliceAddress == current.sliceAddress && left.tileId == current.tileId)
                mergeLeft = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_SAO_MERGE_FLAG]) != 0;
        }
        if (yCtb > 0 && !mergeLeft) {
            HevcIntra.CtbFilterInfo up = sc.filterMap[addrRs - picW];
            if (up.sliceAddress == current.sliceAddress && up.tileId == current.tileId)
                mergeUp = sc.cabac.decodeBin(sc.models[HevcCabac.CTX_SAO_MERGE_FLAG]) != 0;
        }

        if (mergeLeft) {
            info.copyFrom(sc.saoMap[yCtb * sc.saoStride + (xCtb - 1)]);
        } else if (mergeUp) {
            info.copyFrom(sc.saoMap[(yCtb - 1) * sc.saoStride + xCtb]);
        } else {
            boolean isMono = sc.sps.chromaFormatIdc == 0;
            int nChroma = isMono ? 1 : 3;
            int saoTypeLuma = 0, saoTypeChroma = 0, eoChroma = 0;
            for (int cIdx = 0; cIdx < nChroma; cIdx++) {
                boolean should = (sc.sh.sliceSaoLumaFlag && cIdx == 0)
                                 || (sc.sh.sliceSaoChromaFlag && cIdx > 0);
                if (!should) continue;
                int typeIdx;
                if (cIdx == 0) {
                    saoTypeLuma = decodeSaoTypeIdx(sc);
                    typeIdx = saoTypeLuma;
                } else if (cIdx == 1) {
                    saoTypeChroma = decodeSaoTypeIdx(sc);
                    typeIdx = saoTypeChroma;
                } else {
                    typeIdx = saoTypeChroma;
                }
                info.saoTypeIdx[cIdx] = (byte) typeIdx;
                if (typeIdx != 0) {
                    int bd = cIdx == 0 ? bitDepthY(sc.sps) : bitDepthC(sc.sps);
                    int cMax = (1 << (Math.min(bd, 10) - 5)) - 1;
                    int scale = 1 << (cIdx == 0
                        ? sc.pps.log2SaoOffsetScaleLuma
                        : sc.pps.log2SaoOffsetScaleChroma);
                    int[] offs = new int[4];
                    for (int e = 0; e < 4; e++) offs[e] = decodeTuBypass(sc, cMax);
                    if (typeIdx == 1) {
                        for (int e = 0; e < 4; e++) {
                            if (offs[e] != 0) {
                                int sign = sc.cabac.decodeBypass();
                                short val = (short) (offs[e] * scale);
                                info.saoOffsetVal[cIdx][e] = sign != 0 ? (short) -val : val;
                            }
                        }
                        info.saoBandPosition[cIdx] = (byte) sc.cabac.decodeBypassBits(5);
                    } else {
                        for (int e = 0; e < 4; e++)
                            info.saoOffsetVal[cIdx][e] = (short) (offs[e] * scale);
                        if (cIdx <= 1) {
                            int eo = sc.cabac.decodeBypassBits(2);
                            if (cIdx == 0) info.saoEoClass[0] = (byte) eo;
                            else {
                                eoChroma = eo;
                                info.saoEoClass[1] = (byte) eo;
                            }
                        } else {
                            info.saoEoClass[2] = (byte) eoChroma;
                        }
                    }
                }
            }
        }
        sc.saoMap[yCtb * sc.saoStride + xCtb] = info;
        return 0;
    }

    private static int decodeCtu(SliceCtx sc, int xCtb, int yCtb) {
        if (sc.pps.cuQpDeltaEnabledFlag) {
            sc.isCuQpDeltaCoded = false;
            sc.cuQpDelta = 0;
        }
        if (sc.sh.sliceSaoLumaFlag || sc.sh.sliceSaoChromaFlag) {
            if (decodeSao(sc, xCtb, yCtb) != 0) return -1;
        }
        return decodeCqt(sc, xCtb, yCtb, sc.sps.log2CtbSize, 0);
    }

    private static void sliceCtxSetRefs(SliceCtx sc,
                                        Heic.Frame[] l0, int nL0,
                                        Heic.Frame[] l1, int nL1) {
        for (int list = 0; list < 2; list++)
            Arrays.fill(sc.refs[list], null);
        if (nL0 < 0) nL0 = 0;
        if (nL1 < 0) nL1 = 0;
        if (nL0 > Heic.MAX_REF_PICS) nL0 = Heic.MAX_REF_PICS;
        if (nL1 > Heic.MAX_REF_PICS) nL1 = Heic.MAX_REF_PICS;
        sc.nRefs[0] = nL0;
        sc.nRefs[1] = nL1;
        for (int i = 0; l0 != null && i < nL0; i++) sc.refs[0][i] = l0[i];
        for (int i = 0; l1 != null && i < nL1; i++) sc.refs[1][i] = l1[i];
    }

    private static int sliceCtxEnsureInter(SliceCtx sc) {
        if (sc == null || sc.hctx == null || sc.sps == null) return -1;
        int puN = sc.intraModeN;
        if (sc.predModeMap == null) {
            sc.predModeMap = new byte[puN];
        }
        if (sc.mvInfo == null) {
            sc.mvInfo = new Heic.PbMotion[puN];
        }
        if (sc.mcInternal == null) {
            sc.mcInternal = new short[6 * 64 * 64];
        }
        return 0;
    }

    private static int sliceCtxInit(SliceCtx sc, HeicContext ctx, HevcParams.Sps sps,
                                    HevcParams.Pps pps, HevcSlice.SliceHeader sh,
                                    Heic.Frame[] l0, int nL0,
                                    Heic.Frame[] l1, int nL1,
                                    Heic.Frame frame) {
        int minCb = 1 << sps.log2MinCbSize;
        int minPu = minPuSize(sps);
        int minTb = 1 << sps.log2MinTbSize;

        sc.hctx = ctx;
        sc.sps = sps;
        sc.pps = pps;
        sc.sh = sh;
        sc.frame = frame;
        sliceCtxSetRefs(sc, l0, nL0, l1, nL1);

        sc.currentQgX = -1;
        sc.currentQgY = -1;
        sc.currentQpy = sh.sliceQpY;
        sc.lastQpyInPrevQg = sh.sliceQpY;
        sc.qpY = sh.sliceQpY;

        int ctW = (sps.picWidthInLumaSamples + minCb - 1) / minCb;
        int ctH = (sps.picHeightInLumaSamples + minCb - 1) / minCb;
        sc.ctDepthStride = ctW;
        int ctN = ctW * ctH;
        sc.ctDepthN = ctN;
        sc.ctDepthMap = new byte[ctN];
        Arrays.fill(sc.ctDepthMap, (byte) 0xFF);

        int puW = (sps.picWidthInLumaSamples + minPu - 1) / minPu;
        int puH = (sps.picHeightInLumaSamples + minPu - 1) / minPu;
        sc.intraModeStride = puW;
        int puN = puW * puH;
        sc.intraModeN = puN;
        sc.intraModeMap = new byte[puN];
        sc.intraChromaModeMap = new byte[puN];
        Arrays.fill(sc.intraModeMap, (byte) 1);
        Arrays.fill(sc.intraChromaModeMap, (byte) 1);

        if (sh.sliceType != HevcCabac.SLICE_I || pps.constrainedIntraPredFlag) {
            sc.predModeMap = new byte[puN];
        }
        if (sh.sliceType != HevcCabac.SLICE_I) {
            sc.mvInfo = new Heic.PbMotion[puN];
        }

        int qpW = (sps.picWidthInLumaSamples + minTb - 1) / minTb;
        int qpH = (sps.picHeightInLumaSamples + minTb - 1) / minTb;
        sc.qpMapStride = qpW;
        int qpN = qpW * qpH;
        sc.qpMapN = qpN;
        sc.qpMap = new byte[qpN];
        Arrays.fill(sc.qpMap, (byte) sh.sliceQpY);

        sc.saoStride = sps.picWidthInCtbs;
        int saoN = sps.picWidthInCtbs * sps.picHeightInCtbs;
        sc.saoMap = new HevcSao.SaoInfo[saoN];
        sc.filterMap = new HevcIntra.CtbFilterInfo[saoN];
        for (int i = 0; i < saoN; i++) {
            sc.saoMap[i] = new HevcSao.SaoInfo();
            sc.filterMap[i] = new HevcIntra.CtbFilterInfo();
            sc.filterMap[i].sliceAddress = -1;
        }

        sc.deblockStride = (sps.picWidthInLumaSamples + 3) / 4;
        int dbH = (sps.picHeightInLumaSamples + 3) / 4;
        int dbN = sc.deblockStride * dbH;
        sc.deblockN = dbN;
        sc.deblockFlags = new byte[dbN];
        sc.cbfMap = new byte[dbN];
        sc.pcmMap = new byte[dbN];
        sc.deblockQp = new byte[dbN];
        Arrays.fill(sc.deblockQp, (byte) sh.sliceQpY);

        sc.residualBuf = new short[HevcResidual.MAX_COEFF];
        if (pps.crossComponentPredictionEnabledFlag)
            sc.lumaResidual = new int[HevcResidual.MAX_COEFF];
        sc.coeff = new HevcResidual.CoeffBuf();
        sc.mcScratch = new int[72 * 72];
        if (sh.sliceType != HevcCabac.SLICE_I) {
            sc.mcInternal = new short[6 * 64 * 64];
        }
        return 0;
    }

    private static int ebspToRbsp(int[] eps, int nEp, int ebspOff) {
        int count = 0;
        for (int i = 0; i < nEp; i++) {
            if (eps[i] < ebspOff) count++;
            else break;
        }
        return ebspOff - count;
    }

    private static int computeTileBd(HevcParams.Pps pps, int picW, int picH,
                                     int[] colBd, int[] rowBd,
                                     int[] nCols, int[] nRows) {
        int nc = pps.numTileColumnsMinus1 + 1;
        int nr = pps.numTileRowsMinus1 + 1;
        if (nc <= 0 || nr <= 0 || nc > 64 || nr > 64) return -1;
        if (picW <= 0 || picH <= 0) return -1;
        nCols[0] = nc;
        nRows[0] = nr;
        if (pps.uniformSpacingFlag) {
            for (int i = 0; i <= nc; i++) colBd[i] = (i * picW) / nc;
            for (int i = 0; i <= nr; i++) rowBd[i] = (i * picH) / nr;
        } else {
            int pos = 0;
            colBd[0] = 0;
            for (int i = 0; i < nc - 1 && pps.columnWidthMinus1 != null; i++) {
                pos = pos + (pps.columnWidthMinus1[i] & 0xFFFF) + 1;
                if (pos > picW) pos = picW;
                colBd[i + 1] = pos;
            }
            colBd[nc] = picW;
            pos = 0;
            rowBd[0] = 0;
            for (int i = 0; i < nr - 1 && pps.rowHeightMinus1 != null; i++) {
                pos = pos + (pps.rowHeightMinus1[i] & 0xFFFF) + 1;
                if (pos > picH) pos = picH;
                rowBd[i + 1] = pos;
            }
            rowBd[nr] = picH;
        }
        return 0;
    }

    private static int getTileId(int[] colBd, int nCols,
                                 int[] rowBd, int nRows,
                                 int cx, int cy) {
        int tc = 0, tr = 0;
        for (int i = 0; i < nCols; i++) {
            if (cx >= colBd[i] && cx < colBd[i + 1]) {
                tc = i;
                break;
            }
        }
        for (int i = 0; i < nRows; i++) {
            if (cy >= rowBd[i] && cy < rowBd[i + 1]) {
                tr = i;
                break;
            }
        }
        return tr * nCols + tc;
    }

    private static int buildTileScan(int[] colBd, int nCols,
                                     int[] rowBd, int nRows,
                                     SliceWork work) {
        int total = 0;
        for (int tr = 0; tr < nRows; tr++) {
            for (int tc = 0; tc < nCols; tc++) {
                int h = Math.max(0, rowBd[tr + 1] - rowBd[tr]);
                int w = Math.max(0, colBd[tc + 1] - colBd[tc]);
                total += h * w;
            }
        }
        int[] scan = new int[total * 2];
        int n = 0;
        for (int tr = 0; tr < nRows; tr++) {
            for (int tc = 0; tc < nCols; tc++) {
                for (int cy = rowBd[tr]; cy < rowBd[tr + 1]; cy++) {
                    for (int cx = colBd[tc]; cx < colBd[tc + 1]; cx++) {
                        scan[n++] = cx;
                        scan[n++] = cy;
                    }
                }
            }
        }
        work.tileScan = scan;
        work.tileScanN = n / 2;
        return 0;
    }

    public static HevcPicture pictureNew(HeicContext ctx, HevcParams.Sps sps, HevcParams.Pps pps,
                                         HevcSlice.SliceHeader sh,
                                         Heic.Frame[] l0, int nL0,
                                         Heic.Frame[] l1, int nL1,
                                         Heic.Frame out) {
        if (ctx == null || sps == null || pps == null || sh == null || out == null
            || sps.picSizeInCtbs <= 0)
            return null;
        int total = sps.picSizeInCtbs;

        HevcPicture picture = new HevcPicture();
        SliceWork work = picture.work;
        work.ctx = ctx;
        work.sh = new HevcSlice.SliceHeader();
        work.sh.copyFrom(sh);
        work.filterSh = new HevcSlice.SliceHeader();
        work.filterSh.copyFrom(work.sh);
        if (sliceCtxInit(work.sc, ctx, sps, pps, work.sh, l0, nL0, l1, nL1, out) != 0)
            return null;
        work.ctbDecoded = new byte[total];
        work.nCols = 1;
        work.nRows = 1;

        if (pps.tilesEnabledFlag) {
            int[] nc = new int[1], nr = new int[1];
            if (computeTileBd(pps, sps.picWidthInCtbs, sps.picHeightInCtbs,
                              work.colBd, work.rowBd, nc, nr) != 0)
                return null;
            work.nCols = nc[0];
            work.nRows = nr[0];
            if (buildTileScan(work.colBd, work.nCols, work.rowBd, work.nRows, work) != 0)
                return null;
        }
        return picture;
    }

    public static int pictureDecodeSegment(HevcPicture picture, HevcSlice.SliceHeader sh,
                                           byte[] data, int dataOff, int len,
                                           int[] epPositions, int nEp,
                                           Heic.Frame[] l0, int nL0,
                                           Heic.Frame[] l1, int nL1,
                                           Heic.Abort ab) {
        if (picture == null || sh == null || data == null) return -1;
        SliceWork work = picture.work;
        SliceCtx sc = work.sc;
        HeicContext ctx = sc.hctx;
        HevcParams.Sps sps = sc.sps;
        HevcParams.Pps pps = sc.pps;
        Heic.Frame out = sc.frame;
        if (ctx == null || sps == null || pps == null || out == null || work.finished) return -1;
        if (sh.sliceType != HevcCabac.SLICE_I && (l0 == null || nL0 <= 0)) {
            ctx.error(Heic.Severity.ERROR, "predictive slice missing L0 reference frame");
            return -1;
        }
        if (sh.sliceType == HevcCabac.SLICE_B && (l1 == null || nL1 <= 0)) {
            ctx.error(Heic.Severity.ERROR, "B-slice missing L1 reference frame");
            return -1;
        }
        if (sh.sliceType != HevcCabac.SLICE_I && sliceCtxEnsureInter(sc) != 0) {
            ctx.error(Heic.Severity.ERROR, "failed to allocate inter-prediction maps");
            return -1;
        }
        int total = sps.picSizeInCtbs;
        int start = sh.sliceSegmentAddress;
        if (total == 0 || start < 0 || start >= total) {
            ctx.error(Heic.Severity.ERROR, "slice_segment_address out of range");
            return -1;
        }
        if (work.ctbDecoded[start] != 0) {
            ctx.error(Heic.Severity.ERROR, "overlapping slice segment address %d", start);
            return -1;
        }

        work.sh = new HevcSlice.SliceHeader();
        work.sh.copyFrom(sh);
        sc.sh = work.sh;
        sliceCtxSetRefs(sc, l0, nL0, l1, nL1);
        byte[] sliceBytes = (dataOff == 0 && len == data.length)
            ? data
            : Arrays.copyOfRange(data, dataOff, dataOff + len);
        if (sc.cabac.init(sliceBytes, 0, len) != 0) return -1;

        int picW = sps.picWidthInCtbs;
        int picH = sps.picHeightInCtbs;
        int ctbSz = ctbSizePx(sps);
        boolean tiles = pps.tilesEnabledFlag;
        boolean wpp = pps.entropyCodingSyncEnabledFlag;
        int tileScanPos = 0;
        boolean tileStart = false;

        if (tiles) {
            boolean foundStart = false;
            for (int i = 0; i < work.tileScanN; i++) {
                if (work.tileScan[i * 2] == start % picW &&
                    work.tileScan[i * 2 + 1] == start / picW) {
                    tileScanPos = i;
                    foundStart = true;
                    break;
                }
            }
            if (!foundStart) return -1;
            sc.ctbX = work.tileScan[tileScanPos * 2];
            sc.ctbY = work.tileScan[tileScanPos * 2 + 1];
            if (tileScanPos == 0) {
                tileStart = true;
            } else {
                int prevX = work.tileScan[(tileScanPos - 1) * 2];
                int prevY = work.tileScan[(tileScanPos - 1) * 2 + 1];
                tileStart = getTileId(work.colBd, work.nCols, work.rowBd, work.nRows, sc.ctbX, sc.ctbY)
                         != getTileId(work.colBd, work.nCols, work.rowBd, work.nRows, prevX, prevY);
            }
        } else {
            sc.ctbY = start / picW;
            sc.ctbX = start % picW;
        }

        if (!sh.dependentSliceSegmentFlag || tileStart) {
            HevcCabac.initContexts(sc.models, sh.sliceType, sh.cabacInitFlag, sh.sliceQpY);
        } else if (!work.haveSegment) {
            ctx.error(Heic.Severity.ERROR, "dependent slice precedes independent slice");
            return -1;
        }
        if (!sh.dependentSliceSegmentFlag) {
            sc.currentQpy = sh.sliceQpY;
            sc.lastQpyInPrevQg = sh.sliceQpY;
            sc.currentQgX = -1;
            sc.currentQgY = -1;
            sc.isCuQpDeltaCoded = false;
            sc.cuQpDelta = 0;
            sc.isCuChromaQpOffsetCoded = false;
            sc.cuQpOffsetCb = 0;
            sc.cuQpOffsetCr = 0;
            Arrays.fill(sc.statCoeff, 0);
            work.filterSh = new HevcSlice.SliceHeader();
            work.filterSh.copyFrom(work.sh);
        } else if (wpp && sc.ctbX == 0 && sc.ctbY > 0) {
            if (picW > 1 && work.wppHaveSaved) {
                HevcCabac.copyContextArray(sc.models, work.wppSaved);
                System.arraycopy(work.wppStatCoeff, 0, sc.statCoeff, 0, sc.statCoeff.length);
            } else if (picW == 1) {
                HevcCabac.initContexts(sc.models, sh.sliceType, sh.cabacInitFlag, sh.sliceQpY);
                Arrays.fill(sc.statCoeff, 0);
            }
        }
        work.haveSegment = true;

        int nEntry = 0, entryIdx = 0;
        if (sh.numEntryPointOffsets > 0 && sh.entryPointOffsets != null) {
            int cum = 0;
            nEntry = Math.min(sh.numEntryPointOffsets, 4096);
            for (int i = 0; i < nEntry; i++) {
                cum += sh.entryPointOffsets[i];
                work.entryCum[i] = cum;
            }
        }

        int ctb = 0;
        for (;;) {
            int x = sc.ctbX * ctbSz;
            int y = sc.ctbY * ctbSz;
            int prevX = sc.ctbX, prevY = sc.ctbY;
            int addrRs = sc.ctbY * picW + sc.ctbX;

            if (Heic.Abort.check(ab)) return -1;
            if (sc.cabac.overread()) {
                ctx.error(Heic.Severity.ERROR, "CABAC overread during CTU decode");
                return -1;
            }
            if (addrRs >= total || work.ctbDecoded[addrRs] != 0) {
                ctx.error(Heic.Severity.ERROR, "slice segment overlaps decoded CTU");
                return -1;
            }
            HevcIntra.CtbFilterInfo filter = sc.filterMap[addrRs];
            filter.sliceAddress = sh.sliceAddress;
            filter.tileId = tiles ? getTileId(work.colBd, work.nCols, work.rowBd, work.nRows, sc.ctbX, sc.ctbY) : 0;
            filter.loopFilterAcrossSlices = sh.sliceLoopFilterAcrossSlicesEnabledFlag;
            filter.deblockingDisabled = sh.sliceDeblockingFilterDisabledFlag;
            filter.betaOffset = sh.sliceBetaOffsetDiv2 * 2;
            filter.tcOffset = sh.sliceTcOffsetDiv2 * 2;
            if (decodeCtu(sc, x, y) != 0 || sc.cabac.error) {
                ctx.error(Heic.Severity.ERROR, "CTU decode failed at (%d,%d) ctu=%d", sc.ctbX, sc.ctbY, ctb);
                return -1;
            }
            work.ctbDecoded[addrRs] = 1;
            ctb++;

            if (wpp && sc.ctbX == 1 && sc.ctbY + 1 < picH) {
                HevcCabac.copyContextArray(work.wppSaved, sc.models);
                System.arraycopy(sc.statCoeff, 0, work.wppStatCoeff, 0, sc.statCoeff.length);
                work.wppHaveSaved = true;
            }

            int endFlag = sc.cabac.decodeTerminate();
            if (endFlag != 0) break;

            if (tiles) {
                tileScanPos++;
                if (tileScanPos >= work.tileScanN) break;
                sc.ctbX = work.tileScan[tileScanPos * 2];
                sc.ctbY = work.tileScan[tileScanPos * 2 + 1];
                int pt = getTileId(work.colBd, work.nCols, work.rowBd, work.nRows, prevX, prevY);
                int ct = getTileId(work.colBd, work.nCols, work.rowBd, work.nRows, sc.ctbX, sc.ctbY);
                if (ct != pt) {
                    sc.cabac.decodeTerminate();
                    if (entryIdx < nEntry) {
                        int ebsp = work.entryCum[entryIdx];
                        int rbsp = epPositions != null && nEp > 0
                            ? ebspToRbsp(epPositions, nEp, ebsp)
                            : ebsp;
                        sc.cabac.seek(rbsp);
                        sc.cabac.reinit();
                        entryIdx++;
                    }
                    HevcCabac.initContexts(sc.models, sh.sliceType, sh.cabacInitFlag, sh.sliceQpY);
                    sc.currentQpy = sh.sliceQpY;
                    sc.lastQpyInPrevQg = sh.sliceQpY;
                    sc.currentQgX = -1;
                    sc.currentQgY = -1;
                    sc.isCuQpDeltaCoded = false;
                    sc.cuQpDelta = 0;
                    sc.isCuChromaQpOffsetCoded = false;
                    sc.cuQpOffsetCb = 0;
                    sc.cuQpOffsetCr = 0;
                }
            } else {
                sc.ctbX++;
                if (sc.ctbX >= picW) {
                    sc.ctbX = 0;
                    sc.ctbY++;
                    if (wpp && sc.ctbY < picH) {
                        sc.cabac.decodeTerminate(); /* end_of_subset */
                        if (picW > 1 && work.wppHaveSaved) {
                            HevcCabac.copyContextArray(sc.models, work.wppSaved);
                            System.arraycopy(work.wppStatCoeff, 0, sc.statCoeff, 0, sc.statCoeff.length);
                        } else if (picW == 1) {
                            HevcCabac.initContexts(sc.models, sh.sliceType, sh.cabacInitFlag, sh.sliceQpY);
                            Arrays.fill(sc.statCoeff, 0);
                        }
                        if (entryIdx < nEntry) {
                            int ebsp = work.entryCum[entryIdx];
                            int rbsp = epPositions != null && nEp > 0
                                ? ebspToRbsp(epPositions, nEp, ebsp)
                                : ebsp;
                            sc.cabac.seek(rbsp);
                            sc.cabac.reinit();
                            entryIdx++;
                        }
                    }
                }
                if (sc.ctbY >= picH) break;
            }
        }

        ctx.error(Heic.Severity.INFO, "%c-slice decoded %d CTUs",
                  sh.sliceType == HevcCabac.SLICE_I ? 'I' : 'P', ctb);
        work.decodedCtbs += ctb;
        return 0;
    }

    public static int pictureFinish(HevcPicture picture) {
        if (picture == null) return -1;
        SliceWork work = picture.work;
        SliceCtx sc = work.sc;
        HeicContext ctx = sc.hctx;
        HevcParams.Sps sps = sc.sps;
        HevcParams.Pps pps = sc.pps;
        HevcSlice.SliceHeader sh = work.filterSh;
        Heic.Frame out = sc.frame;
        if (ctx == null || sps == null || pps == null || out == null || work.finished
            || !work.haveSegment
            || work.decodedCtbs != sps.picSizeInCtbs) {
            if (ctx != null && sps != null && work.decodedCtbs != sps.picSizeInCtbs)
                ctx.error(Heic.Severity.ERROR,
                          "incomplete HEVC picture: decoded %d of %d CTUs",
                          work.decodedCtbs, sps.picSizeInCtbs);
            return -1;
        }
        if (sh.sliceType != HevcCabac.SLICE_I) {
            for (int list = 0; list < 2; list++) {
                for (int i = 0; i < Heic.MAX_REF_PICS; i++)
                    out.refPoc[list][i] = Integer.MIN_VALUE;
                for (int i = 0; i < sc.nRefs[list] && i < Heic.MAX_REF_PICS; i++) {
                    if (sc.refs[list][i] != null && sc.refs[list][i].pocValid) {
                        out.refPoc[list][i] = sc.refs[list][i].poc;
                        out.refLongTerm[list][i] = (byte) (activeRefIsLongTerm(sc, list, i) ? 1 : 0);
                    }
                }
            }
        }

        int ctbSz = ctbSizePx(sps);
        boolean skipLf = System.getenv("HEIC_SKIP_LF") != null;
        if (!skipLf && sc.deblockFlags != null && sc.deblockQp != null) {
            HevcDeblock.applyDeblock(
                out, sc.deblockFlags, sc.deblockQp, sc.deblockStride,
                pps.ppsCbQpOffset, pps.ppsCrQpOffset,
                sc.filterMap, sps.picWidthInCtbs, ctbSz,
                pps.loopFilterAcrossTilesEnabledFlag,
                sh.sliceType == HevcCabac.SLICE_I ? null : sc.predModeMap,
                sh.sliceType == HevcCabac.SLICE_I ? null : sc.mvInfo,
                sc.intraModeStride, minPuSize(sps),
                sh.sliceType == HevcCabac.SLICE_I ? null : sc.cbfMap,
                sh.sliceType == HevcCabac.SLICE_I ? null : out.refPoc,
                sc.hasFilterExclusions ? sc.pcmMap : null);
        }
        if (!skipLf && sps.sampleAdaptiveOffsetEnabledFlag && sc.saoMap != null) {
            HevcSao.applySao(
                ctx, out, sc.saoMap, sps.picWidthInCtbs,
                sps.picHeightInCtbs, ctbSz,
                sc.filterMap, pps.loopFilterAcrossTilesEnabledFlag,
                sc.hasFilterExclusions ? sc.pcmMap : null,
                sc.deblockStride);
        }

        if (sh.sliceType != HevcCabac.SLICE_I) {
            out.motion = sc.mvInfo;
            out.motionPredMode = sc.predModeMap;
            out.motionN = sc.intraModeN;
            out.motionStride = sc.intraModeStride;
            out.motionMinPu = minPuSize(sps);
            sc.mvInfo = null;
            sc.predModeMap = null;
        }
        work.finished = true;
        return 0;
    }

    public static void pictureDestroy(HevcPicture picture) {
        // Managed by GC
    }
}
