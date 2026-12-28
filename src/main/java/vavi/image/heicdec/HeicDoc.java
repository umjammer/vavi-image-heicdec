package vavi.image.heicdec;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * document.c + decode.c -- heic_doc open, probe, metadata, and primary/sequence decode orchestration.
 */
public final class HeicDoc {

    public HeicContext ctx;
    public byte[] data;
    public int len;
    public HeifContainer container = new HeifContainer();
    public Heic.Kind kind = Heic.Kind.UNKNOWN;

    private static final int HEIC_RESOLVE_MAX_DEPTH = 8;

    private static Heic.Kind brandKind(HeifContainer c) {
        if (c.isSequence) return Heic.Kind.SEQUENCE;
        int[] brands = new int[16];
        int n = 0;
        brands[n++] = c.brand;
        for (int i = 0; i < c.nCompatibleBrands && n < 16; i++)
            brands[n++] = c.compatibleBrands[i];
        for (int i = 0; i < n; i++) {
            if (brands[i] == Heic.fcc('a', 'v', 'i', 'f') || brands[i] == Heic.fcc('a', 'v', 'i', 's'))
                return Heic.Kind.AVIF;
        }
        for (int i = 0; i < n; i++) {
            if (brands[i] == Heic.fcc('h', 'e', 'i', 'c') ||
                brands[i] == Heic.fcc('h', 'e', 'i', 'x') ||
                brands[i] == Heic.fcc('h', 'e', 'v', 'c') ||
                brands[i] == Heic.fcc('h', 'e', 'v', 'x'))
                return Heic.Kind.HEIC;
        }
        for (int i = 0; i < n; i++) {
            if (brands[i] == Heic.fcc('m', 's', 'f', '1'))
                return Heic.Kind.SEQUENCE;
        }
        return Heic.Kind.HEIF;
    }

    public static HeicDoc open(HeicContext ctx, byte[] data) {
        return open(ctx, data, data != null ? data.length : 0);
    }

    public static HeicDoc open(HeicContext ctx, byte[] data, int len) {
        Heic.init();
        if (ctx == null || data == null || len <= 0 || len > data.length) return null;
        HeicDoc doc = new HeicDoc();
        doc.ctx = ctx;
        doc.data = data;
        doc.len = len;
        if (HeifContainer.parse(ctx, data, len, doc.container, null) != 0) {
            return null;
        }
        doc.kind = brandKind(doc.container);
        return doc;
    }

    public void close() {
        // Managed by GC
    }

    public Heic.Kind kind() {
        return kind;
    }

    public int sequenceInfo(Heic.SequenceInfo info) {
        Heic.Sequence seq = container.sequence;
        if (info == null || seq == null) return -1;
        info.frameCount = seq.frameCount;
        info.timescale = seq.timescale;
        info.duration = seq.duration;
        info.repetitionCount = seq.repetitionCount;
        return 0;
    }

    public int sequenceFrameInfo(int frameIndex, Heic.SequenceFrameInfo info) {
        Heic.Sequence seq = container.sequence;
        if (info == null || seq == null || frameIndex < 0 || frameIndex >= seq.frameCount)
            return -1;
        int sample = seq.frameSamples[frameIndex];
        if (sample < 0 || sample >= seq.sampleCount) return -1;
        info.presentationTime = seq.frameTimes[frameIndex];
        info.duration = seq.frameDurations[frameIndex];
        info.isSync = seq.samples[sample].isSync;
        return 0;
    }

    private int primaryItem(Heic.Item item) {
        return container.getItem(container.primaryItemId, item);
    }

    private static void applyTransformDims(int[] w, int[] h, Heic.Item item) {
        for (int i = 0; i < item.nTransforms; i++) {
            Heic.Xform t = item.transforms[i];
            if (t.kind == Heic.XformKind.IROT &&
                (t.irot.angle == 90 || t.irot.angle == 270)) {
                int tmp = w[0];
                w[0] = h[0];
                h[0] = tmp;
            } else if (t.kind == Heic.XformKind.CLAP && t.clap.widthD != 0 && t.clap.heightD != 0) {
                int cw = t.clap.widthN / t.clap.widthD;
                int ch = t.clap.heightN / t.clap.heightD;
                if (cw > 0 && ch > 0) {
                    w[0] = cw;
                    h[0] = ch;
                }
            }
        }
    }

    private static boolean resolveSeen(int[] seen, int nSeen, int id) {
        for (int i = 0; i < nSeen; i++)
            if (seen[i] == id) return true;
        return false;
    }

    private int resolveDimsR(Heic.Item item, int[] w, int[] h, int[] seen, int nSeen) {
        if (item.hasDims) {
            w[0] = item.width;
            h[0] = item.height;
            applyTransformDims(w, h, item);
            return 0;
        }
        if (nSeen >= HEIC_RESOLVE_MAX_DEPTH || resolveSeen(seen, nSeen, item.id))
            return -1;
        if (item.itemType == Heic.TYPE_IDEN || item.itemType == Heic.TYPE_TMAP ||
            item.itemType == Heic.TYPE_GRID) {
            int[] refs = new int[4];
            int n = container.findRefs(item.id, Heic.REF_DIMG, refs, 4);
            Heic.Item child = new Heic.Item();
            if (n >= 1 && container.getItem(refs[0], child) == 0) {
                seen[nSeen] = item.id;
                return resolveDimsR(child, w, h, seen, nSeen + 1);
            }
        }
        return -1;
    }

    private int resolveDims(Heic.Item item, int[] w, int[] h) {
        int[] seen = new int[HEIC_RESOLVE_MAX_DEPTH];
        return resolveDimsR(item, w, h, seen, 0);
    }

    private int resolveCodecItemR(Heic.Item item, Heic.Item out, int[] seen, int nSeen) {
        if (item.hvcc != null || item.av1c != null) {
            copyItem(item, out);
            return 0;
        }
        if (nSeen >= HEIC_RESOLVE_MAX_DEPTH || resolveSeen(seen, nSeen, item.id))
            return -1;
        if (item.itemType != Heic.TYPE_GRID && item.itemType != Heic.TYPE_IDEN &&
            item.itemType != Heic.TYPE_TMAP)
            return -1;
        seen[nSeen] = item.id;
        int[] refs = new int[8];
        int n = container.findRefs(item.id, Heic.REF_DIMG, refs, 8);
        for (int i = 0; i < n; i++) {
            Heic.Item child = new Heic.Item();
            if (container.getItem(refs[i], child) != 0) continue;
            if (resolveCodecItemR(child, out, seen, nSeen + 1) == 0) return 0;
        }
        return -1;
    }

