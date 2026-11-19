package vavi.image.heicdec;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * heif.c -- ISOBMFF / HEIF container parser (port of imazen/heic heif module).
 */
public final class HeifContainer {

    public HeicContext ctx;
    public byte[] data;
    public int len;

    public int brand;
    public int minorBrand;
    public int[] compatibleBrands;
    public int nCompatibleBrands;

    public int primaryItemId;
    public boolean hasMeta;
    public boolean isSequence;
    public Heic.Sequence sequence;

    public Heic.ItemLoc[] itemLocations;
    public int nItemLocations;

    public Heic.ItemInfo[] itemInfos;
    public int nItemInfos;

    /* 1-indexed in ipma: properties[idx - 1] */
    public Heic.Property[] properties;
    public int nProperties;

    public Heic.Ipma[] propertyAssociations;
    public int nPropertyAssociations;

    public Heic.Iref[] itemReferences;
    public int nItemReferences;

    public byte[] idat;
    public int idatOff;
    public int idatLen;

    public int mdatOffset;
    public int mdatLen;

    /* ---- box iterator ---- */

    private static final class BoxIter {
        byte[] data;
        int baseOff;
        int len;
        int offset;

        void init(byte[] data, int baseOff, int len) {
            this.data = data;
            this.baseOff = baseOff;
            this.len = len;
            this.offset = 0;
        }
    }

    private static final class Box {
        int type;
        long size;
        int contentOff;      /* offset relative to iterator's data (baseOff + offset + headerSize) */
        int relContentOff;   /* offset relative to iterator start */
        byte[] data;
        int contentLen;
    }

    private static boolean boxIterNext(BoxIter it, Box out) {
        if (it == null || out == null) return false;
        int off = it.offset;
        if (off + 8 > it.len) return false;

        long size32 = Heic.rb32u(it.data, it.baseOff + off);
        int type = Heic.readFcc(it.data, it.baseOff + off + 4);
        long size;
        int headerSize;

        if (size32 == 1) {
            if (off + 16 > it.len) return false;
            size = Heic.rb64(it.data, it.baseOff + off + 8);
            headerSize = 16;
        } else if (size32 == 0) {
            size = it.len - off;
            headerSize = 8;
        } else {
            size = size32;
            headerSize = 8;
        }

        if (size < headerSize || size > Integer.MAX_VALUE) return false;
        int sizeInt = (int) size;
        if (off > it.len - sizeInt) return false;
        int boxEnd = off + sizeInt;

        out.type = type;
        out.size = size;
        out.data = it.data;
        out.relContentOff = off + headerSize;
        out.contentOff = it.baseOff + off + headerSize;
        out.contentLen = sizeInt - headerSize;
        it.offset = boxEnd;
        return true;
    }

    private static long readSizedInt(byte[] data, int baseOff, int len, int[] pos, int size) {
        if (size == 0 || pos[0] + size > len) return 0;
        long value = 0;
        for (int i = 0; i < size; i++) {
            value = (value << 8) | (data[baseOff + pos[0] + i] & 0xFFL);
        }
        pos[0] += size;
        return value;
    }

    private static String dupCstrZ(byte[] p, int off, int maxlen) {
        int n = 0;
        while (n < maxlen && off + n < p.length && p[off + n] != 0) n++;
        if (n > Heic.MAX_STRING_LEN) return null;
        return new String(p, off, n, StandardCharsets.UTF_8);
    }

    private static boolean isHeifBrand(int b) {
        return b == Heic.fcc('h', 'e', 'i', 'c') || b == Heic.fcc('h', 'e', 'i', 'x') ||
               b == Heic.fcc('h', 'e', 'v', 'c') || b == Heic.fcc('h', 'e', 'v', 'x') ||
               b == Heic.fcc('m', 'i', 'f', '1') || b == Heic.fcc('m', 's', 'f', '1') ||
               b == Heic.fcc('m', 'i', 'f', '2') || b == Heic.fcc('m', 'i', 'f', '3') ||
               b == Heic.fcc('a', 'v', 'i', 'f') || b == Heic.fcc('a', 'v', 'i', 's');
    }

    private static boolean hasSequenceBrand(HeifContainer c) {
        if (c.brand == Heic.fcc('a', 'v', 'i', 's') || c.brand == Heic.fcc('m', 's', 'f', '1'))
            return true;
        for (int i = 0; i < c.nCompatibleBrands; i++) {
            if (c.compatibleBrands[i] == Heic.fcc('a', 'v', 'i', 's')
                || c.compatibleBrands[i] == Heic.fcc('m', 's', 'f', '1'))
                return true;
        }
        return false;
    }

    private static int parseFtyp(HeicContext ctx, Box b, HeifContainer c) {
        if (b.contentLen < 8) {
            ctx.error(Heic.Severity.ERROR, "ftyp too short");
            return -1;
        }
        c.brand = Heic.readFcc(b.data, b.contentOff);
        c.minorBrand = Heic.readFcc(b.data, b.contentOff + 4);
        int pos = 8;
        int n = 0;
        while (pos + 4 <= b.contentLen && n < Heic.MAX_COMPAT_BRANDS) {
            n++;
            pos += 4;
        }
        if (n > 0) {
            c.compatibleBrands = new int[n];
            pos = 8;
            for (int i = 0; i < n; i++, pos += 4)
                c.compatibleBrands[i] = Heic.readFcc(b.data, b.contentOff + pos);
            c.nCompatibleBrands = n;
        }
        if (!isHeifBrand(c.brand)) {
            boolean ok = false;
            for (int i = 0; i < c.nCompatibleBrands; i++) {
                if (isHeifBrand(c.compatibleBrands[i])) {
                    ok = true;
                    break;
                }
            }
            if (!ok) {
                ctx.error(Heic.Severity.ERROR, "not a HEIF/AVIF file");
                return -1;
            }
        }
        return 0;
    }

    /* ---- MinimizedImageBox (ISO/IEC 23008-12 Annex O) ---- */

    private static final class MiniBits {
        byte[] data;
        int off;
        int len;
        int bitPos;
        boolean error;

        int bits(int n) {
            if (n < 0 || n > 32 || bitPos > len * 8 || n > len * 8 - bitPos) {
                error = true;
                return 0;
            }
            int v = 0;
            for (int i = 0; i < n; i++) {
                int p = bitPos++;
                v = (v << 1) | (((data[off + (p >> 3)] & 0xFF) >> (7 - (p & 7))) & 1);
            }
            return v;
        }

        int fcc() {
            int a = bits(8);
            int c = bits(8);
            int d = bits(8);
            int e = bits(8);
            return Heic.fcc((char) a, (char) c, (char) d, (char) e);
        }
    }

    private static int miniAddProperty(HeifContainer c, Heic.Property p) {
        c.properties[c.nProperties] = p;
        return ++c.nProperties; /* 1-based property index */
    }

    private static int miniMakeAssoc(Heic.Ipma a, int itemId, int[] indices, int n) {
        a.itemId = itemId;
        a.propIndices = new int[n];
        a.essential = new boolean[n];
        for (int i = 0; i < n; i++) {
            a.propIndices[i] = indices[i];
            a.essential[i] = true;
        }
        a.nProps = n;
        return 0;
    }

    private static void miniSetOrientationProps(HeifContainer c, int orientation,
                                                int[] mainProps, int[] nMain,
                                                int[] alphaProps, int[] nAlpha) {
        int rotation = 0, mirror = -1;
        switch (orientation) {
        case 2: mirror = 1; break; /* horizontal */
        case 3: rotation = 180; break;
        case 4: mirror = 0; break; /* vertical */
        case 5: rotation = 90; mirror = 1; break;
        case 6: rotation = 90; break;
        case 7: rotation = 90; mirror = 0; break;
        case 8: rotation = 270; break;
        default: break;
        }
        if (rotation != 0) {
            Heic.Property p = new Heic.Property();
            p.kind = Heic.PropKind.IROT;
            p.irot.angle = rotation;
            int idx = miniAddProperty(c, p);
            mainProps[nMain[0]++] = idx;
            if (alphaProps != null) alphaProps[nAlpha[0]++] = idx;
        }
        if (mirror >= 0) {
            Heic.Property p = new Heic.Property();
            p.kind = Heic.PropKind.IMIR;
            p.imir.axis = mirror;
            int idx = miniAddProperty(c, p);
            mainProps[nMain[0]++] = idx;
            if (alphaProps != null) alphaProps[nAlpha[0]++] = idx;
        }
    }

    private static int miniMakeLocation(Heic.ItemLoc loc, int id, long offset, long length) {
        loc.itemId = id;
        loc.extents = new Heic.Extent[] { new Heic.Extent() };
        loc.extents[0].offset = offset;
        loc.extents[0].length = length;
        loc.nExtents = 1;
        return 0;
    }

