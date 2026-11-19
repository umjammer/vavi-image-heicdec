/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

import org.brotli.dec.BrotliInputStream;

/**
 * HeicUnci.
 * <p>
 * Port of unci.c — ISO 23001-17 uncompressed HEIF (item type 'unci'),
 * including zlib/deflate and brotli generic compression.
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-19 nsano initial version <br>
 */
public class HeicUnci {

    public static final int UNCI_MONO = 0;
    public static final int UNCI_Y = 1;
    public static final int UNCI_CB = 2;
    public static final int UNCI_CR = 3;
    public static final int UNCI_R = 4;
    public static final int UNCI_G = 5;
    public static final int UNCI_B = 6;
    public static final int UNCI_A = 7;
    public static final int UNCI_PAD = 8;

    private static class UnciBr {
        final byte[] data;
        final int len;
        long bitPos;

        UnciBr(byte[] d, int n) {
            this.data = d;
            this.len = n;
            this.bitPos = 0;
        }

        void skipBits(int n) {
            if (n > 0) bitPos += n;
        }

        void byteAlign() {
            if ((bitPos & 7) != 0) {
                bitPos = (bitPos + 7) & ~7L;
            }
        }

        int getBits(int n) {
            int v = 0;
            if (n <= 0 || n > 16) return 0;
            for (int i = 0; i < n; i++) {
                long byteIdx = bitPos >> 3;
                int bit = 7 - (int) (bitPos & 7);
                int b = 0;
                if (byteIdx < len) {
                    b = ((data[(int) byteIdx] & 0xFF) >> bit) & 1;
                }
                v = (v << 1) | b;
                bitPos++;
            }
            return v;
        }

        void skipBytes(long n) {
            byteAlign();
            bitPos += n * 8;
        }
    }

    private static int typeToPlane(int t) {
        return switch (t) {
            case UNCI_MONO, UNCI_Y, UNCI_G -> 0;
            case UNCI_CB, UNCI_B -> 1;
            case UNCI_CR, UNCI_R -> 2;
            case UNCI_A -> 3;
            default -> -1;
        };
    }

    private static int resolveType(Heic.UnccComp c, Heic.Cmpd cmpd) {
        int idx = c.componentIndex;
        if (cmpd != null && cmpd.types != null && idx >= 0 && idx < cmpd.nTypes) {
            return cmpd.types[idx];
        }
        return idx;
    }

    private static short expand8(int val, int bitDepth) {
        if (bitDepth > 8) return (short) ((val >> (bitDepth - 8)) & 0xFF);
        if (bitDepth == 8) return (short) (val & 0xFF);
        if (bitDepth <= 0) return 0;
        int maxv = (1 << bitDepth) - 1;
        if (maxv <= 0) return 0;
        return (short) ((val * 255 + maxv / 2) / maxv);
    }

    private static int inflateZlibOrDeflate(HeicContext ctx, byte[] src, int off, int srcLen,
                                            ByteArrayOutputStream dst, boolean rawDeflate) {
        Inflater inflater = new Inflater(rawDeflate);
        try {
            inflater.setInput(src, off, srcLen);
            byte[] chunk = new byte[4096];
            while (!inflater.finished()) {
                int got = inflater.inflate(chunk);
                if (got > 0) {
                    if (ctx.memoryWouldExceed(dst.size() + got)) {
                        ctx.error(Heic.Severity.ERROR, "unci: memory limit exceeded during inflate");
                        return -1;
                    }
                    dst.write(chunk, 0, got);
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break;
                }
            }
            return 0;
        } catch (DataFormatException e) {
            ctx.error(Heic.Severity.ERROR, "unci: zlib/deflate decompress failed");
            return -1;
        } finally {
            inflater.end();
        }
    }

    private static int inflateBrotli(HeicContext ctx, byte[] src, int off, int srcLen,
                                     ByteArrayOutputStream dst) {
        try (BrotliInputStream bis = new BrotliInputStream(new ByteArrayInputStream(src, off, srcLen))) {
            byte[] chunk = new byte[4096];
            int got;
            while ((got = bis.read(chunk)) != -1) {
                if (got > 0) {
                    if (ctx.memoryWouldExceed(dst.size() + got)) {
                        ctx.error(Heic.Severity.ERROR, "unci: memory limit exceeded during brotli");
                        return -1;
                    }
                    dst.write(chunk, 0, got);
                }
            }
            return 0;
        } catch (IOException | RuntimeException e) {
            ctx.error(Heic.Severity.ERROR, "unci: brotli decompress failed");
            return -1;
        }
    }

