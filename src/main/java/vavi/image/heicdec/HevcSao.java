/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec;

import java.util.Arrays;

/**
 * HevcSao.
 * <p>
 * Port of hevc_sao.c — Sample Adaptive Offset filter (H.265 8.7.3).
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-19 nsano initial version <br>
 */
public class HevcSao {

    public static class SaoInfo {
        public final byte[] saoTypeIdx = new byte[3]; // 0=off, 1=band, 2=edge
        public final short[][] saoOffsetVal = new short[3][4];
        public final byte[] saoBandPosition = new byte[3];
        public final byte[] saoEoClass = new byte[3];

        public void reset() {
            Arrays.fill(saoTypeIdx, (byte) 0);
            for (int c = 0; c < 3; c++) Arrays.fill(saoOffsetVal[c], (short) 0);
            Arrays.fill(saoBandPosition, (byte) 0);
            Arrays.fill(saoEoClass, (byte) 0);
        }

        public void copyFrom(SaoInfo src) {
            System.arraycopy(src.saoTypeIdx, 0, saoTypeIdx, 0, 3);
            for (int c = 0; c < 3; c++) {
                System.arraycopy(src.saoOffsetVal[c], 0, saoOffsetVal[c], 0, 4);
            }
            System.arraycopy(src.saoBandPosition, 0, saoBandPosition, 0, 3);
            System.arraycopy(src.saoEoClass, 0, saoEoClass, 0, 3);
        }
    }

    private static final int[][] EO_OFFSETS = {
        { -1, 0, 1, 0 },  // class 0: horizontal
        { 0, -1, 0, 1 },  // class 1: vertical
        { -1, -1, 1, 1 }, // class 2: 135° diagonal
        { 1, -1, -1, 1 }, // class 3: 45° diagonal
    };

    private static int isignum(int v) {
        return Integer.compare(v, 0);
    }

    private static int saoClampi(int v, int lo, int hi) {
        if (v < lo) return lo;
        if (v > hi) return hi;
        return v;
    }

    private static class SaoBoundary {
        HevcIntra.CtbFilterInfo[] map;
        int widthCtbs;
        int heightCtbs;
        int ctbWidth;
        int ctbHeight;
        int currentX;
        int currentY;
        boolean loopFilterAcrossTiles;

        SaoBoundary copy() {
            SaoBoundary b = new SaoBoundary();
            b.map = map;
            b.widthCtbs = widthCtbs;
            b.heightCtbs = heightCtbs;
            b.ctbWidth = ctbWidth;
            b.ctbHeight = ctbHeight;
            b.currentX = currentX;
            b.currentY = currentY;
            b.loopFilterAcrossTiles = loopFilterAcrossTiles;
            return b;
        }
    }

    private static boolean saoNeighborAvailable(SaoBoundary boundary, int x, int y) {
        if (boundary == null || boundary.map == null || boundary.ctbWidth == 0 || boundary.ctbHeight == 0) {
            return true;
        }
        int nx = x / boundary.ctbWidth;
        int ny = y / boundary.ctbHeight;
        if (nx == boundary.currentX && ny == boundary.currentY) return true;
        if (nx < 0 || ny < 0 || nx >= boundary.widthCtbs || ny >= boundary.heightCtbs) return false;
        HevcIntra.CtbFilterInfo current = boundary.map[boundary.currentY * boundary.widthCtbs + boundary.currentX];
        HevcIntra.CtbFilterInfo neighbor = boundary.map[ny * boundary.widthCtbs + nx];
        if (current.sliceAddress != neighbor.sliceAddress) {
            HevcIntra.CtbFilterInfo later = current.sliceAddress > neighbor.sliceAddress ? current : neighbor;
            if (!later.loopFilterAcrossSlices) return false;
        }
        if (current.tileId != neighbor.tileId && !boundary.loopFilterAcrossTiles) return false;
        return true;
    }

