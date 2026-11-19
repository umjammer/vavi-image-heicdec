/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec;

import java.util.Arrays;

/**
 * HevcDeblock.
 * <p>
 * Port of hevc_deblock.c — HEVC deblocking filter (H.265 8.7.2).
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-19 nsano initial version <br>
 */
public class HevcDeblock {

    public static final int DEBLOCK_FLAG_VERT = 1;
    public static final int DEBLOCK_FLAG_HORIZ = 2;
    public static final int DEBLOCK_PB_EDGE_VERT = 4;
    public static final int DEBLOCK_PB_EDGE_HORIZ = 8;

    private static final int[] BETA_PRIME = {
         0,  0,  0,  0,  0,  0,  0,  0,  0,  0,  0,  0,  0,  0,  0,  0,
         6,  7,  8,  9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 20, 22, 24,
        26, 28, 30, 32, 34, 36, 38, 40, 42, 44, 46, 48, 50, 52, 54, 56,
        58, 60, 62, 64,
    };

    private static final int[] TC_PRIME = {
         0,  0,  0,  0,  0,  0,  0,  0,  0,  0,  0,  0,  0,  0,  0,  0,
         0,  0,  1,  1,  1,  1,  1,  1,  1,  1,  1,  2,  2,  2,  2,  3,
         3,  3,  3,  4,  4,  4,  5,  5,  6,  6,  7,  8,  9, 10, 11, 13,
        14, 16, 18, 20, 22, 24,
    };

    private static final int[] CHROMA_QP_TABLE = {
        29, 30, 31, 32, 33, 33, 34, 34, 35, 35, 36, 36, 37,
    };

    private static int clampi(int v, int lo, int hi) {
        if (v < lo) return lo;
        if (v > hi) return hi;
        return v;
    }

    private static int chromaQpMapping(int qpI) {
        if (qpI < 30) return qpI;
        if (qpI >= 43) return qpI - 6;
        return CHROMA_QP_TABLE[qpI - 30];
    }

    private static boolean pcmAt(byte[] pcmMap, int stride, int x, int y) {
        if (pcmMap == null || stride == 0) return false;
        long idx = (long) (y / 4) * stride + x / 4;
        return idx >= 0 && idx < pcmMap.length && pcmMap[(int) idx] != 0;
    }

    private static boolean deblockEdgeAllowed(HevcIntra.CtbFilterInfo[] filterMap,
                                              int widthCtbs, int ctbSize,
                                              boolean loopFilterAcrossTiles,
                                              int x, int y, boolean vertical,
                                              HevcIntra.CtbFilterInfo[] qInfoOut) {
        if (qInfoOut != null) qInfoOut[0] = null;
        if (filterMap == null || widthCtbs <= 0 || ctbSize <= 0) return true;
        int qx = x / ctbSize;
        int qy = y / ctbSize;
        int px = vertical ? (x - 1) / ctbSize : qx;
        int py = vertical ? qy : (y - 1) / ctbSize;
        int qIdx = qy * widthCtbs + qx;
        if (qIdx < 0 || qIdx >= filterMap.length) return true;
        HevcIntra.CtbFilterInfo q = filterMap[qIdx];
        if (qInfoOut != null) qInfoOut[0] = q;
        if (q.deblockingDisabled) return false;
        if (px == qx && py == qy) return true;
        int pIdx = py * widthCtbs + px;
        if (pIdx < 0 || pIdx >= filterMap.length) return true;
        HevcIntra.CtbFilterInfo p = filterMap[pIdx];
        if (p.sliceAddress != q.sliceAddress && !q.loopFilterAcrossSlices) return false;
        if (p.tileId != q.tileId && !loopFilterAcrossTiles) return false;
        return true;
    }

    private static boolean mvDiffGe4(Heic.Mv a, Heic.Mv b) {
        return Math.abs((int) a.x - (int) b.x) >= 4 || Math.abs((int) a.y - (int) b.y) >= 4;
    }

    private static int resolveRefPoc(int[][] refPoc, Heic.PbMotion motion, int list) {
        int ref = motion.refIdx[list];
        if (motion.predFlag[list] == 0 || refPoc == null || ref < 0 || ref >= Heic.MAX_REF_PICS) {
            return Integer.MIN_VALUE;
        }
        return refPoc[list][ref];
    }

