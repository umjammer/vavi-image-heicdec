/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;

/**
 * HeicColor.
 * <p>
 * Port of color.c (YCbCr to interleaved 8-bit RGB/BGR/RGBA/BGRA conversion,
 * BT.601/709/2020, limited/full range).
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-19 nsano initial version <br>
 */
public class HeicColor {

    /** smaller images are not worth using threads */
    private static final int MIN_PIXELS_PER_THREAD = 256 * 256;

    private static class YccCoeffs {
        boolean full;
        int matrix; // 0=GBR, 1=709, 9=2020, else 601
        int crR, cbG, crG, cbB;
        int crRL, cbGL, crGL, cbBL;
    }

    private static void yccSelect(int matrix, boolean full, YccCoeffs c) {
        c.full = full;
        c.matrix = matrix;
        if (matrix == 1) {
            c.crR = 403;
            c.cbG = -48;
            c.crG = -120;
            c.cbB = 475;
            c.crRL = 14744;
            c.cbGL = -1754;
            c.crGL = -4383;
            c.cbBL = 17373;
        } else if (matrix == 9) {
            c.crR = 377;
            c.cbG = -42;
            c.crG = -146;
            c.cbB = 482;
            c.crRL = 13806;
            c.cbGL = -1541;
            c.crGL = -5349;
            c.cbBL = 17615;
        } else {
            /* BT.601 (incl. matrix 5/6) */
            c.crR = 359;
            c.cbG = -88;
            c.crG = -183;
            c.cbB = 454;
            c.crRL = 13126;
            c.cbGL = -3222;
            c.crGL = -6686;
            c.cbBL = 16591;
        }
    }

    private static byte yccClamp8(int v) {
        if (v < 0) return 0;
        if (v > 255) return (byte) 255;
        return (byte) v;
    }

    static class YccLut {
        final int[] yv = new int[256];
        final int[] crR = new int[256];
        final int[] cbG = new int[256];
        final int[] crG = new int[256];
        final int[] cbB = new int[256];
        boolean full;
    }

    private static void yccBuildLut(YccCoeffs c, YccLut lut) {
        lut.full = c.full;
        if (c.full) {
            for (int i = 0; i < 256; i++) {
                int cz = i - 128;
                lut.yv[i] = i;
                lut.crR[i] = c.crR * cz;
                lut.cbG[i] = c.cbG * cz;
                lut.crG[i] = c.crG * cz;
                lut.cbB[i] = c.cbB * cz;
            }
        } else {
            for (int i = 0; i < 256; i++) {
                int Y = i < 16 ? 16 : (Math.min(i, 235));
                int C = i < 16 ? 16 : (Math.min(i, 240));
                int cz = C - 128;
                lut.yv[i] = (Y - 16) * 9576;
                lut.crR[i] = c.crRL * cz;
                lut.cbG[i] = c.cbGL * cz;
                lut.crG[i] = c.crGL * cz;
                lut.cbB[i] = c.cbBL * cz;
            }
        }
    }

    private static void yccPixelLut(YccLut lut, int y, int cb, int cr, byte[] dst, int off) {
        y &= 255;
        cb &= 255;
        cr &= 255;
        int rr, gg, bb;
        if (lut.full) {
            rr = lut.yv[y] + ((lut.crR[cr] + 128) >> 8);
            gg = lut.yv[y] + ((lut.cbG[cb] + lut.crG[cr] + 128) >> 8);
            bb = lut.yv[y] + ((lut.cbB[cb] + 128) >> 8);
        } else {
            rr = (lut.yv[y] + lut.crR[cr] + 4096) >> 13;
            gg = (lut.yv[y] + lut.cbG[cb] + lut.crG[cr] + 4096) >> 13;
            bb = (lut.yv[y] + lut.cbB[cb] + 4096) >> 13;
        }
        dst[off] = yccClamp8(rr);
        dst[off + 1] = yccClamp8(gg);
        dst[off + 2] = yccClamp8(bb);
    }

