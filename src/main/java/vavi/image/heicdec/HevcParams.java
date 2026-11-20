/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec;

import java.util.Arrays;

/**
 * HevcParams.
 * <p>
 * Port of hevc_params.c — SPS and PPS parsing.
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-19 nsano initial version <br>
 */
public class HevcParams {

    public static class ScalingList {
        public final byte[][][] coef = new byte[4][6][64];
        public final byte[][] dcCoef = new byte[2][6];
        public final byte[][][] factor4 = new byte[6][4][4];
        public final byte[][][] factor8 = new byte[6][8][8];
        public final byte[][][] factor16 = new byte[6][16][16];
        public final byte[][][] factor32 = new byte[6][32][32];

        public void copyFrom(ScalingList src) {
            for (int s = 0; s < 4; s++) {
                for (int m = 0; m < 6; m++) {
                    System.arraycopy(src.coef[s][m], 0, coef[s][m], 0, 64);
                }
            }
            for (int s = 0; s < 2; s++) {
                System.arraycopy(src.dcCoef[s], 0, dcCoef[s], 0, 6);
            }
            fillScalingFactors(this);
        }
    }

    public static class StRps {
        public final int[] deltaPocS0 = new int[Heic.MAX_REF_PICS];
        public final int[] deltaPocS1 = new int[Heic.MAX_REF_PICS];
        public final byte[] usedByCurrPicS0 = new byte[Heic.MAX_REF_PICS];
        public final byte[] usedByCurrPicS1 = new byte[Heic.MAX_REF_PICS];
        public int numNegativePics;
        public int numPositivePics;

        public void reset() {
            Arrays.fill(deltaPocS0, 0);
            Arrays.fill(deltaPocS1, 0);
            Arrays.fill(usedByCurrPicS0, (byte) 0);
            Arrays.fill(usedByCurrPicS1, (byte) 0);
            numNegativePics = 0;
            numPositivePics = 0;
        }

        public void copyFrom(StRps src) {
            System.arraycopy(src.deltaPocS0, 0, deltaPocS0, 0, Heic.MAX_REF_PICS);
            System.arraycopy(src.deltaPocS1, 0, deltaPocS1, 0, Heic.MAX_REF_PICS);
            System.arraycopy(src.usedByCurrPicS0, 0, usedByCurrPicS0, 0, Heic.MAX_REF_PICS);
            System.arraycopy(src.usedByCurrPicS1, 0, usedByCurrPicS1, 0, Heic.MAX_REF_PICS);
            numNegativePics = src.numNegativePics;
            numPositivePics = src.numPositivePics;
        }
    }

    public static class Sps {
        public int spsVideoParameterSetId;
        public int spsMaxSubLayersMinus1;
        public boolean spsTemporalIdNestingFlag;
        public int spsSeqParameterSetId;
        public int generalProfileIdc;
        public int generalLevelIdc;
        public int chromaFormatIdc;
        public boolean separateColourPlaneFlag;
        public int picWidthInLumaSamples;
        public int picHeightInLumaSamples;
        public boolean conformanceWindowFlag;
        public int confWinLeftOffset;
        public int confWinRightOffset;
        public int confWinTopOffset;
        public int confWinBottomOffset;
        public int bitDepthLumaMinus8;
        public int bitDepthChromaMinus8;
        public int log2MaxPicOrderCntLsbMinus4;
        public int log2MinLumaCodingBlockSizeMinus3;
        public int log2DiffMaxMinLumaCodingBlockSize;
        public int log2MinLumaTransformBlockSizeMinus2;
        public int log2DiffMaxMinLumaTransformBlockSize;
        public int maxTransformHierarchyDepthInter;
        public int maxTransformHierarchyDepthIntra;
        public boolean scalingListEnabledFlag;
        public boolean spsScalingListDataPresentFlag;
        public final ScalingList scalingList = new ScalingList();
        public boolean ampEnabledFlag;
        public boolean sampleAdaptiveOffsetEnabledFlag;
        public boolean pcmEnabledFlag;
        public boolean pcmLoopFilterDisabledFlag;
        public int pcmSampleBitDepthLumaMinus1;
        public int pcmSampleBitDepthChromaMinus1;
        public int log2MinPcmLumaCodingBlockSizeMinus3;
        public int log2DiffMaxMinPcmLumaCodingBlockSize;
        public int numShortTermRefPicSets;
        public final StRps[] shortTermRps = new StRps[Heic.MAX_ST_RPS];
        public boolean longTermRefPicsPresentFlag;
        public int numLongTermRefPicsSps;
        public final int[] ltRefPicPocLsbSps = new int[Heic.MAX_LT_REF_PICS_SPS];
        public final byte[] usedByCurrPicLtSpsFlag = new byte[Heic.MAX_LT_REF_PICS_SPS];
        public boolean spsTemporalMvpEnabledFlag;
        public boolean strongIntraSmoothingEnabledFlag;
        public boolean vuiParametersPresentFlag;
        public boolean videoSignalTypePresentFlag;
        public boolean videoFullRangeFlag;
        public boolean colourDescriptionPresentFlag;
        public int colourPrimaries;
        public int transferCharacteristics;
        public int matrixCoeffs;
        public boolean transformSkipRotationEnabledFlag;
        public boolean transformSkipContextEnabledFlag;
        public boolean implicitRdpcmEnabledFlag;
        public boolean explicitRdpcmEnabledFlag;
        public boolean extendedPrecisionProcessingFlag;
        public boolean intraSmoothingDisabledFlag;
        public boolean highPrecisionOffsetsEnabledFlag;
        public boolean persistentRiceAdaptationEnabledFlag;
        public boolean cabacBypassAlignmentEnabledFlag;
        public boolean tilesEnabled;
        /* derived */
        public int log2MinCbSize;
        public int log2CtbSize;
        public int log2MinTbSize;
        public int log2MaxTbSize;
        public int ctbWidth;
        public int ctbHeight;
        public int picWidthInCtbs;
        public int picHeightInCtbs;
        public int picSizeInCtbs;