    private static int computeBs(int x, int y, boolean vertical, boolean isTransformEdge,
                                 byte[] predMode, Heic.PbMotion[] mvInfo, int puStride,
                                 int minPu, byte[] cbfMap, int cbfStride, int[][] refPoc) {
        int px = vertical ? x - 1 : x;
        int py = vertical ? y : y - 1;
        int qx = x, qy = y;
        if (predMode == null || mvInfo == null || minPu == 0) return 2;
        int pi = (py / minPu) * puStride + px / minPu;
        int qi = (qy / minPu) * puStride + qx / minPu;
        if (predMode[pi] == 1 || predMode[qi] == 1) return 2;
        if (isTransformEdge && cbfMap != null) {
            int cp = (py / 4) * cbfStride + px / 4;
            int cq = (qy / 4) * cbfStride + qx / 4;
            if (cbfMap[cp] != 0 || cbfMap[cq] != 0) return 1;
        }
        Heic.PbMotion mp = mvInfo[pi];
        Heic.PbMotion mq = mvInfo[qi];
        int countP = (mp.predFlag[0] & 0xFF) + (mp.predFlag[1] & 0xFF);
        int countQ = (mq.predFlag[0] & 0xFF) + (mq.predFlag[1] & 0xFF);
        if (countP != countQ) return 1;

        int rp0 = resolveRefPoc(refPoc, mp, 0);
        int rp1 = resolveRefPoc(refPoc, mp, 1);
        int rq0 = resolveRefPoc(refPoc, mq, 0);
        int rq1 = resolveRefPoc(refPoc, mq, 1);
        if (!((rp0 == rq0 && rp1 == rq1) || (rp0 == rq1 && rp1 == rq0))) return 1;

        Heic.Mv zeroMv = new Heic.Mv((short) 0, (short) 0);
        Heic.Mv mp0 = mp.predFlag[0] != 0 ? mp.mv[0] : zeroMv;
        Heic.Mv mp1 = mp.predFlag[1] != 0 ? mp.mv[1] : zeroMv;
        Heic.Mv mq0 = mq.predFlag[0] != 0 ? mq.mv[0] : zeroMv;
        Heic.Mv mq1 = mq.predFlag[1] != 0 ? mq.mv[1] : zeroMv;
        if (rp0 != rp1) {
            if (rp0 == rq0) {
                if (mvDiffGe4(mp0, mq0) || mvDiffGe4(mp1, mq1)) return 1;
            } else {
                if (mvDiffGe4(mp0, mq1) || mvDiffGe4(mp1, mq0)) return 1;
            }
        } else {
            boolean sameOrderDiff = mvDiffGe4(mp0, mq0) || mvDiffGe4(mp1, mq1);
            boolean crossOrderDiff = mvDiffGe4(mp0, mq1) || mvDiffGe4(mp1, mq0);
            if (sameOrderDiff && crossOrderDiff) return 1;
        }
        return 0;
    }

