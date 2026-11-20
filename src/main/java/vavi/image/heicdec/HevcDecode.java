package vavi.image.heicdec;

import java.util.Arrays;

/**
 * hevc_decode.c -- HEVC still-image entry.
 */
public final class HevcDecode {

    private HevcDecode() {}

    public static final int HEIC_PARAM_MAX_SPS = 16;
    public static final int HEIC_PARAM_MAX_PPS = 64;

    public static final int HEIC_DPB_UNMANAGED = 0;
    public static final int HEIC_DPB_UNUSED    = 1;
    public static final int HEIC_DPB_SHORT     = 2;
    public static final int HEIC_DPB_LONG      = 3;

    public static final class ParamCache {
        public Heic.Hvcc hvcc;
        public long hvccFp;
        public HevcParams.Sps[] spsSet = new HevcParams.Sps[HEIC_PARAM_MAX_SPS];
        public HevcParams.Pps[] ppsSet = new HevcParams.Pps[HEIC_PARAM_MAX_PPS];
        public boolean[] spsValid = new boolean[HEIC_PARAM_MAX_SPS];
        public boolean[] ppsValid = new boolean[HEIC_PARAM_MAX_PPS];
        public boolean haveSps;
        public boolean havePps;
    }

    private static ParamCache paramCacheGet(HeicContext ctx) {
        if (ctx.hevcParamCache instanceof ParamCache pc) {
            return pc;
        }
        ParamCache pc = new ParamCache();
        ctx.hevcParamCache = pc;
        return pc;
    }

    private static long hvccFingerprint(Heic.Hvcc cfg) {
        if (cfg == null) return 0;
        long h = 1469598103934665603L;
        h ^= (cfg.nNalUnits + 1L);
        h *= 1099511628211L;
        h ^= ((cfg.lengthSizeMinusOne & 0xFFL) + 1L);
        h *= 1099511628211L;
        for (int i = 0; i < cfg.nNalUnits; i++) {
            byte[] p = cfg.nalUnits[i];
            int n = p != null ? p.length : 0;
            h ^= (p != null ? System.identityHashCode(p) : 0);
            h *= 1099511628211L;
            h ^= (n + 1L);
            h *= 1099511628211L;
            if (p != null) {
                for (int j = 0; j < n; j++) {
                    h ^= (p[j] & 0xFFL);
                    h *= 1099511628211L;
                }
            }
        }
        return h;
    }

    private static Heic.Frame findPrevTid0(Heic.Frame[] refs, int nRefs) {
        for (int i = 0; i < nRefs; i++) {
            if (refs[i] == null || !refs[i].pocValid || refs[i].temporalId != 0)
                continue;
            int type = refs[i].nalUnitType & 0xFF;
            if (type == HevcBitstream.NAL_RADL_N || type == HevcBitstream.NAL_RADL_R
                || type == HevcBitstream.NAL_RASL_N || type == HevcBitstream.NAL_RASL_R)
                continue;
            if (type < HevcBitstream.NAL_BLA_W_LP && (type & 1) == 0)
                continue;
            return refs[i];
        }
        return null;
    }

    private static void setDpbMark(Heic.Frame f, int mark) {
        if (f != null) f.dpbMark = mark;
    }

    private static boolean refsAreManaged(Heic.Frame[] refs, int nRefs) {
        for (int i = 0; i < nRefs; i++) {
            if (refs[i] != null && (refs[i].dpbMark & 0xFF) != HEIC_DPB_UNMANAGED)
                return true;
        }
        return false;
    }

    private static boolean refIsAvailable(Heic.Frame f, boolean managed) {
        if (f == null || !f.pocValid) return false;
        if (!managed) return true;
        int m = f.dpbMark & 0xFF;
        return m == HEIC_DPB_SHORT || m == HEIC_DPB_LONG;
    }

    private static boolean nalIsReference(int nalType) {
        if (nalType >= HevcBitstream.NAL_BLA_W_LP && nalType <= HevcBitstream.NAL_CRA)
            return true;
        if (nalType <= HevcBitstream.NAL_RASL_R)
            return (nalType & 1) != 0;
        return false;
    }