        public Sps() {
            for (int i = 0; i < Heic.MAX_ST_RPS; i++) {
                shortTermRps[i] = new StRps();
            }
        }
    }

    public static class Pps {
        public int ppsPicParameterSetId;
        public int ppsSeqParameterSetId;
        public boolean dependentSliceSegmentsEnabledFlag;
        public boolean outputFlagPresentFlag;
        public int numExtraSliceHeaderBits;
        public boolean signDataHidingEnabledFlag;
        public boolean cabacInitPresentFlag;
        public int numRefIdxL0DefaultActiveMinus1;
        public int numRefIdxL1DefaultActiveMinus1;
        public int initQpMinus26;
        public boolean constrainedIntraPredFlag;
        public boolean transformSkipEnabledFlag;
        public boolean cuQpDeltaEnabledFlag;
        public int diffCuQpDeltaDepth;
        public int ppsCbQpOffset;
        public int ppsCrQpOffset;
        public boolean ppsSliceChromaQpOffsetsPresentFlag;
        public boolean weightedPredFlag;
        public boolean weightedBipredFlag;
        public boolean transquantBypassEnabledFlag;
        public boolean tilesEnabledFlag;
        public boolean entropyCodingSyncEnabledFlag;
        public int numTileColumnsMinus1;
        public int numTileRowsMinus1;
        public boolean uniformSpacingFlag;
        public int[] columnWidthMinus1;
        public int[] rowHeightMinus1;
        public boolean loopFilterAcrossTilesEnabledFlag;
        public boolean ppsLoopFilterAcrossSlicesEnabledFlag;
        public boolean deblockingFilterControlPresentFlag;
        public boolean deblockingFilterOverrideEnabledFlag;
        public boolean ppsDeblockingFilterDisabledFlag;
        public int ppsBetaOffsetDiv2;
        public int ppsTcOffsetDiv2;
        public boolean ppsScalingListDataPresentFlag;
        public final ScalingList scalingList = new ScalingList();
        public boolean listsModificationPresentFlag;
        public int log2ParallelMergeLevelMinus2;
        public boolean sliceSegmentHeaderExtensionPresentFlag;
        public boolean ppsRangeExtensionFlag;
        public int log2MaxTransformSkipBlockSize = 2;
        public boolean crossComponentPredictionEnabledFlag;
        public boolean chromaQpOffsetListEnabledFlag;
        public int diffCuChromaQpOffsetDepth;
        public int chromaQpOffsetListLen;
        public final byte[] cbQpOffsetList = new byte[6];
        public final byte[] crQpOffsetList = new byte[6];
        public int log2SaoOffsetScaleLuma;
        public int log2SaoOffsetScaleChroma;
    }

    private static void skipProfileTierLevel(HevcBitstream.Bs bs, int maxSubLayersMinus1) {
        bs.bits(2 + 1 + 5);
        bs.bitsLong(32);
        bs.bitsLong(48);
        bs.bits(8);
        boolean[] subLayerProfilePresent = new boolean[8];
        boolean[] subLayerLevelPresent = new boolean[8];
        for (int i = 0; i < maxSubLayersMinus1; i++) {
            subLayerProfilePresent[i] = bs.bit() != 0;
            subLayerLevelPresent[i] = bs.bit() != 0;
        }
        if (maxSubLayersMinus1 > 0) {
            for (int i = maxSubLayersMinus1; i < 8; i++) bs.bits(2);
        }
        for (int i = 0; i < maxSubLayersMinus1; i++) {
            if (subLayerProfilePresent[i]) {
                bs.bits(2 + 1 + 5);
                bs.bitsLong(32);
                bs.bitsLong(48);
            }
            if (subLayerLevelPresent[i]) bs.bits(8);
        }
    }

