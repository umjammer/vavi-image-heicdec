/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec;

import java.util.Arrays;

/**
 * HevcResidual.
 * <p>
 * Port of hevc_residual.c — residual_coding CABAC path.
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-19 nsano initial version <br>
 */
public class HevcResidual {

    public static final int MAX_COEFF = 1024;

    public static final int SCAN_DIAG = 0;
    public static final int SCAN_HORIZ = 1;
    public static final int SCAN_VERT = 2;

    public static class CoeffBuf {
        public final int[] coeffs = new int[MAX_COEFF];
        public final short[] narrow = new short[MAX_COEFF];
        public int log2Size;
        public int numNonzero;
    }

    private static final int[][] SCAN_4X4_DIAG = {
        {0, 0}, {0, 1}, {1, 0}, {0, 2}, {1, 1}, {2, 0}, {0, 3}, {1, 2},
        {2, 1}, {3, 0}, {1, 3}, {2, 2}, {3, 1}, {2, 3}, {3, 2}, {3, 3},
    };
    private static final int[][] SCAN_4X4_HORIZ = {
        {0, 0}, {1, 0}, {2, 0}, {3, 0}, {0, 1}, {1, 1}, {2, 1}, {3, 1},
        {0, 2}, {1, 2}, {2, 2}, {3, 2}, {0, 3}, {1, 3}, {2, 3}, {3, 3},
    };
    private static final int[][] SCAN_4X4_VERT = {
        {0, 0}, {0, 1}, {0, 2}, {0, 3}, {1, 0}, {1, 1}, {1, 2}, {1, 3},
        {2, 0}, {2, 1}, {2, 2}, {2, 3}, {3, 0}, {3, 1}, {3, 2}, {3, 3},
    };

    private static final int[][] SCAN_1X1 = {{0, 0}};
    private static final int[][] SCAN_2X2_DIAG = {{0, 0}, {0, 1}, {1, 0}, {1, 1}};
    private static final int[][] SCAN_2X2_HORIZ = {{0, 0}, {1, 0}, {0, 1}, {1, 1}};
    private static final int[][] SCAN_4X4_SB_DIAG = {
        {0, 0}, {0, 1}, {1, 0}, {0, 2}, {1, 1}, {2, 0}, {0, 3}, {1, 2},
        {2, 1}, {3, 0}, {1, 3}, {2, 2}, {3, 1}, {2, 3}, {3, 2}, {3, 3},
    };
    private static final int[][] SCAN_8X8_SB_DIAG = {
        {0, 0}, {0, 1}, {1, 0}, {0, 2}, {1, 1}, {2, 0}, {0, 3}, {1, 2},
        {2, 1}, {3, 0}, {0, 4}, {1, 3}, {2, 2}, {3, 1}, {4, 0}, {0, 5},
        {1, 4}, {2, 3}, {3, 2}, {4, 1}, {5, 0}, {0, 6}, {1, 5}, {2, 4},
        {3, 3}, {4, 2}, {5, 1}, {6, 0}, {0, 7}, {1, 6}, {2, 5}, {3, 4},
        {4, 3}, {5, 2}, {6, 1}, {7, 0}, {1, 7}, {2, 6}, {3, 5}, {4, 4},
        {5, 3}, {6, 2}, {7, 1}, {2, 7}, {3, 6}, {4, 5}, {5, 4}, {6, 3},
        {7, 2}, {3, 7}, {4, 6}, {5, 5}, {6, 4}, {7, 3}, {4, 7}, {5, 6},
        {6, 5}, {7, 4}, {5, 7}, {6, 6}, {7, 5}, {6, 7}, {7, 6}, {7, 7},
    };

    private static final int[] INV_8X8_SB_DIAG = {
         0,  2,  5,  9, 14, 20, 27, 35,  1,  4,  8, 13, 19, 26, 34, 42,
         3,  7, 12, 18, 25, 33, 41, 48,  6, 11, 17, 24, 32, 40, 47, 53,
        10, 16, 23, 31, 39, 46, 52, 57, 15, 22, 30, 38, 45, 51, 56, 60,
        21, 29, 37, 44, 50, 55, 59, 62, 28, 36, 43, 49, 54, 58, 61, 63
    };

