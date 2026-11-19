/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec;

import java.util.Arrays;

/**
 * HevcIntra.
 * <p>
 * Port of hevc_intra.c — HEVC intra prediction (Planar, DC, 33 Angular modes).
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-19 nsano initial version <br>
 */
public class HevcIntra {

    public static final int MAX_INTRA = 32;
    public static final int BORDER_N = 4 * MAX_INTRA + 1;

    public static final byte PRED_UNAVAILABLE = 0;
    public static final byte PRED_INTRA = 1;
    public static final byte PRED_INTER = 2;
    public static final byte PRED_SKIP = 3;

    public static class CtbFilterInfo {
        public int sliceAddress;
        public int tileId;
        public boolean loopFilterAcrossSlices;
        public boolean deblockingDisabled;
        public int betaOffset;
        public int tcOffset;

        public void reset() {
            sliceAddress = 0;
            tileId = 0;
            loopFilterAcrossSlices = false;
            deblockingDisabled = false;
            betaOffset = 0;
            tcOffset = 0;
        }
    }

    private static final int[] INTRA_ANGLE = {
        0, 0,
        32, 26, 21, 17, 13, 9, 5, 2,
        0,
        -2, -5, -9, -13, -17, -21, -26,
        -32,
        -26, -21, -17, -13, -9, -5, -2,
        0,
        2, 5, 9, 13, 17, 21, 26,
        32,
    };

    private static final int[] INV_ANGLE = {
        -4096, -1638, -910, -630, -482, -390, -315,
        -256,
        -315, -390, -482, -630, -910, -1638, -4096,
    };

    public static void fillMpm(int candA, int candB, int[] mpm) {
        if (candA == candB) {
            if (candA < 2) {
                mpm[0] = 0;
                mpm[1] = 1;
                mpm[2] = 26;
            } else {
                int mode = candA;
                int left = 2 + ((mode - 2 + 31) % 32);
                int right = 2 + ((mode - 2 + 1) % 32);
                mpm[0] = candA;
                mpm[1] = left;
                mpm[2] = right;
            }
        } else {
            int third;
            if (candA != 0 && candB != 0) third = 0;
            else if (candA != 1 && candB != 1) third = 1;
            else third = 26;
            mpm[0] = candA;
            mpm[1] = candB;
            mpm[2] = third;
        }
    }

    private static int invAngle(int mode) {
        if (mode >= 11 && mode <= 25) return INV_ANGLE[mode - 11];
        return 0;
    }

    private static void planePut(short[] p, int stride, int x, int y, short v) {
        p[y * stride + x] = v;
    }

    private static void refSubst(int[] border, boolean[] avail, int center, int size, int def) {
        int firstVal = def;
        boolean found = false;
        for (int i = 2 * size - 1; i >= 0; i--) {
            int idx = center - 1 - i;
            if (avail[idx]) {
                firstVal = border[idx];
                found = true;
                break;
            }
        }
        if (!found && avail[center]) {
            firstVal = border[center];
            found = true;
        }
        if (!found) {
            for (int i = 0; i < 2 * size; i++) {
                int idx = center + 1 + i;
                if (avail[idx]) {
                    firstVal = border[idx];
                    break;
                }
            }
        }
        int current = firstVal;
        for (int i = 2 * size - 1; i >= 0; i--) {
            int idx = center - 1 - i;
            if (avail[idx]) current = border[idx];
            else border[idx] = current;
        }
        if (avail[center]) current = border[center];
        else border[center] = current;
        for (int i = 0; i < 2 * size; i++) {
            int idx = center + 1 + i;
            if (avail[idx]) current = border[idx];
            else border[idx] = current;
        }
    }

    private static boolean sampleInSlice(Heic.Frame frame, int cIdx,
                                         int x, int y, int sliceAddress,
                                         int picWidthInCtbs, int ctbSize,
                                         CtbFilterInfo[] filterMap,
                                         CtbFilterInfo currentFilter) {
        int subX = 1, subY = 1;
        if (cIdx != 0) {
            if (frame.chromaFormat == 1 || frame.chromaFormat == 2) subX = 2;
            if (frame.chromaFormat == 1) subY = 2;
        }
        int addr = ((y * subY) / ctbSize) * picWidthInCtbs + (x * subX) / ctbSize;
        if (filterMap != null && currentFilter != null && addr >= 0 && addr < filterMap.length) {
            CtbFilterInfo sampleFilter = filterMap[addr];
            return sampleFilter.sliceAddress == currentFilter.sliceAddress &&
                   sampleFilter.tileId == currentFilter.tileId;
        }
        return addr >= sliceAddress;
    }