    private static int skipHrdParameters(HevcBitstream.Bs bs, boolean commonInfPresent, int maxSubLayersMinus1) {
        boolean nalHrd = false, vclHrd = false, subPicHrd = false;
        if (commonInfPresent) {
            nalHrd = bs.bit() != 0;
            vclHrd = bs.bit() != 0;
            if (nalHrd || vclHrd) {
                subPicHrd = bs.bit() != 0;
                if (subPicHrd) {
                    bs.bits(8);
                    bs.bits(5);
                    bs.bit();
                    bs.bits(5);
                }
                bs.bits(4);
                bs.bits(4);
                if (subPicHrd) bs.bits(4);
                bs.bits(5);
                bs.bits(5);
                bs.bits(5);
            }
        }
        for (int i = 0; i <= maxSubLayersMinus1; i++) {
            boolean fixedGeneral = bs.bit() != 0;
            boolean fixedWithin = fixedGeneral;
            boolean lowDelay = false;
            int cpbCount = 1;
            if (!fixedGeneral) fixedWithin = bs.bit() != 0;
            if (fixedWithin) {
                bs.ue();
            } else {
                lowDelay = bs.bit() != 0;
            }
            if (!lowDelay) {
                int minus1 = bs.ue();
                if (minus1 < 0 || minus1 > 31) {
                    bs.error = true;
                    return -1;
                }
                cpbCount = minus1 + 1;
            }
            for (int kind = 0; kind < 2; kind++) {
                if ((kind == 0 && !nalHrd) || (kind == 1 && !vclHrd)) continue;
                for (int j = 0; j < cpbCount; j++) {
                    bs.ue();
                    bs.ue();
                    if (subPicHrd) {
                        bs.ue();
                        bs.ue();
                    }
                    bs.bit();
                }
            }
        }
        return bs.error ? -1 : 0;
    }

    private static final byte[] DEFAULT_INTRA_8X8 = {
        16, 16, 16, 16, 16, 16, 16, 16, 16, 16, 17, 16, 17, 16, 17, 18,
        17, 18, 18, 17, 18, 21, 19, 20, 21, 20, 19, 21, 24, 22, 22, 24,
        24, 22, 22, 24, 25, 25, 27, 30, 27, 25, 25, 29, 31, 35, 35, 31,
        29, 36, 41, 44, 41, 36, 47, 54, 54, 47, 65, 70, 65, 88, 88, 115
    };

    private static final byte[] DEFAULT_INTER_8X8 = {
        16, 16, 16, 16, 16, 16, 16, 16, 16, 16, 17, 17, 17, 17, 17, 18,
        18, 18, 18, 18, 18, 20, 20, 20, 20, 20, 20, 20, 24, 24, 24, 24,
        24, 24, 24, 24, 25, 25, 25, 25, 25, 25, 25, 28, 28, 28, 28, 28,
        28, 33, 33, 33, 33, 33, 41, 41, 41, 41, 54, 54, 54, 71, 71, 91
    };

    private static final int[] DIAG4_X = {
        0, 0, 1, 0, 1, 2, 0, 1, 2, 3, 1, 2, 3, 2, 3, 3
    };
    private static final int[] DIAG4_Y = {
        0, 1, 0, 2, 1, 0, 3, 2, 1, 0, 3, 2, 1, 3, 2, 3
    };
    private static final int[] DIAG8_X = {
        0, 0, 1, 0, 1, 2, 0, 1, 2, 3, 0, 1, 2, 3, 4, 0,
        1, 2, 3, 4, 5, 0, 1, 2, 3, 4, 5, 6, 0, 1, 2, 3,
        4, 5, 6, 7, 1, 2, 3, 4, 5, 6, 7, 2, 3, 4, 5, 6,
        7, 3, 4, 5, 6, 7, 4, 5, 6, 7, 5, 6, 7, 6, 7, 7
    };
    private static final int[] DIAG8_Y = {
        0, 1, 0, 2, 1, 0, 3, 2, 1, 0, 4, 3, 2, 1, 0, 5,
        4, 3, 2, 1, 0, 6, 5, 4, 3, 2, 1, 0, 7, 6, 5, 4,
        3, 2, 1, 0, 7, 6, 5, 4, 3, 2, 1, 7, 6, 5, 4, 3,
        2, 7, 6, 5, 4, 3, 7, 6, 5, 4, 7, 6, 5, 7, 6, 7
    };

    private static void scatterScanToRaster(byte[] dst, byte[] src, int sizeId) {
        int n = sizeId == 0 ? 16 : 64;
        if (sizeId == 0) {
            for (int i = 0; i < n; i++) {
                dst[4 * DIAG4_Y[i] + DIAG4_X[i]] = src[i];
            }
        } else {
            for (int i = 0; i < n; i++) {
                dst[8 * DIAG8_Y[i] + DIAG8_X[i]] = src[i];
            }
        }
    }

    public static void fillScalingFactors(ScalingList out) {
        for (int mid = 0; mid < 6; mid++) {
            for (int i = 0; i < 16; i++) {
                out.factor4[mid][i / 4][i % 4] = out.coef[0][mid][i];
            }
            for (int i = 0; i < 64; i++) {
                out.factor8[mid][i / 8][i % 8] = out.coef[1][mid][i];
            }
            for (int i = 0; i < 64; i++) {
                int sx = i % 8, sy = i / 8;
                byte v = out.coef[2][mid][i];
                for (int dy = 0; dy < 2; dy++) {
                    for (int dx = 0; dx < 2; dx++) {
                        out.factor16[mid][sy * 2 + dy][sx * 2 + dx] = v;
                    }
                }
            }
            out.factor16[mid][0][0] = out.dcCoef[0][mid];
            for (int i = 0; i < 64; i++) {
                int sx = i % 8, sy = i / 8;
                byte v = out.coef[3][mid][i];
                for (int dy = 0; dy < 4; dy++) {
                    for (int dx = 0; dx < 4; dx++) {
                        out.factor32[mid][sy * 4 + dy][sx * 4 + dx] = v;
                    }
                }
            }
            out.factor32[mid][0][0] = out.dcCoef[1][mid];
        }
        for (int mid = 0; mid < 6; mid++) {
            if (mid == 0 || mid == 3) continue;
            for (int i = 0; i < 64; i++) {
                int sx = i % 8, sy = i / 8;
                byte v = out.coef[1][mid][i];
                for (int dy = 0; dy < 4; dy++) {
                    for (int dx = 0; dx < 4; dx++) {
                        out.factor32[mid][sy * 4 + dy][sx * 4 + dx] = v;
                    }
                }
            }
            out.factor32[mid][0][0] = out.coef[1][mid][0];
        }
    }