    private static int parseMini(HeicContext ctx, Box box, HeifContainer c) {
        MiniBits bits = new MiniBits();
        bits.data = box.data;
        bits.off = box.contentOff;
        bits.len = box.contentLen;

        int version = bits.bits(2);
        boolean explicitCodecs = bits.bits(1) != 0;
        boolean floatFlag = bits.bits(1) != 0;
        boolean fullRange = bits.bits(1) != 0;
        boolean alphaFlag = bits.bits(1) != 0;
        boolean explicitCicp = bits.bits(1) != 0;
        boolean hdrFlag = bits.bits(1) != 0;
        boolean iccFlag = bits.bits(1) != 0;
        boolean exifFlag = bits.bits(1) != 0;
        boolean xmpFlag = bits.bits(1) != 0;
        int chroma = bits.bits(2);
        int orientation = bits.bits(3) + 1;
        boolean largeDims = bits.bits(1) != 0;
        int dimensionBitsPos = bits.bitPos;
        int width = bits.bits(largeDims ? 15 : 7) + 1;
        int height = bits.bits(largeDims ? 15 : 7) + 1;
        boolean legacyFlags = false;
        if (largeDims && (width == 32768 || height == 32768 || width == 32767 || height == 32767)) {
            bits.bitPos = dimensionBitsPos;
            bits.error = false;
            largeDims = false;
            legacyFlags = true;
            width = bits.bits(7) + 1;
            height = bits.bits(7) + 1;
        }

        if (version != 0 || floatFlag || hdrFlag) {
            ctx.error(Heic.Severity.ERROR, "unsupported mini features (version, float, or HDR gain map)");
            return -1;
        }
        if (width <= 0 || height <= 0 || width > ctx.limits.maxWidth
            || height > ctx.limits.maxHeight
            || (long) width * height > ctx.limits.maxPixels)
            return -1;

        if (chroma == 1 || chroma == 2) bits.bits(1);
        if (chroma == 1) bits.bits(1);
        if (bits.bits(1) != 0) bits.bits(3); // bitDepth
        if (alphaFlag) bits.bits(1); /* premultiplied */

        int primaries, transfer, matrix;
        if (explicitCicp) {
            primaries = bits.bits(8);
            transfer = bits.bits(8);
            matrix = bits.bits(8);
        } else {
            primaries = iccFlag ? 2 : 1;
            transfer = iccFlag ? 2 : 13;
            matrix = chroma == 0 ? 2 : 6;
        }

        int itemType = c.minorBrand;
        int configType = 0;
        if (explicitCodecs) {
            itemType = bits.fcc();
            configType = bits.fcc();
        } else if (itemType == Heic.fcc('h', 'e', 'i', 'c') || itemType == Heic.fcc('h', 'e', 'i', 'x')) {
            itemType = Heic.TYPE_HVC1;
            configType = Heic.BOX_HVCC;
        } else if (itemType == Heic.fcc('a', 'v', 'i', 'f') || itemType == Heic.fcc('a', 'v', 'i', 's')) {
            itemType = Heic.TYPE_AV01;
            configType = Heic.BOX_AV1C;
        }
        if ((itemType != Heic.TYPE_HVC1 && itemType != Heic.TYPE_AV01)
            || (configType != Heic.BOX_HVCC && configType != Heic.BOX_AV1C)) {
            ctx.error(Heic.Severity.ERROR, "mini codec brand is unsupported");
            return -1;
        }

        boolean largeMetadata = false;
        if (iccFlag || exifFlag || xmpFlag) largeMetadata = bits.bits(1) != 0;
        boolean largeConfig = bits.bits(1) != 0;
        boolean largeData = bits.bits(1) != 0;
        if (legacyFlags) {
            largeMetadata = !largeMetadata;
            largeConfig = !largeConfig;
            largeData = !largeData;
        }
        int iccSize = iccFlag ? bits.bits(largeMetadata ? 20 : 10) + 1 : 0;
        int mainConfigSize = bits.bits(largeConfig ? 12 : 3);
        int mainDataSize = bits.bits(largeData ? 28 : 15) + 1;
        int alphaDataSize = alphaFlag ? bits.bits(largeData ? 28 : 15) : 0;
        int alphaConfigSize = (alphaFlag && alphaDataSize > 0) ? bits.bits(largeConfig ? 12 : 3) : 0;
        boolean metadataCompressed = (exifFlag || xmpFlag) && (bits.bits(1) != 0);
        int exifSize = exifFlag ? bits.bits(largeMetadata ? 20 : 10) + 1 : 0;
        int xmpSize = xmpFlag ? bits.bits(largeMetadata ? 20 : 10) + 1 : 0;
        if (bits.error) return -1;
        bits.bitPos = (bits.bitPos + 7) & ~7;
        int pos = bits.bitPos / 8;

        long required = (long) mainConfigSize + alphaConfigSize + iccSize
                      + alphaDataSize + mainDataSize + exifSize + xmpSize;
        if (pos > box.contentLen || required > box.contentLen - pos)
            return -1;
        if (iccSize > Heic.MAX_ICC_SIZE) return -1;
        if (metadataCompressed) {
            ctx.error(Heic.Severity.WARNING, "compressed mini EXIF/XMP is not exposed");
            exifFlag = xmpFlag = false;
            exifSize = xmpSize = 0;
        }

        int mainConfigOff = pos; pos += mainConfigSize;
        int alphaConfigOff = 0, iccOff = 0, alphaDataOff = 0, exifOff = 0, xmpOff = 0;
        if (alphaFlag && alphaDataSize > 0) {
            alphaConfigOff = pos;
            pos += alphaConfigSize;
        }
        if (iccFlag) {
            iccOff = pos;
            pos += iccSize;
        }
        if (alphaFlag && alphaDataSize > 0) {
            alphaDataOff = pos;
            pos += alphaDataSize;
        }
        int mainDataOff = pos; pos += mainDataSize;
        if (exifFlag) { exifOff = pos; pos += exifSize; }
        if (xmpFlag) { xmpOff = pos; pos += xmpSize; }

        int nItems = 1 + (alphaFlag && alphaDataSize > 0 ? 1 : 0)
                       + (exifFlag ? 1 : 0) + (xmpFlag ? 1 : 0);
        int nLocs = nItems;
        int nAssocs = 1 + (alphaFlag && alphaDataSize > 0 ? 1 : 0);
        int nRefs = (alphaFlag && alphaDataSize > 0 ? 1 : 0)
                    + (exifFlag ? 1 : 0) + (xmpFlag ? 1 : 0);

        c.itemInfos = new Heic.ItemInfo[nItems];
        for (int i = 0; i < nItems; i++) c.itemInfos[i] = new Heic.ItemInfo();
        c.itemLocations = new Heic.ItemLoc[nLocs];
        for (int i = 0; i < nLocs; i++) c.itemLocations[i] = new Heic.ItemLoc();
        c.properties = new Heic.Property[10];
        c.propertyAssociations = new Heic.Ipma[nAssocs];
        for (int i = 0; i < nAssocs; i++) c.propertyAssociations[i] = new Heic.Ipma();
        c.itemReferences = new Heic.Iref[nRefs];
        for (int i = 0; i < nRefs; i++) c.itemReferences[i] = new Heic.Iref();

        c.nItemInfos = nItems;
        c.nItemLocations = nLocs;
        c.nPropertyAssociations = nAssocs;
        c.nItemReferences = nRefs;

        int infoI = 0, locI = 0, refI = 0;
        c.primaryItemId = 1;
        c.itemInfos[infoI].itemId = 1;
        c.itemInfos[infoI++].itemType = itemType;
        miniMakeLocation(c.itemLocations[locI++], 1, box.contentOff + mainDataOff, mainDataSize);

        Box cfgBox = new Box();
        cfgBox.data = box.data;
        cfgBox.contentOff = box.contentOff + mainConfigOff;
        cfgBox.contentLen = mainConfigSize;
        Heic.Property p = new Heic.Property();
        if (itemType == Heic.TYPE_HVC1) {
            if (parseHvcc(ctx, cfgBox, p.hvcc) != 0) return -1;
            p.kind = Heic.PropKind.HVCC;
        } else {
            if (parseAv1c(ctx, cfgBox, p.av1c) != 0) return -1;
            p.kind = Heic.PropKind.AV1C;
        }
        int mainCfgIdx = miniAddProperty(c, p);
        int[] mainProps = new int[10];
        int[] nMainProps = {0};
        int[] alphaProps = new int[10];
        int[] nAlphaProps = {0};
        mainProps[nMainProps[0]++] = mainCfgIdx;

        p = new Heic.Property();
        p.kind = Heic.PropKind.ISPE;
        p.ispe.width = width;
        p.ispe.height = height;
        int ispeIdx = miniAddProperty(c, p);
        mainProps[nMainProps[0]++] = ispeIdx;

        if (iccFlag) {
            p = new Heic.Property();
            p.kind = Heic.PropKind.COLR;
            p.colr.kind = Heic.ColrKind.ICC;
            p.colr.icc = Arrays.copyOfRange(box.data, box.contentOff + iccOff, box.contentOff + iccOff + iccSize);
            int idx = miniAddProperty(c, p);
            mainProps[nMainProps[0]++] = idx;
        }
        p = new Heic.Property();
        p.kind = Heic.PropKind.COLR;
        p.colr.kind = Heic.ColrKind.NCLX;
        p.colr.colorPrimaries = primaries;
        p.colr.transferCharacteristics = transfer;
        p.colr.matrixCoefficients = matrix;
        p.colr.fullRange = fullRange;
        int idx = miniAddProperty(c, p);
        mainProps[nMainProps[0]++] = idx;

        if (alphaFlag && alphaDataSize > 0) {
            c.itemInfos[infoI].itemId = 2;
            c.itemInfos[infoI].itemType = itemType;
            c.itemInfos[infoI++].hidden = true;
            miniMakeLocation(c.itemLocations[locI++], 2, box.contentOff + alphaDataOff, alphaDataSize);
            cfgBox.contentOff = alphaConfigSize > 0
                ? box.contentOff + alphaConfigOff
                : box.contentOff + mainConfigOff;
            cfgBox.contentLen = alphaConfigSize > 0 ? alphaConfigSize : mainConfigSize;
            p = new Heic.Property();
            if (itemType == Heic.TYPE_HVC1) {
                if (parseHvcc(ctx, cfgBox, p.hvcc) != 0) return -1;
                p.kind = Heic.PropKind.HVCC;
            } else {
                if (parseAv1c(ctx, cfgBox, p.av1c) != 0) return -1;
                p.kind = Heic.PropKind.AV1C;
            }
            int alphaCfgIdx = miniAddProperty(c, p);
            alphaProps[nAlphaProps[0]++] = alphaCfgIdx;
            alphaProps[nAlphaProps[0]++] = ispeIdx;
            p = new Heic.Property();
            p.kind = Heic.PropKind.AUXC;
            p.auxc.auxType = "urn:mpeg:mpegB:cicp:systems:auxiliary:alpha";
            idx = miniAddProperty(c, p);
            alphaProps[nAlphaProps[0]++] = idx;
        }

        miniSetOrientationProps(c, orientation, mainProps, nMainProps,
                                alphaFlag && alphaDataSize > 0 ? alphaProps : null,
                                nAlphaProps);
        miniMakeAssoc(c.propertyAssociations[0], 1, mainProps, nMainProps[0]);
        if (alphaFlag && alphaDataSize > 0) {
            miniMakeAssoc(c.propertyAssociations[1], 2, alphaProps, nAlphaProps[0]);
            c.itemReferences[refI].refType = Heic.REF_AUXL;
            c.itemReferences[refI].fromItemId = 2;
            c.itemReferences[refI].toItemIds = new int[] {1};
            c.itemReferences[refI++].nTo = 1;
        }

        if (exifFlag) {
            c.itemInfos[infoI].itemId = 6;
            c.itemInfos[infoI++].itemType = Heic.TYPE_EXIF;
            miniMakeLocation(c.itemLocations[locI++], 6, box.contentOff + exifOff, exifSize);
        }
        if (xmpFlag) {
            c.itemInfos[infoI].itemId = 7;
            c.itemInfos[infoI].itemType = Heic.TYPE_MIME;
            c.itemInfos[infoI++].contentType = "application/rdf+xml";
            miniMakeLocation(c.itemLocations[locI++], 7, box.contentOff + xmpOff, xmpSize);
        }
        while (refI < nRefs) {
            int from = exifFlag ? 6 : 7;
            if (exifFlag) exifFlag = false; else xmpFlag = false;
            c.itemReferences[refI].refType = Heic.REF_CDSC;
            c.itemReferences[refI].fromItemId = from;
            c.itemReferences[refI].toItemIds = new int[] {1};
            c.itemReferences[refI++].nTo = 1;
        }

        c.hasMeta = true;
        return 0;
    }

    private static int parsePitm(HeicContext ctx, Box b, HeifContainer c) {
        if (b.contentLen < 6) {
            ctx.error(Heic.Severity.ERROR, "pitm too short");
            return -1;
        }
        int version = b.data[b.contentOff] & 0xFF;
        if (version == 0)
            c.primaryItemId = Heic.rb16(b.data, b.contentOff + 4);
        else {
            if (b.contentLen < 8) return -1;
            c.primaryItemId = Heic.rb32(b.data, b.contentOff + 4);
        }
        return 0;
    }

    private static int parseIloc(HeicContext ctx, Box b, HeifContainer c, Heic.Abort ab) {
        byte[] content = b.data;
        int off = b.contentOff;
        int len = b.contentLen;
        if (len < 8) return -1;
        int version = content[off] & 0xFF;
        int offsetSize = (content[off + 4] >> 4) & 0xF;
        int lengthSize = content[off + 4] & 0xF;
        int baseOffsetSize = (content[off + 5] >> 4) & 0xF;
        int indexSize = version >= 1 ? (content[off + 5] & 0xF) : 0;
        int[] pos = {6};

        int itemCount;
        if (version < 2) {
            if (pos[0] + 2 > len) return -1;
            itemCount = Heic.rb16(content, off + pos[0]);
            pos[0] += 2;
        } else {
            if (pos[0] + 4 > len) return -1;
            itemCount = Heic.rb32(content, off + pos[0]);
            pos[0] += 4;
        }
        if (itemCount < 0 || itemCount > Heic.MAX_ITEMS) return -1;

        c.itemLocations = new Heic.ItemLoc[itemCount];
        c.nItemLocations = 0;

        for (int i = 0; i < itemCount; i++) {
            if (Heic.Abort.check(ab)) return -1;
            Heic.ItemLoc loc = new Heic.ItemLoc();
            c.itemLocations[i] = loc;
            if (version < 2) {
                if (pos[0] + 2 > len) break;
                loc.itemId = Heic.rb16(content, off + pos[0]);
                pos[0] += 2;
            } else {
                if (pos[0] + 4 > len) break;
                loc.itemId = Heic.rb32(content, off + pos[0]);
                pos[0] += 4;
            }
            if (version >= 1) {
                if (pos[0] + 2 > len) break;
                loc.constructionMethod = content[off + pos[0] + 1] & 0xF;
                pos[0] += 2;
            } else {
                loc.constructionMethod = 0;
            }
            if (pos[0] + 2 > len) break;
            pos[0] += 2; /* data_reference_index */
            loc.baseOffset = readSizedInt(content, off, len, pos, baseOffsetSize);
            if (pos[0] + 2 > len) break;
            int extentCount = Heic.rb16(content, off + pos[0]);
            pos[0] += 2;
            if (extentCount > Heic.MAX_EXTENTS_PER_ITEM) return -1;
            loc.extents = new Heic.Extent[extentCount];
            loc.nExtents = extentCount;
            for (int e = 0; e < extentCount; e++) {
                loc.extents[e] = new Heic.Extent();
                if (indexSize != 0) readSizedInt(content, off, len, pos, indexSize);
                loc.extents[e].offset = readSizedInt(content, off, len, pos, offsetSize);
                loc.extents[e].length = readSizedInt(content, off, len, pos, lengthSize);
            }
            c.nItemLocations = i + 1;
        }
        return 0;
    }