    private static boolean sampleIsIntra(Heic.Frame frame, int cIdx,
                                         int x, int y,
                                         byte[] predModeMap,
                                         int predModeStride, int predModeN,
                                         int predModeMinPu) {
        if (predModeMap == null) return true;
        if (predModeStride == 0 || predModeMinPu == 0) return false;
        int subX = 1, subY = 1;
        if (cIdx != 0) {
            if (frame.chromaFormat == 1 || frame.chromaFormat == 2) subX = 2;
            if (frame.chromaFormat == 1) subY = 2;
        }
        long idx = (long) ((y * subY) / predModeMinPu) * predModeStride + (x * subX) / predModeMinPu;
        return idx >= 0 && idx < predModeN && predModeMap[(int) idx] == PRED_INTRA;
    }

    private static void fillBorder(Heic.Frame frame, int x, int y, int size,
                                   int cIdx, int[] border, int center,
                                   int sliceAddress, int picWidthInCtbs,
                                   int ctbSize,
                                   CtbFilterInfo[] filterMap,
                                   byte[] predModeMap,
                                   int predModeStride, int predModeN,
                                   int predModeMinPu) {
        short[] plane;
        int stride, frameW, frameH;
        if (cIdx == 0) {
            plane = frame.y;
            stride = frame.yStride;
            frameW = frame.width;
            frameH = frame.height;
        } else {
            plane = (cIdx == 1) ? frame.cb : frame.cr;
            stride = frame.cStride;
            frameW = frame.cWidth;
            frameH = frame.cHeight;
        }
        int total = 4 * size + 1;
        int bd = cIdx == 0 ? frame.bitDepth : frame.chromaBitDepth;
        int def = 1 << (bd - 1);
        if (plane == null) {
            for (int i = 0; i < total; i++) border[center - 2 * size + i] = def;
            return;
        }
        CtbFilterInfo currentFilter = null;
        if (filterMap != null) {
            int subX = 1, subY = 1;
            if (cIdx != 0) {
                if (frame.chromaFormat == 1 || frame.chromaFormat == 2) subX = 2;
                if (frame.chromaFormat == 1) subY = 2;
            }
            int currentAddr = ((y * subY) / ctbSize) * picWidthInCtbs + ((x * subX) / ctbSize);
            if (currentAddr >= 0 && currentAddr < filterMap.length) {
                currentFilter = filterMap[currentAddr];
            }
        }
        boolean availTl = x > 0 && y > 0
                && sampleInSlice(frame, cIdx, x - 1, y - 1, sliceAddress, picWidthInCtbs, ctbSize, filterMap, currentFilter)
                && sampleIsIntra(frame, cIdx, x - 1, y - 1, predModeMap, predModeStride, predModeN, predModeMinPu);

        boolean[] avail = new boolean[BORDER_N];
        int availCount = 0;
        boolean cornerOk = false;
        if (availTl) {
            int raw = plane[(y - 1) * stride + (x - 1)] & 0xFFFF;
            if (raw != Heic.UNINIT_SAMPLE) {
                border[center] = raw;
                cornerOk = true;
                availCount++;
            }
        }
        if (!cornerOk) border[center] = def;
        avail[center] = cornerOk;

        if (y > 0) {
            int topCount = Math.min(2 * size, frameW - x);
            int topRowOff = (y - 1) * stride + x;
            if (predModeMap == null && topCount > 0
                    && sampleInSlice(frame, cIdx, x, y - 1, sliceAddress, picWidthInCtbs, ctbSize, filterMap, currentFilter)
                    && sampleInSlice(frame, cIdx, x + topCount - 1, y - 1, sliceAddress, picWidthInCtbs, ctbSize, filterMap, currentFilter)) {
                int guaranteed = Math.min(size, topCount);
                if (!HevcSimd.u16ToI32Avail(plane, topRowOff, border, center + 1, avail, center + 1, guaranteed)) {
                    for (int i = 0; i < guaranteed; i++) {
                        border[center + 1 + i] = plane[topRowOff + i] & 0xFFFF;
                        avail[center + 1 + i] = true;
                    }
                }
                availCount += guaranteed;
                if (topCount > guaranteed) {
                    if (!HevcSimd.borderTopExt(plane, topRowOff + guaranteed, border, center + 1 + guaranteed,
                            avail, center + 1 + guaranteed, topCount - guaranteed)) {
                        for (int i = guaranteed; i < topCount; i++) {
                            int raw = plane[topRowOff + i] & 0xFFFF;
                            if (raw != Heic.UNINIT_SAMPLE) {
                                border[center + 1 + i] = raw;
                                avail[center + 1 + i] = true;
                            }
                        }
                    }
                    for (int i = guaranteed; i < topCount; i++) {
                        if (avail[center + 1 + i]) availCount++;
                    }
                }
            } else {
                for (int i = 0; i < topCount; i++) {
                    int raw = plane[topRowOff + i] & 0xFFFF;
                    if (raw != Heic.UNINIT_SAMPLE
                            && sampleInSlice(frame, cIdx, x + i, y - 1, sliceAddress, picWidthInCtbs, ctbSize, filterMap, currentFilter)
                            && sampleIsIntra(frame, cIdx, x + i, y - 1, predModeMap, predModeStride, predModeN, predModeMinPu)) {
                        int idx = center + 1 + i;
                        border[idx] = raw;
                        avail[idx] = true;
                        availCount++;
                    }
                }
            }
        }
        if (x > 0) {
            int leftCount = Math.min(2 * size, frameH - y);
            int leftPOff = y * stride + (x - 1);
            if (predModeMap == null && leftCount > 0
                    && sampleInSlice(frame, cIdx, x - 1, y, sliceAddress, picWidthInCtbs, ctbSize, filterMap, currentFilter)
                    && sampleInSlice(frame, cIdx, x - 1, y + leftCount - 1, sliceAddress, picWidthInCtbs, ctbSize, filterMap, currentFilter)) {
                int guaranteed = Math.min(size, leftCount);
                for (int i = 0; i < guaranteed; i++) {
                    border[center - 1 - i] = plane[leftPOff + i * stride] & 0xFFFF;
                    avail[center - 1 - i] = true;
                }
                availCount += guaranteed;
                for (int i = guaranteed; i < leftCount; i++) {
                    int raw = plane[leftPOff + i * stride] & 0xFFFF;
                    if (raw != Heic.UNINIT_SAMPLE) {
                        border[center - 1 - i] = raw;
                        avail[center - 1 - i] = true;
                        availCount++;
                    }
                }
            } else {
                for (int i = 0; i < leftCount; i++) {
                    int raw = plane[leftPOff + i * stride] & 0xFFFF;
                    if (raw != Heic.UNINIT_SAMPLE
                            && sampleInSlice(frame, cIdx, x - 1, y + i, sliceAddress, picWidthInCtbs, ctbSize, filterMap, currentFilter)
                            && sampleIsIntra(frame, cIdx, x - 1, y + i, predModeMap, predModeStride, predModeN, predModeMinPu)) {
                        int idx = center - 1 - i;
                        border[idx] = raw;
                        avail[idx] = true;
                        availCount++;
                    }
                }
            }
        }
        if (availCount < total) {
            refSubst(border, avail, center, size, def);
        }
    }