    public static void scalingListDefault(ScalingList out) {
        for (int s = 0; s < 4; s++) {
            for (int m = 0; m < 6; m++) {
                Arrays.fill(out.coef[s][m], (byte) 16);
            }
        }
        for (int s = 0; s < 2; s++) {
            Arrays.fill(out.dcCoef[s], (byte) 16);
        }
        byte[] tmp = new byte[64];
        for (int sizeId = 1; sizeId < 4; sizeId++) {
            for (int matrixId = 0; matrixId < 3; matrixId++) {
                scatterScanToRaster(tmp, DEFAULT_INTRA_8X8, sizeId);
                System.arraycopy(tmp, 0, out.coef[sizeId][matrixId], 0, 64);
            }
            for (int matrixId = 3; matrixId < 6; matrixId++) {
                scatterScanToRaster(tmp, DEFAULT_INTER_8X8, sizeId);
                System.arraycopy(tmp, 0, out.coef[sizeId][matrixId], 0, 64);
            }
        }
        fillScalingFactors(out);
    }

    private static int parseScalingListData(HevcBitstream.Bs bs, ScalingList out) {
        scalingListDefault(out);
        for (int sizeId = 0; sizeId < 4; sizeId++) {
            int matrixStep = sizeId == 3 ? 3 : 1;
            for (int matrixId = 0; matrixId < 6; matrixId += matrixStep) {
                if (bs.bit() == 0) {
                    int delta = bs.ue();
                    long scaledDelta = (delta & 0xFFFFFFFFL) * matrixStep;
                    if (scaledDelta > matrixId) {
                        bs.error = true;
                        return -1;
                    }
                    if (delta != 0) {
                        int refId = matrixId - (int) scaledDelta;
                        System.arraycopy(out.coef[sizeId][refId], 0, out.coef[sizeId][matrixId], 0, 64);
                        if (sizeId >= 2) {
                            out.dcCoef[sizeId - 2][matrixId] = out.dcCoef[sizeId - 2][refId];
                        }
                    }
                } else {
                    int coefNum = Math.min(64, 1 << (4 + (sizeId << 1)));
                    int nextCoef = 8;
                    if (sizeId > 1) {
                        int dcMinus8 = bs.se();
                        if (dcMinus8 < -7 || dcMinus8 > 247) {
                            bs.error = true;
                            return -1;
                        }
                        nextCoef = dcMinus8 + 8;
                        out.dcCoef[sizeId - 2][matrixId] = (byte) nextCoef;
                    }
                    for (int i = 0; i < coefNum; i++) {
                        int delta = bs.se();
                        if (delta < -128 || delta > 127) {
                            bs.error = true;
                            return -1;
                        }
                        nextCoef = (nextCoef + delta + 256) & 255;
                        int pos = (sizeId == 0)
                                ? (4 * DIAG4_Y[i] + DIAG4_X[i])
                                : (8 * DIAG8_Y[i] + DIAG8_X[i]);
                        out.coef[sizeId][matrixId][pos] = (byte) nextCoef;
                    }
                }
            }
        }
        fillScalingFactors(out);
        return bs.error ? -1 : 0;
    }

    private static void sortRps(int[] delta, byte[] used, int n, boolean increasing) {
        for (int i = 1; i < n; i++) {
            int d = delta[i];
            byte u = used[i];
            int j = i;
            while (j > 0 && (increasing ? delta[j - 1] > d : delta[j - 1] < d)) {
                delta[j] = delta[j - 1];
                used[j] = used[j - 1];
                j--;
            }
            delta[j] = d;
            used[j] = u;
        }
    }