    private static void copyItem(Heic.Item src, Heic.Item dst) {
        dst.id = src.id;
        dst.itemType = src.itemType;
        dst.name = src.name;
        dst.contentType = src.contentType;
        dst.width = src.width;
        dst.height = src.height;
        dst.hasDims = src.hasDims;
        dst.hvcc = src.hvcc;
        dst.av1c = src.av1c;
        dst.colr = src.colr;
        dst.clap = src.clap;
        dst.irot = src.irot;
        dst.imir = src.imir;
        dst.nTransforms = src.nTransforms;
        for (int i = 0; i < src.nTransforms; i++) {
            dst.transforms[i].kind = src.transforms[i].kind;
            dst.transforms[i].clap = src.transforms[i].clap;
            dst.transforms[i].irot = src.transforms[i].irot;
            dst.transforms[i].imir = src.transforms[i].imir;
        }
        dst.auxc = src.auxc;
        dst.uncc = src.uncc;
        dst.cmpc = src.cmpc;
        dst.cmpd = src.cmpd;
        dst.icef = src.icef;
    }

    private int resolveCodecItem(Heic.Item item, Heic.Item out) {
        int[] seen = new int[HEIC_RESOLVE_MAX_DEPTH];
        return resolveCodecItemR(item, out, seen, 0);
    }

    private static int bitDepthFromItem(Heic.Item item) {
        if (item.hvcc != null) return 8 + item.hvcc.bitDepthLumaMinus8;
        if (item.av1c != null) {
            if (!item.av1c.highBitdepth) return 8;
            return item.av1c.twelveBit ? 12 : 10;
        }
        return 8;
    }

    public int info(Heic.ImageInfo info) {
        if (info == null) return -1;
        info.width = 0;
        info.height = 0;
        info.bitDepth = 0;
        info.hasAlpha = false;
        info.hasExif = false;
        info.hasXmp = false;
        info.hasThumbnail = false;
        info.hasGainMap = false;
        info.colorPrimaries = 0;
        info.transferCharacteristics = 0;
        info.matrixCoefficients = 0;
        info.fullRange = -1;

        Heic.Item item = new Heic.Item();
        Heic.Item codec = new Heic.Item();
        if (primaryItem(item) != 0) return -1;
        int[] w = new int[1], h = new int[1];
        if (resolveDims(item, w, h) != 0) return -1;
        info.width = w[0];
        info.height = h[0];

        if (item.hvcc != null || item.av1c != null) {
            info.bitDepth = bitDepthFromItem(item);
        } else if (resolveCodecItem(item, codec) == 0) {
            info.bitDepth = bitDepthFromItem(codec);
        } else {
            info.bitDepth = 8;
        }

        if (item.colr != null && item.colr.kind == Heic.ColrKind.NCLX) {
            info.colorPrimaries = item.colr.colorPrimaries;
            info.transferCharacteristics = item.colr.transferCharacteristics;
            info.matrixCoefficients = item.colr.matrixCoefficients;
            info.fullRange = item.colr.fullRange ? 1 : 0;
        } else if (resolveCodecItem(item, codec) == 0 && codec.colr != null &&
                   codec.colr.kind == Heic.ColrKind.NCLX) {
            info.colorPrimaries = codec.colr.colorPrimaries;
            info.transferCharacteristics = codec.colr.transferCharacteristics;
            info.matrixCoefficients = codec.colr.matrixCoefficients;
            info.fullRange = codec.colr.fullRange ? 1 : 0;
        }

        for (int i = 0; i < container.nItemInfos; i++) {
            int t = container.itemInfos[i].itemType;
            if (t == Heic.TYPE_EXIF) info.hasExif = true;
            if (t == Heic.TYPE_MIME) {
                String ct = container.itemInfos[i].contentType;
                if (ct != null && (ct.contains("xmp") || ct.contains("rdf+xml")))
                    info.hasXmp = true;
            }
        }

        int[] thumbs = new int[4];
        if (container.findThumbs(item.id, thumbs, 4) > 0)
            info.hasThumbnail = true;

        int[] aux = new int[4];
        if (container.findAux(item.id, "urn:mpeg:mpegB:cicp:systems:auxiliary:alpha", aux, 4) > 0 ||
            container.findAux(item.id, "urn:mpeg:hevc:2015:auxid:1", aux, 4) > 0 ||
            (container.sequence != null && container.sequence.alpha != null))
            info.hasAlpha = true;

        if (container.findAux(item.id, "urn:com:apple:photo:2020:aux:hdrgainmap", aux, 4) > 0)
            info.hasGainMap = true;

        return 0;
    }

    public Heic.ImageInfo info() {
        Heic.ImageInfo info = new Heic.ImageInfo();
        return info(info) == 0 ? info : null;
    }

    public int outputSize(Heic.Format format) {
        Heic.ImageInfo info = new Heic.ImageInfo();
        if (info(info) != 0) return 0;
        int bpp = format.bpp;
        return info.width * info.height * bpp;
    }

    public byte[] exif() {
        HeifContainer.ItemDataSlice slice = new HeifContainer.ItemDataSlice();
        for (int i = 0; i < container.nItemInfos; i++) {
            Heic.ItemInfo info = container.itemInfos[i];
            if (info.itemType != Heic.TYPE_EXIF) continue;
            if (container.itemData(info.itemId, slice) != 0) continue;
            if (slice.len <= 4) continue;
            int tiffOff = Heic.rb32(slice.data, slice.offset);
            int tiffStart = 4 + tiffOff;
            if (tiffStart < 0 || tiffStart >= slice.len) continue;
            return Arrays.copyOfRange(slice.data, slice.offset + tiffStart, slice.offset + slice.len);
        }
        return null;
    }

    public byte[] xmp() {
        HeifContainer.ItemDataSlice slice = new HeifContainer.ItemDataSlice();
        for (int i = 0; i < container.nItemInfos; i++) {
            Heic.ItemInfo info = container.itemInfos[i];
            if (info.itemType != Heic.TYPE_MIME) continue;
            if (info.contentType == null) continue;
            if (!info.contentType.contains("xmp") && !info.contentType.contains("rdf+xml"))
                continue;
            if (container.itemData(info.itemId, slice) != 0) continue;
            return Arrays.copyOfRange(slice.data, slice.offset, slice.offset + slice.len);
        }
        return null;
    }

    public byte[] icc() {
        Heic.Item item = new Heic.Item();
        if (primaryItem(item) != 0) return null;
        if (item.colr == null || item.colr.kind != Heic.ColrKind.ICC || item.colr.icc == null) {
            for (int i = 0; i < container.nPropertyAssociations; i++) {
                Heic.Ipma a = container.propertyAssociations[i];
                if (a.itemId != item.id) continue;
                for (int j = 0; j < a.nProps; j++) {
                    int pi = a.propIndices[j];
                    if (pi <= 0 || pi > container.nProperties) continue;
                    Heic.Property p = container.properties[pi - 1];
                    if (p.kind == Heic.PropKind.COLR && p.colr.kind == Heic.ColrKind.ICC && p.colr.icc != null) {
                        item.colr = p.colr;
                        break;
                    }
                }
                if (item.colr != null && item.colr.kind == Heic.ColrKind.ICC) break;
            }
        }
        if (item.colr == null || item.colr.kind != Heic.ColrKind.ICC || item.colr.icc == null)
            return null;
        return Arrays.copyOf(item.colr.icc, item.colr.icc.length);
    }

    /* ---- Decode orchestration (decode.c) ---- */