    private static void filterEdgeLuma(Heic.Frame frame, int x, int y,
                                       boolean vertical, int qpP, int qpQ, int betaOffset,
                                       int tcOffset, int bs, boolean filterP, boolean filterQ) {
        int bitDepth = frame.bitDepth;
        int maxVal = (1 << bitDepth) - 1;
        int stride = frame.yStride;
        short[] plane = frame.y;
        if (plane == null || stride <= 0 || (!filterP && !filterQ)) return;

        int qpL = (qpQ + qpP + 1) >> 1;
        int qBeta = clampi(qpL + betaOffset, 0, 51);
        int beta = BETA_PRIME[qBeta] << (bitDepth - 8);
        int qTc = clampi(qpL + 2 * (bs - 1) + tcOffset, 0, 53);
        int tc = TC_PRIME[qTc] << (bitDepth - 8);
        if (tc == 0) return;

        int stepAlong = vertical ? stride : 1;
        int stepAcross = vertical ? 1 : stride;
        int baseQ = y * stride + x;
        if (baseQ < stepAcross) return;
        int baseP = baseQ - stepAcross;
        if (baseP < 3 * stepAcross) return;
        int lastQ = baseQ + 3 * stepAlong + 3 * stepAcross;
        if (lastQ >= stride * frame.height) return;

        int k3 = 3 * stepAlong;
        int p0_0 = plane[baseP] & 0xFFFF;
        int p1_0 = plane[baseP - stepAcross] & 0xFFFF;
        int p2_0 = plane[baseP - 2 * stepAcross] & 0xFFFF;
        int p3_0 = plane[baseP - 3 * stepAcross] & 0xFFFF;
        int q0_0 = plane[baseQ] & 0xFFFF;
        int q1_0 = plane[baseQ + stepAcross] & 0xFFFF;
        int q2_0 = plane[baseQ + 2 * stepAcross] & 0xFFFF;
        int q3_0 = plane[baseQ + 3 * stepAcross] & 0xFFFF;
        int p0_3 = plane[baseP + k3] & 0xFFFF;
        int p1_3 = plane[baseP + k3 - stepAcross] & 0xFFFF;
        int p2_3 = plane[baseP + k3 - 2 * stepAcross] & 0xFFFF;
        int p3_3 = plane[baseP + k3 - 3 * stepAcross] & 0xFFFF;
        int q0_3 = plane[baseQ + k3] & 0xFFFF;
        int q1_3 = plane[baseQ + k3 + stepAcross] & 0xFFFF;
        int q2_3 = plane[baseQ + k3 + 2 * stepAcross] & 0xFFFF;
        int q3_3 = plane[baseQ + k3 + 3 * stepAcross] & 0xFFFF;

        int dp0 = Math.abs(p2_0 - 2 * p1_0 + p0_0);
        int dp3 = Math.abs(p2_3 - 2 * p1_3 + p0_3);
        int dq0 = Math.abs(q2_0 - 2 * q1_0 + q0_0);
        int dq3 = Math.abs(q2_3 - 2 * q1_3 + q0_3);
        int dpq0 = dp0 + dq0;
        int dpq3 = dp3 + dq3;
        int dp = dp0 + dp3;
        int dq = dq0 + dq3;
        int d = dpq0 + dpq3;
        if (d >= beta) return;

        boolean dSam0 = (2 * dpq0 < (beta >> 2)) &&
                (Math.abs(p3_0 - p0_0) + Math.abs(q0_0 - q3_0) < (beta >> 3)) &&
                (Math.abs(p0_0 - q0_0) < ((5 * tc + 1) >> 1));
        boolean dSam3 = (2 * dpq3 < (beta >> 2)) &&
                (Math.abs(p3_3 - p0_3) + Math.abs(q0_3 - q3_3) < (beta >> 3)) &&
                (Math.abs(p0_3 - q0_3) < ((5 * tc + 1) >> 1));
        boolean strong = dSam0 && dSam3;
        boolean dEp = dp < ((beta + (beta >> 1)) >> 3);
        boolean dEq = dq < ((beta + (beta >> 1)) >> 3);

        if (filterP && filterQ && HevcSimd.lumaFilter4(plane, baseP, baseQ, stepAlong, stepAcross, strong, dEp, dEq, tc, maxVal)) {
            return;
        }

        for (int k = 0; k < 4; k++) {
            int kOff = k * stepAlong;
            int p0 = plane[baseP + kOff] & 0xFFFF;
            int p1 = plane[baseP + kOff - stepAcross] & 0xFFFF;
            int p2 = plane[baseP + kOff - 2 * stepAcross] & 0xFFFF;
            int q0 = plane[baseQ + kOff] & 0xFFFF;
            int q1 = plane[baseQ + kOff + stepAcross] & 0xFFFF;
            int q2 = plane[baseQ + kOff + 2 * stepAcross] & 0xFFFF;

            if (strong) {
                int p3 = plane[baseP + kOff - 3 * stepAcross] & 0xFFFF;
                int q3 = plane[baseQ + kOff + 3 * stepAcross] & 0xFFFF;
                int tc2 = 2 * tc;
                int p0F = clampi(clampi((p2 + 2 * p1 + 2 * p0 + 2 * q0 + q1 + 4) >> 3, p0 - tc2, p0 + tc2), 0, maxVal);
                int p1F = clampi(clampi((p2 + p1 + p0 + q0 + 2) >> 2, p1 - tc2, p1 + tc2), 0, maxVal);
                int p2F = clampi(clampi((2 * p3 + 3 * p2 + p1 + p0 + q0 + 4) >> 3, p2 - tc2, p2 + tc2), 0, maxVal);
                int q0F = clampi(clampi((p1 + 2 * p0 + 2 * q0 + 2 * q1 + q2 + 4) >> 3, q0 - tc2, q0 + tc2), 0, maxVal);
                int q1F = clampi(clampi((p0 + q0 + q1 + q2 + 2) >> 2, q1 - tc2, q1 + tc2), 0, maxVal);
                int q2F = clampi(clampi((p0 + q0 + q1 + 3 * q2 + 2 * q3 + 4) >> 3, q2 - tc2, q2 + tc2), 0, maxVal);
                if (filterP) {
                    plane[baseP + kOff] = (short) p0F;
                    plane[baseP + kOff - stepAcross] = (short) p1F;
                    plane[baseP + kOff - 2 * stepAcross] = (short) p2F;
                }
                if (filterQ) {
                    plane[baseQ + kOff] = (short) q0F;
                    plane[baseQ + kOff + stepAcross] = (short) q1F;
                    plane[baseQ + kOff + 2 * stepAcross] = (short) q2F;
                }
            } else {
                int delta = (9 * (q0 - p0) - 3 * (q1 - p1) + 8) >> 4;
                if (Math.abs(delta) < 10 * tc) {
                    delta = clampi(delta, -tc, tc);
                    if (filterP) plane[baseP + kOff] = (short) clampi(p0 + delta, 0, maxVal);
                    if (filterQ) plane[baseQ + kOff] = (short) clampi(q0 - delta, 0, maxVal);
                    if (filterP && dEp) {
                        int deltaP = clampi(((((p2 + p0 + 1) >> 1) - p1 + delta) >> 1), -(tc >> 1), tc >> 1);
                        plane[baseP + kOff - stepAcross] = (short) clampi(p1 + deltaP, 0, maxVal);
                    }
                    if (filterQ && dEq) {
                        int deltaQ = clampi(((((q2 + q0 + 1) >> 1) - q1 - delta) >> 1), -(tc >> 1), tc >> 1);
                        plane[baseQ + kOff + stepAcross] = (short) clampi(q1 + deltaQ, 0, maxVal);
                    }
                }
            }
        }
    }

