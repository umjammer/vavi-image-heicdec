/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec;

import java.util.Arrays;

/**
 * HeicContext.
 * <p>
 * Port of core.c (context, limits, diagnostics, frame allocation).
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-19 nsano initial version <br>
 */
public class HeicContext implements AutoCloseable {

    public Heic.ErrorCallback error;
    public final Heic.Limits limits = new Heic.Limits();
    public long liveBytes;

    /**
     * maximum number of threads used to decode an image (grid tiles, AV1 tiles and filters, color conversion), 1: no additional threads.
     * The default can be changed by the system property "vavi.image.heicdec.threads".
     */
    public int maxThreads = Math.max(1, Integer.getInteger("vavi.image.heicdec.threads",
            Runtime.getRuntime().availableProcessors()));

    /** the context which accounts the memory for this context, null: this context itself */
    private final HeicContext parent;

    public Object dav1dCtx;
    public Object hevcParamCache;
    public Object hevcPictureCache;

    public short[] saoOrigY;
    public short[] saoOrigCb;
    public short[] saoOrigCr;

    public HeicContext() {
        this(null);
    }

    public HeicContext(Heic.ErrorCallback error) {
        this(error, null);
    }

    private HeicContext(Heic.ErrorCallback error, HeicContext parent) {
        this.error = error;
        this.parent = parent;
    }

    /**
     * Creates a context for a worker thread, that has own decoder states,
     * but shares the limits and the memory accounting with the parent.
     */
    static HeicContext forWorker(HeicContext parent) {
        HeicContext ctx = new HeicContext(null, parent);
        ctx.maxThreads = 1;
        ctx.limits.maxWidth = parent.limits.maxWidth;
        ctx.limits.maxHeight = parent.limits.maxHeight;
        ctx.limits.maxPixels = parent.limits.maxPixels;
        ctx.limits.maxMemoryBytes = parent.limits.maxMemoryBytes;
        return ctx;
    }

    public void setLimits(Heic.Limits l) {
        if (l == null) return;
        if (l.maxWidth > 0) limits.maxWidth = l.maxWidth;
        if (l.maxHeight > 0) limits.maxHeight = l.maxHeight;
        if (l.maxPixels > 0) limits.maxPixels = l.maxPixels;
        if (l.maxMemoryBytes > 0) limits.maxMemoryBytes = l.maxMemoryBytes;
    }

    public synchronized boolean memoryWouldExceed(long bytes) {
        if (parent != null) return parent.memoryWouldExceed(bytes);
        long cap = limits.maxMemoryBytes;
        if (cap == 0) return false;
        if (bytes < 0 || bytes > cap) return true;
        if (liveBytes > cap - bytes) return true;
        return false;
    }

    public boolean trackAlloc(long bytes) {
        long live = reserve(bytes);
        if (live >= 0) {
            error(Heic.Severity.ERROR, "memory limit exceeded (need %d, live %d, cap %d)",
                    bytes, live, limits.maxMemoryBytes);
            return false;
        }
        return true;
    }

    /** @return -1: reserved, otherwise the current live bytes */
    private synchronized long reserve(long bytes) {
        if (parent != null) return parent.reserve(bytes);
        if (memoryWouldExceed(bytes)) return liveBytes;
        liveBytes += bytes;
        return -1;
    }

    public synchronized void trackFree(long bytes) {
        if (parent != null) {
            parent.trackFree(bytes);
            return;
        }
        if (liveBytes >= bytes) {
            liveBytes -= bytes;
        } else {
            liveBytes = 0;
        }
    }

    public void error(Heic.Severity sev, String fmt, Object... args) {
        if (error == null || fmt == null) return;
        String msg = args.length == 0 ? fmt : String.format(fmt, args);
        error.onError(sev, msg);
    }

    private static void frameChromaDims(int w, int h, int chromaFormat, int[] out) {
        switch (chromaFormat) {
        case 0 -> { out[0] = 0; out[1] = 0; }
        case 1 -> { out[0] = (w + 1) / 2; out[1] = (h + 1) / 2; }
        case 2 -> { out[0] = (w + 1) / 2; out[1] = h; }
        case 3 -> { out[0] = w; out[1] = h; }
        default -> { out[0] = -1; out[1] = -1; }
        }
    }