    private int decodeHevcReference(Heic.Item item, Heic.Frame frame, Heic.Abort ab, int depth) {
        if (depth > 4 || item.hvcc == null) {
            ctx.error(Heic.Severity.ERROR, "invalid HEVC predictive reference chain");
            return -1;
        }
        HeifContainer.ItemDataSlice slice = new HeifContainer.ItemDataSlice();
        if (container.itemData(item.id, slice) != 0) return -1;
        int[] predIds = new int[Heic.MAX_REF_PICS + 1];
        int nPred = container.findRefs(item.id, Heic.REF_PRED, predIds, Heic.MAX_REF_PICS + 1);
        if (nPred > 0) {
            if (nPred > Heic.MAX_REF_PICS) return -1;
            Heic.Frame[] refs = new Heic.Frame[nPred];
            for (int i = 0; i < nPred; i++) {
                refs[i] = new Heic.Frame();
                Heic.Item parent = new Heic.Item();
                if (container.getItem(predIds[i], parent) != 0
                    || decodeHevcReference(parent, refs[i], ab, depth + 1) != 0) {
                    return -1;
                }
            }
            return HevcDecode.decodeRefs(ctx, item.hvcc, slice.data, slice.offset, slice.len,
                                         refs, nPred, frame, ab);
        } else {
            return HevcDecode.decode(ctx, item.hvcc, slice.data, slice.offset, slice.len, frame, ab);
        }
    }

    private static int frameCroppedW(Heic.Frame f) {
        return f.width - f.cropLeft - f.cropRight;
    }

    private static int frameCroppedH(Heic.Frame f) {
        return f.height - f.cropTop - f.cropBottom;
    }

    private static int roundI32(double v) {
        if (v >= 0.0) return (int) (v + 0.5);
        return (int) (v - 0.5);
    }

    private static void frameApplyClap(Heic.Frame f, Heic.Clap clap) {
        if (f == null || clap == null || clap.widthD == 0 || clap.heightD == 0) return;
        int confW = frameCroppedW(f);
        int confH = frameCroppedH(f);
        if (confW <= 0 || confH <= 0) return;

        int cleanW = clap.widthN / clap.widthD;
        int cleanH = clap.heightN / clap.heightD;
        if (cleanW <= 0 || cleanH <= 0) return;
        if (cleanW >= confW && cleanH >= confH) return;
        if (cleanW > confW) cleanW = confW;
        if (cleanH > confH) cleanH = confH;

        double horizOff = clap.horizOffD > 0 ? (double) clap.horizOffN / (double) clap.horizOffD : 0.0;
        double vertOff = clap.vertOffD > 0 ? (double) clap.vertOffN / (double) clap.vertOffD : 0.0;

        int maxExtraH = confW - cleanW;
        int maxExtraV = confH - cleanH;
        int el = roundI32(((double) confW - (double) cleanW) / 2.0 + horizOff);
        int et = roundI32(((double) confH - (double) cleanH) / 2.0 + vertOff);
        if (el < 0) el = 0;
        if (et < 0) et = 0;
        int extraLeft = Math.min(el, maxExtraH);
        int extraTop = Math.min(et, maxExtraV);
        int extraRight = maxExtraH - extraLeft;
        int extraBottom = maxExtraV - extraTop;

        f.cropLeft += extraLeft;
        f.cropRight += extraRight;
        f.cropTop += extraTop;
        f.cropBottom += extraBottom;
    }

    private static int frameMaterializeCrop(HeicContext ctx, Heic.Frame f) {
        if (f == null || (f.cropLeft == 0 && f.cropRight == 0 && f.cropTop == 0 && f.cropBottom == 0))
            return 0;
        if (f.a != null) return 0;

        int w = frameCroppedW(f);
        int h = frameCroppedH(f);
        if (w <= 0 || h <= 0) return 0;
        int subW = 1, subH = 1;
        if (f.chromaFormat == 1) {
            subW = 2;
            subH = 2;
        } else if (f.chromaFormat == 2) {
            subW = 2;
        }
        if ((f.cropLeft % subW) != 0 || (f.cropTop % subH) != 0)
            return 0;

        Heic.Frame g = new Heic.Frame();
        if (ctx.frameAlloc(g, w, h, f.bitDepth, f.chromaFormat) != 0)
            return -1;
        g.chromaBitDepth = f.chromaBitDepth;
        g.fullRange = f.fullRange;
        g.matrixCoeffs = f.matrixCoeffs;
        g.colorPrimaries = f.colorPrimaries;
        g.transferCharacteristics = f.transferCharacteristics;

        for (int y = 0; y < h; y++) {
            int srcOff = (f.cropTop + y) * f.yStride + f.cropLeft;
            System.arraycopy(f.y, srcOff, g.y, y * g.yStride, w);
        }
        if (f.cb != null && f.cr != null && g.cWidth > 0) {
            int srcX = f.cropLeft / subW;
            int srcY = f.cropTop / subH;
            for (int y = 0; y < g.cHeight; y++) {
                int si = (srcY + y) * f.cStride + srcX;
                int di = y * g.cStride;
                System.arraycopy(f.cb, si, g.cb, di, g.cWidth);
                System.arraycopy(f.cr, si, g.cr, di, g.cWidth);
            }
        }
        ctx.frameFree(f);
        f.copyFrom(g);
        return 0;
    }

    private static int frameMirrorLr(Heic.Frame f) {
        int w = f.width, h = f.height;
        for (int y = 0; y < h; y++) {
            int rowOff = y * f.yStride;
            for (int x = 0; x < w / 2; x++) {
                short t = f.y[rowOff + x];
                f.y[rowOff + x] = f.y[rowOff + w - 1 - x];
                f.y[rowOff + w - 1 - x] = t;
            }
        }
        if (f.cb != null && f.cr != null && f.cWidth > 0) {
            int cw = f.cWidth, ch = f.cHeight;
            for (int y = 0; y < ch; y++) {
                int rowOff = y * f.cStride;
                for (int x = 0; x < cw / 2; x++) {
                    short t = f.cb[rowOff + x];
                    f.cb[rowOff + x] = f.cb[rowOff + cw - 1 - x];
                    f.cb[rowOff + cw - 1 - x] = t;
                    t = f.cr[rowOff + x];
                    f.cr[rowOff + x] = f.cr[rowOff + cw - 1 - x];
                    f.cr[rowOff + cw - 1 - x] = t;
                }
            }
        }
        int tmp = f.cropLeft;
        f.cropLeft = f.cropRight;
        f.cropRight = tmp;
        return 0;
    }

    private static int frameMirrorTb(Heic.Frame f) {
        int w = f.width, h = f.height;
        for (int y = 0; y < h / 2; y++) {
            int aOff = y * f.yStride;
            int bOff = (h - 1 - y) * f.yStride;
            for (int x = 0; x < w; x++) {
                short t = f.y[aOff + x];
                f.y[aOff + x] = f.y[bOff + x];
                f.y[bOff + x] = t;
            }
        }
        if (f.cb != null && f.cr != null && f.cHeight > 0) {
            int cw = f.cWidth, ch = f.cHeight;
            for (int y = 0; y < ch / 2; y++) {
                int aOff = y * f.cStride;
                int bOff = (ch - 1 - y) * f.cStride;
                for (int x = 0; x < cw; x++) {
                    short t = f.cb[aOff + x];
                    f.cb[aOff + x] = f.cb[bOff + x];
                    f.cb[bOff + x] = t;
                    t = f.cr[aOff + x];
                    f.cr[aOff + x] = f.cr[bOff + x];
                    f.cr[bOff + x] = t;
                }
            }
        }
        int tmp = f.cropTop;
        f.cropTop = f.cropBottom;
        f.cropBottom = tmp;
        return 0;
    }