    private static int parseInfe(Box b, Heic.ItemInfo info) {
        byte[] content = b.data;
        int off = b.contentOff;
        int len = b.contentLen;
        if (len < 8) return -1;
        int version = content[off] & 0xFF;
        int flags = ((content[off + 1] & 0xFF) << 16) | ((content[off + 2] & 0xFF) << 8) | (content[off + 3] & 0xFF);
        info.hidden = (flags & 1) != 0;
        int pos = 4;
        if (version < 3) {
            if (pos + 2 > len) return -1;
            info.itemId = Heic.rb16(content, off + pos);
            pos += 2;
        } else {
            if (pos + 4 > len) return -1;
            info.itemId = Heic.rb32(content, off + pos);
            pos += 4;
        }
        if (pos + 2 > len) return -1;
        pos += 2; /* protection_index */
        if (version >= 2) {
            if (pos + 4 > len) return -1;
            info.itemType = Heic.readFcc(content, off + pos);
            pos += 4;
        }
        if (pos >= len) {
            info.itemName = "";
            info.contentType = "";
            return 0;
        }
        int nameEnd = 0;
        while (pos + nameEnd < len && content[off + pos + nameEnd] != 0) nameEnd++;
        if (nameEnd > Heic.MAX_STRING_LEN) return -1;
        info.itemName = dupCstrZ(content, off + pos, nameEnd + 1);
        pos += nameEnd + (pos + nameEnd < len ? 1 : 0);
        if (pos < len) {
            int ctEnd = 0;
            while (pos + ctEnd < len && content[off + pos + ctEnd] != 0) ctEnd++;
            if (ctEnd > Heic.MAX_STRING_LEN) return -1;
            info.contentType = dupCstrZ(content, off + pos, ctEnd + 1);
        } else {
            info.contentType = "";
        }
        if (info.itemName == null || info.contentType == null) return -1;
        return 0;
    }

    private static int parseIinf(HeicContext ctx, Box b, HeifContainer c, Heic.Abort ab) {
        byte[] content = b.data;
        int off = b.contentOff;
        int len = b.contentLen;
        if (len < 6) return -1;
        int version = content[off] & 0xFF;
        int pos = 4;
        int entryCount;
        if (version == 0) {
            if (pos + 2 > len) return -1;
            entryCount = Heic.rb16(content, off + pos);
            pos += 2;
        } else {
            if (pos + 4 > len) return -1;
            entryCount = Heic.rb32(content, off + pos);
            pos += 4;
        }
        if (entryCount < 0 || entryCount > Heic.MAX_ITEMS) return -1;
        c.itemInfos = new Heic.ItemInfo[entryCount];
        c.nItemInfos = 0;

        BoxIter it = new BoxIter();
        it.init(content, off + pos, len - pos);
        Box child = new Box();
        while (boxIterNext(it, child)) {
            if (Heic.Abort.check(ab)) return -1;
            if (child.type != Heic.BOX_INFE) continue;
            Heic.ItemInfo info = new Heic.ItemInfo();
            if (parseInfe(child, info) != 0) continue;
            if (c.nItemInfos >= entryCount) break;
            c.itemInfos[c.nItemInfos++] = info;
        }
        return 0;
    }

    private static int parseIspe(Box b, Heic.Ispe out) {
        if (b.contentLen < 12) return -1;
        out.width = Heic.rb32(b.data, b.contentOff + 4);
        out.height = Heic.rb32(b.data, b.contentOff + 8);
        if (out.width <= 0 || out.height <= 0) return -1;
        return 0;
    }

    private static int parseHvcc(HeicContext ctx, Box b, Heic.Hvcc out) {
        byte[] content = b.data;
        int off = b.contentOff;
        int len = b.contentLen;
        if (len < 23) return -1;
        out.configVersion = content[off] & 0xFF;
        out.generalProfileSpace = (content[off + 1] >> 6) & 3;
        out.generalTierFlag = ((content[off + 1] >> 5) & 1) != 0;
        out.generalProfileIdc = content[off + 1] & 0x1F;
        out.generalProfileCompatibilityFlags = Heic.rb32(content, off + 2);
        out.generalConstraintIndicatorFlags =
            ((content[off + 6] & 0xFFL) << 40) | ((content[off + 7] & 0xFFL) << 32) |
            ((content[off + 8] & 0xFFL) << 24) | ((content[off + 9] & 0xFFL) << 16) |
            ((content[off + 10] & 0xFFL) << 8) | (content[off + 11] & 0xFFL);
        out.generalLevelIdc = content[off + 12] & 0xFF;
        out.chromaFormat = content[off + 16] & 3;
        out.bitDepthLumaMinus8 = content[off + 17] & 7;
        out.bitDepthChromaMinus8 = content[off + 18] & 7;
        out.lengthSizeMinusOne = content[off + 21] & 3;
        if (out.lengthSizeMinusOne == 2) return -1;
        int numArrays = content[off + 22] & 0xFF;
        int pos = 23;

        int nNals = 0, cap = 8;
        byte[][] nals = new byte[cap][];

        for (int a = 0; a < numArrays; a++) {
            if (pos + 3 > len) break;
            pos += 1; /* nal type */
            int numNalus = Heic.rb16(content, off + pos);
            pos += 2;
            for (int n = 0; n < numNalus; n++) {
                if (pos + 2 > len) break;
                int naluLen = Heic.rb16(content, off + pos);
                pos += 2;
                if (pos + naluLen > len) break;
                if (nNals >= cap) {
                    cap *= 2;
                    nals = Arrays.copyOf(nals, cap);
                }
                byte[] copy = Arrays.copyOfRange(content, off + pos, off + pos + naluLen);
                nals[nNals++] = copy;
                pos += naluLen;
            }
        }
        out.nalUnits = nals;
        out.nNalUnits = nNals;
        return 0;
    }

    private static int parseAv1c(HeicContext ctx, Box b, Heic.Av1c out) {
        byte[] c = b.data;
        int off = b.contentOff;
        int len = b.contentLen;
        if (len < 4) return -1;
        out.seqProfile = (c[off + 1] >> 5) & 7;
        out.seqLevelIdx0 = c[off + 1] & 0x1F;
        out.highBitdepth = ((c[off + 2] >> 6) & 1) != 0;
        out.twelveBit = ((c[off + 2] >> 5) & 1) != 0;
        out.monochrome = ((c[off + 2] >> 4) & 1) != 0;
        out.chromaSubsamplingX = ((c[off + 2] >> 3) & 1) != 0;
        out.chromaSubsamplingY = ((c[off + 2] >> 2) & 1) != 0;
        if (len > 4) {
            out.configObus = Arrays.copyOfRange(c, off + 4, off + len);
        }
        return 0;
    }

    private static int parseColr(Box b, Heic.Colr out) {
        if (b.contentLen < 4) return -1;
        int ct = Heic.readFcc(b.data, b.contentOff);
        if (ct == Heic.fcc('n', 'c', 'l', 'x')) {
            if (b.contentLen < 11) return -1;
            out.kind = Heic.ColrKind.NCLX;
            out.colorPrimaries = Heic.rb16(b.data, b.contentOff + 4);
            out.transferCharacteristics = Heic.rb16(b.data, b.contentOff + 6);
            out.matrixCoefficients = Heic.rb16(b.data, b.contentOff + 8);
            out.fullRange = ((b.data[b.contentOff + 10] & 0xFF) >> 7) != 0;
            return 0;
        }
        if (ct == Heic.fcc('p', 'r', 'o', 'f') || ct == Heic.fcc('r', 'i', 'c', 'c')) {
            int iccLen = b.contentLen - 4;
            if (iccLen > Heic.MAX_ICC_SIZE) return -1;
            out.kind = Heic.ColrKind.ICC;
            out.icc = Arrays.copyOfRange(b.data, b.contentOff + 4, b.contentOff + 4 + iccLen);
            return 0;
        }
        return -1;
    }

    private static int parseClap(Box b, Heic.Clap out) {
        byte[] c = b.data;
        int off = b.contentOff;
        if (b.contentLen < 32) return -1;
        out.widthN = Heic.rb32(c, off);
        out.widthD = Heic.rb32(c, off + 4);
        out.heightN = Heic.rb32(c, off + 8);
        out.heightD = Heic.rb32(c, off + 12);
        out.horizOffN = Heic.rb32(c, off + 16);
        out.horizOffD = Heic.rb32(c, off + 20);
        out.vertOffN = Heic.rb32(c, off + 24);
        out.vertOffD = Heic.rb32(c, off + 28);
        if (out.widthD == 0 || out.heightD == 0 || out.horizOffD == 0 || out.vertOffD == 0)
            return -1;
        return 0;
    }

    private static int parseIrot(Box b, Heic.Irot out) {
        if (b.contentLen < 1) return -1;
        switch (b.data[b.contentOff] & 3) {
        case 0: out.angle = 0; break;
        case 1: out.angle = 270; break; /* 90 CCW */
        case 2: out.angle = 180; break;
        case 3: out.angle = 90; break;
        }
        return 0;
    }

    private static int parseImir(Box b, Heic.Imir out) {
        if (b.contentLen < 1) return -1;
        out.axis = b.data[b.contentOff] & 1;
        return 0;
    }

    private static int parseAuxc(Box b, Heic.Auxc out) {
        if (b.contentLen < 5) return -1;
        int dataOff = b.contentOff + 4;
        int dlen = b.contentLen - 4;
        int end = 0;
        while (end < dlen && b.data[dataOff + end] != 0) end++;
        if (end > Heic.MAX_STRING_LEN) return -1;
        out.auxType = dupCstrZ(b.data, dataOff, end + 1);
        if (out.auxType == null) return -1;
        if (end + 1 < dlen) {
            out.subtypeData = Arrays.copyOfRange(b.data, dataOff + end + 1, dataOff + dlen);
        }
        return 0;
    }

    private static int parseUncc(Box b, Heic.Uncc out) {
        byte[] c = b.data;
        int off = b.contentOff;
        int len = b.contentLen;
        int pos = 4;
        if (len < 12) return -1;
        out.profile = Heic.rb32(c, off + pos);
        pos += 4;
        int ncomp = Heic.rb32(c, off + pos);
        pos += 4;
        if (ncomp <= 0 || ncomp > 16) return -1;
        out.components = new Heic.UnccComp[ncomp];
        out.nComponents = ncomp;
        for (int i = 0; i < ncomp; i++) {
            if (pos + 5 > len) return -1;
            out.components[i] = new Heic.UnccComp();
            out.components[i].componentIndex = Heic.rb16(c, off + pos);
            pos += 2;
            out.components[i].componentBitDepthMinusOne = c[off + pos++] & 0xFF;
            out.components[i].componentFormat = c[off + pos++] & 0xFF;
            out.components[i].componentAlignSize = c[off + pos++] & 0xFF;
        }
        if (pos + 4 <= len) {
            out.samplingType = c[off + pos++] & 0xFF;
            out.interleaveType = c[off + pos++] & 0xFF;
            out.blockSize = c[off + pos++] & 0xFF;
            int flags = c[off + pos++] & 0xFF;
            out.componentsLittleEndian = (flags & 0x80) != 0;
            out.blockPadLsb = (flags & 0x40) != 0;
            out.blockLittleEndian = (flags & 0x20) != 0;
            out.blockReversed = (flags & 0x10) != 0;
            out.padUnknown = (flags & 0x08) != 0;
        }
        if (pos + 4 <= len) {
            out.pixelSize = Heic.rb32(c, off + pos);
            pos += 4;
        }
        if (pos + 4 <= len) {
            out.rowAlignSize = Heic.rb32(c, off + pos);
            pos += 4;
        }
        if (pos + 4 <= len) {
            out.tileAlignSize = Heic.rb32(c, off + pos);
            pos += 4;
        }
        if (pos + 4 <= len) {
            out.numTileColsMinusOne = Heic.rb32(c, off + pos);
            pos += 4;
        }
        if (pos + 4 <= len) {
            out.numTileRowsMinusOne = Heic.rb32(c, off + pos);
        }
        return 0;
    }

    private static int parseCmpc(Box b, Heic.Cmpc out) {
        if (b.contentLen < 9) return -1;
        out.compressionType = Heic.readFcc(b.data, b.contentOff + 4);
        out.unitType = b.data[b.contentOff + 8] & 0xFF;
        if (out.unitType > 4) return -1;
        return 0;
    }

    private static final int[] ICEF_OFFSET_BITS = {0, 16, 24, 32, 64};
    private static final int[] ICEF_SIZE_BITS   = {8, 16, 24, 32, 64};

