/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec;

/**
 * Heic.
 * <p>
 * Public API and data structures for the pure-Java HEIC/HEIF/AVIF decoder
 * (port of kjk/heicdec and imazen/heic).
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-19 nsano initial version <br>
 */
public class Heic {

    public static final int DEFAULT_MAX_WIDTH = 16384;
    public static final int DEFAULT_MAX_HEIGHT = 16384;
    public static final long DEFAULT_MAX_PIXELS = 256L * 1024 * 1024;
    public static final long DEFAULT_MAX_MEMORY = 1024L * 1024 * 1024;

    public static final int MAX_ITEMS = 65536;
    public static final int MAX_PROPERTIES = 65536;
    public static final int MAX_EXTENTS_PER_ITEM = 1024;
    public static final int MAX_REFERENCES = 65536;
    public static final int MAX_REFS_PER_ENTRY = 4096;
    public static final int MAX_COMPAT_BRANDS = 256;
    public static final int MAX_STRING_LEN = 4096;
    public static final int MAX_NAL_UNIT_SIZE = 16 * 1024 * 1024;
    public static final int MAX_ICC_SIZE = 4 * 1024 * 1024;

    /** HEVC UNINIT sentinel (must never leak to output). */
    public static final int UNINIT_SAMPLE = 0xFFFF;

    public static final int MAX_REF_PICS = 16;
    public static final int MAX_ST_RPS = 64;
    public static final int MAX_LT_REF_PICS_SPS = 32;

    /** Pack four ASCII characters into a FourCC int (a in low byte, matching HEIC_FCC). */
    public static int fcc(char a, char b, char c, char d) {
        return (a & 0xFF) | ((b & 0xFF) << 8) | ((c & 0xFF) << 16) | ((d & 0xFF) << 24);
    }

    public static final int BOX_FTYP = fcc('f', 't', 'y', 'p');
    public static final int BOX_META = fcc('m', 'e', 't', 'a');
    public static final int BOX_HDLR = fcc('h', 'd', 'l', 'r');
    public static final int BOX_PITM = fcc('p', 'i', 't', 'm');
    public static final int BOX_ILOC = fcc('i', 'l', 'o', 'c');
    public static final int BOX_IINF = fcc('i', 'i', 'n', 'f');
    public static final int BOX_INFE = fcc('i', 'n', 'f', 'e');
    public static final int BOX_IPRP = fcc('i', 'p', 'r', 'p');
    public static final int BOX_IPCO = fcc('i', 'p', 'c', 'o');
    public static final int BOX_IPMA = fcc('i', 'p', 'm', 'a');
    public static final int BOX_MDAT = fcc('m', 'd', 'a', 't');
    public static final int BOX_ISPE = fcc('i', 's', 'p', 'e');
    public static final int BOX_HVCC = fcc('h', 'v', 'c', 'C');
    public static final int BOX_HVCB = fcc('h', 'v', 'c', 'B');
    public static final int BOX_COLR = fcc('c', 'o', 'l', 'r');
    public static final int BOX_PIXI = fcc('p', 'i', 'x', 'i');
    public static final int BOX_IREF = fcc('i', 'r', 'e', 'f');
    public static final int BOX_AUXC = fcc('a', 'u', 'x', 'C');
    public static final int BOX_IDAT = fcc('i', 'd', 'a', 't');
    public static final int BOX_CLAP = fcc('c', 'l', 'a', 'p');
    public static final int BOX_IROT = fcc('i', 'r', 'o', 't');
    public static final int BOX_IMIR = fcc('i', 'm', 'i', 'r');
    public static final int BOX_AV1C = fcc('a', 'v', '1', 'C');
    public static final int BOX_UNCC = fcc('u', 'n', 'c', 'C');
    public static final int BOX_CMPC = fcc('c', 'm', 'p', 'C');
    public static final int BOX_CMPD = fcc('c', 'm', 'p', 'd');
    public static final int BOX_ICEF = fcc('i', 'c', 'e', 'f');
    public static final int BOX_CLLI = fcc('c', 'L', 'L', 'i');
    public static final int BOX_MDCV = fcc('m', 'D', 'C', 'v');
    public static final int BOX_MINI = fcc('m', 'i', 'n', 'i');
    public static final int BOX_MOOV = fcc('m', 'o', 'o', 'v');
    public static final int BOX_MVHD = fcc('m', 'v', 'h', 'd');
    public static final int BOX_TRAK = fcc('t', 'r', 'a', 'k');
    public static final int BOX_TKHD = fcc('t', 'k', 'h', 'd');
    public static final int BOX_EDTS = fcc('e', 'd', 't', 's');
    public static final int BOX_ELST = fcc('e', 'l', 's', 't');
    public static final int BOX_MDIA = fcc('m', 'd', 'i', 'a');
    public static final int BOX_MDHD = fcc('m', 'd', 'h', 'd');
    public static final int BOX_MINF = fcc('m', 'i', 'n', 'f');
    public static final int BOX_STBL = fcc('s', 't', 'b', 'l');
    public static final int BOX_STSD = fcc('s', 't', 's', 'd');
    public static final int BOX_STSZ = fcc('s', 't', 's', 'z');
    public static final int BOX_STCO = fcc('s', 't', 'c', 'o');
    public static final int BOX_CO64 = fcc('c', 'o', '6', '4');
    public static final int BOX_STSC = fcc('s', 't', 's', 'c');
    public static final int BOX_STSS = fcc('s', 't', 's', 's');
    public static final int BOX_STTS = fcc('s', 't', 't', 's');
    public static final int BOX_CTTS = fcc('c', 't', 't', 's');
    public static final int BOX_HVC1 = fcc('h', 'v', 'c', '1');
    public static final int BOX_HEV1 = fcc('h', 'e', 'v', '1');
    public static final int BOX_AV01 = fcc('a', 'v', '0', '1');
    public static final int BOX_TREF = fcc('t', 'r', 'e', 'f');
    public static final int BOX_AUXI = fcc('a', 'u', 'x', 'i');

