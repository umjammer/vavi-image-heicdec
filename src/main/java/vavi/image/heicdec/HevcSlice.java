/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec;

/**
 * HevcSlice.
 * <p>
 * Port of hevc_slice.c — HEVC slice segment header parsing.
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-19 nsano initial version <br>
 */
public class HevcSlice {

    public static class SliceHeader {
        public boolean firstSliceSegmentInPicFlag;
        public boolean noOutputOfPriorPicsFlag;
        public int ppsId;
        public boolean dependentSliceSegmentFlag;
        public int sliceSegmentAddress;
        public int sliceAddress;
        public int sliceType; // HevcCabac.SLICE_*
        public int picOutputFlag = 1;
        public int colourPlaneId;
        public int slicePicOrderCntLsb;
        public int shortTermRefPicSetIdx;
        public boolean hasInlineShortTermRps;
        public final HevcParams.StRps inlineShortTermRps = new HevcParams.StRps();
        public int numLongTermSps;
        public int numLongTermPics;
        public final byte[] ltIdxSps = new byte[Heic.MAX_REF_PICS];
        public final int[] pocLsbLt = new int[Heic.MAX_REF_PICS];
        public final byte[] usedByCurrPicLtFlag = new byte[Heic.MAX_REF_PICS];
        public final byte[] deltaPocMsbPresentFlag = new byte[Heic.MAX_REF_PICS];
        public final int[] deltaPocMsbCycleLt = new int[Heic.MAX_REF_PICS];
        public boolean sliceTemporalMvpEnabledFlag;
        public boolean sliceSaoLumaFlag;
        public boolean sliceSaoChromaFlag;
        public int numRefIdxL0Active;
        public int numRefIdxL1Active;
        public boolean refPicListModificationFlagL0;
        public boolean refPicListModificationFlagL1;
        public final byte[] listEntryL0 = new byte[Heic.MAX_REF_PICS];
        public final byte[] listEntryL1 = new byte[Heic.MAX_REF_PICS];
        public boolean hasPredWeightTable;
        public int lumaLog2WeightDenom;
        public int chromaLog2WeightDenom;
        public final short[][] lumaWeight = new short[2][Heic.MAX_REF_PICS];
        public final short[][] lumaOffset = new short[2][Heic.MAX_REF_PICS];
        public final short[][][] chromaWeight = new short[2][Heic.MAX_REF_PICS][2];
        public final short[][][] chromaOffset = new short[2][Heic.MAX_REF_PICS][2];
        public boolean mvdL1ZeroFlag;
        public boolean collocatedFromL0Flag = true;
        public int collocatedRefIdx;
        public int maxNumMergeCand = 5;
        public int sliceQpDelta;
        public int sliceCbQpOffset;
        public int sliceCrQpOffset;
        public boolean cuChromaQpOffsetEnabledFlag;
        public boolean deblockingFilterOverrideFlag;
        public boolean sliceDeblockingFilterDisabledFlag;
        public int sliceBetaOffsetDiv2;
        public int sliceTcOffsetDiv2;
        public boolean sliceLoopFilterAcrossSlicesEnabledFlag;
        public int numEntryPointOffsets;
        public int[] entryPointOffsets;
        public boolean cabacInitFlag;
        public int sliceQpY;
        public int dataOffset;