    private static int decompressUnit(HeicContext ctx, int ct, byte[] src, int off, int srcLen,
                                      ByteArrayOutputStream dst) {
        if (ct == Heic.fcc('z', 'l', 'i', 'b')) {
            return inflateZlibOrDeflate(ctx, src, off, srcLen, dst, false);
        }
        if (ct == Heic.fcc('d', 'e', 'f', 'l')) {
            return inflateZlibOrDeflate(ctx, src, off, srcLen, dst, true);
        }
        if (ct == Heic.fcc('b', 'r', 'o', 't')) {
            return inflateBrotli(ctx, src, off, srcLen, dst);
        }
        ctx.error(Heic.Severity.ERROR, "unci: compression type not supported");
        return -1;
    }

    private static byte[] decompressPayload(HeicContext ctx, Heic.Cmpc cmpc,
                                            Heic.Icef icef, byte[] data, int len) {
        if (cmpc == null || data == null) return null;
        int ct = cmpc.compressionType;
        ByteArrayOutputStream dst = new ByteArrayOutputStream();
        if (icef != null && icef.nUnits > 0 && icef.units != null) {
            for (int i = 0; i < icef.nUnits; i++) {
                long off = icef.units[i].offset;
                long sz = icef.units[i].size;
                if (off < 0 || sz < 0 || off > len || sz > len - off) {
                    ctx.error(Heic.Severity.ERROR, "unci: icef unit out of range");
                    return null;
                }
                if (decompressUnit(ctx, ct, data, (int) off, (int) sz, dst) != 0) {
                    return null;
                }
            }
        } else {
            if (decompressUnit(ctx, ct, data, 0, len, dst) != 0) {
                return null;
            }
        }
        return dst.toByteArray();
    }

    private static int readCompSample(UnciBr br, int bitDepth, int align) {
        if (align != 0) {
            int pad = align * 8 - bitDepth;
            br.byteAlign();
            if (pad > 0) br.skipBits(pad);
        }
        return br.getBits(bitDepth);
    }

    private static void storeSample(Heic.Frame out, int plane, int x, int y, short v8) {
        if (plane == 0) {
            long di = (long) y * out.yStride + x;
            if (di >= 0 && di < (long) out.yStride * out.height) out.y[(int) di] = v8;
        } else if (plane == 1) {
            long di = (long) y * out.cStride + x;
            if (di >= 0 && di < (long) out.cStride * out.cHeight) out.cb[(int) di] = v8;
        } else if (plane == 2) {
            long di = (long) y * out.cStride + x;
            if (di >= 0 && di < (long) out.cStride * out.cHeight) out.cr[(int) di] = v8;
        } else if (plane == 3 && out.a != null) {
            long di = (long) y * out.aStride + x;
            if (di >= 0 && di < (long) out.aStride * out.height) out.a[(int) di] = v8;
        }
    }

    private static boolean copyComponent8Row(UnciBr br, Heic.Frame out, int plane,
                                             int x, int y, int n) {
        if ((br.bitPos & 7) != 0) return false;
        long pos = br.bitPos >> 3;
        if (pos > br.len || n > br.len - pos) return false;
        if (plane < 0) {
            br.bitPos += (long) n * 8;
            return true;
        }
        short[] dst;
        int dstOff;
        if (plane == 0) {
            if (x > out.width || n > out.width - x || y >= out.height) return false;
            dst = out.y;
            dstOff = y * out.yStride + x;
        } else if (plane == 1 || plane == 2) {
            if (x > out.cWidth || n > out.cWidth - x || y >= out.cHeight) return false;
            dst = (plane == 1 ? out.cb : out.cr);
            dstOff = y * out.cStride + x;
        } else if (plane == 3 && out.a != null) {
            if (x > out.width || n > out.width - x || y >= out.height) return false;
            dst = out.a;
            dstOff = y * out.aStride + x;
        } else {
            return false;
        }

        int srcPos = (int) pos;
        for (int i = 0; i < n; i++) {
            dst[dstOff + i] = (short) (br.data[srcPos + i] & 0xFF);
        }
        br.bitPos += (long) n * 8;
        return true;
    }