    private static void yccPixel(YccCoeffs c, int y, int cb, int cr, byte[] rgbOut) {
        if (c.matrix == 0) {
            rgbOut[0] = yccClamp8(cr);
            rgbOut[1] = yccClamp8(y);
            rgbOut[2] = yccClamp8(cb);
            return;
        }
        int cbz, crz, rr, gg, bb;
        if (!c.full) {
            y = y < 16 ? 16 : (Math.min(y, 235));
            cb = cb < 16 ? 16 : (Math.min(cb, 240));
            cr = cr < 16 ? 16 : (Math.min(cr, 240));
            cbz = cb - 128;
            crz = cr - 128;
            int yv = (y - 16) * 9576;
            rr = (yv + c.crRL * crz + 4096) >> 13;
            gg = (yv + c.cbGL * cbz + c.crGL * crz + 4096) >> 13;
            bb = (yv + c.cbBL * cbz + 4096) >> 13;
        } else {
            cbz = cb - 128;
            crz = cr - 128;
            rr = y + ((c.crR * crz + 128) >> 8);
            gg = y + ((c.cbG * cbz + c.crG * crz + 128) >> 8);
            bb = y + ((c.cbB * cbz + 128) >> 8);
        }
        rgbOut[0] = yccClamp8(rr);
        rgbOut[1] = yccClamp8(gg);
        rgbOut[2] = yccClamp8(bb);
    }

    private static void yccStore(byte[] dst, int off, boolean isBgr, boolean hasA,
                                 byte r, byte g, byte b, byte a) {
        if (isBgr) {
            dst[off] = b;
            dst[off + 1] = g;
            dst[off + 2] = r;
        } else {
            dst[off] = r;
            dst[off + 1] = g;
            dst[off + 2] = b;
        }
        if (hasA) dst[off + 3] = a;
    }

    private static void convert444_8Rgb(Heic.Frame f, YccLut lut, int x0, int y0,
                                        int w, int start, int end, byte[] dst, int stride) {
        boolean full = lut.full;
        int[] yv = lut.yv;
        int[] crR = lut.crR;
        int[] cbG = lut.cbG;
        int[] crG = lut.crG;
        int[] cbB = lut.cbB;
        for (int y = start; y < end; y++) {
            int rowOff = y * stride;
            int ypOff = (y0 + y) * f.yStride + x0;
            int cbpOff = (y0 + y) * f.cStride + x0;
            int crpOff = (y0 + y) * f.cStride + x0;
            if (HevcSimd.ycc444Row(f.y, ypOff, f.cb, cbpOff, f.cr, crpOff,
                    dst, rowOff, w, full, yv, crR, cbG, crG, cbB)) {
                continue;
            }
            if (full) {
                for (int x = 0; x < w; x++) {
                    int Y = f.y[ypOff + x] & 255;
                    int Cb = f.cb[cbpOff + x] & 255;
                    int Cr = f.cr[crpOff + x] & 255;
                    int rr = yv[Y] + ((crR[Cr] + 128) >> 8);
                    int gg = yv[Y] + ((cbG[Cb] + crG[Cr] + 128) >> 8);
                    int bb = yv[Y] + ((cbB[Cb] + 128) >> 8);
                    dst[rowOff] = yccClamp8(rr);
                    dst[rowOff + 1] = yccClamp8(gg);
                    dst[rowOff + 2] = yccClamp8(bb);
                    rowOff += 3;
                }
            } else {
                for (int x = 0; x < w; x++) {
                    int Y = f.y[ypOff + x] & 255;
                    int Cb = f.cb[cbpOff + x] & 255;
                    int Cr = f.cr[crpOff + x] & 255;
                    int rr = (yv[Y] + crR[Cr] + 4096) >> 13;
                    int gg = (yv[Y] + cbG[Cb] + crG[Cr] + 4096) >> 13;
                    int bb = (yv[Y] + cbB[Cb] + 4096) >> 13;
                    dst[rowOff] = yccClamp8(rr);
                    dst[rowOff + 1] = yccClamp8(gg);
                    dst[rowOff + 2] = yccClamp8(bb);
                    rowOff += 3;
                }
            }
        }
    }