    private static int findRefByPoc(Heic.Frame[] refs, int nRefs,
                                    int poc, int pocMask, boolean lsbOnly,
                                    boolean managed) {
        for (int i = nRefs - 1; i >= 0; i--) {
            if (!refIsAvailable(refs[i], managed)) continue;
            if ((!lsbOnly && refs[i].poc == poc)
                || (lsbOnly && ((refs[i].poc & pocMask) == (poc & pocMask))))
                return i;
        }
        return -1;
    }

    private static int ltPocFromSh(HevcSlice.SliceHeader sh, int i, int currPoc,
                                   int pocMask, int[] outPoc, boolean[] outLsbOnly) {
        int poc = sh.pocLsbLt[i];
        boolean lsbOnly = (sh.deltaPocMsbPresentFlag[i] == 0);
        if (!lsbOnly) {
            long delta = (long) sh.deltaPocMsbCycleLt[i] * ((pocMask & 0xFFFFFFFFL) + 1L);
            int currMsb = currPoc - sh.slicePicOrderCntLsb;
            if (delta > Integer.MAX_VALUE) return -1;
            long fullPoc = (long) currMsb + poc - delta;
            if (fullPoc < Integer.MIN_VALUE || fullPoc > Integer.MAX_VALUE) return -1;
            poc = (int) fullPoc;
        }
        outPoc[0] = poc;
        outLsbOnly[0] = lsbOnly;
        return 0;
    }