    /* Item type fourccs */
    public static final int TYPE_HVC1 = fcc('h', 'v', 'c', '1');
    public static final int TYPE_AV01 = fcc('a', 'v', '0', '1');
    public static final int TYPE_AVC1 = fcc('a', 'v', 'c', '1');
    public static final int TYPE_JPEG = fcc('j', 'p', 'e', 'g');
    public static final int TYPE_UNCI = fcc('u', 'n', 'c', 'i');
    public static final int TYPE_GRID = fcc('g', 'r', 'i', 'd');
    public static final int TYPE_IOVL = fcc('i', 'o', 'v', 'l');
    public static final int TYPE_IDEN = fcc('i', 'd', 'e', 'n');
    public static final int TYPE_TMAP = fcc('t', 'm', 'a', 'p');
    public static final int TYPE_EXIF = fcc('E', 'x', 'i', 'f');
    public static final int TYPE_MIME = fcc('m', 'i', 'm', 'e');

    /* Reference types */
    public static final int REF_DIMG = fcc('d', 'i', 'm', 'g');
    public static final int REF_AUXL = fcc('a', 'u', 'x', 'l');
    public static final int REF_THMB = fcc('t', 'h', 'm', 'b');
    public static final int REF_CDSC = fcc('c', 'd', 's', 'c');
    public static final int REF_PRED = fcc('p', 'r', 'e', 'd');

    public static int rb16(byte[] p, int off) {
        return ((p[off] & 0xFF) << 8) | (p[off + 1] & 0xFF);
    }

    public static int rb32(byte[] p, int off) {
        return ((p[off] & 0xFF) << 24) | ((p[off + 1] & 0xFF) << 16) |
               ((p[off + 2] & 0xFF) << 8) | (p[off + 3] & 0xFF);
    }

    public static long rb32u(byte[] p, int off) {
        return rb32(p, off) & 0xFFFFFFFFL;
    }

    public static long rb64(byte[] p, int off) {
        return ((rb32(p, off) & 0xFFFFFFFFL) << 32) | (rb32(p, off + 4) & 0xFFFFFFFFL);
    }

    public static int readFcc(byte[] p, int off) {
        return (p[off] & 0xFF) | ((p[off + 1] & 0xFF) << 8) |
               ((p[off + 2] & 0xFF) << 16) | ((p[off + 3] & 0xFF) << 24);
    }

    public enum Severity {
        DEBUG,
        INFO,
        WARNING,
        ERROR,
        FATAL
    }

    @FunctionalInterface
    public interface ErrorCallback {
        void onError(Severity sev, String msg);
    }