    private static long icefReadBits(byte[] p, int off, int len, int[] bitpos, int nbits) {
        long v = 0;
        for (int i = 0; i < nbits; i++) {
            int bp = bitpos[0] + i;
            int byteIdx = bp / 8;
            int bit = 7 - (bp % 8);
            if (byteIdx >= len) return 0;
            v = (v << 1) | (((p[off + byteIdx] & 0xFF) >> bit) & 1);
        }
        bitpos[0] += nbits;
        return v;
    }

    private static int parseIcef(Box b, Heic.Icef out) {
        if (b.contentLen < 9) return -1;
        byte[] c = b.data;
        int off = b.contentOff + 4;
        int len = b.contentLen - 4;
        int codes = c[off] & 0xFF;
        int offCode = (codes >> 5) & 7;
        int szCode = (codes >> 2) & 7;
        if (offCode > 4 || szCode > 4) return -1;
        int offBits = ICEF_OFFSET_BITS[offCode];
        int szBits = ICEF_SIZE_BITS[szCode];
        if (len < 5) return -1;
        int n = Heic.rb32(c, off + 1);
        if (n < 0 || n > 1000000) return -1;
        int[] bitpos = {40};
        if (n == 0) return 0;
        out.units = new Heic.IcefUnit[n];
        out.nUnits = n;
        long implied = 0;
        for (int i = 0; i < n; i++) {
            long uOff = (offCode == 0) ? implied : icefReadBits(c, off, len, bitpos, offBits);
            long uSz = icefReadBits(c, off, len, bitpos, szBits);
            if (bitpos[0] / 8 > len) return -1;
            out.units[i] = new Heic.IcefUnit();
            out.units[i].offset = uOff;
            out.units[i].size = uSz;
            if (offCode == 0) implied += uSz;
        }
        return 0;
    }

    private static int parseCmpd(Box b, Heic.Cmpd out) {
        byte[] c = b.data;
        int off = b.contentOff;
        int len = b.contentLen;
        if (len < 4) return -1;
        int n = Heic.rb32(c, off);
        int pos = 4;
        if (n <= 0 || n > 16) return -1;
        out.types = new int[n];
        out.nTypes = n;
        for (int i = 0; i < n; i++) {
            if (pos + 2 > len) return -1;
            out.types[i] = Heic.rb16(c, off + pos);
            pos += 2;
            if (out.types[i] >= 0x8000) {
                while (pos < len && c[off + pos] != 0) pos++;
                if (pos < len) pos++;
            }
        }
        return 0;
    }

    private static int parseIpco(HeicContext ctx, Box b, HeifContainer c, Heic.Abort ab) {
        BoxIter it = new BoxIter();
        it.init(b.data, b.contentOff, b.contentLen);
        Box child = new Box();
        int n = 0, cap = 16;
        Heic.Property[] props = new Heic.Property[cap];

        while (boxIterNext(it, child)) {
            if (Heic.Abort.check(ab)) return -1;
            if (n >= Heic.MAX_PROPERTIES) return -1;
            Heic.Property prop = new Heic.Property();
            prop.kind = Heic.PropKind.UNKNOWN;
            if (child.type == Heic.BOX_ISPE) {
                if (parseIspe(child, prop.ispe) == 0) prop.kind = Heic.PropKind.ISPE;
            } else if (child.type == Heic.BOX_HVCC || child.type == Heic.BOX_HVCB) {
                if (parseHvcc(ctx, child, prop.hvcc) == 0) prop.kind = Heic.PropKind.HVCC;
            } else if (child.type == Heic.BOX_AV1C) {
                if (parseAv1c(ctx, child, prop.av1c) == 0) prop.kind = Heic.PropKind.AV1C;
            } else if (child.type == Heic.BOX_COLR) {
                if (parseColr(child, prop.colr) == 0) prop.kind = Heic.PropKind.COLR;
            } else if (child.type == Heic.BOX_CLAP) {
                if (parseClap(child, prop.clap) == 0) prop.kind = Heic.PropKind.CLAP;
            } else if (child.type == Heic.BOX_IROT) {
                if (parseIrot(child, prop.irot) == 0) prop.kind = Heic.PropKind.IROT;
            } else if (child.type == Heic.BOX_IMIR) {
                if (parseImir(child, prop.imir) == 0) prop.kind = Heic.PropKind.IMIR;
            } else if (child.type == Heic.BOX_AUXC) {
                if (parseAuxc(child, prop.auxc) == 0) prop.kind = Heic.PropKind.AUXC;
            } else if (child.type == Heic.BOX_UNCC) {
                if (parseUncc(child, prop.uncc) == 0) prop.kind = Heic.PropKind.UNCC;
            } else if (child.type == Heic.BOX_CMPC) {
                if (parseCmpc(child, prop.cmpc) == 0) prop.kind = Heic.PropKind.CMPC;
            } else if (child.type == Heic.BOX_CMPD) {
                if (parseCmpd(child, prop.cmpd) == 0) prop.kind = Heic.PropKind.CMPD;
            } else if (child.type == Heic.BOX_ICEF) {
                if (parseIcef(child, prop.icef) == 0) prop.kind = Heic.PropKind.ICEF;
            }
            if (n >= cap) {
                cap *= 2;
                props = Arrays.copyOf(props, cap);
            }
            props[n++] = prop;
        }
        c.properties = props;
        c.nProperties = n;
        return 0;
    }

    private static int parseIpma(Box b, HeifContainer c, Heic.Abort ab) {
        byte[] content = b.data;
        int off = b.contentOff;
        int len = b.contentLen;
        if (len < 8) return -1;
        int version = content[off] & 0xFF;
        int flags = ((content[off + 1] & 0xFF) << 16) | ((content[off + 2] & 0xFF) << 8) | (content[off + 3] & 0xFF);
        int pos = 4;
        int entryCount = Heic.rb32(content, off + pos);
        pos += 4;
        if (entryCount < 0 || entryCount > Heic.MAX_ITEMS) return -1;

        c.propertyAssociations = new Heic.Ipma[entryCount];
        c.nPropertyAssociations = 0;

        for (int e = 0; e < entryCount; e++) {
            if (Heic.Abort.check(ab)) return -1;
            Heic.Ipma a = new Heic.Ipma();
            c.propertyAssociations[e] = a;
            if (version < 1) {
                if (pos + 2 > len) break;
                a.itemId = Heic.rb16(content, off + pos);
                pos += 2;
            } else {
                if (pos + 4 > len) break;
                a.itemId = Heic.rb32(content, off + pos);
                pos += 4;
            }
            if (pos >= len) break;
            int assocCount = content[off + pos++] & 0xFF;
            a.propIndices = new int[assocCount];
            a.essential = new boolean[assocCount];
            a.nProps = 0;
            for (int k = 0; k < assocCount; k++) {
                if ((flags & 1) != 0) {
                    if (pos + 2 > len) break;
                    int val = Heic.rb16(content, off + pos);
                    pos += 2;
                    a.essential[a.nProps] = ((val >> 15) & 1) != 0;
                    a.propIndices[a.nProps] = val & 0x7FFF;
                } else {
                    if (pos >= len) break;
                    int val = content[off + pos++] & 0xFF;
                    a.essential[a.nProps] = ((val >> 7) & 1) != 0;
                    a.propIndices[a.nProps] = val & 0x7F;
                }
                a.nProps++;
            }
            c.nPropertyAssociations = e + 1;
        }
        return 0;
    }

    private static int parseIprp(HeicContext ctx, Box b, HeifContainer c, Heic.Abort ab) {
        BoxIter it = new BoxIter();
        it.init(b.data, b.contentOff, b.contentLen);
        Box child = new Box();
        while (boxIterNext(it, child)) {
            if (Heic.Abort.check(ab)) return -1;
            if (child.type == Heic.BOX_IPCO) {
                if (parseIpco(ctx, child, c, ab) != 0) return -1;
            } else if (child.type == Heic.BOX_IPMA) {
                if (parseIpma(child, c, ab) != 0) return -1;
            }
        }
        return 0;
    }

    private static int parseIref(Box b, HeifContainer c, Heic.Abort ab) {
        byte[] content = b.data;
        int off = b.contentOff;
        int len = b.contentLen;
        if (len < 4) return -1;
        int version = content[off] & 0xFF;
        BoxIter it = new BoxIter();
        it.init(content, off + 4, len - 4);
        Box child = new Box();
        int n = 0, cap = 8;
        Heic.Iref[] refs = new Heic.Iref[cap];

        while (boxIterNext(it, child)) {
            byte[] data = child.data;
            int cOff = child.contentOff;
            int dlen = child.contentLen;
            int pos = 0;
            int idSize = version == 0 ? 2 : 4;
            while (pos < dlen) {
                if (Heic.Abort.check(ab)) return -1;
                if (n >= Heic.MAX_REFERENCES) return -1;
                Heic.Iref r = new Heic.Iref();
                r.refType = child.type;
                if (pos + idSize > dlen) break;
                r.fromItemId = idSize == 2 ? Heic.rb16(data, cOff + pos) : Heic.rb32(data, cOff + pos);
                pos += idSize;
                if (pos + 2 > dlen) break;
                int refCount = Heic.rb16(data, cOff + pos);
                pos += 2;
                if (refCount > Heic.MAX_REFS_PER_ENTRY) return -1;
                r.toItemIds = new int[refCount];
                for (int t = 0; t < refCount; t++) {
                    if (pos + idSize > dlen) break;
                    r.toItemIds[r.nTo++] = idSize == 2 ? Heic.rb16(data, cOff + pos) : Heic.rb32(data, cOff + pos);
                    pos += idSize;
                }
                if (n >= cap) {
                    cap *= 2;
                    refs = Arrays.copyOf(refs, cap);
                }
                refs[n++] = r;
            }
        }
        c.itemReferences = refs;
        c.nItemReferences = n;
        return 0;
    }

    /* ---- image sequences (moov/trak) ---- */

    private static final int HEIC_SEQ_MAX_TRACKS = 16;
    private static final int HEIC_SEQ_MAX_ENTRIES = Heic.MAX_ITEMS;

    private static final class SeqStsc {
        int firstChunk;
        int samplesPerChunk;
        int sampleDescIdx;
    }

    private static final class SeqStts {
        int count;
        int delta;
    }

    private static final class SeqCtts {
        int count;
        long offset;
    }

    private static final class SeqEdit {
        long segmentDuration;
        long mediaTime;
        short rateInteger;
        short rateFraction;
    }

    private static final class SeqTrack {
        int trackId;
        int auxForTrackId;
        int width, height;
        int handlerType;
        int mediaTimescale;
        long mediaDuration;
        Heic.Hvcc hvcc = new Heic.Hvcc();
        Heic.Av1c av1c = new Heic.Av1c();
        Heic.Colr colr = new Heic.Colr();
        boolean hasHvcc;
        boolean hasAv1c;
        boolean hasColr;
        boolean isAlpha;
        int uniformSampleSize;
        int sampleCount;
        int[] sampleSizes;
        long[] chunkOffsets;
        int nChunkOffsets;
        SeqStsc[] sampleToChunk;
        int nSampleToChunk;
        int[] syncSamples;
        int nSyncSamples;
        SeqStts[] timeToSample;
        int nTimeToSample;
        SeqCtts[] compositionOffsets;
        int nCompositionOffsets;
        SeqEdit[] edits;
        int nEdits;
        boolean editRepeat;
    }

    private static boolean seqIsAlphaUrn(String s) {
        return "urn:mpeg:mpegB:cicp:systems:auxiliary:alpha".equals(s) ||
               "urn:mpeg:hevc:2015:auxid:1".equals(s) ||
               "urn:mpeg:avc:2015:auxid:1".equals(s);
    }

    private static int seqParseDurationHeader(Box b, int[] timescale, long[] duration) {
        byte[] p = b.data;
        int off = b.contentOff;
        if (b.contentLen < 4) return -1;
        int ver = p[off] & 0xFF;
        if (ver == 0) {
            if (b.contentLen < 20) return -1;
            timescale[0] = Heic.rb32(p, off + 12);
            duration[0] = Heic.rb32u(p, off + 16);
        } else if (ver == 1) {
            if (b.contentLen < 32) return -1;
            timescale[0] = Heic.rb32(p, off + 20);
            duration[0] = Heic.rb64(p, off + 24);
        } else {
            return -1;
        }
        return timescale[0] != 0 ? 0 : -1;
    }

