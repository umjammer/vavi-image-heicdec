package vavi.image.heicdec;

/**
 * heic_sequence_decoder from decode.c.
 */
public final class HeicSequenceDecoder {

    public static final class SequenceCache {
        public Heic.Frame[] pictures;
        public boolean[] pictureReady;
        public Heic.Frame[] refs;
        public HeicAv1.Av1SequenceState av1;
        public int sampleCount;
        public int cacheStart;
        public int nextSample;
        public boolean initialized;
    }

    public HeicDoc doc;
    public Heic.Format format;
    public SequenceCache color = new SequenceCache();
    public SequenceCache alpha = new SequenceCache();

    private void cacheClear(SequenceCache cache) {
        if (cache == null) return;
        if (cache.pictures != null && cache.pictureReady != null) {
            for (int i = 0; i < cache.sampleCount; i++) {
                if (!cache.pictureReady[i]) continue;
                doc.ctx.frameFree(cache.pictures[i]);
                cache.pictureReady[i] = false;
            }
        }
        cache.cacheStart = 0;
        cache.nextSample = 0;
        cache.initialized = false;
        HeicAv1.sequenceDestroy(cache.av1);
        cache.av1 = null;
    }

    private static int cacheInit(SequenceCache cache, Heic.Sequence seq) {
        if (seq == null || seq.sampleCount <= 0) return -1;
        cache.sampleCount = seq.sampleCount;
        cache.pictures = new Heic.Frame[seq.sampleCount];
        for (int i = 0; i < seq.sampleCount; i++) cache.pictures[i] = new Heic.Frame();
        cache.pictureReady = new boolean[seq.sampleCount];
        cache.refs = new Heic.Frame[seq.sampleCount];
        return 0;
    }

    public static HeicSequenceDecoder create(HeicDoc doc, Heic.Format format) {
        if (doc == null || format == null) return null;
        Heic.Sequence seq = doc.container.sequence;
        if (seq == null || seq.sampleCount <= 0) return null;
        HeicSequenceDecoder decoder = new HeicSequenceDecoder();
        decoder.doc = doc;
        decoder.format = format;
        if (cacheInit(decoder.color, seq) != 0) return null;
        if (seq.alpha != null && format.hasAlpha) {
            if (cacheInit(decoder.alpha, seq.alpha) != 0) return null;
        }
        return decoder;
    }

    public void reset() {
        cacheClear(color);
        cacheClear(alpha);
    }

    public void destroy() {
        cacheClear(alpha);
        cacheClear(color);
    }

    private static void applyColor(Heic.Item item, Heic.Frame decoded) {
        if (item.colr == null || item.colr.kind != Heic.ColrKind.NCLX) return;
        decoded.colorPrimaries = item.colr.colorPrimaries;
        decoded.transferCharacteristics = item.colr.transferCharacteristics;
        decoded.matrixCoeffs = item.colr.matrixCoefficients;
        decoded.fullRange = item.colr.fullRange;
    }

    private int storeAv1Picture(SequenceCache cache, Heic.Item item, Heic.Frame picture, int sample) {
        if (sample < cache.cacheStart || sample >= cache.nextSample
            || sample >= cache.sampleCount || cache.pictureReady[sample]) {
            doc.ctx.frameFree(picture);
            doc.ctx.error(Heic.Severity.ERROR, "dav1d returned unexpected sequence sample %d", sample);
            return -1;
        }
        applyColor(item, picture);
        cache.pictures[sample] = picture;
        cache.pictureReady[sample] = true;
        return 0;
    }