    private static void convert444(Heic.Frame f, YccCoeffs cc, int x0, int y0,
                                   int w, int start, int end, int yShift, int cShift, byte[] dst,
                                   int stride, int bpp, boolean isBgr, boolean hasA) {
        byte[] rgb = new byte[3];
        for (int y = start; y < end; y++) {
            int rowOff = y * stride;
            int sy = y0 + y;
            int ypOff = sy * f.yStride + x0;
            int cbpOff = sy * f.cStride + x0;
            int crpOff = sy * f.cStride + x0;
            int apOff = (hasA && f.a != null) ? sy * (f.aStride != 0 ? f.aStride : f.yStride) + x0 : -1;
            for (int x = 0; x < w; x++) {
                int Y = (f.y[ypOff + x] & 0xFFFF) >>> yShift;
                int Cb = (f.cb[cbpOff + x] & 0xFFFF) >>> cShift;
                int Cr = (f.cr[crpOff + x] & 0xFFFF) >>> cShift;
                byte av = (byte) 255;
                yccPixel(cc, Y, Cb, Cr, rgb);
                if (apOff >= 0) av = (byte) ((f.a[apOff + x] & 0xFFFF) >>> yShift);
                yccStore(dst, rowOff, isBgr, hasA, rgb[0], rgb[1], rgb[2], av);
                rowOff += bpp;
            }
        }
    }

    private static void convert420_8Rgb(Heic.Frame f, YccLut lut, int x0, int y0,
                                        int w, int start, int end, byte[] dst, int stride) {
        int cx0 = x0 >> 1;
        for (int y = start; y < end; ) {
            int rowOff = y * stride;
            int sy = y0 + y;
            int cy = sy >> 1;
            int ypOff = sy * f.yStride + x0;
            if (cy >= f.cHeight) cy = f.cHeight - 1;
            if (cy < 0) cy = 0;
            int cbpBase = cy * f.cStride;
            int crpBase = cy * f.cStride;
            if ((sy & 1) == 0 && y + 1 < end && cx0 >= 0 && cx0 < f.cWidth) {
                int yp1Off = (sy + 1) * f.yStride + x0;
                int row1Off = (y + 1) * stride;
                if (HevcSimd.ycc420_2Rows(f.y, ypOff, f.y, yp1Off,
                        f.cb, cbpBase + cx0, f.cr, crpBase + cx0,
                        dst, rowOff, dst, row1Off, w, x0 & 1, lut.full,
                        lut.yv, lut.crR, lut.cbG, lut.crG, lut.cbB)) {
                    y += 2;
                    continue;
                }
            }
            if (cx0 >= 0 && cx0 < f.cWidth &&
                    HevcSimd.ycc420Row(f.y, ypOff, f.cb, cbpBase + cx0, f.cr, crpBase + cx0,
                            dst, rowOff, w, x0 & 1, lut.full,
                            lut.yv, lut.crR, lut.cbG, lut.crG, lut.cbB)) {
                y++;
                continue;
            }
            for (int x = 0; x < w; x++) {
                int cx = (x0 + x) >> 1;
                if (cx >= f.cWidth) cx = f.cWidth - 1;
                if (cx < 0) cx = 0;
                yccPixelLut(lut, f.y[ypOff + x] & 0xFFFF,
                        f.cb[cbpBase + cx] & 0xFFFF,
                        f.cr[crpBase + cx] & 0xFFFF, dst, rowOff);
                rowOff += 3;
            }
            y++;
        }
    }