    private static void applySaoBand(short[] plane, int stride, int x0, int y0, int x1, int y1,
                                     int bandPos, short[] offs, int bitDepth) {
        int maxVal = (1 << bitDepth) - 1;
        int bandShift = bitDepth > 5 ? bitDepth - 5 : 0;
        short[] bandTable = new short[32];
        for (int k = 0; k < 4; k++) {
            bandTable[(bandPos + k) & 31] = offs[k];
        }
        if (stride <= 0) return;
        for (int y = y0; y < y1; y++) {
            int rowOff = y * stride;
            if (HevcSimd.saoBandRow(plane, rowOff, x0, x1, bandShift, bandTable, maxVal)) {
                continue;
            }
            for (int x = x0; x < x1; x++) {
                int sample = plane[rowOff + x] & 0xFFFF;
                if (sample > maxVal) sample = maxVal;
                int band = sample >> bandShift;
                int offset = bandTable[band & 31];
                if (offset != 0) {
                    plane[rowOff + x] = (short) saoClampi(sample + offset, 0, maxVal);
                }
            }
        }
    }

    private static void applySaoEdgePixel(short[] src, short[] dst, int stride,
                                          int x, int y, int dx0, int dy0, int dx1, int dy1,
                                          int planeW, int planeH, int maxVal,
                                          int[] offsetTable, SaoBoundary boundary) {
        int nx0 = x + dx0, ny0 = y + dy0, nx1 = x + dx1, ny1 = y + dy1;
        if (nx0 < 0 || nx0 >= planeW || ny0 < 0 || ny0 >= planeH ||
                nx1 < 0 || nx1 >= planeW || ny1 < 0 || ny1 >= planeH) {
            return;
        }
        if (!saoNeighborAvailable(boundary, nx0, ny0) || !saoNeighborAvailable(boundary, nx1, ny1)) {
            return;
        }
        int idx = y * stride + x;
        int sample = src[idx] & 0xFFFF;
        int n0 = src[ny0 * stride + nx0] & 0xFFFF;
        int n1 = src[ny1 * stride + nx1] & 0xFFFF;
        int edgeIdx = 2 + isignum(sample - n0) + isignum(sample - n1);
        if (edgeIdx < 0 || edgeIdx > 4) return;
        int offset = offsetTable[edgeIdx];
        if (offset != 0) {
            dst[idx] = (short) saoClampi(sample + offset, 0, maxVal);
        }
    }

    private static void applySaoEdge(short[] src, short[] dst, int stride,
                                     int planeW, int planeH, int x0, int y0, int x1, int y1,
                                     int eoClass, short[] offs, int bitDepth,
                                     SaoBoundary boundary) {
        int maxVal = (1 << bitDepth) - 1;
        int cls = eoClass & 3;
        int dx0 = EO_OFFSETS[cls][0];
        int dy0 = EO_OFFSETS[cls][1];
        int dx1 = EO_OFFSETS[cls][2];
        int dy1 = EO_OFFSETS[cls][3];

        int[] offsetTable = new int[5];
        offsetTable[0] = offs[0];
        offsetTable[1] = offs[1];
        offsetTable[2] = 0;
        offsetTable[3] = -offs[2];
        offsetTable[4] = -offs[3];

        if (stride <= 0 || planeW <= 0 || planeH <= 0) return;
        if (planeW > stride) planeW = stride;

        int safeX0 = Math.max(0, Math.max(x0, Math.max(-dx0, -dx1)));
        int mx = Math.max(0, Math.max(dx0, dx1));
        int safeX1 = Math.min(x1, planeW - mx);
        int safeY0 = Math.max(0, Math.max(y0, Math.max(-dy0, -dy1)));
        int my = Math.max(0, Math.max(dy0, dy1));
        int safeY1 = Math.min(y1, planeH - my);

        if (dx0 < 0 || dx1 < 0) safeX0 = Math.max(safeX0, x0 + 1);
        if (dx0 > 0 || dx1 > 0) safeX1 = Math.min(safeX1, x1 - 1);
        if (dy0 < 0 || dy1 < 0) safeY0 = Math.max(safeY0, y0 + 1);
        if (dy0 > 0 || dy1 > 0) safeY1 = Math.min(safeY1, y1 - 1);
        if (safeX1 < safeX0) safeX1 = safeX0;
        if (safeY1 < safeY0) safeY1 = safeY0;

        for (int y = safeY0; y < safeY1; y++) {
            int srowOff = y * stride;
            int drowOff = y * stride;
            if (cls == 0 && HevcSimd.saoEdgeHRow(src, srowOff, dst, drowOff, safeX0, safeX1, offsetTable, maxVal)) {
                continue;
            }
            if (cls == 1 && HevcSimd.saoEdgeVRow(src, dst, stride, y, safeX0, safeX1, offsetTable, maxVal)) {
                continue;
            }
            for (int x = safeX0; x < safeX1; x++) {
                int sample = src[srowOff + x] & 0xFFFF;
                int n0 = src[(y + dy0) * stride + (x + dx0)] & 0xFFFF;
                int n1 = src[(y + dy1) * stride + (x + dx1)] & 0xFFFF;
                int edgeIdx = 2 + isignum(sample - n0) + isignum(sample - n1);
                int offset = offsetTable[edgeIdx];
                if (offset != 0) {
                    dst[drowOff + x] = (short) saoClampi(sample + offset, 0, maxVal);
                }
            }
        }

        for (int y = y0; y < y1; y++) {
            if (y >= safeY0 && y < safeY1) {
                for (int x = x0; x < safeX0 && x < x1; x++) {
                    applySaoEdgePixel(src, dst, stride, x, y, dx0, dy0, dx1, dy1, planeW, planeH, maxVal, offsetTable, boundary);
                }
                for (int x = Math.max(safeX1, x0); x < x1; x++) {
                    applySaoEdgePixel(src, dst, stride, x, y, dx0, dy0, dx1, dy1, planeW, planeH, maxVal, offsetTable, boundary);
                }
            } else {
                for (int x = x0; x < x1; x++) {
                    applySaoEdgePixel(src, dst, stride, x, y, dx0, dy0, dx1, dy1, planeW, planeH, maxVal, offsetTable, boundary);
                }
            }
        }
    }