    private static int buildRefLists(HeicContext ctx, HevcParams.Sps sps,
                                     HevcSlice.SliceHeader sh,
                                     int currPoc,
                                     Heic.Frame[] refs, int nRefs,
                                     boolean clearDpb,
                                     Heic.Frame[] l0, int[] nL0,
                                     Heic.Frame[] l1, int[] nL1) {
        HevcParams.StRps rps = sh.hasInlineShortTermRps
            ? sh.inlineShortTermRps
            : (sh.shortTermRefPicSetIdx < sps.numShortTermRefPicSets
                ? sps.shortTermRps[sh.shortTermRefPicSetIdx]
                : null);
        Heic.Frame[] before = new Heic.Frame[Heic.MAX_REF_PICS];
        Heic.Frame[] after = new Heic.Frame[Heic.MAX_REF_PICS];
        Heic.Frame[] lt = new Heic.Frame[Heic.MAX_REF_PICS];
        Heic.Frame[] temp0 = new Heic.Frame[Heic.MAX_REF_PICS];
        Heic.Frame[] temp1 = new Heic.Frame[Heic.MAX_REF_PICS];
        Heic.Frame[] kept = new Heic.Frame[Heic.MAX_REF_PICS * 2];
        int[] keptMark = new int[Heic.MAX_REF_PICS * 2];
        int pocMask = (1 << (sps.log2MaxPicOrderCntLsbMinus4 + 4)) - 1;
        int nBefore = 0, nAfter = 0, nLt = 0, nTemp = 0, nKept = 0;
        boolean needLists = sh.sliceType != HevcCabac.SLICE_I;

        boolean managed = refsAreManaged(refs, nRefs);
        if (clearDpb) {
            for (int i = 0; i < nRefs; i++)
                setDpbMark(refs[i], HEIC_DPB_UNUSED);
            managed = true;
        }

        if (rps != null) {
            for (int i = 0; i < rps.numNegativePics; i++) {
                int idx = findRefByPoc(refs, nRefs, currPoc + rps.deltaPocS0[i], pocMask, false, managed);
                if (idx < 0) continue;
                if (nKept < kept.length) {
                    kept[nKept] = refs[idx];
                    keptMark[nKept++] = HEIC_DPB_SHORT;
                }
                if (rps.usedByCurrPicS0[i] != 0 && nBefore < Heic.MAX_REF_PICS)
                    before[nBefore++] = refs[idx];
            }
            for (int i = 0; i < rps.numPositivePics; i++) {
                int idx = findRefByPoc(refs, nRefs, currPoc + rps.deltaPocS1[i], pocMask, false, managed);
                if (idx < 0) continue;
                if (nKept < kept.length) {
                    kept[nKept] = refs[idx];
                    keptMark[nKept++] = HEIC_DPB_SHORT;
                }
                if (rps.usedByCurrPicS1[i] != 0 && nAfter < Heic.MAX_REF_PICS)
                    after[nAfter++] = refs[idx];
            }
        }

        int[] outPoc = new int[1];
        boolean[] outLsbOnly = new boolean[1];
        for (int i = 0; i < sh.numLongTermSps + sh.numLongTermPics; i++) {
            if (ltPocFromSh(sh, i, currPoc, pocMask, outPoc, outLsbOnly) != 0)
                continue;
            int idx = findRefByPoc(refs, nRefs, outPoc[0], pocMask, outLsbOnly[0], managed);
            if (idx < 0) continue;
            if (nKept < kept.length) {
                kept[nKept] = refs[idx];
                keptMark[nKept++] = HEIC_DPB_LONG;
            }
            if (sh.usedByCurrPicLtFlag[i] != 0 && nLt < Heic.MAX_REF_PICS)
                lt[nLt++] = refs[idx];
        }

        boolean doMark = managed || nKept > 0
            || sh.numLongTermSps + sh.numLongTermPics > 0
            || (rps != null && (rps.numNegativePics != 0 || rps.numPositivePics != 0));
        if (doMark) {
            for (int i = 0; i < nRefs; i++)
                setDpbMark(refs[i], HEIC_DPB_UNUSED);
            for (int i = 0; i < nKept; i++)
                setDpbMark(kept[i], keptMark[i]);
        }

        if (!needLists) {
            if (nL0 != null) nL0[0] = 0;
            if (nL1 != null) nL1[0] = 0;
            return 0;
        }

        nTemp = nBefore + nAfter + nLt;
        if (nTemp == 0) {
            for (int i = 0; i < nRefs && nBefore < Heic.MAX_REF_PICS; i++) {
                if (refs[i] != null && refIsAvailable(refs[i], managed))
                    before[nBefore++] = refs[i];
            }
            nTemp = nBefore;
        }
        if (nTemp == 0) {
            ctx.error(Heic.Severity.ERROR, "no supplied HEVC reference matches active RPS");
            return -1;
        }
        nTemp = 0;
        for (int i = 0; i < nBefore && nTemp < Heic.MAX_REF_PICS; i++)
            temp0[nTemp++] = before[i];
        for (int i = 0; i < nAfter && nTemp < Heic.MAX_REF_PICS; i++)
            temp0[nTemp++] = after[i];
        for (int i = 0; i < nLt && nTemp < Heic.MAX_REF_PICS; i++)
            temp0[nTemp++] = lt[i];
        for (int i = 0; i < sh.numRefIdxL0Active; i++) {
            int entry = sh.refPicListModificationFlagL0
                ? (sh.listEntryL0[i] & 0xFF)
                : (i % nTemp);
            if (entry < 0 || entry >= nTemp) {
                ctx.error(Heic.Severity.ERROR, "HEVC L0 list entry has no supplied reference");
                return -1;
            }
            l0[i] = temp0[entry];
        }
        nL0[0] = sh.numRefIdxL0Active;

        nL1[0] = 0;
        if (sh.sliceType == HevcCabac.SLICE_B) {
            nTemp = 0;
            for (int i = 0; i < nAfter && nTemp < Heic.MAX_REF_PICS; i++)
                temp1[nTemp++] = after[i];
            for (int i = 0; i < nBefore && nTemp < Heic.MAX_REF_PICS; i++)
                temp1[nTemp++] = before[i];
            for (int i = 0; i < nLt && nTemp < Heic.MAX_REF_PICS; i++)
                temp1[nTemp++] = lt[i];
            for (int i = 0; i < sh.numRefIdxL1Active; i++) {
                int entry = sh.refPicListModificationFlagL1
                    ? (sh.listEntryL1[i] & 0xFF)
                    : (i % nTemp);
                if (entry < 0 || entry >= nTemp) {
                    ctx.error(Heic.Severity.ERROR, "HEVC L1 list entry has no supplied reference");
                    return -1;
                }
                l1[i] = temp1[entry];
            }
            nL1[0] = sh.numRefIdxL1Active;
        }
        return 0;
    }