    private static final int[][] SIG_CTX_4X4 = {
        {0, 2, 1, 6, 3, 4, 7, 6, 4, 5, 7, 8, 5, 8, 8, 8},
        {0, 1, 4, 5, 2, 3, 4, 5, 6, 6, 8, 8, 7, 7, 8, 8},
        {0, 2, 6, 7, 1, 3, 6, 7, 4, 4, 8, 8, 5, 5, 8, 8},
    };

    private static final int[][][] SIG_CTX_LOCAL = {
        {
            {2, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0},
            {2, 1, 2, 0, 1, 2, 0, 0, 1, 2, 0, 0, 1, 0, 0, 0},
            {2, 2, 1, 2, 1, 0, 2, 1, 0, 0, 1, 0, 0, 0, 0, 0},
            {2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2},
        },
        {
            {2, 1, 1, 0, 1, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0},
            {2, 2, 2, 2, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0},
            {2, 1, 0, 0, 2, 1, 0, 0, 2, 1, 0, 0, 2, 1, 0, 0},
            {2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2},
        },
        {
            {2, 1, 1, 0, 1, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0},
            {2, 1, 0, 0, 2, 1, 0, 0, 2, 1, 0, 0, 2, 1, 0, 0},
            {2, 2, 2, 2, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0},
            {2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2},
        },
    };

    private static final int[] INV_4X4_DIAG = {
        0, 2, 5, 9, 1, 4, 8, 12, 3, 7, 11, 14, 6, 10, 13, 15
    };
    private static final int[] INV_4X4_HORIZ = {
        0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15
    };
    private static final int[] INV_4X4_VERT = {
        0, 4, 8, 12, 1, 5, 9, 13, 2, 6, 10, 14, 3, 7, 11, 15
    };
    private static final int[] INV_2X2_DIAG = {0, 2, 1, 3};
    private static final int[] INV_2X2_HORIZ = {0, 1, 2, 3};

    public static int getScanOrder(int log2Size, int intraMode, int cIdx, boolean chroma444) {
        boolean useDirectional;
        if (cIdx == 0) {
            useDirectional = (log2Size == 2 || log2Size == 3);
        } else {
            useDirectional = (log2Size == 2 || (log2Size == 3 && chroma444));
        }
        if (!useDirectional) return SCAN_DIAG;
        if (intraMode >= 6 && intraMode <= 14) return SCAN_VERT;
        if (intraMode >= 22 && intraMode <= 30) return SCAN_HORIZ;
        return SCAN_DIAG;
    }

    private static int[][] scan4x4(int order) {
        if (order == SCAN_HORIZ) return SCAN_4X4_HORIZ;
        if (order == SCAN_VERT) return SCAN_4X4_VERT;
        return SCAN_4X4_DIAG;
    }

    private static int[][] getScanSub(int log2Size, int order) {
        return switch (log2Size) {
            case 2 -> SCAN_1X1;
            case 3 -> (order == SCAN_HORIZ) ? SCAN_2X2_HORIZ : SCAN_2X2_DIAG;
            case 4 -> SCAN_4X4_SB_DIAG;
            case 5 -> SCAN_8X8_SB_DIAG;
            default -> SCAN_1X1;
        };
    }

    private static int findScanPos(int[][] scan, int n, int x, int y) {
        if (n == 1) return 0;
        if (n == 4) {
            if (scan == SCAN_2X2_DIAG) return INV_2X2_DIAG[(y << 1) | x];
            if (scan == SCAN_2X2_HORIZ) return INV_2X2_HORIZ[(y << 1) | x];
        }
        if (n == 16 && scan == SCAN_4X4_SB_DIAG) return INV_4X4_DIAG[(y << 2) | x];
        if (n == 64 && scan == SCAN_8X8_SB_DIAG) return INV_8X8_SB_DIAG[(y << 3) | x];
        for (int i = 0; i < n; i++) {
            if (scan[i][0] == x && scan[i][1] == y) return i;
        }
        return 0;
    }

    private static int findScanPos4x4(int[][] scan, int x, int y) {
        if (scan == SCAN_4X4_DIAG) return INV_4X4_DIAG[(y << 2) | x];
        if (scan == SCAN_4X4_HORIZ) return INV_4X4_HORIZ[(y << 2) | x];
        if (scan == SCAN_4X4_VERT) return INV_4X4_VERT[(y << 2) | x];
        for (int i = 0; i < 16; i++) {
            if (scan[i][0] == x && scan[i][1] == y) return i;
        }
        return 0;
    }