        public void copyFrom(SliceHeader src) {
            firstSliceSegmentInPicFlag = src.firstSliceSegmentInPicFlag;
            noOutputOfPriorPicsFlag = src.noOutputOfPriorPicsFlag;
            ppsId = src.ppsId;
            dependentSliceSegmentFlag = src.dependentSliceSegmentFlag;
            sliceSegmentAddress = src.sliceSegmentAddress;
            sliceAddress = src.sliceAddress;
            sliceType = src.sliceType;
            picOutputFlag = src.picOutputFlag;
            colourPlaneId = src.colourPlaneId;
            slicePicOrderCntLsb = src.slicePicOrderCntLsb;
            shortTermRefPicSetIdx = src.shortTermRefPicSetIdx;
            hasInlineShortTermRps = src.hasInlineShortTermRps;
            inlineShortTermRps.copyFrom(src.inlineShortTermRps);
            numLongTermSps = src.numLongTermSps;
            numLongTermPics = src.numLongTermPics;
            System.arraycopy(src.ltIdxSps, 0, ltIdxSps, 0, Heic.MAX_REF_PICS);
            System.arraycopy(src.pocLsbLt, 0, pocLsbLt, 0, Heic.MAX_REF_PICS);
            System.arraycopy(src.usedByCurrPicLtFlag, 0, usedByCurrPicLtFlag, 0, Heic.MAX_REF_PICS);
            System.arraycopy(src.deltaPocMsbPresentFlag, 0, deltaPocMsbPresentFlag, 0, Heic.MAX_REF_PICS);
            System.arraycopy(src.deltaPocMsbCycleLt, 0, deltaPocMsbCycleLt, 0, Heic.MAX_REF_PICS);
            sliceTemporalMvpEnabledFlag = src.sliceTemporalMvpEnabledFlag;
            sliceSaoLumaFlag = src.sliceSaoLumaFlag;
            sliceSaoChromaFlag = src.sliceSaoChromaFlag;
            numRefIdxL0Active = src.numRefIdxL0Active;
            numRefIdxL1Active = src.numRefIdxL1Active;
            refPicListModificationFlagL0 = src.refPicListModificationFlagL0;
            refPicListModificationFlagL1 = src.refPicListModificationFlagL1;
            System.arraycopy(src.listEntryL0, 0, listEntryL0, 0, Heic.MAX_REF_PICS);
            System.arraycopy(src.listEntryL1, 0, listEntryL1, 0, Heic.MAX_REF_PICS);
            hasPredWeightTable = src.hasPredWeightTable;
            lumaLog2WeightDenom = src.lumaLog2WeightDenom;
            chromaLog2WeightDenom = src.chromaLog2WeightDenom;
            for (int l = 0; l < 2; l++) {
                System.arraycopy(src.lumaWeight[l], 0, lumaWeight[l], 0, Heic.MAX_REF_PICS);
                System.arraycopy(src.lumaOffset[l], 0, lumaOffset[l], 0, Heic.MAX_REF_PICS);
                for (int i = 0; i < Heic.MAX_REF_PICS; i++) {
                    chromaWeight[l][i][0] = src.chromaWeight[l][i][0];
                    chromaWeight[l][i][1] = src.chromaWeight[l][i][1];
                    chromaOffset[l][i][0] = src.chromaOffset[l][i][0];
                    chromaOffset[l][i][1] = src.chromaOffset[l][i][1];
                }
            }
            mvdL1ZeroFlag = src.mvdL1ZeroFlag;
            collocatedFromL0Flag = src.collocatedFromL0Flag;
            collocatedRefIdx = src.collocatedRefIdx;
            maxNumMergeCand = src.maxNumMergeCand;
            sliceQpDelta = src.sliceQpDelta;
            sliceCbQpOffset = src.sliceCbQpOffset;
            sliceCrQpOffset = src.sliceCrQpOffset;
            cuChromaQpOffsetEnabledFlag = src.cuChromaQpOffsetEnabledFlag;
            deblockingFilterOverrideFlag = src.deblockingFilterOverrideFlag;
            sliceDeblockingFilterDisabledFlag = src.sliceDeblockingFilterDisabledFlag;
            sliceBetaOffsetDiv2 = src.sliceBetaOffsetDiv2;
            sliceTcOffsetDiv2 = src.sliceTcOffsetDiv2;
            sliceLoopFilterAcrossSlicesEnabledFlag = src.sliceLoopFilterAcrossSlicesEnabledFlag;
            numEntryPointOffsets = 0;
            entryPointOffsets = null;
            cabacInitFlag = src.cabacInitFlag;
            sliceQpY = src.sliceQpY;
            dataOffset = src.dataOffset;
        }
    }

    private static int ceilLog2(int x) {
        if (x <= 1) return 0;
        int n = 0;
        int v = x - 1;
        while (v != 0) {
            v >>>= 1;
            n++;
        }
        return n;
    }

    private static boolean nalIsIdr(int t) {
        return t == HevcBitstream.NAL_IDR_W_RADL || t == HevcBitstream.NAL_IDR_N_LP;
    }