    private static int frameRotate90Cw(HeicContext ctx, Heic.Frame f) {
        int ow = f.width, oh = f.height;
        int nw = oh, nh = ow;
        Heic.Frame g = new Heic.Frame();
        if (ctx.frameAlloc(g, nw, nh, f.bitDepth, f.chromaFormat) != 0)
            return -1;
        g.chromaBitDepth = f.chromaBitDepth;
        g.fullRange = f.fullRange;
        g.matrixCoeffs = f.matrixCoeffs;
        g.colorPrimaries = f.colorPrimaries;
        g.transferCharacteristics = f.transferCharacteristics;
        for (int dy = 0; dy < nh; dy++) {
            for (int dx = 0; dx < nw; dx++) {
                int sx = dy, sy = oh - 1 - dx;
                g.y[dy * g.yStride + dx] = f.y[sy * f.yStride + sx];
            }
        }
        if (f.cb != null && f.cr != null && f.cWidth > 0) {
            int ocw = f.cWidth, och = f.cHeight;
            int ncw = och, nch = ocw;
            for (int dy = 0; dy < nch; dy++) {
                for (int dx = 0; dx < ncw; dx++) {
                    int sx = dy, sy = och - 1 - dx;
                    int si = sy * f.cStride + sx;
                    int di = dy * g.cStride + dx;
                    g.cb[di] = f.cb[si];
                    g.cr[di] = f.cr[si];
                }
            }
        }
        g.cropLeft = f.cropBottom;
        g.cropRight = f.cropTop;
        g.cropTop = f.cropLeft;
        g.cropBottom = f.cropRight;
        ctx.frameFree(f);
        f.copyFrom(g);
        return 0;
    }

    private static int frameRotate180(Heic.Frame f) {
        if (frameMirrorLr(f) != 0) return -1;
        return frameMirrorTb(f);
    }

    private static int frameRotate270Cw(HeicContext ctx, Heic.Frame f) {
        int ow = f.width, oh = f.height;
        int nw = oh, nh = ow;
        Heic.Frame g = new Heic.Frame();
        if (ctx.frameAlloc(g, nw, nh, f.bitDepth, f.chromaFormat) != 0)
            return -1;
        g.chromaBitDepth = f.chromaBitDepth;
        g.fullRange = f.fullRange;
        g.matrixCoeffs = f.matrixCoeffs;
        g.colorPrimaries = f.colorPrimaries;
        g.transferCharacteristics = f.transferCharacteristics;
        for (int dy = 0; dy < nh; dy++) {
            for (int dx = 0; dx < nw; dx++) {
                int sx = ow - 1 - dy, sy = dx;
                g.y[dy * g.yStride + dx] = f.y[sy * f.yStride + sx];
            }
        }
        if (f.cb != null && f.cr != null && f.cWidth > 0) {
            int ocw = f.cWidth, och = f.cHeight;
            int ncw = och, nch = ocw;
            for (int dy = 0; dy < nch; dy++) {
                for (int dx = 0; dx < ncw; dx++) {
                    int sx = ocw - 1 - dy, sy = dx;
                    int si = sy * f.cStride + sx;
                    int di = dy * g.cStride + dx;
                    g.cb[di] = f.cb[si];
                    g.cr[di] = f.cr[si];
                }
            }
        }
        g.cropLeft = f.cropTop;
        g.cropRight = f.cropBottom;
        g.cropTop = f.cropRight;
        g.cropBottom = f.cropLeft;
        ctx.frameFree(f);
        f.copyFrom(g);
        return 0;
    }

    private static int applyTransforms(HeicContext ctx, Heic.Frame f, Heic.Item item) {
        for (int i = 0; i < item.nTransforms; i++) {
            Heic.Xform t = item.transforms[i];
            if (t.kind == Heic.XformKind.IMIR) {
                if (t.imir.axis == 0) {
                    if (frameMirrorTb(f) != 0) return -1;
                } else {
                    if (frameMirrorLr(f) != 0) return -1;
                }
            } else if (t.kind == Heic.XformKind.IROT) {
                if (t.irot.angle != 0 && frameMaterializeCrop(ctx, f) != 0)
                    return -1;
                switch (t.irot.angle) {
                case 90:
                    if (frameRotate90Cw(ctx, f) != 0) return -1;
                    break;
                case 180:
                    if (frameRotate180(f) != 0) return -1;
                    break;
                case 270:
                    if (frameRotate270Cw(ctx, f) != 0) return -1;
                    break;
                default:
                    break;
                }
            } else if (t.kind == Heic.XformKind.CLAP) {
                frameApplyClap(f, t.clap);
            }
        }
        return 0;
    }

    private static void blitTile(Heic.Frame out, Heic.Frame tile, int tileIdx,
                                 int cols, int tileW, int tileH,
                                 int outW, int outH) {
        int tileRow = tileIdx / cols;
        int tileCol = tileIdx % cols;
        int dstX = tileCol * tileW;
        int dstY = tileRow * tileH;
        int srcX0 = tile.cropLeft;
        int srcY0 = tile.cropTop;
        int tw = frameCroppedW(tile);
        int th = frameCroppedH(tile);

        if (dstX >= outW || dstY >= outH) return;
        int copyW = Math.min(tw, outW - dstX);
        int copyH = Math.min(th, outH - dstY);

        for (int row = 0; row < copyH; row++) {
            int srcOff = (srcY0 + row) * tile.yStride + srcX0;
            int dstOff = (dstY + row) * out.yStride + dstX;
            System.arraycopy(tile.y, srcOff, out.y, dstOff, copyW);
        }

        if (out.chromaFormat > 0 && tile.cb != null && tile.cr != null && out.cb != null && out.cr != null) {
            int subX = 2, subY = 2;
            if (out.chromaFormat == 2) {
                subX = 2;
                subY = 1;
            } else if (out.chromaFormat == 3) {
                subX = 1;
                subY = 1;
            }
            int cCopyW = (copyW + subX - 1) / subX;
            int cCopyH = (copyH + subY - 1) / subY;
            int cDstX = dstX / subX;
            int cDstY = dstY / subY;
            int cSrcX = srcX0 / subX;
            int cSrcY = srcY0 / subY;
            if (cDstX + cCopyW > out.cWidth) cCopyW = out.cWidth - cDstX;
            if (cSrcX + cCopyW > tile.cWidth) cCopyW = tile.cWidth - cSrcX;
            for (int row = 0; row < cCopyH; row++) {
                if (cDstY + row >= out.cHeight) break;
                if (cSrcY + row >= tile.cHeight) break;
                int sOff = (cSrcY + row) * tile.cStride + cSrcX;
                int dOff = (cDstY + row) * out.cStride + cDstX;
                System.arraycopy(tile.cb, sOff, out.cb, dOff, cCopyW);
                System.arraycopy(tile.cr, sOff, out.cr, dOff, cCopyW);
            }
        }
    }