    private static void applyChromaDeblocking(Heic.Frame frame, byte[] flags,
                                              byte[] qpMap, int deblockStride,
                                              int cbQpOffset, int crQpOffset,
                                              HevcIntra.CtbFilterInfo[] filterMap,
                                              int widthCtbs, int ctbSize,
                                              boolean loopFilterAcrossTiles,
                                              byte[] predMode, Heic.PbMotion[] mvInfo,
                                              int puStride, int minPu, byte[] cbfMap,
                                              int[][] refPoc, byte[] pcmMap) {
        int w = frame.width, h = frame.height;
        int bitDepthC = frame.chromaBitDepth;
        int maxVal = (1 << bitDepthC) - 1;
        if (frame.chromaFormat == 0 || frame.cb == null || frame.cr == null) return;
        int subX, subY;
        switch (frame.chromaFormat) {
            case 1 -> { subX = 2; subY = 2; }
            case 2 -> { subX = 2; subY = 1; }
            case 3 -> { subX = 1; subY = 1; }
            default -> { return; }
        }
        int cStride = frame.cStride;
        int cHeight = frame.cHeight;
        int cWidth = frame.cWidth;
        if (cStride <= 0 || cHeight <= 0 || cWidth <= 0) return;

        int xStepVert = 8 * subX;
        int yStepVert = 4 * subY;
        int xStepHoriz = 4 * subX;
        int yStepHoriz = 8 * subY;
        int vertEdgeMask = DEBLOCK_FLAG_VERT | DEBLOCK_PB_EDGE_VERT;
        int horizEdgeMask = DEBLOCK_FLAG_HORIZ | DEBLOCK_PB_EDGE_HORIZ;
        HevcIntra.CtbFilterInfo[] qFilterOut = new HevcIntra.CtbFilterInfo[1];

        for (int x = xStepVert; x < w; x += xStepVert) {
            for (int y = 0; y < h; y += yStepVert) {
                int bx = x / 4, by = y / 4;
                int idx = by * deblockStride + bx;
                if (!deblockEdgeAllowed(filterMap, widthCtbs, ctbSize, loopFilterAcrossTiles, x, y, true, qFilterOut)) {
                    continue;
                }
                if ((flags[idx] & vertEdgeMask) == 0) continue;
                int bs = computeBs(x, y, true, (flags[idx] & DEBLOCK_FLAG_VERT) != 0,
                        predMode, mvInfo, puStride, minPu, cbfMap, deblockStride, refPoc);
                if (bs < 2) continue;
                boolean filterP = !pcmAt(pcmMap, deblockStride, x - 1, y);
                boolean filterQ = !pcmAt(pcmMap, deblockStride, x, y);
                if (!filterP && !filterQ) continue;
                int qpQ = qpMap[idx];
                int qpP = bx > 0 ? qpMap[by * deblockStride + (bx - 1)] : qpQ;
                int cx = x / subX;
                int cy = y / subY;
                if (cx < 2 || cx + 1 >= cStride) continue;
                HevcIntra.CtbFilterInfo qFilter = qFilterOut[0];
                for (int cIdx = 0; cIdx < 2; cIdx++) {
                    int qpOffset = cIdx == 0 ? cbQpOffset : crQpOffset;
                    int qpI = ((qpQ + qpP + 1) >> 1) + qpOffset;
                    int qpC = chromaQpMapping(qpI);
                    int tcOffset = qFilter != null ? qFilter.tcOffset : 0;
                    int qTc = clampi(qpC + 2 + tcOffset, 0, 53);
                    int tc = TC_PRIME[qTc] << (bitDepthC - 8);
                    short[] plane = cIdx == 0 ? frame.cb : frame.cr;
                    if (tc == 0) continue;
                    int num = Math.min(4, cHeight - cy);
                    if (filterP && filterQ && num == 4 &&
                            HevcSimd.chromaEdge4(plane, cStride, cy * cStride + cx, 1, tc, maxVal, true)) {
                        continue;
                    }
                    for (int k = 0; k < num; k++) {
                        int base = (cy + k) * cStride + cx;
                        int p1 = plane[base - 2] & 0xFFFF;
                        int p0 = plane[base - 1] & 0xFFFF;
                        int q0 = plane[base] & 0xFFFF;
                        int q1 = plane[base + 1] & 0xFFFF;
                        int delta = ((q0 - p0) * 4 + p1 - q1 + 4) >> 3;
                        if (delta > tc) delta = tc;
                        else if (delta < -tc) delta = -tc;
                        int p0n = clampi(p0 + delta, 0, maxVal);
                        int q0n = clampi(q0 - delta, 0, maxVal);
                        if (filterP) plane[base - 1] = (short) p0n;
                        if (filterQ) plane[base] = (short) q0n;
                    }
                }
            }
        }

        for (int y = yStepHoriz; y < h; y += yStepHoriz) {
            for (int x = 0; x < w; x += xStepHoriz) {
                int bx = x / 4, by = y / 4;
                int idx = by * deblockStride + bx;
                if (!deblockEdgeAllowed(filterMap, widthCtbs, ctbSize, loopFilterAcrossTiles, x, y, false, qFilterOut)) {
                    continue;
                }
                if ((flags[idx] & horizEdgeMask) == 0) continue;
                int bs = computeBs(x, y, false, (flags[idx] & DEBLOCK_FLAG_HORIZ) != 0,
                        predMode, mvInfo, puStride, minPu, cbfMap, deblockStride, refPoc);
                if (bs < 2) continue;
                boolean filterP = !pcmAt(pcmMap, deblockStride, x, y - 1);
                boolean filterQ = !pcmAt(pcmMap, deblockStride, x, y);
                if (!filterP && !filterQ) continue;
                int qpQ = qpMap[idx];
                int qpP = by > 0 ? qpMap[(by - 1) * deblockStride + bx] : qpQ;
                int cx = x / subX;
                int cy = y / subY;
                if (cy < 2 || cy + 1 >= cHeight) continue;
                HevcIntra.CtbFilterInfo qFilter = qFilterOut[0];
                for (int cIdx = 0; cIdx < 2; cIdx++) {
                    int qpOffset = cIdx == 0 ? cbQpOffset : crQpOffset;
                    int qpI = ((qpQ + qpP + 1) >> 1) + qpOffset;
                    int qpC = chromaQpMapping(qpI);
                    int tcOffset = qFilter != null ? qFilter.tcOffset : 0;
                    int qTc = clampi(qpC + 2 + tcOffset, 0, 53);
                    int tc = TC_PRIME[qTc] << (bitDepthC - 8);
                    short[] plane = cIdx == 0 ? frame.cb : frame.cr;
                    if (tc == 0) continue;
                    int num = Math.min(4, cWidth - cx);
                    int rowQ = cy;
                    int rowP = rowQ - 1;
                    if (filterP && filterQ && num == 4 &&
                            HevcSimd.chromaEdge4(plane, cStride, rowQ * cStride + cx, cStride, tc, maxVal, false)) {
                        continue;
                    }
                    for (int k = 0; k < num; k++) {
                        int col = cx + k;
                        int p1 = plane[(rowP - 1) * cStride + col] & 0xFFFF;
                        int p0 = plane[rowP * cStride + col] & 0xFFFF;
                        int q0 = plane[rowQ * cStride + col] & 0xFFFF;
                        int q1 = plane[(rowQ + 1) * cStride + col] & 0xFFFF;
                        int delta = ((q0 - p0) * 4 + p1 - q1 + 4) >> 3;
                        if (delta > tc) delta = tc;
                        else if (delta < -tc) delta = -tc;
                        int p0n = clampi(p0 + delta, 0, maxVal);
                        int q0n = clampi(q0 - delta, 0, maxVal);
                        if (filterP) plane[rowP * cStride + col] = (short) p0n;
                        if (filterQ) plane[rowQ * cStride + col] = (short) q0n;
                    }
                }
            }
        }
    }