    public static class Abort {
        public volatile boolean requested;

        public void init() {
            requested = false;
        }

        public void request() {
            requested = true;
        }

        public static boolean check(Abort ab) {
            return ab != null && ab.requested;
        }
    }

    public static class Limits {
        public int maxWidth = DEFAULT_MAX_WIDTH;
        public int maxHeight = DEFAULT_MAX_HEIGHT;
        public long maxPixels = DEFAULT_MAX_PIXELS;
        public long maxMemoryBytes = DEFAULT_MAX_MEMORY;
    }

    public enum Kind {
        UNKNOWN,
        HEIC,
        AVIF,
        HEIF,
        SEQUENCE
    }

    public static class ImageInfo {
        public int width;
        public int height;
        public int bitDepth;
        public boolean hasAlpha;
        public boolean hasExif;
        public boolean hasXmp;
        public boolean hasThumbnail;
        public boolean hasGainMap;
        public int colorPrimaries;
        public int transferCharacteristics;
        public int matrixCoefficients;
        /** 1 = full, 0 = limited, -1 = unknown */
        public int fullRange = -1;
    }

    public enum Format {
        RGB(3, 3, false, false),
        RGBA(4, 4, false, true),
        BGR(13, 3, true, false),
        BGRA(14, 4, true, true);

        public final int code;
        public final int bpp;
        public final boolean isBgr;
        public final boolean hasAlpha;

        Format(int code, int bpp, boolean isBgr, boolean hasAlpha) {
            this.code = code;
            this.bpp = bpp;
            this.isBgr = isBgr;
            this.hasAlpha = hasAlpha;
        }
    }

    public static class Image {
        public int width;
        public int height;
        public Format format;
        public int stride;
        public byte[] data;
    }

    public static class SequenceInfo {
        public int frameCount;
        public int timescale;
        public long duration;
        public int repetitionCount;
    }

    public static class SequenceFrameInfo {
        public long presentationTime;
        public int duration;
        public boolean isSync;
    }

    /* ---- Internal Container Structures ---- */

    public static class Mv {
        public short x;
        public short y;

        public Mv() {}
        public Mv(short x, short y) {
            this.x = x;
            this.y = y;
        }
        public Mv copy() {
            return new Mv(x, y);
        }
    }

    public static class PbMotion {
        public final byte[] predFlag = new byte[2];
        public final byte[] refIdx = new byte[2];
        public final Mv[] mv = new Mv[] { new Mv(), new Mv() };

        public PbMotion copy() {
            PbMotion c = new PbMotion();
            c.predFlag[0] = predFlag[0];
            c.predFlag[1] = predFlag[1];
            c.refIdx[0] = refIdx[0];
            c.refIdx[1] = refIdx[1];
            c.mv[0].x = mv[0].x;
            c.mv[0].y = mv[0].y;
            c.mv[1].x = mv[1].x;
            c.mv[1].y = mv[1].y;
            return c;
        }

        public void copyFrom(PbMotion src) {
            predFlag[0] = src.predFlag[0];
            predFlag[1] = src.predFlag[1];
            refIdx[0] = src.refIdx[0];
            refIdx[1] = src.refIdx[1];
            mv[0].x = src.mv[0].x;
            mv[0].y = src.mv[0].y;
            mv[1].x = src.mv[1].x;
            mv[1].y = src.mv[1].y;
        }
    }

    public static class Extent {
        public long offset;
        public long length;
    }

    public static class ItemLoc {
        public int itemId;
        public int constructionMethod; // 0=file, 1=idat
        public long baseOffset;
        public Extent[] extents;
        public int nExtents;
    }

    public static class ItemInfo {
        public int itemId;
        public int itemType;
        public String itemName = "";
        public String contentType = "";
        public boolean hidden;
    }

    public static class Ispe {
        public int width;
        public int height;
    }

    public static class Hvcc {
        public int configVersion;
        public int generalProfileSpace;
        public boolean generalTierFlag;
        public int generalProfileIdc;
        public int generalProfileCompatibilityFlags;
        public long generalConstraintIndicatorFlags;
        public int generalLevelIdc;
        public int chromaFormat;
        public int bitDepthLumaMinus8;
        public int bitDepthChromaMinus8;
        public int lengthSizeMinusOne;
        public byte[] nalBlob;
        public byte[][] nalUnits;
        public int nNalUnits;
    }