    private static void copyColorInfo(Heic.Frame out, Heic.Frame tile) {
        out.fullRange = tile.fullRange;
        out.matrixCoeffs = tile.matrixCoeffs;
        out.colorPrimaries = tile.colorPrimaries;
        out.transferCharacteristics = tile.transferCharacteristics;
    }

    private record Message(Heic.Severity severity, String text) {}

    /** A decoded grid tile with the messages reported while decoding. */
    private record GridTile(Heic.Frame frame, List<Message> messages) {}

    /**
     * Decodes a grid tile on a worker thread.
     * @param workers idle workers, each of them has own decoder states
     * @param stop true: the result is not needed any more
     * @return null when failed
     */
    private GridTile decodeGridTile(int tileId, Queue<HeicDoc> workers, AtomicBoolean stop, Heic.Abort ab, int depth) {
        if (stop.get()) return null;
        HeicDoc worker = workers.poll();
        if (worker == null) {
            worker = new HeicDoc();
            worker.ctx = HeicContext.forWorker(ctx);
            worker.data = data;
            worker.len = len;
            worker.container = container; // read only while decoding
            worker.kind = kind;
        }
        List<Message> messages = new ArrayList<>();
        worker.ctx.error = (severity, text) -> messages.add(new Message(severity, text));
        Heic.Frame frame = new Heic.Frame();
        try {
            Heic.Item item = new Heic.Item();
            if (container.getItem(tileId, item) == 0 &&
                worker.decodeItem(item, frame, ab, depth + 1) == 0) {
                workers.add(worker);
                return new GridTile(frame, messages);
            }
        } catch (RuntimeException | OutOfMemoryError e) {
            // the caller decodes this tile again, and gets the same one if it is reproducible
        }
        ctx.frameFree(frame);
        return null; // don't reuse the worker, its states may be broken
    }

    /**
     * Decodes grid tiles using the common pool. Tiles are always merged in order by the caller's thread,
     * so the result is the same as decoding one by one.
     * @return number of tiles merged into out. when it's less than nTiles, the tile at the index
     *         couldn't be decoded, the caller should go on from there without threads,
     *         that reports the error (or succeeds, if there was just not enough memory for threads).
     */
    private int decodeGridParallel(int[] tileIds, int nTiles, Heic.Frame out, Heic.Abort ab, int depth,
                                   int cols, int tileW, int tileH, int outW, int outH) {
        int window = Math.min(nTiles, Math.min(ctx.maxThreads, ForkJoinPool.commonPool().getParallelism() + 1));
        if (window <= 1) return 0;

        Queue<HeicDoc> workers = new ConcurrentLinkedQueue<>();
        Deque<ForkJoinTask<GridTile>> tasks = new ArrayDeque<>(window); // limits the frames alive
        AtomicBoolean stop = new AtomicBoolean();
        int next = 0;
        int done = 0;
        try {
            while (done < nTiles) {
                while (next < nTiles && tasks.size() < window) {
                    int tileId = tileIds[next++];
                    tasks.add(ForkJoinTask.adapt(() -> decodeGridTile(tileId, workers, stop, ab, depth)).fork());
                }
                GridTile tile = tasks.remove().join();
                if (tile == null) break;
                for (Message m : tile.messages) ctx.error(m.severity, "%s", m.text);
                if (done == 0) copyColorInfo(out, tile.frame);
                blitTile(out, tile.frame, done, cols, tileW, tileH, outW, outH);
                ctx.frameFree(tile.frame);
                done++;
            }
        } finally {
            // nothing may be left running when returning (don't use cancel(), that doesn't wait for running ones)
            stop.set(true);
            for (ForkJoinTask<GridTile> task : tasks) {
                task.quietlyJoin();
                if (task.isCompletedNormally() && task.getRawResult() != null)
                    ctx.frameFree(task.getRawResult().frame);
            }
        }
        return done;
    }

    private int decodeGrid(Heic.Item gridItem, Heic.Frame out, Heic.Abort ab, int depth) {
        HeifContainer.ItemDataSlice slice = new HeifContainer.ItemDataSlice();
        if (container.itemData(gridItem.id, slice) != 0) return -1;
        if (slice.len < 8) return -1;
        int flags = slice.data[slice.offset + 1] & 0xFF;
        int rows = (slice.data[slice.offset + 2] & 0xFF) + 1;
        int cols = (slice.data[slice.offset + 3] & 0xFF) + 1;
        int outW, outH;
        if ((flags & 1) != 0) {
            if (slice.len < 12) return -1;
            outW = Heic.rb32(slice.data, slice.offset + 4);
            outH = Heic.rb32(slice.data, slice.offset + 8);
        } else {
            outW = Heic.rb16(slice.data, slice.offset + 4);
            outH = Heic.rb16(slice.data, slice.offset + 6);
        }

        if (outW <= 0 || outH <= 0 || outW > ctx.limits.maxWidth || outH > ctx.limits.maxHeight)
            return -1;
        if ((long) outW * outH > ctx.limits.maxPixels) return -1;

        int expected = rows * cols;
        if (expected <= 0 || expected > 512) {
            ctx.error(Heic.Severity.ERROR, "grid tile count out of range");
            return -1;
        }
        int[] tileIds = new int[512];
        int nTiles = container.findRefs(gridItem.id, Heic.REF_DIMG, tileIds, expected);
        if (nTiles != expected) {
            ctx.error(Heic.Severity.ERROR, "grid tile count mismatch %d vs %d", nTiles, expected);
            return -1;
        }
        Heic.Item first = new Heic.Item();
        if (container.getItem(tileIds[0], first) != 0) return -1;
        if (!first.hasDims) return -1;
        int[] twArr = {first.width}, thArr = {first.height};
        applyTransformDims(twArr, thArr, first);
        int tileW = twArr[0];
        int tileH = thArr[0];

        int bitDepth, chromaBitDepth, chroma;
        if (first.hvcc != null) {
            bitDepth = 8 + first.hvcc.bitDepthLumaMinus8;
            chromaBitDepth = 8 + first.hvcc.bitDepthChromaMinus8;
            chroma = first.hvcc.chromaFormat;
        } else if (first.av1c != null) {
            bitDepth = first.av1c.highBitdepth ? (first.av1c.twelveBit ? 12 : 10) : 8;
            chromaBitDepth = bitDepth;
            chroma = first.av1c.monochrome
                ? 0
                : (first.av1c.chromaSubsamplingX
                    ? (first.av1c.chromaSubsamplingY ? 1 : 2)
                    : 3);
        } else {
            ctx.error(Heic.Severity.ERROR, "grid tiles missing codec config");
            return -1;
        }

        if (ctx.frameAlloc(out, outW, outH, bitDepth, chroma) != 0)
            return -1;
        out.chromaBitDepth = chroma != 0 ? chromaBitDepth : 0;

        Heic.Frame tileFrame = new Heic.Frame();
        int start = 0;
        if (ctx.maxThreads > 1 && nTiles > 1)
            start = decodeGridParallel(tileIds, nTiles, out, ab, depth, cols, tileW, tileH, outW, outH);
        for (int ti = start; ti < nTiles; ti++) {
            if (Heic.Abort.check(ab)) {
                ctx.frameFree(tileFrame);
                ctx.frameFree(out);
                return -1;
            }
            Heic.Item tileItem = new Heic.Item();
            if (container.getItem(tileIds[ti], tileItem) != 0) {
                ctx.frameFree(tileFrame);
                ctx.frameFree(out);
                return -1;
            }
            if (decodeItem(tileItem, tileFrame, ab, depth + 1) != 0) {
                ctx.frameFree(tileFrame);
                ctx.frameFree(out);
                ctx.error(Heic.Severity.ERROR, "grid tile %d decode failed", ti);
                return -1;
            }
            if (ti == 0) copyColorInfo(out, tileFrame);
            blitTile(out, tileFrame, ti, cols, tileW, tileH, outW, outH);
        }
        ctx.frameFree(tileFrame);
        out.cropLeft = out.cropRight = out.cropTop = out.cropBottom = 0;
        return 0;
    }