    private static int decodeImpl(HeicContext ctx, Heic.Hvcc cfg,
                                  byte[] data, int dataOff, int len,
                                  Heic.Frame[] refs, int nRefs,
                                  Heic.Frame out, Heic.Abort ab) {
        if (ctx == null || cfg == null || data == null || out == null) return -1;
        if (Heic.Abort.check(ab)) return -1;
        ParamCache pc = paramCacheGet(ctx);

        boolean haveSps = false, havePps = false;
        int activePpsId = -1;

        long fp = hvccFingerprint(cfg);
        if (pc.hvcc == cfg && pc.hvccFp == fp && pc.haveSps) {
            haveSps = true;
            havePps = pc.havePps;
        } else {
            Arrays.fill(pc.spsSet, null);
            Arrays.fill(pc.ppsSet, null);
            Arrays.fill(pc.spsValid, false);
            Arrays.fill(pc.ppsValid, false);
            pc.hvcc = cfg;
            pc.hvccFp = fp;
            pc.haveSps = false;
            pc.havePps = false;
            for (int i = 0; i < cfg.nNalUnits; i++) {
                byte[] nalu = cfg.nalUnits[i];
                if (nalu == null) continue;
                HevcBitstream.Nal param = new HevcBitstream.Nal();
                if (HevcBitstream.parseSingleNal(ctx, nalu, 0, nalu.length, param) != 0)
                    continue;
                if (param.type == HevcBitstream.NAL_SPS) {
                    HevcParams.Sps tmp = new HevcParams.Sps();
                    if (HevcParams.parseSps(ctx, param.payload, param.payloadLen, tmp) == 0
                        && tmp.spsSeqParameterSetId < HEIC_PARAM_MAX_SPS) {
                        pc.spsSet[tmp.spsSeqParameterSetId] = tmp;
                        pc.spsValid[tmp.spsSeqParameterSetId] = true;
                        haveSps = true;
                        pc.haveSps = true;
                    }
                } else if (param.type == HevcBitstream.NAL_PPS) {
                    HevcParams.Pps tmp = new HevcParams.Pps();
                    if (HevcParams.parsePps(ctx, param.payload, param.payloadLen, tmp) == 0) {
                        if (tmp.ppsPicParameterSetId < HEIC_PARAM_MAX_PPS) {
                            int id = tmp.ppsPicParameterSetId;
                            pc.ppsSet[id] = tmp;
                            pc.ppsValid[id] = true;
                            havePps = true;
                            pc.havePps = true;
                            activePpsId = id;
                        }
                    }
                }
            }
        }
        if (!haveSps) {
            ctx.error(Heic.Severity.ERROR, "missing SPS");
            return -1;
        }

        int lengthSize = (cfg.lengthSizeMinusOne & 0xFF) + 1;
        HevcBitstream.Nal[] nals = HevcBitstream.parseLengthPrefixed(ctx, data, dataOff, len, lengthSize);
        if (nals == null) return -1;
        int nNals = nals.length;

        for (HevcBitstream.Nal nal : nals) {
            if (nal.type == HevcBitstream.NAL_PPS) {
                HevcParams.Pps tmp = new HevcParams.Pps();
                if (HevcParams.parsePps(ctx, nal.payload, nal.payloadLen, tmp) == 0) {
                    if (tmp.ppsPicParameterSetId < HEIC_PARAM_MAX_PPS) {
                        int id = tmp.ppsPicParameterSetId;
                        pc.ppsSet[id] = tmp;
                        pc.ppsValid[id] = true;
                        havePps = true;
                        pc.havePps = true;
                        activePpsId = id;
                    }
                }
                pc.hvcc = null;
            } else if (nal.type == HevcBitstream.NAL_SPS) {
                HevcParams.Sps tmp = new HevcParams.Sps();
                if (HevcParams.parseSps(ctx, nal.payload, nal.payloadLen, tmp) == 0
                        && tmp.spsSeqParameterSetId < HEIC_PARAM_MAX_SPS) {
                    pc.spsSet[tmp.spsSeqParameterSetId] = tmp;
                    pc.spsValid[tmp.spsSeqParameterSetId] = true;
                    haveSps = true;
                    pc.haveSps = true;
                }
                pc.hvcc = null;
            }
        }

        HevcParams.Sps sps = null;
        HevcParams.Pps pps = null;
        if (activePpsId < 0) {
            for (int i = 0; i < HEIC_PARAM_MAX_PPS; i++) {
                if (pc.ppsValid[i]) {
                    activePpsId = i;
                    break;
                }
            }
        }
        if (activePpsId >= 0 && pc.ppsValid[activePpsId]) {
            pps = pc.ppsSet[activePpsId];
            if (pps.ppsSeqParameterSetId < HEIC_PARAM_MAX_SPS && pc.spsValid[pps.ppsSeqParameterSetId])
                sps = pc.spsSet[pps.ppsSeqParameterSetId];
        }
        if (sps == null) {
            for (int i = 0; i < HEIC_PARAM_MAX_SPS; i++) {
                if (pc.spsValid[i]) {
                    sps = pc.spsSet[i];
                    break;
                }
            }
        }
        if (sps == null) {
            ctx.error(Heic.Severity.ERROR, "missing SPS");
            return -1;
        }
        if (pps == null) {
            ctx.error(Heic.Severity.ERROR, "missing PPS");
            return -1;
        }
        havePps = true;

        if (ctx.framePrepare(out, sps.picWidthInLumaSamples, sps.picHeightInLumaSamples,
                             8 + sps.bitDepthLumaMinus8, sps.chromaFormatIdc) != 0) {
            return -1;
        }
        out.chromaBitDepth = sps.chromaFormatIdc != 0 ? 8 + sps.bitDepthChromaMinus8 : 0;
        out.fullRange = sps.videoFullRangeFlag;
        if (sps.colourDescriptionPresentFlag && sps.matrixCoeffs != 2)
            out.matrixCoeffs = sps.matrixCoeffs;
        else
            out.matrixCoeffs = 6;
        out.colorPrimaries = sps.colourDescriptionPresentFlag ? sps.colourPrimaries : 1;
        out.transferCharacteristics = sps.colourDescriptionPresentFlag ? sps.transferCharacteristics : 13;

        if (sps.conformanceWindowFlag) {
            int subW = 2, subH = 2;
            subH = switch (sps.chromaFormatIdc) {
                case 0 -> {
                    subW = 1;
                    yield 1;
                }
                case 1 -> {
                    subW = 2;
                    yield 2;
                }
                case 2 -> {
                    subW = 2;
                    yield 1;
                }
                case 3 -> {
                    subW = 1;
                    yield 1;
                }
                default -> subH;
            };
            out.cropLeft = sps.confWinLeftOffset * subW;
            out.cropRight = sps.confWinRightOffset * subW;
            out.cropTop = sps.confWinTopOffset * subH;
            out.cropBottom = sps.confWinBottomOffset * subH;
        }

        HevcCtu.HevcPicture picture = null;
        HevcSlice.SliceHeader independent = null;
        boolean hasSlice = false;
        boolean failed = false;
        boolean decodeOk = false;

        for (HevcBitstream.Nal nal : nals) {
            if (!HevcBitstream.nalIsSlice(nal.type) || nal.nuhLayerId != 0)
                continue;
            hasSlice = true;
            if (!havePps) {
                ctx.error(Heic.Severity.ERROR, "missing PPS");
                failed = true;
                break;
            }
            HevcSlice.SliceHeader sh = new HevcSlice.SliceHeader();
            if (HevcSlice.parseSliceHeader(ctx, nal, sps, pps, independent, sh) != 0) {
                failed = true;
                break;
            }
            if (sh.firstSliceSegmentInPicFlag && picture != null) {
                ctx.error(Heic.Severity.ERROR, "sample contains more than one HEVC picture");
                failed = true;
                break;
            }
            if (!sh.dependentSliceSegmentFlag) {
                independent = new HevcSlice.SliceHeader();
                independent.copyFrom(sh);
            }
            ctx.error(Heic.Severity.INFO,
                    "slice hdr OK type=%d dependent=%d address=%d qp_y=%d data_off=%d CTUs=%d entries=%d",
                    sh.sliceType, sh.dependentSliceSegmentFlag ? 1 : 0,
                    sh.sliceSegmentAddress, sh.sliceQpY,
                    sh.dataOffset, sps.picSizeInCtbs,
                    sh.numEntryPointOffsets);
            if (sh.dataOffset >= nal.payloadLen) {
                ctx.error(Heic.Severity.ERROR, "empty slice data");
                failed = true;
                break;
            }
            int sliceDataOff = sh.dataOffset;
            int sliceLen = nal.payloadLen - sh.dataOffset;
            int off = sh.dataOffset;
            int epInHdr = 0;
            for (int e = 0; e < nal.nEpPositions; e++) {
                int rbspPos = nal.epPositions[e] - e;
                if (rbspPos < off) epInHdr++;
            }
            int[] eps = new int[nal.nEpPositions];
            int ne = 0;
            for (int e = 0; e < nal.nEpPositions; e++) {
                int p = nal.epPositions[e];
                int rbspPos = p - e;
                int sliceEbspStart = off + epInHdr;
                if (rbspPos < off || p < sliceEbspStart) continue;
                eps[ne++] = p - sliceEbspStart;
            }

            Heic.Frame[] l0 = new Heic.Frame[Heic.MAX_REF_PICS];
            Heic.Frame[] l1 = new Heic.Frame[Heic.MAX_REF_PICS];
            int[] nL0 = new int[1], nL1 = new int[1];

            if (!failed && picture == null) {
                Heic.Frame prevTid0 = findPrevTid0(refs, nRefs);
                int pocBits = sps.log2MaxPicOrderCntLsbMinus4 + 4;
                int maxPocLsb = 1 << pocBits;
                boolean resetPoc = nal.type >= HevcBitstream.NAL_BLA_W_LP
                        && nal.type <= HevcBitstream.NAL_IDR_N_LP;
                out.poc = sh.slicePicOrderCntLsb;
                if (!resetPoc && prevTid0 != null) {
                    int prevLsb = prevTid0.poc & (maxPocLsb - 1);
                    int prevMsb = prevTid0.poc - prevLsb;
                    int currLsb = sh.slicePicOrderCntLsb;
                    if (currLsb < prevLsb && prevLsb - currLsb >= maxPocLsb / 2)
                        out.poc += prevMsb + maxPocLsb;
                    else if (currLsb > prevLsb && currLsb - prevLsb > maxPocLsb / 2)
                        out.poc += prevMsb - maxPocLsb;
                    else
                        out.poc += prevMsb;
                }
                out.pocValid = true;
                out.nalUnitType = nal.type;
                out.temporalId = nal.temporalId;
                out.picOutputFlag = sh.picOutputFlag;
                out.noOutputOfPriorPicsFlag = sh.noOutputOfPriorPicsFlag ? 1 : 0;
                if (buildRefLists(ctx, sps, sh, out.poc, refs, nRefs, resetPoc, l0, nL0, l1, nL1) != 0)
                    failed = true;
                out.dpbMark = nalIsReference(out.nalUnitType & 0xFF) ? HEIC_DPB_SHORT : HEIC_DPB_UNUSED;
            } else if (!failed && sh.sliceType != HevcCabac.SLICE_I
                    && buildRefLists(ctx, sps, sh, out.poc, refs, nRefs, false, l0, nL0, l1, nL1) != 0) {
                failed = true;
            }
            if (!failed && picture == null) {
                picture = HevcCtu.pictureNew(ctx, sps, pps, sh, l0, nL0[0], l1, nL1[0], out);
                if (picture == null) failed = true;
            }
            if (!failed && HevcCtu.pictureDecodeSegment(
                    picture, sh, nal.payload, sliceDataOff, sliceLen, eps, ne,
                    l0, nL0[0], l1, nL1[0], ab) != 0) {
                failed = true;
            }
            if (failed) break;
        }
        if (!hasSlice)
            ctx.error(Heic.Severity.ERROR, "no VCL slice NAL");
        if (!failed && picture != null && HevcCtu.pictureFinish(picture) == 0)
            decodeOk = true;
        HevcCtu.pictureDestroy(picture);

        if (!decodeOk) {
            ctx.frameFree(out);
            return -1;
        }
        return 0;
    }

    public static int decode(HeicContext ctx, Heic.Hvcc cfg,
                             byte[] data, int dataOff, int len,
                             Heic.Frame out, Heic.Abort ab) {
        return decodeImpl(ctx, cfg, data, dataOff, len, null, 0, out, ab);
    }

    public static int decodeRef(HeicContext ctx, Heic.Hvcc cfg,
                                byte[] data, int dataOff, int len,
                                Heic.Frame ref, Heic.Frame out,
                                Heic.Abort ab) {
        Heic.Frame[] refs = ref != null ? new Heic.Frame[] {ref} : null;
        return decodeImpl(ctx, cfg, data, dataOff, len, refs, ref != null ? 1 : 0, out, ab);
    }

    public static int decodeRefs(HeicContext ctx, Heic.Hvcc cfg,
                                 byte[] data, int dataOff, int len,
                                 Heic.Frame[] refs, int nRefs,
                                 Heic.Frame out, Heic.Abort ab) {
        if (nRefs < 0 || nRefs > Heic.MAX_ITEMS) return -1;
        return decodeImpl(ctx, cfg, data, dataOff, len, refs, nRefs, out, ab);
    }
}