    private static int decodeLastSigPrefix(HevcCabac cabac, HevcCabac.CtxModel[] ctx,
                                           int log2Size, int cIdx, boolean isX) {
        int ctxBase = isX ? HevcCabac.CTX_LAST_SIG_COEFF_X_PREFIX : HevcCabac.CTX_LAST_SIG_COEFF_Y_PREFIX;
        int ctxOffset, ctxShift;
        if (cIdx == 0) {
            ctxOffset = 3 * (log2Size - 2) + ((log2Size - 1) >> 2);
            ctxShift = (log2Size + 1) >> 2;
        } else {
            ctxOffset = 15;
            ctxShift = log2Size - 2;
        }
        int maxPrefix = (log2Size << 1) - 1;
        int prefix = 0;
        while (prefix < maxPrefix) {
            int ctxIdx = ctxBase + ctxOffset + (prefix >> ctxShift);
            if (cabac.decodeBin(ctx[ctxIdx]) == 0) break;
            prefix++;
        }
        return prefix;
    }

    private static int decodeLastSigPos(HevcCabac cabac, HevcCabac.CtxModel[] ctx,
                                        int log2Size, int cIdx, int[] outXY) {
        int xPrefix = decodeLastSigPrefix(cabac, ctx, log2Size, cIdx, true);
        int yPrefix = decodeLastSigPrefix(cabac, ctx, log2Size, cIdx, false);
        int x, y;
        if (xPrefix > 3) {
            int nBits = (xPrefix >> 1) - 1;
            int suffix = cabac.decodeBypassBits(nBits);
            x = ((2 + (xPrefix & 1)) << nBits) + suffix;
        } else {
            x = xPrefix;
        }
        if (yPrefix > 3) {
            int nBits = (yPrefix >> 1) - 1;
            int suffix = cabac.decodeBypassBits(nBits);
            y = ((2 + (yPrefix & 1)) << nBits) + suffix;
        } else {
            y = yPrefix;
        }
        outXY[0] = x;
        outXY[1] = y;
        return 0;
    }

    private static boolean decodeCodedSbFlag(HevcCabac cabac, HevcCabac.CtxModel[] ctx,
                                             int cIdx, int csbfNeighbors) {
        int csbfCtx = csbfNeighbors != 0 ? 1 : 0;
        int ctxIdx = HevcCabac.CTX_CODED_SUB_BLOCK_FLAG + csbfCtx + (cIdx > 0 ? 2 : 0);
        return cabac.decodeBin(ctx[ctxIdx]) != 0;
    }

    private static boolean decodeGreater1(HevcCabac cabac, HevcCabac.CtxModel[] ctx, int cIdx,
                                          int ctxSet, int greater1Ctx) {
        int ctxIdx = HevcCabac.CTX_COEFF_ABS_LEVEL_GREATER1
                + (cIdx > 0 ? 16 : 0)
                + ctxSet * 4
                + Math.min(greater1Ctx, 3);
        return cabac.decodeBin(ctx[ctxIdx]) != 0;
    }

    private static boolean decodeGreater2(HevcCabac cabac, HevcCabac.CtxModel[] ctx, int cIdx, int ctxSet) {
        int ctxIdx = HevcCabac.CTX_COEFF_ABS_LEVEL_GREATER2 + (cIdx > 0 ? 4 : 0) + ctxSet;
        return cabac.decodeBin(ctx[ctxIdx]) != 0;
    }

    private static int decodeAbsRemaining(HevcCabac cabac, int rice,
                                          boolean limitedPrefix, int maxTransformRange) {
        int prefix = 0;
        if (limitedPrefix) {
            int longest = 32 - (3 + maxTransformRange) + 3;
            while (prefix < longest && cabac.decodeBypass() != 0) prefix++;
        } else {
            while (cabac.decodeBypass() != 0 && prefix < 18) prefix++;
        }
        if ((!limitedPrefix && prefix >= 18) || prefix - Math.min(prefix, 3) + rice > 31) {
            cabac.error = true;
            return 0;
        }
        if (prefix <= 3) {
            int suffix = rice > 0 ? cabac.decodeBypassBits(rice) : 0;
            return (prefix << rice) + suffix;
        } else if (limitedPrefix) {
            int maxPrefix = 32 - (3 + maxTransformRange);
            int prefixLen = prefix - 3;
            int suffixLen = (prefixLen == maxPrefix) ? (maxTransformRange - rice) : prefixLen;
            int suffix = cabac.decodeBypassBits(suffixLen + rice);
            return suffix + ((((1 << prefixLen) - 1) + 3) << rice);
        } else {
            int suffixBits = prefix - 3 + rice;
            int suffix = cabac.decodeBypassBits(suffixBits);
            int base = ((1 << (prefix - 3)) + 2) << rice;
            return base + suffix;
        }
    }