    private static void blitOverlay(Heic.Frame out, Heic.Frame tile, int offX, int offY) {
        int srcX = 0, srcY = 0;
        int dstX = offX, dstY = offY;
        int tw = frameCroppedW(tile);
        int th = frameCroppedH(tile);
        int tileSx = tile.cropLeft, tileSy = tile.cropTop;

        if (dstX < 0) {
            srcX = -dstX;
            dstX = 0;
        }
        if (dstY < 0) {
            srcY = -dstY;
            dstY = 0;
        }
        if (srcX >= tw || srcY >= th) return;
        if (dstX >= out.width || dstY >= out.height) return;

        int copyW = Math.min(tw - srcX, out.width - dstX);
        int copyH = Math.min(th - srcY, out.height - dstY);
        if (copyW <= 0 || copyH <= 0) return;

        for (int row = 0; row < copyH; row++) {
            int sOff = (tileSy + srcY + row) * tile.yStride + (tileSx + srcX);
            int dOff = (dstY + row) * out.yStride + dstX;
            System.arraycopy(tile.y, sOff, out.y, dOff, copyW);
        }
        if (out.cb != null && tile.cb != null && out.chromaFormat > 0) {
            int subX = 2, subY = 2;
            if (out.chromaFormat == 2) {
                subX = 2;
                subY = 1;
            } else if (out.chromaFormat == 3) {
                subX = 1;
                subY = 1;
            }
            int cSrcX = (tileSx + srcX) / subX;
            int cSrcY = (tileSy + srcY) / subY;
            int cDstX = dstX / subX;
            int cDstY = dstY / subY;
            int cW = (copyW + subX - 1) / subX;
            int cH = (copyH + subY - 1) / subY;
            for (int row = 0; row < cH; row++) {
                if (cDstY + row >= out.cHeight || cSrcY + row >= tile.cHeight) break;
                for (int col = 0; col < cW; col++) {
                    if (cDstX + col >= out.cWidth || cSrcX + col >= tile.cWidth) break;
                    int si = (cSrcY + row) * tile.cStride + (cSrcX + col);
                    int di = (cDstY + row) * out.cStride + (cDstX + col);
                    out.cb[di] = tile.cb[si];
                    out.cr[di] = tile.cr[si];
                }
            }
        }
    }

    private int decodeIovl(Heic.Item iovlItem, Heic.Frame out, Heic.Abort ab, int depth) {
        HeifContainer.ItemDataSlice slice = new HeifContainer.ItemDataSlice();
        if (container.itemData(iovlItem.id, slice) != 0) return -1;
        if (slice.len < 2 + 8 + 4) return -1;
        byte[] data = slice.data;
        int off = slice.offset;
        int len = slice.len;
        int version = data[off] & 0xFF;
        int flags = data[off + 1] & 0xFF;
        if (version != 0) {
            ctx.error(Heic.Severity.ERROR, "overlay version != 0");
            return -1;
        }
        boolean large = (flags & 1) != 0;
        int[] tileIds = new int[64];
        int nTiles = container.findRefs(iovlItem.id, Heic.REF_DIMG, tileIds, 64);
        if (nTiles < 1) return -1;
        int[] fill = new int[4];
        for (int i = 0; i < 4; i++) fill[i] = Heic.rb16(data, off + 2 + i * 2);
        int pos = 2 + 8;
        int canvasW, canvasH;
        if (large) {
            if (pos + 8 > len) return -1;
            canvasW = Heic.rb32(data, off + pos);
            canvasH = Heic.rb32(data, off + pos + 4);
            pos += 8;
        } else {
            if (pos + 4 > len) return -1;
            canvasW = Heic.rb16(data, off + pos);
            canvasH = Heic.rb16(data, off + pos + 2);
            pos += 4;
        }
        int[][] offsets = new int[64][2];
        for (int i = 0; i < nTiles; i++) {
            if (large) {
                if (pos + 8 > len) break;
                offsets[i][0] = Heic.rb32(data, off + pos);
                offsets[i][1] = Heic.rb32(data, off + pos + 4);
                pos += 8;
            } else {
                if (pos + 4 > len) break;
                offsets[i][0] = (short) Heic.rb16(data, off + pos);
                offsets[i][1] = (short) Heic.rb16(data, off + pos + 2);
                pos += 4;
            }
        }

        if (canvasW <= 0 || canvasH <= 0) {
            ctx.error(Heic.Severity.ERROR, "overlay canvas has zero size");
            return -1;
        }
        if (canvasW > ctx.limits.maxWidth || canvasH > ctx.limits.maxHeight ||
            (long) canvasW * canvasH > ctx.limits.maxPixels) {
            ctx.error(Heic.Severity.ERROR, "overlay canvas exceeds dimension/pixel limits");
            return -1;
        }

        Heic.Item first = new Heic.Item();
        if (container.getItem(tileIds[0], first) != 0) return -1;
        int bitDepth, chromaBitDepth, chroma;
        if (first.hvcc != null) {
            bitDepth = 8 + first.hvcc.bitDepthLumaMinus8;
            chromaBitDepth = 8 + first.hvcc.bitDepthChromaMinus8;
            chroma = first.hvcc.chromaFormat;
        } else {
            bitDepth = 8;
            chromaBitDepth = 8;
            chroma = 1;
        }
        if (ctx.frameAlloc(out, canvasW, canvasH, bitDepth, chroma) != 0)
            return -1;
        out.chromaBitDepth = chroma != 0 ? chromaBitDepth : 0;

        short fillY = (short) ((fill[0] >> 8) << (bitDepth > 8 ? bitDepth - 8 : 0));
        short fillCb = (short) (128 << (chromaBitDepth > 8 ? chromaBitDepth - 8 : 0));
        short fillCr = fillCb;
        Arrays.fill(out.y, 0, out.width * out.height, fillY);
        if (out.cb != null) {
            Arrays.fill(out.cb, 0, out.cWidth * out.cHeight, fillCb);
            Arrays.fill(out.cr, 0, out.cWidth * out.cHeight, fillCr);
        }

        for (int i = 0; i < nTiles; i++) {
            if (Heic.Abort.check(ab)) {
                ctx.frameFree(out);
                return -1;
            }
            Heic.Item tileItem = new Heic.Item();
            if (container.getItem(tileIds[i], tileItem) != 0) {
                ctx.frameFree(out);
                return -1;
            }
            Heic.Frame tile = new Heic.Frame();
            if (decodeItem(tileItem, tile, ab, depth + 1) != 0) {
                ctx.frameFree(tile);
                ctx.frameFree(out);
                return -1;
            }
            if (i == 0) {
                out.fullRange = tile.fullRange;
                out.matrixCoeffs = tile.matrixCoeffs;
            }
            blitOverlay(out, tile, offsets[i][0], offsets[i][1]);
            ctx.frameFree(tile);
        }
        out.cropLeft = out.cropRight = out.cropTop = out.cropBottom = 0;
        return 0;
    }