    private static int seqParseMdhd(Box b, SeqTrack t) {
        int[] ts = new int[1];
        long[] dur = new long[1];
        if (seqParseDurationHeader(b, ts, dur) != 0) return -1;
        t.mediaTimescale = ts[0];
        t.mediaDuration = dur[0];
        return 0;
    }

    private static int seqParseElst(Box b, SeqTrack t) {
        if (b.contentLen < 8 || t.edits != null) return -1;
        int off = b.contentOff;
        int version = b.data[off] & 0xFF;
        if (version != 0 && version != 1) return -1;
        t.editRepeat = (b.data[off + 3] & 1) != 0;
        int count = Heic.rb32(b.data, off + 4);
        int unit = version != 0 ? 20 : 12;
        if (count <= 0 || count > HEIC_SEQ_MAX_ENTRIES || count > (b.contentLen - 8) / unit)
            return -1;
        t.edits = new SeqEdit[count];
        t.nEdits = count;
        int pos = 8;
        for (int i = 0; i < count; i++, pos += unit) {
            SeqEdit e = new SeqEdit();
            t.edits[i] = e;
            if (version != 0) {
                e.segmentDuration = Heic.rb64(b.data, off + pos);
                e.mediaTime = Heic.rb64(b.data, off + pos + 8);
                e.rateInteger = (short) Heic.rb16(b.data, off + pos + 16);
                e.rateFraction = (short) Heic.rb16(b.data, off + pos + 18);
            } else {
                e.segmentDuration = Heic.rb32u(b.data, off + pos);
                e.mediaTime = Heic.rb32(b.data, off + pos + 4);
                e.rateInteger = (short) Heic.rb16(b.data, off + pos + 8);
                e.rateFraction = (short) Heic.rb16(b.data, off + pos + 10);
            }
        }
        return 0;
    }

    private static int seqParseEdts(Box b, SeqTrack t) {
        BoxIter it = new BoxIter();
        it.init(b.data, b.contentOff, b.contentLen);
        Box child = new Box();
        while (boxIterNext(it, child)) {
            if (child.type == Heic.BOX_ELST)
                return seqParseElst(child, t);
        }
        return 0;
    }

    private static int seqParseTkhd(Box b, SeqTrack t) {
        byte[] p = b.data;
        int off = b.contentOff;
        if (b.contentLen < 4) return -1;
        int ver = p[off] & 0xFF;
        if (ver == 0) {
            if (b.contentLen < 84) return -1;
            t.trackId = Heic.rb32(p, off + 12);
            t.width = Heic.rb32(p, off + 76) >>> 16;
            t.height = Heic.rb32(p, off + 80) >>> 16;
        } else if (ver == 1) {
            if (b.contentLen < 96) return -1;
            t.trackId = Heic.rb32(p, off + 20);
            t.width = Heic.rb32(p, off + 88) >>> 16;
            t.height = Heic.rb32(p, off + 92) >>> 16;
        } else {
            return -1;
        }
        return 0;
    }

    private static int seqParseHdlr(Box b, SeqTrack t) {
        if (b.contentLen < 12) return -1;
        t.handlerType = Heic.readFcc(b.data, b.contentOff + 8);
        return 0;
    }

    private static int seqParseVisualEntry(HeicContext ctx, byte[] data, int off, int len,
                                           SeqTrack t, Heic.Abort ab) {
        if (len < 86) return -1;
        if (t.width == 0) t.width = Heic.rb16(data, off + 32);
        if (t.height == 0) t.height = Heic.rb16(data, off + 34);
        BoxIter it = new BoxIter();
        it.init(data, off + 86, len - 86);
        Box child = new Box();
        while (boxIterNext(it, child)) {
            if (Heic.Abort.check(ab)) return -1;
            if (child.type == Heic.BOX_HVCC && !t.hasHvcc) {
                if (parseHvcc(ctx, child, t.hvcc) != 0) return -1;
                t.hasHvcc = true;
            } else if (child.type == Heic.BOX_AV1C && !t.hasAv1c) {
                if (parseAv1c(ctx, child, t.av1c) != 0) return -1;
                t.hasAv1c = true;
            } else if (child.type == Heic.BOX_COLR && !t.hasColr) {
                if (parseColr(child, t.colr) == 0) t.hasColr = true;
            } else if (child.type == Heic.BOX_AUXI) {
                if (child.contentLen < 5 || child.data[child.contentOff] != 0) return -1;
                int nulIdx = -1;
                for (int k = 4; k < child.contentLen; k++) {
                    if (child.data[child.contentOff + k] == 0) {
                        nulIdx = k;
                        break;
                    }
                }
                if (nulIdx < 0) return -1;
                String urn = new String(child.data, child.contentOff + 4, nulIdx - 4, StandardCharsets.UTF_8);
                if (seqIsAlphaUrn(urn)) t.isAlpha = true;
            }
        }
        return 0;
    }

    private static int seqParseStsd(HeicContext ctx, Box b, SeqTrack t, Heic.Abort ab) {
        if (b.contentLen < 8) return -1;
        int count = Heic.rb32(b.data, b.contentOff + 4);
        if (count > 16) count = 16;
        int pos = 8;
        for (int i = 0; i < count; i++) {
            if (Heic.Abort.check(ab)) return -1;
            if (pos + 8 > b.contentLen) return -1;
            int size = Heic.rb32(b.data, b.contentOff + pos);
            int type = Heic.readFcc(b.data, b.contentOff + pos + 4);
            if (size < 8 || size > b.contentLen - pos) return -1;
            if (type == Heic.BOX_HVC1 || type == Heic.BOX_HEV1 || type == Heic.BOX_AV01)
                return seqParseVisualEntry(ctx, b.data, b.contentOff + pos, size, t, ab);
            pos += size;
        }
        return 0;
    }

    private static int seqParseStsz(Box b, SeqTrack t) {
        if (b.contentLen < 12 || t.sampleCount != 0 || t.sampleSizes != null || t.uniformSampleSize != 0)
            return -1;
        t.uniformSampleSize = Heic.rb32(b.data, b.contentOff + 4);
        t.sampleCount = Heic.rb32(b.data, b.contentOff + 8);
        if (t.sampleCount <= 0 || t.sampleCount > HEIC_SEQ_MAX_ENTRIES) return -1;
        if (t.uniformSampleSize != 0) return 0;
        int needed = 12 + t.sampleCount * 4;
        if (needed > b.contentLen) return -1;
        t.sampleSizes = new int[t.sampleCount];
        for (int i = 0; i < t.sampleCount; i++)
            t.sampleSizes[i] = Heic.rb32(b.data, b.contentOff + 12 + i * 4);
        return 0;
    }

    private static int seqParseChunkOffsets(Box b, SeqTrack t, boolean is64) {
        int unit = is64 ? 8 : 4;
        if (b.contentLen < 8 || t.chunkOffsets != null) return -1;
        int count = Heic.rb32(b.data, b.contentOff + 4);
        if (count <= 0 || count > HEIC_SEQ_MAX_ENTRIES) return -1;
        int needed = 8 + count * unit;
        if (needed > b.contentLen) return -1;
        t.chunkOffsets = new long[count];
        t.nChunkOffsets = count;
        for (int i = 0; i < count; i++) {
            int p = b.contentOff + 8 + i * unit;
            t.chunkOffsets[i] = is64 ? Heic.rb64(b.data, p) : Heic.rb32u(b.data, p);
        }
        return 0;
    }

    private static int seqParseStsc(Box b, SeqTrack t) {
        if (b.contentLen < 8 || t.sampleToChunk != null) return -1;
        int count = Heic.rb32(b.data, b.contentOff + 4);
        if (count <= 0 || count > HEIC_SEQ_MAX_ENTRIES) return -1;
        int needed = 8 + count * 12;
        if (needed > b.contentLen) return -1;
        t.sampleToChunk = new SeqStsc[count];
        t.nSampleToChunk = count;
        for (int i = 0; i < count; i++) {
            int p = b.contentOff + 8 + i * 12;
            t.sampleToChunk[i] = new SeqStsc();
            t.sampleToChunk[i].firstChunk = Heic.rb32(b.data, p);
            t.sampleToChunk[i].samplesPerChunk = Heic.rb32(b.data, p + 4);
            t.sampleToChunk[i].sampleDescIdx = Heic.rb32(b.data, p + 8);
        }
        return 0;
    }

    private static int seqParseStss(Box b, SeqTrack t) {
        if (b.contentLen < 8 || t.syncSamples != null) return -1;
        int count = Heic.rb32(b.data, b.contentOff + 4);
        if (count < 0 || count > HEIC_SEQ_MAX_ENTRIES) return -1;
        int needed = 8 + count * 4;
        if (needed > b.contentLen) return -1;
        if (count == 0) return 0;
        t.syncSamples = new int[count];
        t.nSyncSamples = count;
        for (int i = 0; i < count; i++)
            t.syncSamples[i] = Heic.rb32(b.data, b.contentOff + 8 + i * 4);
        return 0;
    }

    private static int seqParseStts(Box b, SeqTrack t) {
        if (b.contentLen < 8 || b.data[b.contentOff] != 0 || t.timeToSample != null)
            return -1;
        int count = Heic.rb32(b.data, b.contentOff + 4);
        if (count <= 0 || count > HEIC_SEQ_MAX_ENTRIES || count > (b.contentLen - 8) / 8)
            return -1;
        t.timeToSample = new SeqStts[count];
        t.nTimeToSample = count;
        for (int i = 0; i < count; i++) {
            int p = b.contentOff + 8 + i * 8;
            t.timeToSample[i] = new SeqStts();
            t.timeToSample[i].count = Heic.rb32(b.data, p);
            t.timeToSample[i].delta = Heic.rb32(b.data, p + 4);
            if (t.timeToSample[i].count <= 0 || t.timeToSample[i].delta <= 0)
                return -1;
        }
        return 0;
    }

    private static int seqParseCtts(Box b, SeqTrack t) {
        if (b.contentLen < 8 || t.compositionOffsets != null) return -1;
        int version = b.data[b.contentOff] & 0xFF;
        if (version != 0 && version != 1) return -1;
        int count = Heic.rb32(b.data, b.contentOff + 4);
        if (count <= 0 || count > HEIC_SEQ_MAX_ENTRIES || count > (b.contentLen - 8) / 8)
            return -1;
        t.compositionOffsets = new SeqCtts[count];
        t.nCompositionOffsets = count;
        for (int i = 0; i < count; i++) {
            int p = b.contentOff + 8 + i * 8;
            t.compositionOffsets[i] = new SeqCtts();
            t.compositionOffsets[i].count = Heic.rb32(b.data, p);
            t.compositionOffsets[i].offset = version != 0
                ? (long) Heic.rb32(b.data, p + 4)
                : Heic.rb32u(b.data, p + 4);
            if (t.compositionOffsets[i].count <= 0) return -1;
        }
        return 0;
    }

    private static int seqParseStbl(HeicContext ctx, Box b, SeqTrack t, Heic.Abort ab) {
        BoxIter it = new BoxIter();
        it.init(b.data, b.contentOff, b.contentLen);
        Box child = new Box();
        while (boxIterNext(it, child)) {
            int rc = 0;
            if (Heic.Abort.check(ab)) return -1;
            if (child.type == Heic.BOX_STSD)
                rc = seqParseStsd(ctx, child, t, ab);
            else if (child.type == Heic.BOX_STSZ)
                rc = seqParseStsz(child, t);
            else if (child.type == Heic.BOX_STCO)
                rc = seqParseChunkOffsets(child, t, false);
            else if (child.type == Heic.BOX_CO64)
                rc = seqParseChunkOffsets(child, t, true);
            else if (child.type == Heic.BOX_STSC)
                rc = seqParseStsc(child, t);
            else if (child.type == Heic.BOX_STSS)
                rc = seqParseStss(child, t);
            else if (child.type == Heic.BOX_STTS)
                rc = seqParseStts(child, t);
            else if (child.type == Heic.BOX_CTTS)
                rc = seqParseCtts(child, t);
            if (rc != 0) return -1;
        }
        return 0;
    }

    private static int seqParseMinf(HeicContext ctx, Box b, SeqTrack t, Heic.Abort ab) {
        BoxIter it = new BoxIter();
        it.init(b.data, b.contentOff, b.contentLen);
        Box child = new Box();
        while (boxIterNext(it, child)) {
            if (Heic.Abort.check(ab)) return -1;
            if (child.type == Heic.BOX_STBL && seqParseStbl(ctx, child, t, ab) != 0)
                return -1;
        }
        return 0;
    }