    public static void applyDeblock(Heic.Frame frame, byte[] flags, byte[] qpMap,
                                    int deblockStride, int cbQpOffset, int crQpOffset,
                                    HevcIntra.CtbFilterInfo[] filterMap,
                                    int widthCtbs, int ctbSize,
                                    boolean loopFilterAcrossTiles,
                                    byte[] predMode, Heic.PbMotion[] mvInfo, int puStride,
                                    int minPu, byte[] cbfMap, int[][] refPoc, byte[] pcmMap) {
        if (frame == null || flags == null || qpMap == null || deblockStride <= 0) return;
        int w = frame.width, h = frame.height;
        if (w <= 0 || h <= 0) return;

        int vertEdgeMask = DEBLOCK_FLAG_VERT | DEBLOCK_PB_EDGE_VERT;
        int horizEdgeMask = DEBLOCK_FLAG_HORIZ | DEBLOCK_PB_EDGE_HORIZ;
        boolean iSlice = (predMode == null);
        HevcIntra.CtbFilterInfo[] qFilterOut = new HevcIntra.CtbFilterInfo[1];

        for (int x = 8; x < w; x += 8) {
            for (int y = 0; y < h; y += 4) {
                int bx = x / 4, by = y / 4;
                int idx = by * deblockStride + bx;
                int flagsV = flags[idx] & 0xFF;
                if (!deblockEdgeAllowed(filterMap, widthCtbs, ctbSize, loopFilterAcrossTiles, x, y, true, qFilterOut)) {
                    continue;
                }
                if ((flagsV & vertEdgeMask) == 0) continue;
                int qpQ = qpMap[idx];
                int qpP = bx > 0 ? qpMap[by * deblockStride + (bx - 1)] : qpQ;
                int bs = iSlice ? 2 : computeBs(x, y, true, (flagsV & DEBLOCK_FLAG_VERT) != 0,
                        predMode, mvInfo, puStride, minPu, cbfMap, deblockStride, refPoc);
                if (bs > 0) {
                    HevcIntra.CtbFilterInfo qFilter = qFilterOut[0];
                    filterEdgeLuma(frame, x, y, true, qpP, qpQ,
                            qFilter != null ? qFilter.betaOffset : 0,
                            qFilter != null ? qFilter.tcOffset : 0, bs,
                            !pcmAt(pcmMap, deblockStride, x - 1, y),
                            !pcmAt(pcmMap, deblockStride, x, y));
                }
            }
        }

        for (int y = 8; y < h; y += 8) {
            for (int x = 0; x < w; x += 4) {
                int bx = x / 4, by = y / 4;
                int idx = by * deblockStride + bx;
                int flagsH = flags[idx] & 0xFF;
                if (!deblockEdgeAllowed(filterMap, widthCtbs, ctbSize, loopFilterAcrossTiles, x, y, false, qFilterOut)) {
                    continue;
                }
                if ((flagsH & horizEdgeMask) == 0) continue;
                int qpQ = qpMap[idx];
                int qpP = by > 0 ? qpMap[(by - 1) * deblockStride + bx] : qpQ;
                int bs = iSlice ? 2 : computeBs(x, y, false, (flagsH & DEBLOCK_FLAG_HORIZ) != 0,
                        predMode, mvInfo, puStride, minPu, cbfMap, deblockStride, refPoc);
                if (bs > 0) {
                    HevcIntra.CtbFilterInfo qFilter = qFilterOut[0];
                    filterEdgeLuma(frame, x, y, false, qpP, qpQ,
                            qFilter != null ? qFilter.betaOffset : 0,
                            qFilter != null ? qFilter.tcOffset : 0, bs,
                            !pcmAt(pcmMap, deblockStride, x, y - 1),
                            !pcmAt(pcmMap, deblockStride, x, y));
                }
            }
        }

        applyChromaDeblocking(frame, flags, qpMap, deblockStride, cbQpOffset, crQpOffset,
                filterMap, widthCtbs, ctbSize, loopFilterAcrossTiles,
                predMode, mvInfo, puStride, minPu, cbfMap, refPoc, pcmMap);
    }