    private int decodeItem(Heic.Item item, Heic.Frame frame, Heic.Abort ab, int depth) {
        if (depth > 4) {
            ctx.error(Heic.Severity.ERROR, "derived item recursion too deep");
            return -1;
        }
        if (Heic.Abort.check(ab)) return -1;

        int rc = -1;
        if (item.itemType == Heic.TYPE_GRID) {
            rc = decodeGrid(item, frame, ab, depth);
            if (rc == 0 && item.colr != null && item.colr.kind == Heic.ColrKind.NCLX) {
                frame.colorPrimaries = item.colr.colorPrimaries;
                frame.transferCharacteristics = item.colr.transferCharacteristics;
                frame.matrixCoeffs = item.colr.matrixCoefficients;
                frame.fullRange = item.colr.fullRange;
            }
            if (rc == 0) rc = applyTransforms(ctx, frame, item);
            return rc;
        }

        if (item.itemType == Heic.TYPE_IDEN || item.itemType == Heic.TYPE_TMAP) {
            int[] refs = new int[8];
            int n = container.findRefs(item.id, Heic.REF_DIMG, refs, 8);
            if (n < 1) {
                ctx.error(Heic.Severity.ERROR, "iden/tmap missing dimg");
                return -1;
            }
            Heic.Item child = new Heic.Item();
            if (container.getItem(refs[0], child) != 0) return -1;
            rc = decodeItem(child, frame, ab, depth + 1);
            if (rc == 0) rc = applyTransforms(ctx, frame, item);
            return rc;
        }

        if (item.itemType == Heic.TYPE_IOVL) {
            rc = decodeIovl(item, frame, ab, depth);
            if (rc == 0) rc = applyTransforms(ctx, frame, item);
            return rc;
        }

        HeifContainer.ItemDataSlice slice = new HeifContainer.ItemDataSlice();
        if (container.itemData(item.id, slice) != 0) return -1;

        if (item.itemType == Heic.TYPE_HVC1 || item.hvcc != null) {
            if (item.hvcc == null) {
                ctx.error(Heic.Severity.ERROR, "hvc1 item missing hvcC");
                return -1;
            }
            int[] predIds = new int[Heic.MAX_REF_PICS + 1];
            int nPred = container.findRefs(item.id, Heic.REF_PRED, predIds, Heic.MAX_REF_PICS + 1);
            if (nPred > 0) {
                if (nPred > Heic.MAX_REF_PICS) {
                    ctx.error(Heic.Severity.ERROR, "predictive item has too many pred references");
                    return -1;
                }
                Heic.Frame[] refs = new Heic.Frame[nPred];
                int i;
                for (i = 0; i < nPred; i++) {
                    refs[i] = new Heic.Frame();
                    Heic.Item refItem = new Heic.Item();
                    if (container.getItem(predIds[i], refItem) != 0
                        || decodeHevcReference(refItem, refs[i], ab, depth + 1) != 0)
                        break;
                }
                if (i == nPred) {
                    rc = HevcDecode.decodeRefs(ctx, item.hvcc, slice.data, slice.offset, slice.len,
                                               refs, nPred, frame, ab);
                }
            } else {
                rc = HevcDecode.decode(ctx, item.hvcc, slice.data, slice.offset, slice.len, frame, ab);
            }
        } else if (item.itemType == Heic.TYPE_AV01 || item.av1c != null) {
            if (item.av1c == null) {
                ctx.error(Heic.Severity.ERROR, "av01 item missing av1C");
                return -1;
            }
            rc = HeicAv1.decode(ctx, item.av1c, slice.data, slice.offset, slice.len, frame, ab);
        } else if (item.itemType == Heic.TYPE_UNCI || item.uncc != null) {
            if (item.uncc == null) {
                ctx.error(Heic.Severity.ERROR, "unci item missing uncC");
                return -1;
            }
            int w = item.hasDims ? item.width : 0;
            int h = item.hasDims ? item.height : 0;
            if (w <= 0 || h <= 0) {
                ctx.error(Heic.Severity.ERROR, "unci item missing ispe");
                return -1;
            }
            byte[] unciBytes = (slice.offset == 0 && slice.len == slice.data.length)
                ? slice.data
                : Arrays.copyOfRange(slice.data, slice.offset, slice.offset + slice.len);
            rc = HeicUnci.decode(ctx, item.uncc, item.cmpc, item.cmpd, item.icef,
                                 unciBytes, slice.len, w, h, frame, ab);
        } else {
            ctx.error(Heic.Severity.ERROR, "unsupported item type (hvc1/av01/unci/grid/iden/iovl/tmap)");
            rc = -1;
        }

        if (rc == 0 && item.colr != null && item.colr.kind == Heic.ColrKind.NCLX) {
            frame.colorPrimaries = item.colr.colorPrimaries;
            frame.transferCharacteristics = item.colr.transferCharacteristics;
            frame.matrixCoeffs = item.colr.matrixCoefficients;
            frame.fullRange = item.colr.fullRange;
        }
        if (rc == 0) rc = applyTransforms(ctx, frame, item);
        return rc;
    }

    private static short scaleAlphaSample(short v, int srcBd, int dstBd) {
        if ((v & 0xFFFF) == (Heic.UNINIT_SAMPLE & 0xFFFF)) return 0;
        if (srcBd == dstBd || srcBd <= 0 || dstBd <= 0) return v;
        int val = v & 0xFFFF;
        if (srcBd < dstBd) return (short) (val << (dstBd - srcBd));
        return (short) (val >>> (srcBd - dstBd));
    }