    private static void planeTileDims(int plane, int sampling, int tw, int th, int[] outDims) {
        if (plane == 1 || plane == 2) {
            if (sampling == 1) {
                outDims[0] = tw / 2;
                outDims[1] = th;
                return;
            }
            if (sampling == 2) {
                outDims[0] = tw / 2;
                outDims[1] = th / 2;
                return;
            }
        }
        outDims[0] = tw;
        outDims[1] = th;
    }

    private static int samplingToChroma(int sampling) {
        if (sampling == 1) return 2;
        if (sampling == 2) return 1;
        return 3;
    }

    private static int readBlockU64(UnciBr br, int blockSize, boolean littleEndian, long[] outVal) {
        br.byteAlign();
        long bytePos = br.bitPos >> 3;
        if (blockSize <= 0 || blockSize > 8) return -1;
        if (bytePos + blockSize > br.len) return -1;
        long v = 0;
        int bpos = (int) bytePos;
        if (littleEndian) {
            for (int b = 0; b < blockSize; b++) {
                v |= (long) (br.data[bpos + b] & 0xFF) << (b * 8);
            }
        } else {
            for (int b = 0; b < blockSize; b++) {
                v = (v << 8) | (br.data[bpos + b] & 0xFF);
            }
        }
        br.bitPos += (long) blockSize * 8;
        outVal[0] = v;
        return 0;
    }

    private static int decodeBlockComponent(HeicContext ctx, Heic.Uncc uncc,
                                            int[] planeMap, int[] bitDepth,
                                            int ncomp, int tileCols, int tileRows,
                                            int tileW, int tileH, UnciBr br,
                                            Heic.Frame out, Heic.Abort ab) {
        int bsz = uncc.blockSize;
        if (bsz < 1 || bsz > 8 || uncc.pixelSize != 0 || uncc.samplingType != 0 ||
                uncc.componentsLittleEndian) {
            ctx.error(Heic.Severity.ERROR, "unci: block+component constraints not met");
            return -1;
        }
        for (int i = 0; i < ncomp; i++) {
            int bd = bitDepth[i];
            int bits = bsz * 8;
            if (bd <= bits / 2 || bd > bits) {
                ctx.error(Heic.Severity.ERROR, "unci: block component bit depth out of range");
                return -1;
            }
        }
        long[] blk = new long[1];
        for (int ty = 0; ty < tileRows; ty++) {
            for (int tx = 0; tx < tileCols; tx++) {
                if (Heic.Abort.check(ab)) return -1;
                br.byteAlign();
                long tileStart = br.bitPos >> 3;
                for (int i = 0; i < ncomp; i++) {
                    int plane = planeMap[i];
                    int bd = bitDepth[i];
                    int shift = uncc.blockPadLsb ? (bsz * 8 - bd) : 0;
                    long mask = (bd >= 64) ? -1L : ((1L << bd) - 1L);
                    int ox = tx * tileW, oy = ty * tileH;
                    for (int y = 0; y < tileH; y++) {
                        long rowStart = br.bitPos >> 3;
                        for (int x = 0; x < tileW; x++) {
                            if (readBlockU64(br, bsz, uncc.blockLittleEndian, blk) != 0)
                                return -1;
                            int val = (int) ((blk[0] >>> shift) & mask);
                            if (plane >= 0) {
                                storeSample(out, plane, ox + x, oy + y, expand8(val, bd));
                            }
                        }
                        br.byteAlign();
                        if (uncc.rowAlignSize != 0) {
                            long rowBytes = (br.bitPos >> 3) - rowStart;
                            if (rowBytes % uncc.rowAlignSize != 0) {
                                br.skipBytes(uncc.rowAlignSize - (rowBytes % uncc.rowAlignSize));
                            }
                        }
                    }
                }
                if (uncc.tileAlignSize != 0) {
                    long tileBytes = (br.bitPos >> 3) - tileStart;
                    if (tileBytes % uncc.tileAlignSize != 0) {
                        br.skipBytes(uncc.tileAlignSize - (tileBytes % uncc.tileAlignSize));
                    }
                }
            }
        }
        return 0;
    }