    public static int parseStRefPicSet(HevcBitstream.Bs bs, int idx, int numSets,
                                       StRps[] sets, StRps out) {
        boolean inter = idx != 0 && (bs.bit() != 0);
        out.reset();
        if (!inter) {
            int numNeg = bs.ue();
            int numPos = bs.ue();
            if (numNeg < 0 || numPos < 0 || numNeg > Heic.MAX_REF_PICS || numPos > Heic.MAX_REF_PICS ||
                    numNeg + numPos > Heic.MAX_REF_PICS) {
                bs.error = true;
                return -1;
            }
            out.numNegativePics = numNeg;
            out.numPositivePics = numPos;
            int prev = 0;
            for (int i = 0; i < numNeg; i++) {
                int minus1 = bs.ue();
                prev -= minus1 + 1;
                out.deltaPocS0[i] = prev;
                out.usedByCurrPicS0[i] = (byte) bs.bit();
            }
            prev = 0;
            for (int i = 0; i < numPos; i++) {
                int minus1 = bs.ue();
                prev += minus1 + 1;
                out.deltaPocS1[i] = prev;
                out.usedByCurrPicS1[i] = (byte) bs.bit();
            }
            return bs.error ? -1 : 0;
        }

        int deltaIdxMinus1 = (idx == numSets) ? bs.ue() : 0;
        int refIdx = idx - deltaIdxMinus1 - 1;
        if (refIdx < 0 || refIdx >= idx) {
            bs.error = true;
            return -1;
        }
        int sign = bs.bit();
        long absMinus1 = bs.ue() & 0xFFFFFFFFL;
        if (absMinus1 > Integer.MAX_VALUE - 1L) {
            bs.error = true;
            return -1;
        }
        int deltaRps = (sign != 0 ? -1 : 1) * ((int) absMinus1 + 1);
        StRps ref = sets[refIdx];
        int refCount = ref.numNegativePics + ref.numPositivePics;
        if (refCount > Heic.MAX_REF_PICS) {
            bs.error = true;
            return -1;
        }
        int[] refDelta = new int[Heic.MAX_REF_PICS];
        byte[] used = new byte[Heic.MAX_REF_PICS + 1];
        byte[] useDelta = new byte[Heic.MAX_REF_PICS + 1];
        Arrays.fill(useDelta, (byte) 1);
        if (ref.numNegativePics >= 0) System.arraycopy(ref.deltaPocS0, 0, refDelta, 0, ref.numNegativePics);
        if (ref.numPositivePics >= 0)
            System.arraycopy(ref.deltaPocS1, 0, refDelta, ref.numNegativePics + 0, ref.numPositivePics);
        for (int j = 0; j <= refCount; j++) {
            used[j] = (byte) bs.bit();
            if (used[j] == 0) useDelta[j] = (byte) bs.bit();
        }
        int neg = 0, pos = 0;
        if ((used[refCount] != 0 || useDelta[refCount] != 0) && deltaRps != 0) {
            if (deltaRps < 0) {
                out.deltaPocS0[neg] = deltaRps;
                out.usedByCurrPicS0[neg++] = used[refCount];
            } else {
                out.deltaPocS1[pos] = deltaRps;
                out.usedByCurrPicS1[pos++] = used[refCount];
            }
        }
        for (int j = 0; j < refCount; j++) {
            if (used[j] == 0 && useDelta[j] == 0) continue;
            int d = refDelta[j] + deltaRps;
            if (d < 0 && neg < Heic.MAX_REF_PICS) {
                out.deltaPocS0[neg] = d;
                out.usedByCurrPicS0[neg++] = used[j];
            } else if (d > 0 && pos < Heic.MAX_REF_PICS) {
                out.deltaPocS1[pos] = d;
                out.usedByCurrPicS1[pos++] = used[j];
            }
        }
        if (neg + pos > Heic.MAX_REF_PICS) {
            bs.error = true;
            return -1;
        }
        out.numNegativePics = neg;
        out.numPositivePics = pos;
        sortRps(out.deltaPocS0, out.usedByCurrPicS0, neg, false);
        sortRps(out.deltaPocS1, out.usedByCurrPicS1, pos, true);
        return bs.error ? -1 : 0;
    }