    public static void applySao(HeicContext ctx, Heic.Frame frame, SaoInfo[] map,
                                int widthCtbs, int heightCtbs, int ctbSize,
                                HevcIntra.CtbFilterInfo[] filterMap,
                                boolean loopFilterAcrossTiles,
                                byte[] pcmMap, int pcmStride) {
        if (ctx == null || frame == null || map == null || ctbSize <= 0) return;
        int w = frame.width, h = frame.height;
        if (w <= 0 || h <= 0) return;

        int nCtb = widthCtbs * heightCtbs;
        boolean anySao = false, needY = false, needCb = false, needCr = false;
        for (int i = 0; i < nCtb && i < map.length; i++) {
            SaoInfo s = map[i];
            if (s.saoTypeIdx[0] != 0 || s.saoTypeIdx[1] != 0 || s.saoTypeIdx[2] != 0) anySao = true;
            if (s.saoTypeIdx[0] == 2 || (pcmMap != null && s.saoTypeIdx[0] != 0)) needY = true;
            if (s.saoTypeIdx[1] == 2 || (pcmMap != null && s.saoTypeIdx[1] != 0)) needCb = true;
            if (s.saoTypeIdx[2] == 2 || (pcmMap != null && s.saoTypeIdx[2] != 0)) needCr = true;
        }
        if (!anySao) return;

        int yLen = frame.yStride * h;
        short[] origY = null, origCb = null, origCr = null;
        if (needY && frame.y != null) {
            if (ctx.saoOrigY == null || ctx.saoOrigY.length < yLen) {
                ctx.saoOrigY = new short[yLen];
            }
            origY = ctx.saoOrigY;
            System.arraycopy(frame.y, 0, origY, 0, yLen);
        }
        int cw = frame.cWidth, ch = frame.cHeight;
        int cLen = (cw > 0 && ch > 0) ? frame.cStride * ch : 0;
        if (needCb && frame.cb != null && cLen > 0) {
            if (ctx.saoOrigCb == null || ctx.saoOrigCb.length < cLen) {
                ctx.saoOrigCb = new short[cLen];
            }
            origCb = ctx.saoOrigCb;
            System.arraycopy(frame.cb, 0, origCb, 0, cLen);
        }
        if (needCr && frame.cr != null && cLen > 0) {
            if (ctx.saoOrigCr == null || ctx.saoOrigCr.length < cLen) {
                ctx.saoOrigCr = new short[cLen];
            }
            origCr = ctx.saoOrigCr;
            System.arraycopy(frame.cr, 0, origCr, 0, cLen);
        }

        int subX, subY;
        switch (frame.chromaFormat) {
            case 1 -> { subX = 2; subY = 2; }
            case 2 -> { subX = 2; subY = 1; }
            default -> { subX = 1; subY = 1; }
        }

        SaoBoundary lumaBoundary = new SaoBoundary();
        lumaBoundary.map = filterMap;
        lumaBoundary.widthCtbs = widthCtbs;
        lumaBoundary.heightCtbs = heightCtbs;
        lumaBoundary.ctbWidth = ctbSize;
        lumaBoundary.ctbHeight = ctbSize;
        lumaBoundary.loopFilterAcrossTiles = loopFilterAcrossTiles;

        for (int ctbY = 0; ctbY < heightCtbs; ctbY++) {
            for (int ctbX = 0; ctbX < widthCtbs; ctbX++) {
                SaoInfo sao = map[ctbY * widthCtbs + ctbX];
                int xPx = ctbX * ctbSize;
                int yPx = ctbY * ctbSize;
                int xEnd = Math.min(xPx + ctbSize, w);
                int yEnd = Math.min(yPx + ctbSize, h);
                lumaBoundary.currentX = ctbX;
                lumaBoundary.currentY = ctbY;
                SaoBoundary chromaBoundary = lumaBoundary.copy();
                chromaBoundary.ctbWidth = ctbSize / subX;
                chromaBoundary.ctbHeight = ctbSize / subY;

                if (sao.saoTypeIdx[0] == 1 && frame.y != null && (pcmMap == null || origY != null)) {
                    applySaoBand(frame.y, frame.yStride, xPx, yPx, xEnd, yEnd,
                            sao.saoBandPosition[0] & 0xFF, sao.saoOffsetVal[0], frame.bitDepth);
                } else if (sao.saoTypeIdx[0] == 2 && frame.y != null && origY != null) {
                    applySaoEdge(origY, frame.y, frame.yStride, w, h, xPx, yPx, xEnd, yEnd,
                            sao.saoEoClass[0] & 0xFF, sao.saoOffsetVal[0], frame.bitDepth, lumaBoundary);
                }

                if (frame.chromaFormat > 0 && frame.cb != null && frame.cr != null && cw > 0 && ch > 0) {
                    int cx0 = xPx / subX;
                    int cy0 = yPx / subY;
                    int cx1 = Math.min((xPx + ctbSize) / subX, cw);
                    int cy1 = Math.min((yPx + ctbSize) / subY, ch);

                    if (sao.saoTypeIdx[1] == 1 && (pcmMap == null || origCb != null)) {
                        applySaoBand(frame.cb, frame.cStride, cx0, cy0, cx1, cy1,
                                sao.saoBandPosition[1] & 0xFF, sao.saoOffsetVal[1], frame.chromaBitDepth);
                    } else if (sao.saoTypeIdx[1] == 2 && origCb != null) {
                        applySaoEdge(origCb, frame.cb, frame.cStride, cw, ch, cx0, cy0, cx1, cy1,
                                sao.saoEoClass[1] & 0xFF, sao.saoOffsetVal[1], frame.chromaBitDepth, chromaBoundary);
                    }

                    if (sao.saoTypeIdx[2] == 1 && (pcmMap == null || origCr != null)) {
                        applySaoBand(frame.cr, frame.cStride, cx0, cy0, cx1, cy1,
                                sao.saoBandPosition[2] & 0xFF, sao.saoOffsetVal[2], frame.chromaBitDepth);
                    } else if (sao.saoTypeIdx[2] == 2 && origCr != null) {
                        applySaoEdge(origCr, frame.cr, frame.cStride, cw, ch, cx0, cy0, cx1, cy1,
                                sao.saoEoClass[2] & 0xFF, sao.saoOffsetVal[2], frame.chromaBitDepth, chromaBoundary);
                    }
                }
            }
        }

        if (pcmMap != null && pcmStride > 0) {
            if (origY != null && frame.y != null) {
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        if (pcmMap[(y / 4) * pcmStride + x / 4] != 0) {
                            frame.y[y * frame.yStride + x] = origY[y * frame.yStride + x];
                        }
                    }
                }
            }
            if (frame.chromaFormat > 0) {
                for (int y = 0; y < ch; y++) {
                    for (int x = 0; x < cw; x++) {
                        int ci = y * frame.cStride + x;
                        int pi = ((y * subY) / 4) * pcmStride + (x * subX) / 4;
                        if (pcmMap[pi] == 0) continue;
                        if (origCb != null && frame.cb != null) frame.cb[ci] = origCb[ci];
                        if (origCr != null && frame.cr != null) frame.cr[ci] = origCr[ci];
                    }
                }
            }
        }
    }
}