    public static void markTuBoundary(byte[] flags, int deblockStride, int mapN,
                                      int x, int y, int size) {
        if (flags == null || deblockStride <= 0 || size < 4) return;
        int bx = x / 4, by = y / 4, bs = size / 4;
        if (x > 0) {
            for (int j = 0; j < bs; j++) {
                int idx = (by + j) * deblockStride + bx;
                if (idx >= 0 && idx < mapN) flags[idx] |= DEBLOCK_FLAG_VERT;
            }
        }
        if (y > 0) {
            for (int i = 0; i < bs; i++) {
                int idx = by * deblockStride + bx + i;
                if (idx >= 0 && idx < mapN) flags[idx] |= DEBLOCK_FLAG_HORIZ;
            }
        }
    }

    public static void storeDeblockQp(byte[] qpMap, int deblockStride, int mapN,
                                      int x, int y, int size, byte qp) {
        if (qpMap == null || deblockStride <= 0 || size < 4) return;
        int bx = x / 4, by = y / 4, bs = size / 4;
        if (bs == 0) return;
        for (int j = 0; j < bs; j++) {
            int row = (by + j) * deblockStride + bx;
            if (row < 0 || row >= mapN) break;
            int n = Math.min(bs, mapN - row);
            Arrays.fill(qpMap, row, row + n, qp);
        }
    }

    public static void markPbBoundary(byte[] flags, int deblockStride, int mapN,
                                      int x, int y, int width, int height, boolean vertical) {
        if (flags == null || deblockStride <= 0) return;
        if (vertical) {
            if (x == 0 || height < 4) return;
            int bx = x / 4, by = y / 4, bs = height / 4;
            for (int j = 0; j < bs; j++) {
                int idx = (by + j) * deblockStride + bx;
                if (idx >= 0 && idx < mapN) flags[idx] |= DEBLOCK_PB_EDGE_VERT;
            }
        } else {
            if (y == 0 || width < 4) return;
            int bx = x / 4, by = y / 4, bs = width / 4;
            for (int i = 0; i < bs; i++) {
                int idx = by * deblockStride + bx + i;
                if (idx >= 0 && idx < mapN) flags[idx] |= DEBLOCK_PB_EDGE_HORIZ;
            }
        }
    }
}