    private static int decodeBlockPixel(HeicContext ctx, Heic.Uncc uncc,
                                        int[] planeMap, int[] bitDepth, int ncomp,
                                        int tileCols, int tileRows, int tileW,
                                        int tileH, UnciBr br, Heic.Frame out,
                                        Heic.Abort ab) {
        int bsz = uncc.blockSize;
        int psz = uncc.pixelSize;
        int[] shifts = new int[16];
        long[] masks = new long[16];
        if (bsz == 0) bsz = (psz > 255 ? 0 : psz);
        if (bsz < 1 || bsz > 8 || psz == 0 || uncc.samplingType != 0 ||
                uncc.componentsLittleEndian) {
            ctx.error(Heic.Severity.ERROR, "unci: block+pixel constraints not met");
            return -1;
        }
        if (uncc.blockSize != 0 && uncc.blockSize != psz && psz < uncc.blockSize) {
            ctx.error(Heic.Severity.ERROR, "unci: pixel_size < block_size");
            return -1;
        }
        if (!uncc.blockPadLsb) {
            int bitOffset = 0;
            for (int i = 0; i < ncomp; i++) {
                int idx = uncc.blockReversed ? i : (ncomp - 1 - i);
                shifts[idx] = bitOffset;
                bitOffset += bitDepth[idx];
                masks[idx] = (bitDepth[idx] >= 64) ? -1L : ((1L << bitDepth[idx]) - 1L);
            }
        } else {
            int totalBits = bsz * 8;
            int bitOffset = totalBits;
            for (int i = 0; i < ncomp; i++) {
                int idx = uncc.blockReversed ? i : (ncomp - 1 - i);
                bitOffset -= bitDepth[idx];
                shifts[idx] = bitOffset;
                masks[idx] = (bitDepth[idx] >= 64) ? -1L : ((1L << bitDepth[idx]) - 1L);
            }
        }

        long[] blk = new long[1];
        for (int ty = 0; ty < tileRows; ty++) {
            for (int tx = 0; tx < tileCols; tx++) {
                if (Heic.Abort.check(ab)) return -1;
                br.byteAlign();
                long tileStart = br.bitPos >> 3;
                for (int y = 0; y < tileH; y++) {
                    long rowStart = br.bitPos >> 3;
                    for (int x = 0; x < tileW; x++) {
                        if (readBlockU64(br, bsz, uncc.blockLittleEndian, blk) != 0)
                            return -1;
                        for (int i = 0; i < ncomp; i++) {
                            int plane = planeMap[i];
                            int val = (int) ((blk[0] >>> shifts[i]) & masks[i]);
                            if (plane >= 0) {
                                storeSample(out, plane, tx * tileW + x, ty * tileH + y,
                                        expand8(val, bitDepth[i]));
                            }
                        }
                        if (psz > bsz) br.skipBytes(psz - bsz);
                    }
                    br.byteAlign();
                    if (uncc.rowAlignSize != 0) {
                        long rowBytes = (br.bitPos >> 3) - rowStart;
                        if (rowBytes % uncc.rowAlignSize != 0) {
                            br.skipBytes(uncc.rowAlignSize - (rowBytes % uncc.rowAlignSize));
                        }
                    }
                }
                if (uncc.tileAlignSize != 0) {
                    long tileBytes = (br.bitPos >> 3) - tileStart;
                    if (tileBytes % uncc.tileAlignSize != 0) {
                        br.skipBytes(uncc.tileAlignSize - (tileBytes % uncc.tileAlignSize));
                    }
                }
            }
        }
        return 0;
    }