    private static int seqParseMdia(HeicContext ctx, Box b, SeqTrack t, Heic.Abort ab) {
        BoxIter it = new BoxIter();
        it.init(b.data, b.contentOff, b.contentLen);
        Box child = new Box();
        while (boxIterNext(it, child)) {
            if (Heic.Abort.check(ab)) return -1;
            if (child.type == Heic.BOX_HDLR) {
                if (seqParseHdlr(child, t) != 0) return -1;
            } else if (child.type == Heic.BOX_MDHD) {
                if (seqParseMdhd(child, t) != 0) return -1;
            } else if (child.type == Heic.BOX_MINF) {
                if (seqParseMinf(ctx, child, t, ab) != 0) return -1;
            }
        }
        return 0;
    }

    private static int seqParseTrak(HeicContext ctx, Box b, SeqTrack t, Heic.Abort ab) {
        BoxIter it = new BoxIter();
        it.init(b.data, b.contentOff, b.contentLen);
        Box child = new Box();
        while (boxIterNext(it, child)) {
            if (Heic.Abort.check(ab)) return -1;
            if (child.type == Heic.BOX_TKHD) {
                if (seqParseTkhd(child, t) != 0) return -1;
            } else if (child.type == Heic.BOX_EDTS) {
                if (seqParseEdts(child, t) != 0) return -1;
            } else if (child.type == Heic.BOX_TREF) {
                BoxIter refs = new BoxIter();
                refs.init(child.data, child.contentOff, child.contentLen);
                Box ref = new Box();
                while (boxIterNext(refs, ref)) {
                    if (ref.type != Heic.REF_AUXL) continue;
                    if (ref.contentLen < 4 || ref.contentLen % 4 != 0 || t.auxForTrackId != 0)
                        return -1;
                    t.auxForTrackId = Heic.rb32(ref.data, ref.contentOff);
                    if (t.auxForTrackId == 0) return -1;
                }
            } else if (child.type == Heic.BOX_MDIA) {
                if (seqParseMdia(ctx, child, t, ab) != 0) return -1;
            }
        }
        return 0;
    }

    private static int seqSampleSize(SeqTrack t, int sample) {
        if (sample <= 0 || sample > t.sampleCount) return 0;
        if (t.uniformSampleSize != 0) return t.uniformSampleSize;
        if (t.sampleSizes == null) return 0;
        return t.sampleSizes[sample - 1];
    }

    private static int seqResolveSample(SeqTrack t, int sample, long fileLen,
                                        long[] outOffset, int[] outSize, Heic.Abort ab) {
        if (sample <= 0 || sample > t.sampleCount || t.chunkOffsets == null
            || t.sampleToChunk == null || outOffset == null || outSize == null)
            return -1;
        int size = seqSampleSize(t, sample);
        if (size <= 0) return -1;
        long currentSample = 1;
        for (int e = 0; e < t.nSampleToChunk; e++) {
            int first = t.sampleToChunk[e].firstChunk;
            int perChunk = t.sampleToChunk[e].samplesPerChunk;
            int next = e + 1 < t.nSampleToChunk
                ? t.sampleToChunk[e + 1].firstChunk
                : t.nChunkOffsets + 1;
            if (first <= 0 || perChunk <= 0 || first > t.nChunkOffsets || next < first)
                return -1;
            if (next > t.nChunkOffsets + 1) next = t.nChunkOffsets + 1;
            for (int chunk = first; chunk < next; chunk++) {
                if ((chunk & 4095) == 0 && Heic.Abort.check(ab)) return -1;
                long chunkEndSample = currentSample + perChunk;
                if (chunkEndSample < currentSample) return -1;
                if (sample >= currentSample && sample < chunkEndSample) {
                    long off = t.chunkOffsets[chunk - 1];
                    for (long s = currentSample; s < sample; s++) {
                        int prevSize = seqSampleSize(t, (int) s);
                        if (prevSize <= 0 || off > Long.MAX_VALUE - prevSize) return -1;
                        off += prevSize;
                    }
                    if (off < 0 || off > fileLen || size > fileLen - off) return -1;
                    outOffset[0] = off;
                    outSize[0] = size;
                    return 0;
                }
                currentSample = chunkEndSample;
            }
        }
        return -1;
    }

    private static int seqFirstSample(SeqTrack t, long fileLen, long[] offset, int[] size, Heic.Abort ab) {
        int sample = t.nSyncSamples > 0 ? t.syncSamples[0] : 1;
        return seqResolveSample(t, sample, fileLen, offset, size, ab);
    }

    private static long seqRescale(long value, int from, int to) {
        if (from <= 0 || to <= 0 || value < 0) return -1;
        long q = value / from;
        long r = value % from;
        if (q > Long.MAX_VALUE / to) return -1;
        long scaled = q * to;
        long remScaled = (r * to) / from;
        if (scaled > Long.MAX_VALUE - remScaled) return -1;
        return scaled + remScaled;
    }

    private static int seqFillSampleOffsets(SeqTrack t, long fileLen, Heic.SequenceSample[] samples, Heic.Abort ab) {
        if (t.chunkOffsets == null || t.sampleToChunk == null || t.nChunkOffsets <= 0
            || t.nSampleToChunk <= 0 || t.sampleToChunk[0].firstChunk != 1)
            return -1;
        int entry = 0, sample = 0, sync = 0;
        for (int chunk = 1; chunk <= t.nChunkOffsets && sample < t.sampleCount; chunk++) {
            long off = t.chunkOffsets[chunk - 1];
            if ((chunk & 4095) == 0 && Heic.Abort.check(ab)) return -1;
            while (entry + 1 < t.nSampleToChunk && t.sampleToChunk[entry + 1].firstChunk <= chunk)
                entry++;
            int perChunk = t.sampleToChunk[entry].samplesPerChunk;
            if (perChunk <= 0) return -1;
            for (int j = 0; j < perChunk && sample < t.sampleCount; j++, sample++) {
                int size = seqSampleSize(t, sample + 1);
                if (size <= 0 || off < 0 || off > fileLen || size > fileLen - off)
                    return -1;
                samples[sample] = new Heic.SequenceSample();
                samples[sample].offset = off;
                samples[sample].size = size;
                samples[sample].isSync = (t.nSyncSamples == 0)
                    || (sync < t.nSyncSamples && t.syncSamples[sync] == sample + 1);
                if (samples[sample].isSync && t.nSyncSamples > 0) sync++;
                off += size;
            }
        }
        return sample == t.sampleCount ? 0 : -1;
    }

    private static int seqFillSampleTimes(SeqTrack t, Heic.SequenceSample[] samples) {
        if (t.timeToSample == null || t.nTimeToSample <= 0) return -1;
        long decodeTime = 0;
        int sample = 0;
        for (int i = 0; i < t.nTimeToSample; i++) {
            for (int j = 0; j < t.timeToSample[i].count; j++) {
                int delta = t.timeToSample[i].delta;
                if (sample >= t.sampleCount || decodeTime > Long.MAX_VALUE - delta)
                    return -1;
                samples[sample].duration = delta;
                samples[sample].compositionTime = decodeTime;
                decodeTime += delta;
                sample++;
            }
        }
        if (sample != t.sampleCount) return -1;
        if (t.compositionOffsets != null) {
            sample = 0;
            for (int i = 0; i < t.nCompositionOffsets; i++) {
                for (int j = 0; j < t.compositionOffsets[i].count; j++) {
                    if (sample >= t.sampleCount) return -1;
                    long base = samples[sample].compositionTime;
                    long offset = t.compositionOffsets[i].offset;
                    if ((offset > 0 && base > Long.MAX_VALUE - offset)
                        || (offset < 0 && base < Long.MIN_VALUE - offset))
                        return -1;
                    samples[sample].compositionTime = base + offset;
                    sample++;
                }
            }
            if (sample != t.sampleCount) return -1;
        }
        return 0;
    }

    private static boolean seqOrderAfter(Heic.SequenceSample[] samples, int a, int b) {
        return samples[a].compositionTime > samples[b].compositionTime
            || (samples[a].compositionTime == samples[b].compositionTime && a > b);
    }

    private static void seqHeapSift(Heic.SequenceSample[] samples, int[] order, int root, int count) {
        for (;;) {
            int child = root * 2 + 1, swapAt = root;
            if (child >= count) return;
            if (seqOrderAfter(samples, order[child], order[swapAt]))
                swapAt = child;
            if (child + 1 < count && seqOrderAfter(samples, order[child + 1], order[swapAt]))
                swapAt = child + 1;
            if (swapAt == root) return;
            int tmp = order[root];
            order[root] = order[swapAt];
            order[swapAt] = tmp;
            root = swapAt;
        }
    }

    private static void seqSortPresentation(Heic.SequenceSample[] samples, int[] order, int count) {
        for (int i = 0; i < count; i++) order[i] = i;
        for (int i = count / 2; i > 0; i--)
            seqHeapSift(samples, order, i - 1, count);
        for (int i = count; i > 1; i--) {
            int tmp = order[0];
            order[0] = order[i - 1];
            order[i - 1] = tmp;
            seqHeapSift(samples, order, 0, i - 1);
        }
    }

    private static int seqAddFrame(Heic.Sequence seq, int capacity, int sample, long time, long duration) {
        int n = seq.frameCount;
        if (n >= capacity || duration < 0 || duration > Integer.MAX_VALUE) return -1;
        seq.frameSamples[n] = sample;
        seq.frameTimes[n] = time;
        seq.frameDurations[n] = (int) duration;
        seq.frameCount++;
        return 0;
    }

    private static Heic.Sequence seqBuildTimeline(HeifContainer c, SeqTrack t,
                                                  int codedItemId, int movieTimescale,
                                                  long movieDuration, Heic.Abort ab) {
        if (t.sampleCount <= 0 || t.mediaTimescale <= 0 || movieTimescale <= 0)
            return null;
        for (int i = 0; i < t.nSyncSamples; i++) {
            if (t.syncSamples[i] <= 0 || t.syncSamples[i] > t.sampleCount
                || (i > 0 && t.syncSamples[i] <= t.syncSamples[i - 1]))
                return null;
        }
        if (t.nEdits > 0 && (long) t.sampleCount * t.nEdits > HEIC_SEQ_MAX_ENTRIES)
            return null;
        int capacity = t.nEdits > 0 ? t.sampleCount * t.nEdits : t.sampleCount;
        Heic.Sequence seq = new Heic.Sequence();
        seq.samples = new Heic.SequenceSample[t.sampleCount];
        seq.frameSamples = new int[capacity];
        seq.frameTimes = new long[capacity];
        seq.frameDurations = new int[capacity];
        int[] order = new int[t.sampleCount];

        seq.sampleCount = t.sampleCount;
        seq.codedItemId = codedItemId;
        seq.timescale = movieTimescale;
        seq.duration = movieDuration;
        seq.repetitionCount = t.nEdits > 0 ? 0 : 1;
        if (seqFillSampleOffsets(t, c.len, seq.samples, ab) != 0
            || seqFillSampleTimes(t, seq.samples) != 0)
            return null;
        seqSortPresentation(seq.samples, order, t.sampleCount);

        if (t.nEdits == 0) {
            long first = seq.samples[order[0]].compositionTime;
            for (int i = 0; i < t.sampleCount; i++) {
                int sample = order[i];
                long pts = seq.samples[sample].compositionTime;
                if (pts < first) return null;
                long time = seqRescale(pts - first, t.mediaTimescale, movieTimescale);
                long duration = seqRescale(seq.samples[sample].duration, t.mediaTimescale, movieTimescale);
                if (time < 0 || duration < 0 || seqAddFrame(seq, capacity, sample, time, duration) != 0)
                    return null;
            }
        } else {
            long movieCursor = 0;
            for (int i = 0; i < t.nEdits; i++) {
                SeqEdit edit = t.edits[i];
                if (edit.rateInteger != 1 || edit.rateFraction != 0)
                    return null;
                if (edit.mediaTime >= 0) {
                    long mediaSpan = seqRescale(edit.segmentDuration, movieTimescale, t.mediaTimescale);
                    if (mediaSpan < 0) return null;
                    for (int j = 0; j < t.sampleCount; j++) {
                        int sample = order[j];
                        long pts = seq.samples[sample].compositionTime;
                        if (pts < edit.mediaTime) continue;
                        long rel = pts - edit.mediaTime;
                        if (rel >= mediaSpan) continue;
                        long time = seqRescale(rel, t.mediaTimescale, movieTimescale);
                        long duration = seqRescale(seq.samples[sample].duration, t.mediaTimescale, movieTimescale);
                        if (time < 0 || duration < 0 || movieCursor > Long.MAX_VALUE - time
                            || seqAddFrame(seq, capacity, sample, movieCursor + time, duration) != 0)
                            return null;
                    }
                }
                if (movieCursor > Long.MAX_VALUE - edit.segmentDuration)
                    return null;
                movieCursor += edit.segmentDuration;
            }
            if (t.editRepeat && t.nEdits == 1
                && t.edits[0].mediaTime == 0
                && t.edits[0].rateInteger == 1
                && t.edits[0].rateFraction == 0) {
                long segment = t.edits[0].segmentDuration;
                if (movieDuration == 0xFFFFFFFFL || movieDuration == -1L)
                    seq.repetitionCount = -1;
                else if (segment > 0 && movieDuration % segment == 0 && movieDuration / segment <= Integer.MAX_VALUE)
                    seq.repetitionCount = (int) (movieDuration / segment);
            }
        }
        if (seq.frameCount <= 0) return null;
        return seq;
    }