    private static void convert420(Heic.Frame f, YccCoeffs cc, int x0, int y0,
                                   int w, int start, int end, int yShift, int cShift, byte[] dst,
                                   int stride, int bpp, boolean isBgr, boolean hasA) {
        byte[] rgb = new byte[3];
        for (int y = start; y < end; y++) {
            int rowOff = y * stride;
            int sy = y0 + y;
            int cy = sy >> 1;
            int ypOff = sy * f.yStride + x0;
            if (cy >= f.cHeight) cy = f.cHeight - 1;
            if (cy < 0) cy = 0;
            int cbpBase = cy * f.cStride;
            int crpBase = cy * f.cStride;
            int apOff = (hasA && f.a != null) ? sy * (f.aStride != 0 ? f.aStride : f.yStride) + x0 : -1;
            for (int x = 0; x < w; x++) {
                int cx = (x0 + x) >> 1;
                if (cx >= f.cWidth) cx = f.cWidth - 1;
                if (cx < 0) cx = 0;
                int Y = (f.y[ypOff + x] & 0xFFFF) >>> yShift;
                int Cb = (f.cb[cbpBase + cx] & 0xFFFF) >>> cShift;
                int Cr = (f.cr[crpBase + cx] & 0xFFFF) >>> cShift;
                byte av = (byte) 255;
                yccPixel(cc, Y, Cb, Cr, rgb);
                if (apOff >= 0) av = (byte) ((f.a[apOff + x] & 0xFFFF) >>> yShift);
                yccStore(dst, rowOff, isBgr, hasA, rgb[0], rgb[1], rgb[2], av);
                rowOff += bpp;
            }
        }
    }

    public static int frameToRgb(HeicContext ctx, Heic.Frame f, Heic.Format format,
                                 byte[] dst, int stride) {
        if (f == null || f.y == null || dst == null) return -1;
        int x0 = f.cropLeft;
        int y0 = f.cropTop;
        int x1 = f.width - f.cropRight;
        int y1 = f.height - f.cropBottom;
        if (x1 <= x0 || y1 <= y0) return -1;
        int w = x1 - x0;
        int h = y1 - y0;
        int yShift = f.bitDepth > 8 ? f.bitDepth - 8 : 0;
        int cShift = f.chromaBitDepth > 8 ? f.chromaBitDepth - 8 : 0;
        boolean full = f.fullRange;
        int matrix = f.matrixCoeffs & 0xFF;
        if (matrix == 0 && f.chromaFormat != 3) matrix = 6;
        if (matrix == 2) matrix = 6;

        int bpp = format.bpp;
        boolean isBgr = format.isBgr;
        boolean hasA = format.hasAlpha;
        if (stride < w * bpp) return -1;

        YccCoeffs cc = new YccCoeffs();
        yccSelect(matrix, full, cc);

        YccLut lut;
        if (yShift == 0 && cShift == 0 && !hasA && !isBgr && matrix != 0
                && f.cb != null && f.cr != null
                && (f.chromaFormat == 1 || f.chromaFormat == 3)) {
            lut = new YccLut();
            yccBuildLut(cc, lut);
        } else {
            lut = null;
        }

        int maxThreads = ctx != null ? ctx.maxThreads : 1;
        int n = (int) Math.min(Math.min(maxThreads, ForkJoinPool.commonPool().getParallelism() + 1),
                (long) w * h / MIN_PIXELS_PER_THREAD);
        if (n <= 1) {
            convertRows(f, cc, lut, x0, y0, w, 0, h, yShift, cShift, dst, stride, bpp, isBgr, hasA);
            return 0;
        }
        List<ForkJoinTask<?>> tasks = new ArrayList<>(n);
        for (int i = 0, start = 0; i < n; i++) {
            // start at even rows of the frame, so as not to separate the two rows sharing chroma samples
            int end = i == n - 1 ? h : (((int) ((long) h * (i + 1) / n) + y0) & ~1) - y0;
            int from = start;
            tasks.add(ForkJoinTask.adapt(() ->
                    convertRows(f, cc, lut, x0, y0, w, from, end, yShift, cShift, dst, stride, bpp, isBgr, hasA)));
            start = end;
        }
        ForkJoinTask.invokeAll(tasks);
        return 0;
    }