    static int attachDecodedAlpha(HeicContext ctx, Heic.Frame frame, Heic.Frame alpha) {
        if (frame.a != null) return 0;
        int pw = frame.width - frame.cropLeft - frame.cropRight;
        int ph = frame.height - frame.cropTop - frame.cropBottom;
        int aw = alpha.width - alpha.cropLeft - alpha.cropRight;
        int ah = alpha.height - alpha.cropTop - alpha.cropBottom;
        if (pw <= 0 || ph <= 0 || aw <= 0 || ah <= 0 || alpha.y == null)
            return -1;
        frame.a = new short[frame.width * frame.height];
        frame.aStride = frame.width;
        int pbd = frame.bitDepth > 0 ? frame.bitDepth : 8;
        int abd = alpha.bitDepth > 0 ? alpha.bitDepth : 8;
        short opaque = (short) ((1 << pbd) - 1);
        Arrays.fill(frame.a, opaque);

        for (int y = 0; y < ph; y++) {
            int sy = ah == ph ? y : (int) ((long) y * ah / ph);
            if (sy >= ah) sy = ah - 1;
            for (int x = 0; x < pw; x++) {
                int sx = aw == pw ? x : (int) ((long) x * aw / pw);
                if (sx >= aw) sx = aw - 1;
                short v = alpha.y[(alpha.cropTop + sy) * alpha.yStride + (alpha.cropLeft + sx)];
                frame.a[(frame.cropTop + y) * frame.aStride + (frame.cropLeft + x)] =
                    scaleAlphaSample(v, abd, pbd);
            }
        }
        return 0;
    }

    private void attachAlpha(int primaryId, Heic.Frame frame, Heic.Abort ab) {
        int[] auxIds = new int[4];
        int n = container.findAux(primaryId, "urn:mpeg:mpegB:cicp:systems:auxiliary:alpha", auxIds, 4);
        if (n <= 0)
            n = container.findAux(primaryId, "urn:mpeg:hevc:2015:auxid:1", auxIds, 4);
        if (n <= 0) return;
        Heic.Item alphaItem = new Heic.Item();
        if (container.getItem(auxIds[0], alphaItem) != 0) return;
        Heic.Frame alpha = new Heic.Frame();
        if (decodeItem(alphaItem, alpha, ab, 1) != 0) {
            ctx.error(Heic.Severity.WARNING, "alpha item decode failed");
            ctx.frameFree(alpha);
            return;
        }
        attachDecodedAlpha(ctx, frame, alpha);
        ctx.frameFree(alpha);
    }

    public int decodePrimary(Heic.Format format, Heic.Image[] outImg,
                             byte[] into, int intoSize, int intoStride, Heic.Abort ab) {
        Heic.Item item = new Heic.Item();
        Heic.Frame frame = new Heic.Frame();
        Heic.ImageInfo info = new Heic.ImageInfo();

        if (container.getItem(container.primaryItemId, item) != 0)
            return -1;
        if (info(info) != 0) return -1;

        int bpp = format.bpp;
        if (Heic.Abort.check(ab)) return -1;
        if (decodeItem(item, frame, ab, 0) != 0) {
            ctx.frameFree(frame);
            return -1;
        }
        attachAlpha(item.id, frame, ab);

        int outW = frameCroppedW(frame);
        int outH = frameCroppedH(frame);
        if (outW <= 0 || outH <= 0) {
            ctx.frameFree(frame);
            return -1;
        }
        int needStride = intoStride > 0 ? intoStride : outW * bpp;
        int need = needStride * outH;

        if (into != null) {
            if (intoSize < need || into.length < need) {
                ctx.frameFree(frame);
                return -1;
            }
            if (HeicColor.frameToRgb(ctx, frame, format, into, needStride) != 0) {
                ctx.frameFree(frame);
                return -1;
            }
            ctx.frameFree(frame);
            return 0;
        }

        Heic.Image img = new Heic.Image();
        img.width = outW;
        img.height = outH;
        img.format = format;
        img.stride = outW * bpp;
        img.data = new byte[need];
        if (HeicColor.frameToRgb(ctx, frame, format, img.data, img.stride) != 0) {
            ctx.frameFree(frame);
            return -1;
        }
        ctx.frameFree(frame);
        if (outImg != null && outImg.length > 0) outImg[0] = img;
        return 0;
    }

    public Heic.Image decode(Heic.Format format) {
        return decodeAbortable(format, null);
    }

    public Heic.Image decodeAbortable(Heic.Format format, Heic.Abort ab) {
        Heic.Image[] out = new Heic.Image[1];
        if (decodePrimary(format, out, null, 0, 0, ab) != 0) return null;
        return out[0];
    }

    public int decodeInto(Heic.Format format, byte[] buf, int bufSize, int stride) {
        return decodePrimary(format, null, buf, bufSize, stride, null);
    }

    static Heic.Image sequenceFrameToImage(HeicContext ctx, Heic.Frame frame, Heic.Format format) {
        int w = frameCroppedW(frame), h = frameCroppedH(frame);
        if (w <= 0 || h <= 0) return null;
        int bpp = format.bpp;
        long need = (long) w * h * bpp;
        if (need > Integer.MAX_VALUE) return null;
        Heic.Image img = new Heic.Image();
        img.width = w;
        img.height = h;
        img.format = format;
        img.stride = w * bpp;
        img.data = new byte[(int) need];
        if (HeicColor.frameToRgb(ctx, frame, format, img.data, img.stride) != 0) {
            return null;
        }
        return img;
    }

    private Heic.Image decodeItemToImage(Heic.Item item, Heic.Format format, Heic.Abort ab) {
        Heic.Frame frame = new Heic.Frame();
        if (decodeItem(item, frame, ab, 0) != 0) {
            ctx.frameFree(frame);
            return null;
        }
        Heic.Image img = sequenceFrameToImage(ctx, frame, format);
        ctx.frameFree(frame);
        return img;
    }

    public Heic.Image decodeThumbnail(Heic.Format format) {
        int[] thumbs = new int[8];
        int n = container.findThumbs(container.primaryItemId, thumbs, 8);
        if (n <= 0) return null;
        Heic.Item item = new Heic.Item();
        if (container.getItem(thumbs[0], item) != 0) return null;
        return decodeItemToImage(item, format, null);
    }

    public Heic.Image decodeGainMap(Heic.Format format) {
        return decodeGainMapAbortable(format, null);
    }

    public Heic.Image decodeGainMapAbortable(Heic.Format format, Heic.Abort ab) {
        int[] aux = new int[8];
        int n = container.findAux(container.primaryItemId, "urn:com:apple:photo:2020:aux:hdrgainmap", aux, 8);
        if (n <= 0) return null;
        Heic.Item item = new Heic.Item();
        if (container.getItem(aux[0], item) != 0) return null;
        return decodeItemToImage(item, format, ab);
    }

    public Heic.Image decodeSequenceFrame(int frameIndex, Heic.Format format) {
        return decodeSequenceFrameAbortable(frameIndex, format, null);
    }

    public Heic.Image decodeSequenceFrameAbortable(int frameIndex, Heic.Format format, Heic.Abort ab) {
        HeicSequenceDecoder decoder = HeicSequenceDecoder.create(this, format);
        if (decoder == null) return null;
        Heic.Image img = decoder.decodeFrameAbortable(frameIndex, ab);
        decoder.destroy();
        return img;
    }
}