    private static boolean seqItemIdUsed(HeifContainer c, int itemId) {
        if (itemId == 0) return true;
        for (int i = 0; i < c.nItemInfos; i++)
            if (c.itemInfos[i].itemId == itemId) return true;
        return false;
    }

    private static int seqUnusedItemId(HeifContainer c, int preferred, int avoid, int avoid2) {
        int itemId = preferred;
        int tries = 0;
        while (itemId != 0 && tries++ <= Heic.MAX_ITEMS) {
            if (itemId != avoid && itemId != avoid2 && !seqItemIdUsed(c, itemId))
                return itemId;
            itemId--;
        }
        return 0;
    }

    private static boolean seqTimelinesMatch(Heic.Sequence a, Heic.Sequence b) {
        if (a == null || b == null || a.timescale != b.timescale
            || a.duration != b.duration
            || a.repetitionCount != b.repetitionCount
            || a.frameCount != b.frameCount)
            return false;
        for (int i = 0; i < a.frameCount; i++) {
            if (a.frameTimes[i] != b.frameTimes[i] || a.frameDurations[i] != b.frameDurations[i])
                return false;
        }
        return true;
    }

    private static int seqReserveItems(HeifContainer c, int addItems, int addProps,
                                       int[] infoBase, int[] locBase, int[] assocBase) {
        if (addItems <= 0 || addProps <= 0
            || c.nItemInfos < 0 || c.nItemLocations < 0
            || c.nPropertyAssociations < 0 || c.nProperties < 0
            || c.nItemInfos + addItems > Heic.MAX_ITEMS
            || c.nItemLocations + addItems > Heic.MAX_ITEMS
            || c.nPropertyAssociations + addItems > Heic.MAX_ITEMS
            || c.nProperties + addProps > 0xFFFF)
            return -1;
        infoBase[0] = c.nItemInfos;
        locBase[0] = c.nItemLocations;
        assocBase[0] = c.nPropertyAssociations;
        int newInfos = c.nItemInfos + addItems;
        int newLocs = c.nItemLocations + addItems;
        int newAssocs = c.nPropertyAssociations + addItems;
        int newProps = c.nProperties + addProps;

        c.itemInfos = c.itemInfos == null ? new Heic.ItemInfo[newInfos] : Arrays.copyOf(c.itemInfos, newInfos);
        for (int i = c.nItemInfos; i < newInfos; i++) c.itemInfos[i] = new Heic.ItemInfo();

        c.itemLocations = c.itemLocations == null ? new Heic.ItemLoc[newLocs] : Arrays.copyOf(c.itemLocations, newLocs);
        for (int i = c.nItemLocations; i < newLocs; i++) c.itemLocations[i] = new Heic.ItemLoc();

        c.propertyAssociations = c.propertyAssociations == null ? new Heic.Ipma[newAssocs] : Arrays.copyOf(c.propertyAssociations, newAssocs);
        for (int i = c.nPropertyAssociations; i < newAssocs; i++) c.propertyAssociations[i] = new Heic.Ipma();

        c.properties = c.properties == null ? new Heic.Property[newProps] : Arrays.copyOf(c.properties, newProps);
        for (int i = c.nProperties; i < newProps; i++) c.properties[i] = new Heic.Property();

        c.nItemInfos = newInfos;
        c.nItemLocations = newLocs;
        c.nPropertyAssociations = newAssocs;
        return 0;
    }

    private static int seqAppendThumbRef(HeifContainer c, int fromItemId, int toItemId) {
        int oldCount = c.nItemReferences;
        if (oldCount < 0 || oldCount >= Heic.MAX_ITEMS) return -1;
        c.itemReferences = c.itemReferences == null ? new Heic.Iref[1] : Arrays.copyOf(c.itemReferences, oldCount + 1);
        Heic.Iref r = new Heic.Iref();
        r.refType = Heic.REF_THMB;
        r.fromItemId = fromItemId;
        r.toItemIds = new int[] {toItemId};
        r.nTo = 1;
        c.itemReferences[oldCount] = r;
        c.nItemReferences = oldCount + 1;
        return 0;
    }

    private static int seqMakeItem(HeifContainer c, SeqTrack t, int infoIndex, int locIndex,
                                   int assocIndex, int itemId, long offset, int size) {
        Heic.ItemLoc loc = c.itemLocations[locIndex];
        Heic.Ipma assoc = c.propertyAssociations[assocIndex];
        int[] props = new int[3];
        int nProps = 0;

        c.itemInfos[infoIndex].itemId = itemId;
        c.itemInfos[infoIndex].itemType = t.hasAv1c ? Heic.TYPE_AV01 : Heic.TYPE_HVC1;

        loc.itemId = itemId;
        loc.extents = new Heic.Extent[] { new Heic.Extent() };
        loc.extents[0].offset = offset;
        loc.extents[0].length = size;
        loc.nExtents = 1;

        Heic.Property p = c.properties[c.nProperties];
        if (p == null) { p = new Heic.Property(); c.properties[c.nProperties] = p; }
        p.kind = Heic.PropKind.ISPE;
        p.ispe.width = t.width;
        p.ispe.height = t.height;
        props[nProps++] = ++c.nProperties;

        p = c.properties[c.nProperties];
        if (p == null) { p = new Heic.Property(); c.properties[c.nProperties] = p; }
        if (t.hasAv1c) {
            p.kind = Heic.PropKind.AV1C;
            p.av1c = t.av1c;
        } else {
            p.kind = Heic.PropKind.HVCC;
            p.hvcc = t.hvcc;
        }
        props[nProps++] = ++c.nProperties;

        if (t.hasColr) {
            p = c.properties[c.nProperties];
            if (p == null) { p = new Heic.Property(); c.properties[c.nProperties] = p; }
            p.kind = Heic.PropKind.COLR;
            p.colr = t.colr;
            props[nProps++] = ++c.nProperties;
        }
        return miniMakeAssoc(assoc, itemId, props, nProps);
    }

    private static int parseMoov(HeicContext ctx, Box moov, HeifContainer c, Heic.Abort ab) {
        SeqTrack[] tracks = new SeqTrack[HEIC_SEQ_MAX_TRACKS];
        BoxIter it = new BoxIter();
        it.init(moov.data, moov.contentOff, moov.contentLen);
        Box child = new Box();
        int nTracks = 0, primary = -1, alpha = -1, thumb = -1;
        int[] movieTimescaleArr = {0};
        long[] movieDurationArr = {0};
        boolean hadMeta = c.hasMeta;

        while (nTracks < HEIC_SEQ_MAX_TRACKS && boxIterNext(it, child)) {
            if (Heic.Abort.check(ab)) return hadMeta && c.sequence == null ? 0 : -1;
            if (child.type == Heic.BOX_MVHD) {
                if (seqParseDurationHeader(child, movieTimescaleArr, movieDurationArr) != 0)
                    return hadMeta && c.sequence == null ? 0 : -1;
            } else if (child.type == Heic.BOX_TRAK) {
                SeqTrack tr = new SeqTrack();
                if (seqParseTrak(ctx, child, tr, ab) == 0)
                    tracks[nTracks++] = tr;
            }
        }
        int movieTimescale = movieTimescaleArr[0];
        long movieDuration = movieDurationArr[0];

        for (int i = 0; i < nTracks; i++) {
            if (tracks[i].handlerType == Heic.fcc('p', 'i', 'c', 't')
                && (tracks[i].hasHvcc || tracks[i].hasAv1c)) {
                primary = i;
                break;
            }
        }
        if (primary < 0) {
            for (int i = 0; i < nTracks; i++) {
                if (tracks[i].handlerType == Heic.fcc('v', 'i', 'd', 'e')
                    && (tracks[i].hasHvcc || tracks[i].hasAv1c)) {
                    primary = i;
                    break;
                }
            }
        }
        if (primary < 0) {
            ctx.error(Heic.Severity.ERROR, "sequence has no HEVC or AV1 image track");
            return hadMeta && c.sequence == null ? 0 : -1;
        }
        if (tracks[primary].width <= 0 || tracks[primary].height <= 0
            || tracks[primary].width > ctx.limits.maxWidth
            || tracks[primary].height > ctx.limits.maxHeight
            || (long) tracks[primary].width * tracks[primary].height > ctx.limits.maxPixels) {
            ctx.error(Heic.Severity.ERROR, "invalid sequence dimensions");
            return hadMeta && c.sequence == null ? 0 : -1;
        }
        long[] primaryOff = new long[1];
        int[] primarySize = new int[1];
        if (seqFirstSample(tracks[primary], c.len, primaryOff, primarySize, ab) != 0) {
            ctx.error(Heic.Severity.ERROR, "cannot resolve sequence sync sample");
            return hadMeta && c.sequence == null ? 0 : -1;
        }

        for (int i = 0; i < nTracks; i++) {
            if (i == primary
                || tracks[i].handlerType != Heic.fcc('a', 'u', 'x', 'v')
                || !tracks[i].isAlpha
                || tracks[i].auxForTrackId != tracks[primary].trackId
                || (!tracks[i].hasHvcc && !tracks[i].hasAv1c))
                continue;
            if (alpha >= 0) {
                ctx.error(Heic.Severity.ERROR, "sequence has multiple alpha tracks");
                return hadMeta && c.sequence == null ? 0 : -1;
            }
            alpha = i;
        }
        long[] alphaOff = new long[1];
        int[] alphaSize = new int[1];
        if (alpha >= 0
            && (tracks[alpha].width <= 0 || tracks[alpha].height <= 0
                || tracks[alpha].width > ctx.limits.maxWidth
                || tracks[alpha].height > ctx.limits.maxHeight
                || (long) tracks[alpha].width * tracks[alpha].height > ctx.limits.maxPixels
                || seqFirstSample(tracks[alpha], c.len, alphaOff, alphaSize, ab) != 0)) {
            ctx.error(Heic.Severity.ERROR, "invalid sequence alpha track");
            return hadMeta && c.sequence == null ? 0 : -1;
        }

        long[] thumbOff = new long[1];
        int[] thumbSize = new int[1];
        for (int i = 0; i < nTracks; i++) {
            if (i == primary || (!tracks[i].hasHvcc && !tracks[i].hasAv1c)
                || tracks[i].handlerType != Heic.fcc('p', 'i', 'c', 't'))
                continue;
            if (tracks[i].width >= tracks[primary].width && tracks[i].height >= tracks[primary].height)
                continue;
            if (seqFirstSample(tracks[i], c.len, thumbOff, thumbSize, ab) == 0) {
                thumb = i;
                break;
            }
        }

        int nItems = 1 + (alpha >= 0 ? 1 : 0) + (thumb >= 0 ? 1 : 0);
        int nProps = 2 + (tracks[primary].hasColr ? 1 : 0);
        if (alpha >= 0) nProps += 2 + (tracks[alpha].hasColr ? 1 : 0);
        if (thumb >= 0) nProps += 2 + (tracks[thumb].hasColr ? 1 : 0);
        int primaryItemId = seqUnusedItemId(c, hadMeta ? 0x7FFFFFFF : 1, 0, 0);
        if (primaryItemId == 0) return hadMeta && c.sequence == null ? 0 : -1;
        int alphaItemId = 0, thumbItemId = 0;
        if (alpha >= 0) {
            alphaItemId = seqUnusedItemId(c, hadMeta ? 0x7FFFFFFE : 2, primaryItemId, 0);
            if (alphaItemId == 0) return hadMeta && c.sequence == null ? 0 : -1;
        }
        if (thumb >= 0) {
            thumbItemId = seqUnusedItemId(
                c, hadMeta ? 0x7FFFFFFE - (alpha >= 0 ? 1 : 0) : 2 + (alpha >= 0 ? 1 : 0),
                primaryItemId, alphaItemId);
            if (thumbItemId == 0) return hadMeta && c.sequence == null ? 0 : -1;
        }
        if (movieTimescale == 0) movieTimescale = tracks[primary].mediaTimescale;
        if (movieDuration == 0)
            movieDuration = seqRescale(tracks[primary].mediaDuration, tracks[primary].mediaTimescale, movieTimescale);
        c.sequence = seqBuildTimeline(c, tracks[primary], primaryItemId, movieTimescale, movieDuration, ab);
        if (c.sequence == null) return hadMeta ? 0 : -1;

        if (alpha >= 0) {
            c.sequence.alpha = seqBuildTimeline(c, tracks[alpha], alphaItemId, movieTimescale, movieDuration, ab);
            if (c.sequence.alpha == null || !seqTimelinesMatch(c.sequence, c.sequence.alpha)) {
                ctx.error(Heic.Severity.ERROR, "sequence alpha timeline does not match color track");
                return -1;
            }
        }
        int[] infoBase = new int[1], locBase = new int[1], assocBase = new int[1];
        if (seqReserveItems(c, nItems, nProps, infoBase, locBase, assocBase) != 0)
            return -1;
        if (!hadMeta) c.primaryItemId = primaryItemId;
        if (seqMakeItem(c, tracks[primary], infoBase[0], locBase[0], assocBase[0], primaryItemId, primaryOff[0], primarySize[0]) != 0)
            return -1;

        if (alpha >= 0) {
            if (seqMakeItem(c, tracks[alpha], infoBase[0] + 1, locBase[0] + 1, assocBase[0] + 1, alphaItemId, alphaOff[0], alphaSize[0]) != 0)
                return -1;
        }
        if (thumb >= 0) {
            int itemOffset = 1 + (alpha >= 0 ? 1 : 0);
            if (seqMakeItem(c, tracks[thumb], infoBase[0] + itemOffset, locBase[0] + itemOffset, assocBase[0] + itemOffset, thumbItemId, thumbOff[0], thumbSize[0]) != 0)
                return -1;
            if (seqAppendThumbRef(c, thumbItemId, primaryItemId) != 0)
                return -1;
        }
        c.hasMeta = true;
        c.isSequence = true;
        return 0;
    }