    public static int decode(HeicContext ctx, Heic.Uncc uncc, Heic.Cmpc cmpc,
                             Heic.Cmpd cmpd, Heic.Icef icef,
                             byte[] data, int len, int width, int height,
                             Heic.Frame out, Heic.Abort ab) {
        out.reset();
        if (ctx == null || uncc == null || data == null || width <= 0 || height <= 0) return -1;
        if (Heic.Abort.check(ab)) return -1;

        int ncomp = uncc.nComponents;
        if (ncomp <= 0 || ncomp > 16 || uncc.components == null) {
            ctx.error(Heic.Severity.ERROR, "unci: bad component count");
            return -1;
        }
        int sampling = uncc.samplingType;
        if (sampling != 0 && sampling != 1 && sampling != 2) {
            ctx.error(Heic.Severity.ERROR, "unci: sampling type %d not supported", sampling);
            return -1;
        }
        int interleave = uncc.interleaveType;
        if (interleave < 0 || interleave > 4) {
            ctx.error(Heic.Severity.ERROR, "unci: interleave type %d not supported", interleave);
            return -1;
        }
        if (interleave == 2 && sampling != 1 && sampling != 2) {
            ctx.error(Heic.Severity.ERROR, "unci: mixed interleave needs 4:2:2 or 4:2:0");
            return -1;
        }
        if (sampling != 0 && interleave != 0 && interleave != 2 && interleave != 4) {
            ctx.error(Heic.Severity.ERROR, "unci: subsampled chroma needs planar/mixed/tile-component");
            return -1;
        }
        if (uncc.pixelSize != 0 && interleave != 1) {
            ctx.error(Heic.Severity.ERROR, "unci: pixel_size only with pixel interleave");
            return -1;
        }
        if (uncc.blockSize != 0 && interleave != 0 && interleave != 1) {
            ctx.error(Heic.Severity.ERROR, "unci: blocked layout only for component/pixel interleave");
            return -1;
        }

        int[] planeMap = new int[16];
        int[] bitDepth = new int[16];
        int[] align = new int[16];
        boolean hasRgb = false, hasAlpha = false, hasYuv = false;

        for (int i = 0; i < ncomp; i++) {
            Heic.UnccComp c = uncc.components[i];
            int bd = c.componentBitDepthMinusOne + 1;
            if (bd < 1 || bd > 16 || c.componentFormat != 0) {
                ctx.error(Heic.Severity.ERROR, "unci: only 1..16-bit unsigned integer components");
                return -1;
            }
            bitDepth[i] = bd;
            align[i] = c.componentAlignSize;
            int typ = resolveType(c, cmpd);
            if (typ >= 4 && typ <= 6) hasRgb = true;
            if (typ >= 1 && typ <= 3) hasYuv = true;
            if (typ == UNCI_A) hasAlpha = true;
            planeMap[i] = typeToPlane(typ);
        }

        int tileCols = uncc.numTileColsMinusOne + 1;
        int tileRows = uncc.numTileRowsMinusOne + 1;
        if (tileCols <= 0 || tileRows <= 0 || width % tileCols != 0 || height % tileRows != 0) {
            ctx.error(Heic.Severity.ERROR, "unci: invalid tile grid");
            return -1;
        }
        int tileW = width / tileCols;
        int tileH = height / tileRows;
        if (tileW == 0 || tileH == 0) {
            ctx.error(Heic.Severity.ERROR, "unci: zero tile size");
            return -1;
        }
        if (sampling == 1 && (tileW & 1) != 0) {
            ctx.error(Heic.Severity.ERROR, "unci: 4:2:2 needs even tile width");
            return -1;
        }
        if (sampling == 2 && ((tileW & 1) != 0 || (tileH & 1) != 0)) {
            ctx.error(Heic.Severity.ERROR, "unci: 4:2:0 needs even tile size");
            return -1;
        }

        byte[] pix = data;
        int pixLen = len;
        if (cmpc != null) {
            pix = decompressPayload(ctx, cmpc, icef, data, len);
            if (pix == null) return -1;
            pixLen = pix.length;
        }

        int chromaFmt = samplingToChroma(sampling);
        if (ctx.frameAlloc(out, width, height, 8, chromaFmt) != 0) {
            return -1;
        }
        out.fullRange = true;
        out.matrixCoeffs = hasRgb ? 0 : (hasYuv || ncomp == 1) ? 6 : 0;
        out.colorPrimaries = 1;
        out.transferCharacteristics = 13;

        if (hasAlpha) {
            long aCount = (long) width * height;
            if (aCount > Integer.MAX_VALUE || !ctx.trackAlloc(aCount * 2)) {
                ctx.frameFree(out);
                return -1;
            }
            out.a = new short[(int) aCount];
            out.aStride = width;
            Arrays.fill(out.a, (short) 255);
        }

        UnciBr br = new UnciBr(pix, pixLen);
        int[] pdims = new int[2];

        if (uncc.blockSize != 0) {
            int brc;
            if (interleave == 0) {
                brc = decodeBlockComponent(ctx, uncc, planeMap, bitDepth, ncomp,
                        tileCols, tileRows, tileW, tileH, br, out, ab);
            } else {
                brc = decodeBlockPixel(ctx, uncc, planeMap, bitDepth, ncomp,
                        tileCols, tileRows, tileW, tileH, br, out, ab);
            }
            if (brc != 0) {
                ctx.frameFree(out);
                return -1;
            }
            return finishUnci(out, hasRgb, hasYuv, ncomp);
        }

        if (interleave == 4) {
            for (int i = 0; i < ncomp; i++) {
                int plane = planeMap[i];
                if (Heic.Abort.check(ab)) {
                    ctx.frameFree(out);
                    return -1;
                }
                planeTileDims(plane, sampling, tileW, tileH, pdims);
                int ptw = pdims[0], pth = pdims[1];
                for (int tr = 0; tr < tileRows; tr++) {
                    for (int tc = 0; tc < tileCols; tc++) {
                        int ox = tc * ptw, oy = tr * pth;
                        br.byteAlign();
                        long tileStartBytes = br.bitPos >> 3;
                        for (int y = 0; y < pth; y++) {
                            long rowStart = br.bitPos >> 3;
                            if (bitDepth[i] != 8 || align[i] != 0 ||
                                    !copyComponent8Row(br, out, plane, ox, oy + y, ptw)) {
                                for (int x = 0; x < ptw; x++) {
                                    int val = readCompSample(br, bitDepth[i], align[i]);
                                    short v8 = expand8(val, bitDepth[i]);
                                    if (plane >= 0) storeSample(out, plane, ox + x, oy + y, v8);
                                }
                            }
                            br.byteAlign();
                            if (uncc.rowAlignSize != 0) {
                                long rowBytes = (br.bitPos >> 3) - rowStart;
                                if (rowBytes % uncc.rowAlignSize != 0) {
                                    br.skipBytes(uncc.rowAlignSize - (rowBytes % uncc.rowAlignSize));
                                }
                            }
                        }
                        if (uncc.tileAlignSize != 0) {
                            long tileBytes = (br.bitPos >> 3) - tileStartBytes;
                            if (tileBytes % uncc.tileAlignSize != 0) {
                                br.skipBytes(uncc.tileAlignSize - (tileBytes % uncc.tileAlignSize));
                            }
                        }
                    }
                }
            }
            return finishUnci(out, hasRgb, hasYuv, ncomp);
        }

        for (int ty = 0; ty < tileRows; ty++) {
            for (int tx = 0; tx < tileCols; tx++) {
                if (Heic.Abort.check(ab)) {
                    ctx.frameFree(out);
                    return -1;
                }
                br.byteAlign();
                long tileStartBytes = br.bitPos >> 3;

                if (interleave == 0) {
                    for (int i = 0; i < ncomp; i++) {
                        int plane = planeMap[i];
                        planeTileDims(plane, sampling, tileW, tileH, pdims);
                        int ptw = pdims[0], pth = pdims[1];
                        int ox = tx * ptw, oy = ty * pth;
                        for (int y = 0; y < pth; y++) {
                            long rowStart = br.bitPos >> 3;
                            if (bitDepth[i] != 8 || align[i] != 0 ||
                                    !copyComponent8Row(br, out, plane, ox, oy + y, ptw)) {
                                for (int x = 0; x < ptw; x++) {
                                    int val = readCompSample(br, bitDepth[i], align[i]);
                                    short v8 = expand8(val, bitDepth[i]);
                                    if (plane >= 0) storeSample(out, plane, ox + x, oy + y, v8);
                                }
                            }
                            br.byteAlign();
                            if (uncc.rowAlignSize != 0) {
                                long rowBytes = (br.bitPos >> 3) - rowStart;
                                if (rowBytes % uncc.rowAlignSize != 0) {
                                    br.skipBytes(uncc.rowAlignSize - (rowBytes % uncc.rowAlignSize));
                                }
                            }
                        }
                    }
                } else if (interleave == 2) {
                    boolean chromaDone = false;
                    for (int i = 0; i < ncomp; i++) {
                        int plane = planeMap[i];
                        planeTileDims(plane, sampling, tileW, tileH, pdims);
                        int ptw = pdims[0], pth = pdims[1];
                        int ox = tx * ptw, oy = ty * pth;
                        if (plane == 1 || plane == 2) {
                            int p0 = plane, p1 = (plane == 1) ? 2 : 1;
                            int bd = bitDepth[i];
                            if (chromaDone) continue;
                            for (int y = 0; y < pth; y++) {
                                for (int x = 0; x < ptw; x++) {
                                    int v0 = br.getBits(bd);
                                    int v1 = br.getBits(bd);
                                    storeSample(out, p0, ox + x, oy + y, expand8(v0, bd));
                                    storeSample(out, p1, ox + x, oy + y, expand8(v1, bd));
                                }
                                br.byteAlign();
                            }
                            chromaDone = true;
                        } else {
                            for (int y = 0; y < pth; y++) {
                                long rowStart = br.bitPos >> 3;
                                for (int x = 0; x < ptw; x++) {
                                    int val = readCompSample(br, bitDepth[i], align[i]);
                                    short v8 = expand8(val, bitDepth[i]);
                                    if (plane >= 0) storeSample(out, plane, ox + x, oy + y, v8);
                                }
                                br.byteAlign();
                                if (uncc.rowAlignSize != 0) {
                                    long rowBytes = (br.bitPos >> 3) - rowStart;
                                    if (rowBytes % uncc.rowAlignSize != 0) {
                                        br.skipBytes(uncc.rowAlignSize - (rowBytes % uncc.rowAlignSize));
                                    }
                                }
                            }
                        }
                    }
                } else if (interleave == 1) {
                    int ox = tx * tileW, oy = ty * tileH;
                    for (int y = 0; y < tileH; y++) {
                        long rowStart = br.bitPos >> 3;
                        for (int x = 0; x < tileW; x++) {
                            long pixStart = br.bitPos >> 3;
                            for (int i = 0; i < ncomp; i++) {
                                int val = readCompSample(br, bitDepth[i], align[i]);
                                short v8 = expand8(val, bitDepth[i]);
                                if (planeMap[i] >= 0) storeSample(out, planeMap[i], ox + x, oy + y, v8);
                            }
                            if (uncc.pixelSize != 0) {
                                br.byteAlign();
                                long used = (br.bitPos >> 3) - pixStart;
                                if (uncc.pixelSize < used) {
                                    ctx.error(Heic.Severity.ERROR, "unci: invalid pixel_size (too small)");
                                    ctx.frameFree(out);
                                    return -1;
                                }
                                if (uncc.pixelSize > used) {
                                    br.skipBytes(uncc.pixelSize - used);
                                }
                            }
                        }
                        br.byteAlign();
                        if (uncc.rowAlignSize != 0) {
                            long rowBytes = (br.bitPos >> 3) - rowStart;
                            if (rowBytes % uncc.rowAlignSize != 0) {
                                br.skipBytes(uncc.rowAlignSize - (rowBytes % uncc.rowAlignSize));
                            }
                        }
                    }
                } else {
                    int ox = tx * tileW, oy = ty * tileH;
                    for (int y = 0; y < tileH; y++) {
                        for (int i = 0; i < ncomp; i++) {
                            long rowStart = br.bitPos >> 3;
                            for (int x = 0; x < tileW; x++) {
                                int val = readCompSample(br, bitDepth[i], align[i]);
                                short v8 = expand8(val, bitDepth[i]);
                                if (planeMap[i] >= 0) storeSample(out, planeMap[i], ox + x, oy + y, v8);
                            }
                            br.byteAlign();
                            if (uncc.rowAlignSize != 0) {
                                long rowBytes = (br.bitPos >> 3) - rowStart;
                                if (rowBytes % uncc.rowAlignSize != 0) {
                                    br.skipBytes(uncc.rowAlignSize - (rowBytes % uncc.rowAlignSize));
                                }
                            }
                        }
                    }
                }

                if (uncc.tileAlignSize != 0) {
                    long tileBytes = (br.bitPos >> 3) - tileStartBytes;
                    if (tileBytes % uncc.tileAlignSize != 0) {
                        br.skipBytes(uncc.tileAlignSize - (tileBytes % uncc.tileAlignSize));
                    }
                }
            }
        }

        return finishUnci(out, hasRgb, hasYuv, ncomp);
    }

    private static int finishUnci(Heic.Frame out, boolean hasRgb, boolean hasYuv, int ncomp) {
        if (!hasRgb && !hasYuv && ncomp == 1) {
            if (out.cb != null && out.cr != null) {
                Arrays.fill(out.cb, (short) 128);
                Arrays.fill(out.cr, (short) 128);
            }
            out.matrixCoeffs = 6;
        }
        return 0;
    }
}