    private static void sampleFilter(int[] border, int center, int nT, int cIdx,
                                     int mode, boolean strong, int bitDepth) {
        boolean filterFlag;
        if (mode == 1 || nT == 4) {
            filterFlag = false;
        } else {
            int mdvh = Math.abs(mode - 26);
            int mdhh = Math.abs(mode - 10);
            int minD = Math.min(mdvh, mdhh);
            if (nT == 8) filterFlag = minD > 7;
            else if (nT == 16) filterFlag = minD > 1;
            else if (nT == 32) filterFlag = minD > 0;
            else filterFlag = false;
        }
        if (!filterFlag) return;

        int[] pf = new int[BORDER_N];
        int pfc = 2 * MAX_INTRA;

        boolean biInt = strong && cIdx == 0 && nT == 32
                && Math.abs(border[center] + border[center + 64] - 2 * border[center + 32]) < (1 << (bitDepth - 5))
                && Math.abs(border[center] + border[center - 64] - 2 * border[center - 32]) < (1 << (bitDepth - 5));

        if (biInt) {
            int p0 = border[center];
            int pNeg = border[center - 64];
            int pPos = border[center + 64];
            pf[pfc - 2 * nT] = border[center - 2 * nT];
            pf[pfc + 2 * nT] = border[center + 2 * nT];
            pf[pfc] = border[center];
            for (int i = 1; i < 64; i++) {
                pf[pfc - i] = p0 + ((i * (pNeg - p0) + 32) >> 6);
                pf[pfc + i] = p0 + ((i * (pPos - p0) + 32) >> 6);
            }
        } else {
            pf[pfc - 2 * nT] = border[center - 2 * nT];
            pf[pfc + 2 * nT] = border[center + 2 * nT];
            for (int i = -(2 * nT - 1); i <= (2 * nT - 1); i++) {
                int idx = center + i;
                pf[pfc + i] = (border[idx + 1] + 2 * border[idx] + border[idx - 1] + 2) >> 2;
            }
        }
        for (int i = 0; i <= 4 * nT; i++) {
            border[center - 2 * nT + i] = pf[pfc - 2 * nT + i];
        }
    }