    private Heic.Frame decodeTrack(SequenceCache cache, Heic.Sequence seq, int frameIndex, Heic.Abort ab) {
        Heic.Item item = new Heic.Item();
        if (cache == null || seq.sampleCount != cache.sampleCount
            || frameIndex < 0 || frameIndex >= seq.frameCount
            || doc.container.getItem(seq.codedItemId, item) != 0
            || (item.hvcc == null && item.av1c == null))
            return null;
        int target = seq.frameSamples[frameIndex];
        if (target < 0 || target >= seq.sampleCount) return null;

        if (!cache.initialized || target < cache.cacheStart) {
            cacheClear(cache);
            int start = target;
            while (start > 0 && !seq.samples[start].isSync) start--;
            if (!seq.samples[start].isSync) return null;
            cache.cacheStart = start;
            cache.nextSample = start;
            cache.initialized = true;
        }
        while (!cache.pictureReady[target]) {
            if (cache.nextSample < cache.sampleCount) {
                int i = cache.nextSample;
                Heic.SequenceSample sample = seq.samples[i];
                if (Heic.Abort.check(ab)) return null;
                if (i > cache.cacheStart && sample.isSync) {
                    cacheClear(cache);
                    cache.cacheStart = i;
                    cache.nextSample = i;
                    cache.initialized = true;
                }
                if (item.hvcc != null) {
                    Heic.Frame decoded = new Heic.Frame();
                    cache.pictures[i] = decoded;
                    int nRefs = i - cache.cacheStart;
                    for (int j = 0; j < nRefs; j++) {
                        if (!cache.pictureReady[i - 1 - j]) return null;
                        cache.refs[j] = cache.pictures[i - 1 - j];
                    }
                    if (HevcDecode.decodeRefs(doc.ctx, item.hvcc,
                                              doc.data, (int) sample.offset, sample.size,
                                              cache.refs, nRefs, decoded, ab) != 0) {
                        doc.ctx.frameFree(decoded);
                        cache.nextSample = i;
                        return null;
                    }
                    applyColor(item, decoded);
                    cache.pictureReady[i] = true;
                    cache.nextSample = i + 1;
                } else {
                    if (cache.av1 == null)
                        cache.av1 = HeicAv1.sequenceNew(doc.ctx);
                    if (cache.av1 == null) return null;
                    Heic.Frame picture = new Heic.Frame();
                    int[] outputSample = new int[1];
                    int got = HeicAv1.sequenceSubmit(
                        cache.av1, item.av1c,
                        doc.data, (int) sample.offset, sample.size, i,
                        picture, outputSample, ab);
                    if (got < 0) {
                        HeicAv1.sequenceDestroy(cache.av1);
                        cache.av1 = null;
                        cache.nextSample = i;
                        return null;
                    }
                    cache.nextSample = i + 1;
                    if (got > 0 && storeAv1Picture(cache, item, picture, outputSample[0]) != 0)
                        return null;
                }
            } else if (item.av1c != null) {
                Heic.Frame picture = new Heic.Frame();
                int[] outputSample = new int[1];
                int got = HeicAv1.sequenceReceive(cache.av1, picture, outputSample, ab);
                if (got <= 0) {
                    if (!Heic.Abort.check(ab))
                        doc.ctx.error(Heic.Severity.ERROR, "dav1d did not output sequence sample %d", target);
                    return null;
                }
                if (storeAv1Picture(cache, item, picture, outputSample[0]) != 0)
                    return null;
            } else {
                return null;
            }
        }
        return cache.pictures[target];
    }

    public Heic.Image decodeFrameAbortable(int frameIndex, Heic.Abort ab) {
        Heic.Sequence seq = doc.container.sequence;
        if (seq == null) return null;
        Heic.Frame colorFrame = decodeTrack(color, seq, frameIndex, ab);
        if (colorFrame == null) return null;
        if (seq.alpha != null && format.hasAlpha && colorFrame.a == null) {
            Heic.Frame alphaFrame = decodeTrack(alpha, seq.alpha, frameIndex, ab);
            if (alphaFrame == null || HeicDoc.attachDecodedAlpha(doc.ctx, colorFrame, alphaFrame) != 0)
                return null;
        }
        return HeicDoc.sequenceFrameToImage(doc.ctx, colorFrame, format);
    }

    public Heic.Image decodeFrame(int frameIndex) {
        return decodeFrameAbortable(frameIndex, null);
    }
}