    public static int parseSps(HeicContext ctx, byte[] rbsp, int len, Sps out) {
        scalingListDefault(out.scalingList);
        if (rbsp == null || len < 4) return -1;
        HevcBitstream.Bs bs = new HevcBitstream.Bs(rbsp, len);

        out.spsVideoParameterSetId = bs.bits(4);
        out.spsMaxSubLayersMinus1 = bs.bits(3);
        out.spsTemporalIdNestingFlag = bs.bit() != 0;
        skipProfileTierLevel(bs, out.spsMaxSubLayersMinus1);

        int spsId = bs.ue();
        if (spsId < 0 || spsId > 15) {
            ctx.error(Heic.Severity.ERROR, "SPS seq_parameter_set_id out of range");
            return -1;
        }
        out.spsSeqParameterSetId = spsId;
        out.chromaFormatIdc = bs.ue();
        if (out.chromaFormatIdc == 3) out.separateColourPlaneFlag = bs.bit() != 0;

        out.picWidthInLumaSamples = bs.ue();
        out.picHeightInLumaSamples = bs.ue();
        if (out.picWidthInLumaSamples <= 0 || out.picHeightInLumaSamples <= 0 ||
                out.picWidthInLumaSamples > 16384 || out.picHeightInLumaSamples > 16384) {
            ctx.error(Heic.Severity.ERROR, "SPS invalid dimensions");
            return -1;
        }

        out.conformanceWindowFlag = bs.bit() != 0;
        if (out.conformanceWindowFlag) {
            out.confWinLeftOffset = bs.ue();
            out.confWinRightOffset = bs.ue();
            out.confWinTopOffset = bs.ue();
            out.confWinBottomOffset = bs.ue();
        }

        out.bitDepthLumaMinus8 = bs.ue();
        out.bitDepthChromaMinus8 = bs.ue();
        if (out.bitDepthLumaMinus8 < 0 || out.bitDepthLumaMinus8 > 8 ||
                out.bitDepthChromaMinus8 < 0 || out.bitDepthChromaMinus8 > 8) {
            ctx.error(Heic.Severity.ERROR, "SPS bit_depth_minus8 out of range");
            return -1;
        }
        out.log2MaxPicOrderCntLsbMinus4 = bs.ue();
        if (out.log2MaxPicOrderCntLsbMinus4 < 0 || out.log2MaxPicOrderCntLsbMinus4 > 12) {
            ctx.error(Heic.Severity.ERROR, "SPS log2_max_poc_lsb_minus4 out of range");
            return -1;
        }

        boolean sublayerOrderingInfo = bs.bit() != 0;
        int start = sublayerOrderingInfo ? 0 : out.spsMaxSubLayersMinus1;
        for (int i = start; i <= out.spsMaxSubLayersMinus1; i++) {
            bs.ue();
            bs.ue();
            bs.ue();
        }

        out.log2MinLumaCodingBlockSizeMinus3 = bs.ue();
        out.log2DiffMaxMinLumaCodingBlockSize = bs.ue();
        out.log2MinLumaTransformBlockSizeMinus2 = bs.ue();
        out.log2DiffMaxMinLumaTransformBlockSize = bs.ue();
        if (out.log2MinLumaCodingBlockSizeMinus3 < 0 || out.log2MinLumaCodingBlockSizeMinus3 > 3
                || out.log2DiffMaxMinLumaCodingBlockSize < 0 || out.log2DiffMaxMinLumaCodingBlockSize > 3
                || out.log2MinLumaTransformBlockSizeMinus2 < 0 || out.log2MinLumaTransformBlockSizeMinus2 > 3
                || out.log2DiffMaxMinLumaTransformBlockSize < 0 || out.log2DiffMaxMinLumaTransformBlockSize > 3) {
            ctx.error(Heic.Severity.ERROR, "SPS coding/transform size fields out of range");
            return -1;
        }
        out.maxTransformHierarchyDepthInter = bs.ue();
        out.maxTransformHierarchyDepthIntra = bs.ue();
        if (out.maxTransformHierarchyDepthInter < 0 || out.maxTransformHierarchyDepthInter > 5
                || out.maxTransformHierarchyDepthIntra < 0 || out.maxTransformHierarchyDepthIntra > 5) {
            ctx.error(Heic.Severity.ERROR, "SPS max_transform_hierarchy_depth out of range");
            return -1;
        }

        out.scalingListEnabledFlag = bs.bit() != 0;
        if (out.scalingListEnabledFlag) {
            out.spsScalingListDataPresentFlag = bs.bit() != 0;
            if (out.spsScalingListDataPresentFlag && parseScalingListData(bs, out.scalingList) != 0) {
                return -1;
            }
        }

        out.ampEnabledFlag = bs.bit() != 0;
        out.sampleAdaptiveOffsetEnabledFlag = bs.bit() != 0;
        out.pcmEnabledFlag = bs.bit() != 0;
        if (out.pcmEnabledFlag) {
            out.pcmSampleBitDepthLumaMinus1 = bs.bits(4);
            out.pcmSampleBitDepthChromaMinus1 = bs.bits(4);
            out.log2MinPcmLumaCodingBlockSizeMinus3 = bs.ue();
            out.log2DiffMaxMinPcmLumaCodingBlockSize = bs.ue();
            out.pcmLoopFilterDisabledFlag = bs.bit() != 0;
        }

        int numStRps = bs.ue();
        if (numStRps < 0 || numStRps > 64) return -1;
        out.numShortTermRefPicSets = numStRps;
        for (int i = 0; i < numStRps; i++) {
            if (parseStRefPicSet(bs, i, numStRps, out.shortTermRps, out.shortTermRps[i]) != 0) {
                return -1;
            }
        }

        out.longTermRefPicsPresentFlag = bs.bit() != 0;
        if (out.longTermRefPicsPresentFlag) {
            int numLt = bs.ue();
            if (numLt < 0 || numLt > 32) {
                ctx.error(Heic.Severity.ERROR, "SPS num_long_term_ref_pics_sps out of range");
                return -1;
            }
            out.numLongTermRefPicsSps = numLt;
            for (int k = 0; k < numLt; k++) {
                out.ltRefPicPocLsbSps[k] = bs.bits(out.log2MaxPicOrderCntLsbMinus4 + 4);
                out.usedByCurrPicLtSpsFlag[k] = (byte) bs.bit();
            }
        }
        out.spsTemporalMvpEnabledFlag = bs.bit() != 0;
        out.strongIntraSmoothingEnabledFlag = bs.bit() != 0;

        out.vuiParametersPresentFlag = bs.bit() != 0;
        if (out.vuiParametersPresentFlag) {
            if (bs.bit() != 0) {
                int idc = bs.bits(8);
                if (idc == 255) {
                    bs.bits(16);
                    bs.bits(16);
                }
            }
            if (bs.bit() != 0) bs.bit();
            out.videoSignalTypePresentFlag = bs.bit() != 0;
            if (out.videoSignalTypePresentFlag) {
                bs.bits(3);
                out.videoFullRangeFlag = bs.bit() != 0;
                out.colourDescriptionPresentFlag = bs.bit() != 0;
                if (out.colourDescriptionPresentFlag) {
                    out.colourPrimaries = bs.bits(8);
                    out.transferCharacteristics = bs.bits(8);
                    out.matrixCoeffs = bs.bits(8);
                }
            }
            if (bs.bit() != 0) {
                bs.ue();
                bs.ue();
            }
            bs.bit();
            bs.bit();
            bs.bit();
            if (bs.bit() != 0) {
                bs.ue();
                bs.ue();
                bs.ue();
                bs.ue();
            }
            if (bs.bit() != 0) {
                bs.bitsLong(32);
                bs.bitsLong(32);
                if (bs.bit() != 0) bs.ue();
                if (bs.bit() != 0 && skipHrdParameters(bs, true, out.spsMaxSubLayersMinus1) != 0) {
                    return -1;
                }
            }
            if (bs.bit() != 0) {
                bs.bit();
                bs.bit();
                bs.bit();
                bs.ue();
                bs.ue();
                bs.ue();
                bs.ue();
                bs.ue();
            }
        }

        if (bs.bit() != 0) {
            boolean rangeExtension = bs.bit() != 0;
            bs.bit();
            bs.bit();
            bs.bit();
            bs.bits(4);
            if (rangeExtension) {
                out.transformSkipRotationEnabledFlag = bs.bit() != 0;
                out.transformSkipContextEnabledFlag = bs.bit() != 0;
                out.implicitRdpcmEnabledFlag = bs.bit() != 0;
                out.explicitRdpcmEnabledFlag = bs.bit() != 0;
                out.extendedPrecisionProcessingFlag = bs.bit() != 0;
                out.intraSmoothingDisabledFlag = bs.bit() != 0;
                out.highPrecisionOffsetsEnabledFlag = bs.bit() != 0;
                out.persistentRiceAdaptationEnabledFlag = bs.bit() != 0;
                out.cabacBypassAlignmentEnabledFlag = bs.bit() != 0;
            }
        }

        if (bs.error) return -1;

        out.log2MinCbSize = out.log2MinLumaCodingBlockSizeMinus3 + 3;
        out.log2CtbSize = out.log2MinCbSize + out.log2DiffMaxMinLumaCodingBlockSize;
        out.log2MinTbSize = out.log2MinLumaTransformBlockSizeMinus2 + 2;
        out.log2MaxTbSize = out.log2MinTbSize + out.log2DiffMaxMinLumaTransformBlockSize;
        if (out.log2MaxTbSize > 5 || out.log2MinTbSize > out.log2MinCbSize
                || out.log2MaxTbSize > out.log2CtbSize || out.log2CtbSize > 6) {
            ctx.error(Heic.Severity.ERROR, "SPS derived coding/transform sizes invalid");
            return -1;
        }

        int minCb = 1 << out.log2MinCbSize;
        int ctb = 1 << out.log2CtbSize;
        if ((out.picWidthInLumaSamples % minCb) != 0 || (out.picHeightInLumaSamples % minCb) != 0) {
            ctx.error(Heic.Severity.ERROR, "SPS dimensions not multiple of MinCbSizeY");
            return -1;
        }
        out.ctbWidth = ctb;
        out.ctbHeight = ctb;
        out.picWidthInCtbs = (out.picWidthInLumaSamples + ctb - 1) / ctb;
        out.picHeightInCtbs = (out.picHeightInLumaSamples + ctb - 1) / ctb;
        out.picSizeInCtbs = out.picWidthInCtbs * out.picHeightInCtbs;
        return 0;
    }