    private static void predictPlanar(short[] plane, int stride, int x, int y,
                                      int size, int log2Size, int maxVal,
                                      int[] border, int center) {
        int n = size;
        int right = border[center + 1 + n];
        int bottom = border[center - 1 - n];
        for (int py = 0; py < n; py++) {
            int left = border[center - 1 - py];
            int dstOff = (y + py) * stride + x;
            for (int px = 0; px < n; px++) {
                int top = border[center + 1 + px];
                int pred = ((n - 1 - px) * left + (px + 1) * right
                        + (n - 1 - py) * top + (py + 1) * bottom + n) >> (log2Size + 1);
                if (pred < 0) pred = 0;
                if (pred > maxVal) pred = maxVal;
                plane[dstOff + px] = (short) pred;
            }
        }
    }

    private static void predictDc(short[] plane, int stride, int x, int y,
                                  int size, int log2Size, int cIdx, int maxVal,
                                  int[] border, int center) {
        int n = size;
        int dc = 0;
        for (int i = 0; i < n; i++) {
            dc += border[center + 1 + i];
            dc += border[center - 1 - i];
        }
        dc = (dc + n) >> (log2Size + 1);
        if (dc < 0) dc = 0;
        if (dc > maxVal) dc = maxVal;
        short dcu = (short) dc;

        if (cIdx == 0 && size < 32) {
            int corner = (border[center - 1] + 2 * dc + border[center + 1] + 2) >> 2;
            if (corner < 0) corner = 0;
            if (corner > maxVal) corner = maxVal;
            planePut(plane, stride, x, y, (short) corner);
            for (int px = 1; px < n; px++) {
                int pred = (border[center + 1 + px] + 3 * dc + 2) >> 2;
                if (pred < 0) pred = 0;
                if (pred > maxVal) pred = maxVal;
                planePut(plane, stride, x + px, y, (short) pred);
            }
            for (int py = 1; py < n; py++) {
                int pred = (border[center - 1 - py] + 3 * dc + 2) >> 2;
                if (pred < 0) pred = 0;
                if (pred > maxVal) pred = maxVal;
                planePut(plane, stride, x, y + py, (short) pred);
            }
            for (int py = 1; py < n; py++) {
                int dstOff = (y + py) * stride + x + 1;
                Arrays.fill(plane, dstOff, dstOff + n - 1, dcu);
            }
        } else {
            for (int py = 0; py < n; py++) {
                int dstOff = (y + py) * stride + x;
                Arrays.fill(plane, dstOff, dstOff + n, dcu);
            }
        }
    }