    private static boolean nalIsIrap(int t) {
        return t >= HevcBitstream.NAL_BLA_W_LP && t <= HevcBitstream.NAL_CRA;
    }

    private static int parsePredWeightTable(HevcBitstream.Bs bs, HevcParams.Sps sps, SliceHeader sh) {
        byte[][] lumaFlag = new byte[2][Heic.MAX_REF_PICS];
        byte[][] chromaFlag = new byte[2][Heic.MAX_REF_PICS];
        int denom = bs.ue();
        int lumaRange = sps.highPrecisionOffsetsEnabledFlag ? 1 << (sps.bitDepthLumaMinus8 + 7) : 128;
        int chromaRange = sps.highPrecisionOffsetsEnabledFlag ? 1 << (sps.bitDepthChromaMinus8 + 7) : 128;
        int lists = sh.sliceType == HevcCabac.SLICE_B ? 2 : 1;
        if (denom < 0 || denom > 7) return -1;
        sh.lumaLog2WeightDenom = denom;
        if (sps.chromaFormatIdc != 0) {
            int delta = bs.se();
            int chromaDenom = denom + delta;
            if (chromaDenom < 0 || chromaDenom > 7) return -1;
            sh.chromaLog2WeightDenom = chromaDenom;
        }
        for (int list = 0; list < lists; list++) {
            int n = list != 0 ? sh.numRefIdxL1Active : sh.numRefIdxL0Active;
            if (n < 0 || n > Heic.MAX_REF_PICS) return -1;
            for (int i = 0; i < n; i++) lumaFlag[list][i] = (byte) bs.bit();
            if (sps.chromaFormatIdc != 0) {
                for (int i = 0; i < n; i++) chromaFlag[list][i] = (byte) bs.bit();
            }
            for (int i = 0; i < n; i++) {
                int lumaDenom = 1 << sh.lumaLog2WeightDenom;
                int chromaDenom = 1 << sh.chromaLog2WeightDenom;
                sh.lumaWeight[list][i] = (short) lumaDenom;
                if (lumaFlag[list][i] != 0) {
                    int delta = bs.se();
                    if (delta < -128 || delta > 127) return -1;
                    sh.lumaWeight[list][i] = (short) (lumaDenom + delta);
                    int offset = bs.se();
                    if (offset < -lumaRange || offset >= lumaRange) return -1;
                    sh.lumaOffset[list][i] = (short) offset;
                }
                for (int c = 0; c < 2; c++) {
                    sh.chromaWeight[list][i][c] = (short) chromaDenom;
                }
                if (chromaFlag[list][i] != 0) {
                    for (int c = 0; c < 2; c++) {
                        int delta = bs.se();
                        if (delta < -128 || delta > 127) return -1;
                        sh.chromaWeight[list][i][c] = (short) (chromaDenom + delta);
                        int offset = bs.se();
                        if (offset < -4 * chromaRange || offset >= 4 * chromaRange) return -1;
                        int wpOffset = offset + chromaRange
                                - ((chromaRange * sh.chromaWeight[list][i][c]) >> sh.chromaLog2WeightDenom);
                        if (wpOffset < -chromaRange) wpOffset = -chromaRange;
                        if (wpOffset >= chromaRange) wpOffset = chromaRange - 1;
                        sh.chromaOffset[list][i][c] = (short) wpOffset;
                    }
                }
            }
        }
        sh.hasPredWeightTable = true;
        return bs.error ? -1 : 0;
    }