    public void frameFree(Heic.Frame f) {
        if (f == null) return;
        if (f.y != null) trackFree((long) f.y.length * 2);
        if (f.cb != null) trackFree((long) f.cb.length * 2);
        if (f.cr != null) trackFree((long) f.cr.length * 2);
        if (f.a != null) trackFree((long) f.a.length * 2);
        f.reset();
    }

    public int frameAlloc(Heic.Frame f, int w, int h, int bitDepth, int chromaFormat) {
        if (f == null || w <= 0 || h <= 0) return -1;
        if (w > limits.maxWidth || h > limits.maxHeight) return -1;
        if ((long) w * (long) h > limits.maxPixels) return -1;

        int[] cdims = new int[2];
        frameChromaDims(w, h, chromaFormat, cdims);
        int cw = cdims[0], ch = cdims[1];
        if (cw < 0) return -1;

        f.reset();
        f.width = w;
        f.height = h;
        f.bitDepth = bitDepth;
        f.chromaBitDepth = chromaFormat != 0 ? bitDepth : 0;
        f.chromaFormat = chromaFormat;
        f.yStride = w;
        f.cWidth = cw;
        f.cHeight = ch;
        f.cStride = Math.max(cw, 0);

        long yCount = (long) w * h;
        if (yCount > Integer.MAX_VALUE || !trackAlloc(yCount * 2)) return -1;
        f.y = new short[(int) yCount];
        Arrays.fill(f.y, (short) -1); // 0xFFFF UNINIT

        if (cw > 0 && ch > 0) {
            long cCount = (long) cw * ch;
            if (cCount > Integer.MAX_VALUE || !trackAlloc(cCount * 4)) {
                frameFree(f);
                return -1;
            }
            f.cb = new short[(int) cCount];
            f.cr = new short[(int) cCount];
            Arrays.fill(f.cb, (short) -1);
            Arrays.fill(f.cr, (short) -1);
        }
        return 0;
    }

    public int framePrepare(Heic.Frame f, int w, int h, int bitDepth, int chromaFormat) {
        if (f == null || w <= 0 || h <= 0) return -1;
        if (w > limits.maxWidth || h > limits.maxHeight) return -1;
        if ((long) w * (long) h > limits.maxPixels) return -1;
        int[] cdims = new int[2];
        frameChromaDims(w, h, chromaFormat, cdims);
        int cw = cdims[0], ch = cdims[1];
        if (cw < 0) return -1;

        if (f.y != null && f.width == w && f.height == h && f.bitDepth == bitDepth
                && f.chromaFormat == chromaFormat && f.yStride == w
                && f.cWidth == cw && f.cHeight == ch
                && (cw == 0 || (f.cb != null && f.cr != null && f.cStride == cw))) {
            if (f.a != null) trackFree((long) f.a.length * 2);
            f.a = null;
            f.motion = null;
            f.motionPredMode = null;
            f.motionN = 0;
            f.motionStride = 0;
            f.motionMinPu = 0;
            f.aStride = 0;
            f.cropLeft = f.cropRight = f.cropTop = f.cropBottom = 0;
            f.poc = 0;
            f.pocValid = false;
            f.nalUnitType = 0;
            f.temporalId = 0;
            f.dpbMark = 0;
            f.picOutputFlag = 1;
            f.noOutputOfPriorPicsFlag = 0;
            f.noRaslOutputFlag = 0;
            f.chromaBitDepth = chromaFormat != 0 ? bitDepth : 0;
            Arrays.fill(f.y, (short) -1);
            if (cw > 0) {
                Arrays.fill(f.cb, (short) -1);
                Arrays.fill(f.cr, (short) -1);
            }
            return 0;
        }

        frameFree(f);
        return frameAlloc(f, w, h, bitDepth, chromaFormat);
    }

    @Override
    public void close() {
        dav1dCtx = null;
        hevcParamCache = null;
        hevcPictureCache = null;
        saoOrigY = null;
        saoOrigCb = null;
        saoOrigCr = null;
        liveBytes = 0;
    }
}