    private static int parseMeta(HeicContext ctx, Box meta, HeifContainer c, Heic.Abort ab) {
        if (meta.contentLen < 4) return -1;
        BoxIter it = new BoxIter();
        it.init(meta.data, meta.contentOff + 4, meta.contentLen - 4);
        Box child = new Box();
        while (boxIterNext(it, child)) {
            if (Heic.Abort.check(ab)) return -1;
            if (child.type == Heic.BOX_PITM) {
                if (parsePitm(ctx, child, c) != 0) return -1;
            } else if (child.type == Heic.BOX_ILOC) {
                if (parseIloc(ctx, child, c, ab) != 0) return -1;
            } else if (child.type == Heic.BOX_IINF) {
                if (parseIinf(ctx, child, c, ab) != 0) return -1;
            } else if (child.type == Heic.BOX_IPRP) {
                if (parseIprp(ctx, child, c, ab) != 0) return -1;
            } else if (child.type == Heic.BOX_IREF) {
                if (parseIref(child, c, ab) != 0) return -1;
            } else if (child.type == Heic.BOX_IDAT) {
                c.idat = child.data;
                c.idatOff = child.contentOff;
                c.idatLen = child.contentLen;
            }
        }
        c.hasMeta = true;
        return 0;
    }

    public static int parse(HeicContext ctx, byte[] data, int len,
                            HeifContainer out, Heic.Abort ab) {
        if (ctx == null || data == null || out == null || len < 16 || len > data.length)
            return -1;
        out.ctx = ctx;
        out.data = data;
        out.len = len;

        BoxIter it = new BoxIter();
        it.init(data, 0, len);
        Box top = new Box();
        Box moov = null;

        while (boxIterNext(it, top)) {
            if (Heic.Abort.check(ab)) return -1;
            if (top.type == Heic.BOX_FTYP) {
                if (parseFtyp(ctx, top, out) != 0) return -1;
            } else if (top.type == Heic.BOX_META) {
                if (out.hasMeta) continue;
                if (parseMeta(ctx, top, out, ab) != 0) return -1;
            } else if (top.type == Heic.BOX_MDAT) {
                out.mdatOffset = top.contentOff;
                out.mdatLen = top.contentLen;
            } else if (top.type == Heic.BOX_MINI) {
                if (out.hasMeta) continue;
                if (parseMini(ctx, top, out) != 0) return -1;
            } else if (top.type == Heic.BOX_MOOV && moov == null) {
                moov = new Box();
                moov.type = top.type;
                moov.size = top.size;
                moov.data = top.data;
                moov.contentOff = top.contentOff;
                moov.contentLen = top.contentLen;
            }
        }
        if (moov != null && (!out.hasMeta || hasSequenceBrand(out))) {
            if (parseMoov(ctx, moov, out, ab) != 0) return -1;
        }
        if (out.brand == 0 && out.nCompatibleBrands == 0) {
            ctx.error(Heic.Severity.ERROR, "missing ftyp");
            return -1;
        }
        if (!out.hasMeta) {
            ctx.error(Heic.Severity.ERROR, "missing meta/mini/moov image");
            return -1;
        }
        return 0;
    }

    public int getItem(int itemId, Heic.Item out) {
        if (out == null) return -1;
        Heic.ItemInfo info = null;
        for (int i = 0; i < nItemInfos; i++) {
            if (itemInfos[i].itemId == itemId) {
                info = itemInfos[i];
                break;
            }
        }
        if (info == null) return -1;

        out.id = itemId;
        out.itemType = info.itemType;
        out.name = info.itemName != null ? info.itemName : "";
        out.contentType = info.contentType != null ? info.contentType : "";
        out.width = 0;
        out.height = 0;
        out.hasDims = false;
        out.hvcc = null;
        out.av1c = null;
        out.colr = null;
        out.clap = null;
        out.irot = null;
        out.imir = null;
        out.nTransforms = 0;
        out.auxc = null;
        out.uncc = null;
        out.cmpc = null;
        out.cmpd = null;
        out.icef = null;

        Heic.Ipma assoc = null;
        for (int i = 0; i < nPropertyAssociations; i++) {
            if (propertyAssociations[i].itemId == itemId) {
                assoc = propertyAssociations[i];
                break;
            }
        }
        if (assoc == null) return 0;

        for (int j = 0; j < assoc.nProps; j++) {
            int idx = assoc.propIndices[j];
            if (idx <= 0 || idx > nProperties) continue;
            Heic.Property p = properties[idx - 1];
            switch (p.kind) {
            case ISPE:
                out.hasDims = true;
                out.width = p.ispe.width;
                out.height = p.ispe.height;
                break;
            case HVCC:
                out.hvcc = p.hvcc;
                break;
            case AV1C:
                out.av1c = p.av1c;
                break;
            case COLR:
                out.colr = p.colr;
                break;
            case CLAP:
                out.clap = p.clap;
                if (out.nTransforms < 8) {
                    out.transforms[out.nTransforms].kind = Heic.XformKind.CLAP;
                    out.transforms[out.nTransforms].clap = p.clap;
                    out.nTransforms++;
                }
                break;
            case IROT:
                out.irot = p.irot;
                if (out.nTransforms < 8) {
                    out.transforms[out.nTransforms].kind = Heic.XformKind.IROT;
                    out.transforms[out.nTransforms].irot = p.irot;
                    out.nTransforms++;
                }
                break;
            case IMIR:
                out.imir = p.imir;
                if (out.nTransforms < 8) {
                    out.transforms[out.nTransforms].kind = Heic.XformKind.IMIR;
                    out.transforms[out.nTransforms].imir = p.imir;
                    out.nTransforms++;
                }
                break;
            case AUXC:
                out.auxc = p.auxc;
                break;
            case UNCC:
                out.uncc = p.uncc;
                break;
            case CMPC:
                out.cmpc = p.cmpc;
                break;
            case CMPD:
                out.cmpd = p.cmpd;
                break;
            case ICEF:
                out.icef = p.icef;
                break;
            default:
                break;
            }
        }
        return 0;
    }

    public static final class ItemDataSlice {
        public byte[] data;
        public int offset;
        public int len;
    }

    public int itemData(int itemId, ItemDataSlice out) {
        if (out == null) return -1;
        Heic.ItemLoc loc = null;
        for (int i = 0; i < nItemLocations; i++) {
            if (itemLocations[i].itemId == itemId) {
                loc = itemLocations[i];
                break;
            }
        }
        if (loc == null || loc.nExtents == 0) return -1;

        byte[] source;
        int sourceBaseOff;
        int sourceLen;
        if (loc.constructionMethod == 0) {
            source = data;
            sourceBaseOff = 0;
            sourceLen = len;
        } else if (loc.constructionMethod == 1) {
            if (idat == null) return -1;
            source = idat;
            sourceBaseOff = idatOff;
            sourceLen = idatLen;
        } else {
            return -1;
        }

        if (loc.nExtents == 1) {
            long off64 = loc.baseOffset + loc.extents[0].offset;
            long len64 = loc.extents[0].length;
            if (off64 < 0 || len64 < 0 || off64 > sourceLen || len64 > sourceLen - off64)
                return -1;
            out.data = source;
            out.offset = sourceBaseOff + (int) off64;
            out.len = (int) len64;
            return 0;
        }

        long total = 0;
        for (int i = 0; i < loc.nExtents; i++) {
            if (loc.extents[i].length < 0 || total > Long.MAX_VALUE - loc.extents[i].length)
                return -1;
            total += loc.extents[i].length;
        }
        if (total > sourceLen || total > Integer.MAX_VALUE) return -1;
        int tlen = (int) total;
        byte[] buf = new byte[tlen];
        int w = 0;
        for (int i = 0; i < loc.nExtents; i++) {
            long off64 = loc.baseOffset + loc.extents[i].offset;
            long length64 = loc.extents[i].length;
            if (off64 < 0 || off64 > sourceLen || length64 > sourceLen - off64)
                return -1;
            int off = (int) off64;
            int length = (int) length64;
            System.arraycopy(source, sourceBaseOff + off, buf, w, length);
            w += length;
        }
        out.data = buf;
        out.offset = 0;
        out.len = tlen;
        return 0;
    }

    public int findRefs(int fromId, int refType, int[] outIds, int maxOut) {
        int n = 0;
        for (int i = 0; i < nItemReferences; i++) {
            Heic.Iref r = itemReferences[i];
            if (r.fromItemId != fromId || r.refType != refType) continue;
            for (int j = 0; j < r.nTo && n < maxOut; j++) {
                if (outIds != null) outIds[n++] = r.toItemIds[j];
                else n++;
            }
        }
        return n;
    }

    public int findAux(int targetId, String urnPrefix, int[] outIds, int maxOut) {
        int n = 0;
        Heic.Item item = new Heic.Item();
        for (int i = 0; i < nItemReferences; i++) {
            Heic.Iref r = itemReferences[i];
            if (r.refType != Heic.REF_AUXL) continue;
            for (int j = 0; j < r.nTo; j++) {
                if (r.toItemIds[j] != targetId) continue;
                if (getItem(r.fromItemId, item) != 0) continue;
                if (urnPrefix != null && item.auxc != null && item.auxc.auxType != null &&
                    !item.auxc.auxType.startsWith(urnPrefix))
                    continue;
                if (n < maxOut && outIds != null) outIds[n] = r.fromItemId;
                n++;
            }
        }
        return n;
    }

    public int findThumbs(int targetId, int[] outIds, int maxOut) {
        int n = 0;
        for (int i = 0; i < nItemReferences; i++) {
            Heic.Iref r = itemReferences[i];
            if (r.refType != Heic.REF_THMB) continue;
            for (int j = 0; j < r.nTo; j++) {
                if (r.toItemIds[j] != targetId) continue;
                if (n < maxOut && outIds != null) outIds[n] = r.fromItemId;
                n++;
            }
        }
        return n;
    }
}