    public static int parseSliceHeader(HeicContext ctx, HevcBitstream.Nal nal,
                                       HevcParams.Sps sps, HevcParams.Pps pps,
                                       SliceHeader independent, SliceHeader out) {
        if (nal == null || sps == null || pps == null || out == null) return -1;
        HevcBitstream.Bs bs = new HevcBitstream.Bs(nal.payload, nal.payloadLen);

        boolean first = bs.bit() != 0;
        boolean noOutput = false;
        if (nalIsIrap(nal.type)) {
            noOutput = bs.bit() != 0;
        }

        int ppsId = bs.ue();
        if (ppsId != pps.ppsPicParameterSetId) {
            ctx.error(Heic.Severity.ERROR, "slice PPS id mismatch");
            return -1;
        }

        boolean dependent = false;
        int segmentAddress = 0;
        if (!first) {
            if (pps.dependentSliceSegmentsEnabledFlag) {
                dependent = bs.bit() != 0;
            }
            int bits = ceilLog2(sps.picSizeInCtbs);
            segmentAddress = bs.bits(bits);
        }
        if (segmentAddress < 0 || segmentAddress >= sps.picSizeInCtbs
                || (dependent && (segmentAddress == 0 || independent == null))) {
            ctx.error(Heic.Severity.ERROR,
                    dependent ? "dependent slice has no owning slice" : "slice segment address out of range");
            return -1;
        }

        if (dependent) {
            out.copyFrom(independent);
            out.firstSliceSegmentInPicFlag = false;
            out.noOutputOfPriorPicsFlag = noOutput;
            out.ppsId = ppsId;
            out.dependentSliceSegmentFlag = true;
            out.sliceSegmentAddress = segmentAddress;
        } else {
            out.firstSliceSegmentInPicFlag = first;
            out.noOutputOfPriorPicsFlag = noOutput;
            out.ppsId = ppsId;
            out.sliceSegmentAddress = segmentAddress;
            out.sliceAddress = segmentAddress;

            for (int i = 0; i < pps.numExtraSliceHeaderBits; i++) bs.bit();

            int st = bs.ue();
            if (st < 0 || st > 2) {
                ctx.error(Heic.Severity.ERROR, "invalid slice type");
                return -1;
            }
            out.sliceType = st;
            out.picOutputFlag = pps.outputFlagPresentFlag ? bs.bit() : 1;
            if (sps.separateColourPlaneFlag) {
                out.colourPlaneId = bs.bits(2);
            }

            if (!nalIsIdr(nal.type)) {
                int pocBits = sps.log2MaxPicOrderCntLsbMinus4 + 4;
                out.slicePicOrderCntLsb = bs.bits(pocBits);
                boolean stRpsSpsFlag = bs.bit() != 0;
                if (!stRpsSpsFlag) {
                    if (HevcParams.parseStRefPicSet(bs, sps.numShortTermRefPicSets,
                            sps.numShortTermRefPicSets, sps.shortTermRps, out.inlineShortTermRps) != 0) {
                        ctx.error(Heic.Severity.ERROR, "invalid inline short-term RPS");
                        return -1;
                    }
                    out.hasInlineShortTermRps = true;
                    out.shortTermRefPicSetIdx = sps.numShortTermRefPicSets;
                } else if (sps.numShortTermRefPicSets > 1) {
                    int bits = ceilLog2(sps.numShortTermRefPicSets);
                    out.shortTermRefPicSetIdx = bs.bits(bits);
                    if (out.shortTermRefPicSetIdx >= sps.numShortTermRefPicSets) return -1;
                }
                if (sps.longTermRefPicsPresentFlag) {
                    int numLtSps = 0;
                    int ltPocBits = sps.log2MaxPicOrderCntLsbMinus4 + 4;
                    if (sps.numLongTermRefPicsSps > 0) numLtSps = bs.ue();
                    int numLtPics = bs.ue();
                    if (numLtSps < 0 || numLtPics < 0
                            || numLtSps > sps.numLongTermRefPicsSps
                            || numLtSps > Heic.MAX_REF_PICS
                            || numLtPics > Heic.MAX_REF_PICS
                            || numLtSps + numLtPics > Heic.MAX_REF_PICS) {
                        ctx.error(Heic.Severity.ERROR, "long-term RPS exceeds reference-picture limit");
                        return -1;
                    }
                    out.numLongTermSps = numLtSps;
                    out.numLongTermPics = numLtPics;
                    int total = numLtSps + numLtPics;
                    for (int i = 0; i < total; i++) {
                        if (i < numLtSps) {
                            int idx = 0;
                            if (sps.numLongTermRefPicsSps > 1) {
                                idx = bs.bits(ceilLog2(sps.numLongTermRefPicsSps));
                            }
                            if (idx >= sps.numLongTermRefPicsSps) return -1;
                            out.ltIdxSps[i] = (byte) idx;
                            out.pocLsbLt[i] = sps.ltRefPicPocLsbSps[idx];
                            out.usedByCurrPicLtFlag[i] = sps.usedByCurrPicLtSpsFlag[idx];
                        } else {
                            out.pocLsbLt[i] = bs.bits(ltPocBits);
                            out.usedByCurrPicLtFlag[i] = (byte) bs.bit();
                        }
                        out.deltaPocMsbPresentFlag[i] = (byte) bs.bit();
                        long cycle = 0;
                        if (out.deltaPocMsbPresentFlag[i] != 0) {
                            cycle = bs.ue() & 0xFFFFFFFFL;
                        }
                        if (i != 0 && i != numLtSps) {
                            long prev = out.deltaPocMsbCycleLt[i - 1] & 0xFFFFFFFFL;
                            if (cycle > 0xFFFFFFFFL - prev) return -1;
                            cycle += prev;
                        }
                        out.deltaPocMsbCycleLt[i] = (int) cycle;
                    }
                }
                if (sps.spsTemporalMvpEnabledFlag) {
                    out.sliceTemporalMvpEnabledFlag = bs.bit() != 0;
                }
            }

            if (sps.sampleAdaptiveOffsetEnabledFlag) {
                out.sliceSaoLumaFlag = bs.bit() != 0;
                if (sps.chromaFormatIdc != 0) {
                    out.sliceSaoChromaFlag = bs.bit() != 0;
                }
            }

            if (pps.numRefIdxL0DefaultActiveMinus1 > 14 || pps.numRefIdxL1DefaultActiveMinus1 > 14) {
                ctx.error(Heic.Severity.ERROR, "PPS default active reference count out of range");
                return -1;
            }
            out.numRefIdxL0Active = pps.numRefIdxL0DefaultActiveMinus1 + 1;
            out.numRefIdxL1Active = out.sliceType == HevcCabac.SLICE_B
                    ? (pps.numRefIdxL1DefaultActiveMinus1 + 1) : 0;
            out.collocatedFromL0Flag = true;
            out.maxNumMergeCand = 5;

            if (out.sliceType != HevcCabac.SLICE_I) {
                if (bs.bit() != 0) {
                    int n = bs.ue();
                    if (n < 0 || n > 14) return -1;
                    out.numRefIdxL0Active = n + 1;
                    if (out.sliceType == HevcCabac.SLICE_B) {
                        n = bs.ue();
                        if (n < 0 || n > 14) return -1;
                        out.numRefIdxL1Active = n + 1;
                    }
                }
                if (out.numRefIdxL0Active > Heic.MAX_REF_PICS || out.numRefIdxL1Active > Heic.MAX_REF_PICS) {
                    ctx.error(Heic.Severity.ERROR, "active reference count exceeds limit");
                    return -1;
                }
                if (pps.listsModificationPresentFlag) {
                    HevcParams.StRps rps = out.hasInlineShortTermRps
                            ? out.inlineShortTermRps
                            : sps.shortTermRps[out.shortTermRefPicSetIdx];
                    int used = 0;
                    for (int i = 0; i < rps.numNegativePics; i++) {
                        if (rps.usedByCurrPicS0[i] != 0) used++;
                    }
                    for (int i = 0; i < rps.numPositivePics; i++) {
                        if (rps.usedByCurrPicS1[i] != 0) used++;
                    }
                    for (int i = 0; i < out.numLongTermSps + out.numLongTermPics; i++) {
                        if (out.usedByCurrPicLtFlag[i] != 0) used++;
                    }
                    if (used > 1) {
                        int bits = ceilLog2(used);
                        out.refPicListModificationFlagL0 = bs.bit() != 0;
                        if (out.refPicListModificationFlagL0) {
                            for (int i = 0; i < out.numRefIdxL0Active; i++) {
                                int entry = bs.bits(bits);
                                if (entry >= used) return -1;
                                out.listEntryL0[i] = (byte) entry;
                            }
                        }
                        if (out.sliceType == HevcCabac.SLICE_B) {
                            out.refPicListModificationFlagL1 = bs.bit() != 0;
                            if (out.refPicListModificationFlagL1) {
                                for (int i = 0; i < out.numRefIdxL1Active; i++) {
                                    int entry = bs.bits(bits);
                                    if (entry >= used) return -1;
                                    out.listEntryL1[i] = (byte) entry;
                                }
                            }
                        }
                    }
                }
                if (out.sliceType == HevcCabac.SLICE_B) {
                    out.mvdL1ZeroFlag = bs.bit() != 0;
                }
                if (pps.cabacInitPresentFlag) {
                    out.cabacInitFlag = bs.bit() != 0;
                }
                if (out.sliceTemporalMvpEnabledFlag) {
                    if (out.sliceType == HevcCabac.SLICE_B) {
                        out.collocatedFromL0Flag = bs.bit() != 0;
                    }
                    int nCol = out.collocatedFromL0Flag ? out.numRefIdxL0Active : out.numRefIdxL1Active;
                    if (nCol > 1) {
                        int idx = bs.ue();
                        if (idx < 0 || idx >= nCol) return -1;
                        out.collocatedRefIdx = idx;
                    }
                }
                if ((out.sliceType == HevcCabac.SLICE_P && pps.weightedPredFlag)
                        || (out.sliceType == HevcCabac.SLICE_B && pps.weightedBipredFlag)) {
                    if (parsePredWeightTable(bs, sps, out) != 0) {
                        ctx.error(Heic.Severity.ERROR, "invalid weighted prediction table");
                        return -1;
                    }
                }
                int fiveMinus = bs.ue();
                if (fiveMinus < 0 || fiveMinus > 4) return -1;
                out.maxNumMergeCand = 5 - fiveMinus;
            }

            out.sliceQpDelta = bs.se();
            if (pps.ppsSliceChromaQpOffsetsPresentFlag) {
                out.sliceCbQpOffset = bs.se();
                out.sliceCrQpOffset = bs.se();
            }
            if (pps.chromaQpOffsetListEnabledFlag) {
                out.cuChromaQpOffsetEnabledFlag = bs.bit() != 0;
            }
            if (pps.deblockingFilterOverrideEnabledFlag) {
                out.deblockingFilterOverrideFlag = bs.bit() != 0;
            }
            if (out.deblockingFilterOverrideFlag) {
                out.sliceDeblockingFilterDisabledFlag = bs.bit() != 0;
                if (!out.sliceDeblockingFilterDisabledFlag) {
                    out.sliceBetaOffsetDiv2 = bs.se();
                    out.sliceTcOffsetDiv2 = bs.se();
                }
            } else {
                out.sliceDeblockingFilterDisabledFlag = pps.ppsDeblockingFilterDisabledFlag;
                out.sliceBetaOffsetDiv2 = pps.ppsBetaOffsetDiv2;
                out.sliceTcOffsetDiv2 = pps.ppsTcOffsetDiv2;
            }

            if (pps.ppsLoopFilterAcrossSlicesEnabledFlag &&
                    (out.sliceSaoLumaFlag || out.sliceSaoChromaFlag || !out.sliceDeblockingFilterDisabledFlag)) {
                out.sliceLoopFilterAcrossSlicesEnabledFlag = bs.bit() != 0;
            } else {
                out.sliceLoopFilterAcrossSlicesEnabledFlag = pps.ppsLoopFilterAcrossSlicesEnabledFlag;
            }
        }

        if (pps.tilesEnabledFlag || pps.entropyCodingSyncEnabledFlag) {
            out.numEntryPointOffsets = bs.ue();
            if (out.numEntryPointOffsets > 0) {
                int offsetLenMinus1 = bs.ue();
                if (offsetLenMinus1 < 0 || offsetLenMinus1 > 31 || out.numEntryPointOffsets > 4096) return -1;
                out.entryPointOffsets = new int[out.numEntryPointOffsets];
                for (int e = 0; e < out.numEntryPointOffsets; e++) {
                    int v = bs.bits(offsetLenMinus1 + 1);
                    out.entryPointOffsets[e] = v + 1;
                }
            }
        }

        if (pps.sliceSegmentHeaderExtensionPresentFlag) {
            int extLen = bs.ue();
            for (int b = 0; b < extLen; b++) bs.bits(8);
        }

        bs.bit(); // alignment_bit_equal_to_one
        bs.byteAlign();

        if (bs.error) return -1;
        out.dataOffset = bs.bytePos;
        out.sliceQpY = 26 + pps.initQpMinus26 + out.sliceQpDelta;
        return 0;
    }
}