    private static void predictAngular(short[] plane, int stride, int x, int y,
                                       int size, int cIdx, int mode, int maxVal,
                                       int[] border, int center) {
        int n = size;
        int angle = INTRA_ANGLE[mode];
        int[] refArr = new int[BORDER_N];
        int rc = 2 * MAX_INTRA;

        if (mode >= 18) {
            for (int i = 0; i <= n; i++) refArr[rc + i] = border[center + i];
            if (angle < 0) {
                int inv = invAngle(mode);
                int ext = (n * angle) >> 5;
                if (ext < -1) {
                    for (int xx = ext; xx <= -1; xx++) {
                        int idx = (xx * inv + 128) >> 8;
                        if (idx >= 0 && idx <= 2 * n) {
                            refArr[rc + xx] = border[center - idx];
                        }
                    }
                }
            } else {
                for (int i = 0; i < n; i++) refArr[rc + n + 1 + i] = border[center + n + 1 + i];
            }
            for (int py = 0; py < n; py++) {
                int iIdx = ((py + 1) * angle) >> 5;
                int iFact = ((py + 1) * angle) & 31;
                int base = rc + iIdx + 1;
                int dstOff = (y + py) * stride + x;
                if (iFact != 0 && HevcSimd.intraAngRow(plane, dstOff, refArr, base, n, 32 - iFact, iFact, maxVal)) {
                    continue;
                }
                for (int px = 0; px < n; px++) {
                    int pred;
                    if (iFact != 0) {
                        pred = ((32 - iFact) * refArr[base + px] + iFact * refArr[base + px + 1] + 16) >> 5;
                    } else {
                        pred = refArr[base + px];
                    }
                    if (pred < 0) pred = 0;
                    if (pred > maxVal) pred = maxVal;
                    plane[dstOff + px] = (short) pred;
                }
            }
            if (mode == 26 && cIdx == 0 && size < 32) {
                for (int py = 0; py < n; py++) {
                    int pred = border[center + 1] + ((border[center - 1 - py] - border[center]) >> 1);
                    if (pred < 0) pred = 0;
                    if (pred > maxVal) pred = maxVal;
                    planePut(plane, stride, x, y + py, (short) pred);
                }
            }
        } else {
            for (int i = 0; i <= n; i++) refArr[rc + i] = border[center - i];
            if (angle < 0) {
                int inv = invAngle(mode);
                int ext = (n * angle) >> 5;
                if (ext < -1) {
                    for (int xx = ext; xx <= -1; xx++) {
                        int idx = (xx * inv + 128) >> 8;
                        if (idx >= 0 && idx <= 2 * n) {
                            refArr[rc + xx] = border[center + idx];
                        }
                    }
                }
            } else {
                for (int i = n + 1; i <= 2 * n; i++) refArr[rc + i] = border[center - i];
            }
            for (int py = 0; py < n; py++) {
                int rowBase = rc + py + 1;
                int dstOff = (y + py) * stride + x;
                if (HevcSimd.intraAngRowVar(plane, dstOff, refArr, n, rowBase, angle, maxVal)) {
                    continue;
                }
                for (int px = 0; px < n; px++) {
                    int iIdx = ((px + 1) * angle) >> 5;
                    int iFact = ((px + 1) * angle) & 31;
                    int idx = rowBase + iIdx;
                    int pred;
                    if (iFact != 0) {
                        pred = ((32 - iFact) * refArr[idx] + iFact * refArr[idx + 1] + 16) >> 5;
                    } else {
                        pred = refArr[idx];
                    }
                    if (pred < 0) pred = 0;
                    if (pred > maxVal) pred = maxVal;
                    plane[dstOff + px] = (short) pred;
                }
            }
            if (mode == 10 && cIdx == 0 && size < 32) {
                for (int px = 0; px < n; px++) {
                    int pred = border[center - 1] + ((border[center + 1 + px] - border[center]) >> 1);
                    if (pred < 0) pred = 0;
                    if (pred > maxVal) pred = maxVal;
                    planePut(plane, stride, x + px, y, (short) pred);
                }
            }
        }
    }

    public static int predictIntra(Heic.Frame frame, int x, int y,
                                   int log2Size, int mode, int cIdx,
                                   int strongIntraSmoothing, int sliceAddress,
                                   int picWidthInCtbs, int ctbSize,
                                   CtbFilterInfo[] filterMap,
                                   byte[] predModeMap, int predModeStride,
                                   int predModeN, int predModeMinPu) {
        if (frame == null || log2Size > 5 || picWidthInCtbs <= 0 || ctbSize <= 0) return -1;
        int size = 1 << log2Size;
        int[] border = new int[BORDER_N];
        int center = 2 * MAX_INTRA;
        fillBorder(frame, x, y, size, cIdx, border, center, sliceAddress,
                picWidthInCtbs, ctbSize, filterMap, predModeMap,
                predModeStride, predModeN, predModeMinPu);

        if (strongIntraSmoothing >= 0 && (cIdx == 0 || frame.chromaFormat == 3)) {
            sampleFilter(border, center, size, cIdx, mode,
                    strongIntraSmoothing != 0,
                    cIdx == 0 ? frame.bitDepth : frame.chromaBitDepth);
        }

        short[] plane;
        int stride, planeN;
        if (cIdx == 0) {
            plane = frame.y;
            stride = frame.yStride;
            planeN = frame.width * frame.height;
        } else {
            plane = (cIdx == 1) ? frame.cb : frame.cr;
            stride = frame.cStride;
            planeN = frame.cWidth * frame.cHeight;
        }
        if (plane == null) return 0;
        if (size <= 0 || stride <= 0) return -1;
        long last = (long) (y + size - 1) * stride + x + size;
        if (last > planeN) return -1;

        int maxVal = (1 << (cIdx == 0 ? frame.bitDepth : frame.chromaBitDepth)) - 1;
        if (mode == 0) {
            predictPlanar(plane, stride, x, y, size, log2Size, maxVal, border, center);
        } else if (mode == 1) {
            predictDc(plane, stride, x, y, size, log2Size, cIdx, maxVal, border, center);
        } else {
            predictAngular(plane, stride, x, y, size, cIdx, mode, maxVal, border, center);
        }
        return 0;
    }
}