    public static class Av1c {
        public int seqProfile;
        public int seqLevelIdx0;
        public boolean highBitdepth;
        public boolean twelveBit;
        public boolean monochrome;
        public boolean chromaSubsamplingX;
        public boolean chromaSubsamplingY;
        public byte[] configObus;
    }

    public enum ColrKind {
        NONE,
        NCLX,
        ICC
    }

    public static class Colr {
        public ColrKind kind = ColrKind.NONE;
        public int colorPrimaries;
        public int transferCharacteristics;
        public int matrixCoefficients;
        public boolean fullRange;
        public byte[] icc;
    }

    public static class Clap {
        public int widthN, widthD;
        public int heightN, heightD;
        public int horizOffN;
        public int horizOffD;
        public int vertOffN;
        public int vertOffD;
    }

    public static class Irot {
        public int angle; // 0, 90, 180, 270 CCW
    }

    public static class Imir {
        public int axis; // 0 = vertical axis (T-B), 1 = horizontal (L-R)
    }

    public enum XformKind {
        CLAP,
        IMIR,
        IROT
    }

    public static class Xform {
        public XformKind kind;
        public Clap clap = new Clap();
        public Imir imir = new Imir();
        public Irot irot = new Irot();
    }

    public static class Auxc {
        public String auxType = "";
        public byte[] subtypeData;
    }

    public static class UnccComp {
        public int componentIndex;
        public int componentBitDepthMinusOne;
        public int componentFormat;
        public int componentAlignSize;
    }

    public static class Uncc {
        public int profile;
        public UnccComp[] components;
        public int nComponents;
        public int samplingType;
        public int interleaveType;
        public int blockSize;
        public boolean componentsLittleEndian;
        public boolean blockPadLsb;
        public boolean blockLittleEndian;
        public boolean blockReversed;
        public boolean padUnknown;
        public int pixelSize;
        public int rowAlignSize;
        public int tileAlignSize;
        public int numTileColsMinusOne;
        public int numTileRowsMinusOne;
    }

    public static class Cmpc {
        public int compressionType;
        public int unitType;
    }

    public static class Cmpd {
        public int[] types;
        public int nTypes;
    }

    public static class IcefUnit {
        public long offset;
        public long size;
    }

    public static class Icef {
        public IcefUnit[] units;
        public int nUnits;
    }

    public enum PropKind {
        UNKNOWN,
        ISPE,
        HVCC,
        AV1C,
        COLR,
        CLAP,
        IROT,
        IMIR,
        AUXC,
        UNCC,
        CMPC,
        CMPD,
        ICEF
    }

    public static class Property {
        public PropKind kind = PropKind.UNKNOWN;
        public Ispe ispe = new Ispe();
        public Hvcc hvcc = new Hvcc();
        public Av1c av1c = new Av1c();
        public Colr colr = new Colr();
        public Clap clap = new Clap();
        public Irot irot = new Irot();
        public Imir imir = new Imir();
        public Auxc auxc = new Auxc();
        public Uncc uncc = new Uncc();
        public Cmpc cmpc = new Cmpc();
        public Cmpd cmpd = new Cmpd();
        public Icef icef = new Icef();
    }

    public static class Ipma {
        public int itemId;
        public int[] propIndices;
        public boolean[] essential;
        public int nProps;
    }

    public static class Iref {
        public int refType;
        public int fromItemId;
        public int[] toItemIds;
        public int nTo;
    }

    public static class SequenceSample {
        public long offset;
        public int size;
        public int duration;
        public long compositionTime;
        public boolean isSync;
    }

    public static class Sequence {
        public int timescale;
        public long duration;
        public int repetitionCount;
        public int codedItemId;
        public SequenceSample[] samples;
        public int sampleCount;
        public int[] frameSamples;
        public long[] frameTimes;
        public int[] frameDurations;
        public int frameCount;
        public Sequence alpha;
    }

    public static class Item {
        public int id;
        public int itemType;
        public String name = "";
        public String contentType = "";
        public boolean hasDims;
        public int width, height;
        public Hvcc hvcc;
        public Av1c av1c;
        public Colr colr;
        public Clap clap;
        public Irot irot;
        public Imir imir;
        public Auxc auxc;
        public Uncc uncc;
        public Cmpc cmpc;
        public Cmpd cmpd;
        public Icef icef;
        public final Xform[] transforms = new Xform[8];
        public int nTransforms;