    /** Converts rows from start to end (exclusive), relative to y0. */
    private static void convertRows(Heic.Frame f, YccCoeffs cc, YccLut lut, int x0, int y0,
                                    int w, int start, int end, int yShift, int cShift, byte[] dst,
                                    int stride, int bpp, boolean isBgr, boolean hasA) {
        if (lut != null) {
            if (f.chromaFormat == 3) {
                convert444_8Rgb(f, lut, x0, y0, w, start, end, dst, stride);
            } else {
                convert420_8Rgb(f, lut, x0, y0, w, start, end, dst, stride);
            }
            return;
        }

        byte[] rgb = new byte[3];
        if (f.chromaFormat == 0 || f.cb == null || f.cr == null) {
            for (int y = start; y < end; y++) {
                int rowOff = y * stride;
                int sy = y0 + y;
                int ypOff = sy * f.yStride + x0;
                int apOff = (hasA && f.a != null) ? sy * (f.aStride != 0 ? f.aStride : f.yStride) + x0 : -1;
                for (int x = 0; x < w; x++) {
                    int ys = f.y[ypOff + x] & 0xFFFF;
                    if (ys == Heic.UNINIT_SAMPLE) ys = 0;
                    int Y = ys >>> yShift;
                    byte av = (byte) 255;
                    yccPixel(cc, Y, 128, 128, rgb);
                    if (apOff >= 0) {
                        int as = f.a[apOff + x] & 0xFFFF;
                        if (as != Heic.UNINIT_SAMPLE) av = (byte) (as >>> yShift);
                    }
                    yccStore(dst, rowOff, isBgr, hasA, rgb[0], rgb[1], rgb[2], av);
                    rowOff += bpp;
                }
            }
            return;
        }

        if (f.chromaFormat == 3) {
            convert444(f, cc, x0, y0, w, start, end, yShift, cShift, dst, stride, bpp, isBgr, hasA);
            return;
        }
        if (f.chromaFormat == 1) {
            convert420(f, cc, x0, y0, w, start, end, yShift, cShift, dst, stride, bpp, isBgr, hasA);
            return;
        }

        for (int y = start; y < end; y++) {
            int rowOff = y * stride;
            int sy = y0 + y;
            for (int x = 0; x < w; x++) {
                int sx = x0 + x;
                int ys = f.y[sy * f.yStride + sx] & 0xFFFF;
                if (ys == Heic.UNINIT_SAMPLE) ys = 0;
                int Y = ys >>> yShift;
                int cx = sx >> 1, cy = sy;
                if (cx >= f.cWidth) cx = f.cWidth - 1;
                if (cy >= f.cHeight) cy = f.cHeight - 1;
                if (cx < 0) cx = 0;
                if (cy < 0) cy = 0;
                int cbs = f.cb[cy * f.cStride + cx] & 0xFFFF;
                int crs = f.cr[cy * f.cStride + cx] & 0xFFFF;
                if (cbs == Heic.UNINIT_SAMPLE) cbs = 128 << cShift;
                if (crs == Heic.UNINIT_SAMPLE) crs = 128 << cShift;
                int Cb = cbs >>> cShift;
                int Cr = crs >>> cShift;
                byte av = (byte) 255;
                yccPixel(cc, Y, Cb, Cr, rgb);
                if (hasA && f.a != null) {
                    int as = f.a[sy * (f.aStride != 0 ? f.aStride : f.yStride) + sx] & 0xFFFF;
                    if (as != Heic.UNINIT_SAMPLE) av = (byte) (as >>> yShift);
                }
                yccStore(dst, rowOff, isBgr, hasA, rgb[0], rgb[1], rgb[2], av);
                rowOff += bpp;
            }
        }
    }
}