    public static int decodeResidual(HevcCabac cabac, HevcCabac.CtxModel[] ctx,
                                     int log2Size, int cIdx, int scanOrder,
                                     boolean signDataHiding, boolean cuTransquantBypass,
                                     boolean transformSkipEnabled, int maxTransformSkipLog2,
                                     boolean transformSkipContextEnabled,
                                     boolean implicitRdpcmEnabled, boolean explicitRdpcmEnabled,
                                     boolean persistentRiceAdaptationEnabled,
                                     boolean cabacBypassAlignmentEnabled,
                                     boolean extendedPrecisionProcessing,
                                     int maxTransformRange,
                                     int[] statCoeff,
                                     boolean predModeIntra, int intraMode,
                                     CoeffBuf out, boolean[] transformSkipOut, int[] rdpcmModeOut) {
        if (cabac == null || ctx == null || out == null || log2Size < 2 || log2Size > 5) return -1;
        int size = 1 << log2Size;
        if (extendedPrecisionProcessing) {
            Arrays.fill(out.coeffs, 0, size * size, 0);
        } else {
            Arrays.fill(out.narrow, 0, size * size, (short) 0);
        }
        out.log2Size = log2Size;
        out.numNonzero = 0;

        boolean transformSkipFlag = false;
        int residualDpcm = 0;
        if (transformSkipEnabled && !cuTransquantBypass && log2Size <= maxTransformSkipLog2) {
            int ctxIdx = HevcCabac.CTX_TRANSFORM_SKIP_FLAG + (cIdx > 0 ? 1 : 0);
            transformSkipFlag = cabac.decodeBin(ctx[ctxIdx]) != 0;
        }
        if (transformSkipOut != null) transformSkipOut[0] = transformSkipFlag;
        if (!predModeIntra && explicitRdpcmEnabled && (transformSkipFlag || cuTransquantBypass)) {
            int ctxOff = cIdx > 0 ? 1 : 0;
            if (cabac.decodeBin(ctx[HevcCabac.CTX_EXPLICIT_RDPCM_FLAG + ctxOff]) != 0) {
                residualDpcm = 1 + cabac.decodeBin(ctx[HevcCabac.CTX_EXPLICIT_RDPCM_DIR + ctxOff]);
            }
        } else if (predModeIntra && implicitRdpcmEnabled && (transformSkipFlag || cuTransquantBypass)) {
            if (intraMode == 10) residualDpcm = 1;
            else if (intraMode == 26) residualDpcm = 2;
        }
        if (rdpcmModeOut != null) rdpcmModeOut[0] = residualDpcm;
        boolean sigCtxOverride = transformSkipContextEnabled && (transformSkipFlag || cuTransquantBypass);
        int sbType = (cIdx == 0 ? 2 : 0) + ((transformSkipFlag || cuTransquantBypass) ? 1 : 0);

        int[] lastXY = new int[2];
        if (decodeLastSigPos(cabac, ctx, log2Size, cIdx, lastXY) != 0) return -1;
        int lastX = lastXY[0], lastY = lastXY[1];
        if (scanOrder == SCAN_VERT) {
            int t = lastX;
            lastX = lastY;
            lastY = t;
        }
        if (lastX >= size || lastY >= size) return -1;

        int[][] scanSub = getScanSub(log2Size, scanOrder);
        int scanSubN = scanSub.length;
        int[][] scanPos = scan4x4(scanOrder);
        int scanIdx = scanOrder;

        int sbWidth = size / 4;
        int lastSbX = lastX / 4;
        int lastSbY = lastY / 4;
        int lastSbIdx = findScanPos(scanSub, scanSubN, lastSbX, lastSbY);
        int localX = lastX % 4;
        int localY = lastY % 4;
        int lastPosInSb = findScanPos4x4(scanPos, localX, localY);

        boolean[][] codedSbFlags = new boolean[8][8];
        boolean prevSubblockHadGt1 = false;

        int[] coeffValues = new int[16];
        int[] sigPositions = new int[16];
        boolean[] needsRemaining = new boolean[16];

        int sbIdx = lastSbIdx + 1;
        while (sbIdx > 0) {
            sbIdx--;
            int sbX = scanSub[sbIdx][0];
            int sbY = scanSub[sbIdx][1];

            boolean rightCoded = (sbX + 1 < sbWidth) && codedSbFlags[sbY][sbX + 1];
            boolean belowCoded = (sbY + 1 < sbWidth) && codedSbFlags[sbY + 1][sbX];
            int csbfNeighbors = (rightCoded ? 1 : 0) | (belowCoded ? 2 : 0);

            boolean sbCoded, inferSbDcSig;
            if (sbIdx > 0 && sbIdx < lastSbIdx) {
                sbCoded = decodeCodedSbFlag(cabac, ctx, cIdx, csbfNeighbors);
                inferSbDcSig = sbCoded;
            } else {
                sbCoded = true;
                inferSbDcSig = false;
            }
            if (sbCoded) codedSbFlags[sbY][sbX] = true;
            int prevCsbf = csbfNeighbors;
            if (!sbCoded) continue;

            int sigCtxBase = HevcCabac.CTX_SIG_COEFF_FLAG + (cIdx > 0 ? 27 : 0);
            int sigCtxOffset;
            if (sbWidth == 1) {
                sigCtxOffset = 0;
            } else if (cIdx == 0) {
                sigCtxOffset = (sbX + sbY > 0 ? 3 : 0) + (sbWidth == 2 ? (scanIdx == 0 ? 9 : 15) : 21);
            } else {
                sigCtxOffset = sbWidth == 2 ? 9 : 12;
            }
            int[] sigCtxMap;
            int sigCtxAdd, sigDcCtx;
            if (sbWidth == 1) {
                sigCtxMap = SIG_CTX_4X4[scanIdx];
                sigCtxAdd = sigCtxBase;
                sigDcCtx = sigCtxBase + sigCtxMap[0];
            } else {
                sigCtxMap = SIG_CTX_LOCAL[scanIdx][prevCsbf];
                sigCtxAdd = sigCtxBase + sigCtxOffset;
                sigDcCtx = (sbX == 0 && sbY == 0) ? sigCtxBase : sigCtxAdd + sigCtxMap[0];
            }

            int startPos = (sbIdx == lastSbIdx) ? lastPosInSb : 15;
            boolean canInferDc = inferSbDcSig;
            int nSig = 0;
            int lastCoeff;
            if (sbIdx == lastSbIdx) {
                sigPositions[nSig++] = startPos;
                canInferDc = false;
                lastCoeff = startPos > 0 ? startPos - 1 : 0;
            } else {
                lastCoeff = 15;
            }

            if (!(sbIdx == lastSbIdx && startPos == 0)) {
                for (int n = lastCoeff; n >= 1; n--) {
                    int sigCtx = sigCtxOverride
                            ? HevcCabac.CTX_SIG_COEFF_FLAG + (cIdx == 0 ? 42 : 43)
                            : sigCtxAdd + sigCtxMap[n];
                    boolean sig = cabac.decodeBin(ctx[sigCtx]) != 0;
                    if (sig) {
                        sigPositions[nSig++] = n;
                        canInferDc = false;
                    }
                }
            }

            if (startPos > 0) {
                if (canInferDc) {
                    sigPositions[nSig++] = 0;
                } else {
                    int sigCtx = sigCtxOverride
                            ? HevcCabac.CTX_SIG_COEFF_FLAG + (cIdx == 0 ? 42 : 43)
                            : sigDcCtx;
                    boolean sig = cabac.decodeBin(ctx[sigCtx]) != 0;
                    if (sig) sigPositions[nSig++] = 0;
                }
            }

            if (nSig == 0) continue;

            int baseCs = (sbIdx == 0 || cIdx > 0) ? 0 : 2;
            int ctxSet = baseCs + (prevSubblockHadGt1 ? 1 : 0);
            boolean thisSubblockHadGt1 = false;
            int greater1Ctx = 1;
            boolean lastGreater1Flag = false;
            int firstG1Idx = -1;
            int maxG1 = Math.min(nSig, 8);

            int i = 0;
            for (; i < maxG1; i++) {
                coeffValues[i] = 1;
                needsRemaining[i] = false;
                if (i > 0 && greater1Ctx > 0) {
                    if (lastGreater1Flag) greater1Ctx = 0;
                    else greater1Ctx++;
                }
                boolean g1 = decodeGreater1(cabac, ctx, cIdx, ctxSet, greater1Ctx);
                lastGreater1Flag = g1;
                if (g1) {
                    coeffValues[i] = 2;
                    thisSubblockHadGt1 = true;
                    if (firstG1Idx < 0) firstG1Idx = i;
                    else needsRemaining[i] = true;
                }
            }
            for (; i < nSig; i++) {
                coeffValues[i] = 1;
                needsRemaining[i] = true;
            }

            if (firstG1Idx >= 0) {
                if (decodeGreater2(cabac, ctx, cIdx, ctxSet)) {
                    coeffValues[firstG1Idx] = 3;
                    needsRemaining[firstG1Idx] = true;
                }
            }

            if (cabacBypassAlignmentEnabled) {
                boolean hasRemaining = false;
                for (i = 0; i < nSig; i++) {
                    if (needsRemaining[i]) { hasRemaining = true; break; }
                }
                if (hasRemaining) cabac.alignBypass();
            }

            int lastSigPos = sigPositions[0];
            int firstSigPos = sigPositions[nSig - 1];
            boolean signHidden = signDataHiding && !cuTransquantBypass && (residualDpcm == 0)
                    && (lastSigPos - firstSigPos) > 3;

            int nSigns = nSig - (signHidden ? 1 : 0);
            int signBits = cabac.decodeBypassBits(nSigns);
            int signMask = nSigns > 0 ? (1 << (nSigns - 1)) : 0;

            int riceParam = (persistentRiceAdaptationEnabled && statCoeff != null)
                    ? (statCoeff[sbType] / 4) : 0;
            boolean firstRemaining = true;
            int sumAbsLevel = 0;
            out.numNonzero += nSig;
            for (i = 0; i < nSig; i++) {
                int pos = sigPositions[i];
                int v = coeffValues[i];
                if (needsRemaining[i]) {
                    int oldRice = riceParam;
                    int rem = decodeAbsRemaining(cabac, riceParam, extendedPrecisionProcessing, maxTransformRange);
                    int sum = v + rem;
                    if (Integer.compareUnsigned(sum, 3 << oldRice) > 0) {
                        int maxRice = persistentRiceAdaptationEnabled ? 13 : 4;
                        if (riceParam < maxRice) riceParam++;
                    }
                    if (persistentRiceAdaptationEnabled && statCoeff != null && firstRemaining) {
                        int stat = statCoeff[sbType];
                        int statRice = stat / 4;
                        if (Integer.compareUnsigned(rem, 3 << statRice) >= 0) {
                            if (stat < 55) statCoeff[sbType] = stat + 1;
                        } else if (Integer.compareUnsigned(rem * 2, 1 << statRice) < 0 && stat > 0) {
                            statCoeff[sbType] = stat - 1;
                        }
                        firstRemaining = false;
                    }
                    int limit = (maxTransformRange >= 31) ? Integer.MAX_VALUE : ((1 << maxTransformRange) - 1);
                    if (sum > limit) sum = limit;
                    v = sum;
                }
                if ((signBits & signMask) != 0) v = -v;
                signMask >>>= 1;
                sumAbsLevel += v;
                if (i == nSig - 1 && signHidden && (sumAbsLevel & 1) != 0) v = -v;

                int x = sbX * 4 + scanPos[pos][0];
                int y = sbY * 4 + scanPos[pos][1];
                if (extendedPrecisionProcessing) {
                    out.coeffs[y * size + x] = v;
                } else {
                    out.narrow[y * size + x] = (short) v;
                }
            }

            prevSubblockHadGt1 = thisSubblockHadGt1;
        }

        return cabac.error ? -1 : 0;
    }
}