        public Item() {
            for (int i = 0; i < 8; i++) {
                transforms[i] = new Xform();
            }
        }
    }

    /* ---- Frame ---- */

    public static class Frame {
        public int width, height;
        public int cropLeft, cropRight, cropTop, cropBottom;
        public int bitDepth;
        public int chromaBitDepth;
        public int chromaFormat; // 0=mono, 1=420, 2=422, 3=444
        public boolean fullRange;
        public int matrixCoeffs;
        public int colorPrimaries;
        public int transferCharacteristics;
        public short[] y;
        public short[] cb;
        public short[] cr;
        public short[] a;
        public int yStride;
        public int cStride;
        public int aStride;
        public int cWidth, cHeight;
        public int poc;
        public boolean pocValid;
        public int nalUnitType;
        public int temporalId;
        public int dpbMark;
        public int picOutputFlag = 1;
        public int noOutputOfPriorPicsFlag;
        public int noRaslOutputFlag;
        public int cvsId;
        public PbMotion[] motion;
        public byte[] motionPredMode;
        public int motionN;
        public int motionStride;
        public int motionMinPu;
        public final int[][] refPoc = new int[2][MAX_REF_PICS];
        public final byte[][] refLongTerm = new byte[2][MAX_REF_PICS];

        public void reset() {
            width = height = 0;
            cropLeft = cropRight = cropTop = cropBottom = 0;
            bitDepth = chromaBitDepth = chromaFormat = 0;
            fullRange = false;
            matrixCoeffs = colorPrimaries = transferCharacteristics = 0;
            y = cb = cr = a = null;
            yStride = cStride = aStride = 0;
            cWidth = cHeight = 0;
            poc = 0;
            pocValid = false;
            nalUnitType = temporalId = dpbMark = 0;
            picOutputFlag = 1;
            noOutputOfPriorPicsFlag = noRaslOutputFlag = cvsId = 0;
            motion = null;
            motionPredMode = null;
            motionN = motionStride = motionMinPu = 0;
            for (int l = 0; l < 2; l++) {
                java.util.Arrays.fill(refPoc[l], 0);
                java.util.Arrays.fill(refLongTerm[l], (byte) 0);
            }
        }

        public void copyFrom(Frame src) {
            this.width = src.width;
            this.height = src.height;
            this.cropLeft = src.cropLeft;
            this.cropRight = src.cropRight;
            this.cropTop = src.cropTop;
            this.cropBottom = src.cropBottom;
            this.bitDepth = src.bitDepth;
            this.chromaBitDepth = src.chromaBitDepth;
            this.chromaFormat = src.chromaFormat;
            this.fullRange = src.fullRange;
            this.matrixCoeffs = src.matrixCoeffs;
            this.colorPrimaries = src.colorPrimaries;
            this.transferCharacteristics = src.transferCharacteristics;
            this.y = src.y;
            this.cb = src.cb;
            this.cr = src.cr;
            this.a = src.a;
            this.yStride = src.yStride;
            this.cStride = src.cStride;
            this.aStride = src.aStride;
            this.cWidth = src.cWidth;
            this.cHeight = src.cHeight;
            this.poc = src.poc;
            this.pocValid = src.pocValid;
            this.nalUnitType = src.nalUnitType;
            this.temporalId = src.temporalId;
            this.dpbMark = src.dpbMark;
            this.picOutputFlag = src.picOutputFlag;
            this.noOutputOfPriorPicsFlag = src.noOutputOfPriorPicsFlag;
            this.noRaslOutputFlag = src.noRaslOutputFlag;
            this.cvsId = src.cvsId;
            this.motion = src.motion;
            this.motionPredMode = src.motionPredMode;
            this.motionN = src.motionN;
            this.motionStride = src.motionStride;
            this.motionMinPu = src.motionMinPu;
            for (int l = 0; l < 2; l++) {
                System.arraycopy(src.refPoc[l], 0, this.refPoc[l], 0, MAX_REF_PICS);
                System.arraycopy(src.refLongTerm[l], 0, this.refLongTerm[l], 0, MAX_REF_PICS);
            }
        }
    }

    public static void init() {
        HevcSimd.init();
    }

    public static String version() {
        return "0.1.0-dev";
    }
}