    public static int parsePps(HeicContext ctx, byte[] rbsp, int len, Pps out) {
        scalingListDefault(out.scalingList);
        out.log2MaxTransformSkipBlockSize = 2;
        if (rbsp == null || len < 1) return -1;
        HevcBitstream.Bs bs = new HevcBitstream.Bs(rbsp, len);

        out.ppsPicParameterSetId = bs.ue();
        out.ppsSeqParameterSetId = bs.ue();
        out.dependentSliceSegmentsEnabledFlag = bs.bit() != 0;
        out.outputFlagPresentFlag = bs.bit() != 0;
        out.numExtraSliceHeaderBits = bs.bits(3);
        out.signDataHidingEnabledFlag = bs.bit() != 0;
        out.cabacInitPresentFlag = bs.bit() != 0;
        int numRefIdxL0 = bs.ue();
        int numRefIdxL1 = bs.ue();
        if (numRefIdxL0 < 0 || numRefIdxL0 > 14 || numRefIdxL1 < 0 || numRefIdxL1 > 14) {
            ctx.error(Heic.Severity.ERROR, "PPS default active reference count out of range");
            return -1;
        }
        out.numRefIdxL0DefaultActiveMinus1 = numRefIdxL0;
        out.numRefIdxL1DefaultActiveMinus1 = numRefIdxL1;
        out.initQpMinus26 = bs.se();
        out.constrainedIntraPredFlag = bs.bit() != 0;
        out.transformSkipEnabledFlag = bs.bit() != 0;
        out.cuQpDeltaEnabledFlag = bs.bit() != 0;
        if (out.cuQpDeltaEnabledFlag) {
            int d = bs.ue();
            if (d < 0 || d > 6) {
                ctx.error(Heic.Severity.ERROR, "PPS diff_cu_qp_delta_depth out of range");
                return -1;
            }
            out.diffCuQpDeltaDepth = d;
        }
        out.ppsCbQpOffset = bs.se();
        out.ppsCrQpOffset = bs.se();
        out.ppsSliceChromaQpOffsetsPresentFlag = bs.bit() != 0;
        out.weightedPredFlag = bs.bit() != 0;
        out.weightedBipredFlag = bs.bit() != 0;
        out.transquantBypassEnabledFlag = bs.bit() != 0;
        out.tilesEnabledFlag = bs.bit() != 0;
        out.entropyCodingSyncEnabledFlag = bs.bit() != 0;
        if (out.tilesEnabledFlag) {
            int nc = bs.ue();
            int nr = bs.ue();
            if (nc < 0 || nc > 19 || nr < 0 || nr > 21) {
                ctx.error(Heic.Severity.ERROR, "PPS tile grid exceeds HEVC max 20x22");
                return -1;
            }
            out.numTileColumnsMinus1 = nc;
            out.numTileRowsMinus1 = nr;
            out.uniformSpacingFlag = bs.bit() != 0;
            if (!out.uniformSpacingFlag) {
                out.columnWidthMinus1 = new int[nc];
                out.rowHeightMinus1 = new int[nr];
                for (int i = 0; i < nc; i++) out.columnWidthMinus1[i] = bs.ue();
                for (int i = 0; i < nr; i++) out.rowHeightMinus1[i] = bs.ue();
            }
            out.loopFilterAcrossTilesEnabledFlag = bs.bit() != 0;
        }
        out.ppsLoopFilterAcrossSlicesEnabledFlag = bs.bit() != 0;
        out.deblockingFilterControlPresentFlag = bs.bit() != 0;
        if (out.deblockingFilterControlPresentFlag) {
            out.deblockingFilterOverrideEnabledFlag = bs.bit() != 0;
            out.ppsDeblockingFilterDisabledFlag = bs.bit() != 0;
            if (!out.ppsDeblockingFilterDisabledFlag) {
                out.ppsBetaOffsetDiv2 = bs.se();
                out.ppsTcOffsetDiv2 = bs.se();
            }
        }
        out.ppsScalingListDataPresentFlag = bs.bit() != 0;
        if (out.ppsScalingListDataPresentFlag) {
            if (parseScalingListData(bs, out.scalingList) != 0) return -1;
        }
        out.listsModificationPresentFlag = bs.bit() != 0;
        out.log2ParallelMergeLevelMinus2 = bs.ue();
        out.sliceSegmentHeaderExtensionPresentFlag = bs.bit() != 0;
        if (bs.bit() != 0) {
            out.ppsRangeExtensionFlag = bs.bit() != 0;
            int unsupportedExtension = bs.bit();
            unsupportedExtension |= bs.bits(6);
            if (out.ppsRangeExtensionFlag) {
                if (out.transformSkipEnabledFlag) {
                    int minus2 = bs.ue();
                    if (minus2 < 0 || minus2 > 3) {
                        ctx.error(Heic.Severity.ERROR, "PPS transform skip block size out of range");
                        return -1;
                    }
                    out.log2MaxTransformSkipBlockSize = minus2 + 2;
                }
                out.crossComponentPredictionEnabledFlag = bs.bit() != 0;
                out.chromaQpOffsetListEnabledFlag = bs.bit() != 0;
                if (out.chromaQpOffsetListEnabledFlag) {
                    int depth = bs.ue();
                    int lenMinus1 = bs.ue();
                    if (depth < 0 || depth > 6 || lenMinus1 < 0 || lenMinus1 > 5) {
                        ctx.error(Heic.Severity.ERROR, "PPS chroma QP offset list out of range");
                        return -1;
                    }
                    out.diffCuChromaQpOffsetDepth = depth;
                    out.chromaQpOffsetListLen = lenMinus1 + 1;
                    for (int i = 0; i <= lenMinus1; i++) {
                        int cb = bs.se();
                        int cr = bs.se();
                        if (cb < -12 || cb > 12 || cr < -12 || cr > 12) {
                            ctx.error(Heic.Severity.ERROR, "PPS chroma QP offset out of range");
                            return -1;
                        }
                        out.cbQpOffsetList[i] = (byte) cb;
                        out.crQpOffsetList[i] = (byte) cr;
                    }
                }
                int luma = bs.ue();
                int chroma = bs.ue();
                if (luma < 0 || luma > 6 || chroma < 0 || chroma > 6) {
                    ctx.error(Heic.Severity.ERROR, "PPS SAO offset scale out of range");
                    return -1;
                }
                out.log2SaoOffsetScaleLuma = luma;
                out.log2SaoOffsetScaleChroma = chroma;
            }
            if (unsupportedExtension != 0) {
                ctx.error(Heic.Severity.ERROR, "unsupported PPS extension");
                return -1;
            }
        }
        return bs.error ? -1 : 0;
    }
}
