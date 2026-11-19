/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec.dav1d;

import java.util.Arrays;

import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.ShortVector;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorShape;
import jdk.incubator.vector.VectorSpecies;

import static vavi.image.heicdec.dav1d.Dav1dHeaders.*;
import static vavi.image.heicdec.dav1d.Dav1dTables.dav1d_mc_subpel_filters;
import static vavi.image.heicdec.dav1d.Dav1dTables.dav1d_mc_warp_filter;
import static vavi.image.heicdec.dav1d.Dav1dTables.dav1d_obmc_masks;
import static vavi.image.heicdec.dav1d.Dav1dTables.dav1d_resize_filter;


/**
 * Dav1dMc — Unified 8/10/12-bit port of dav1d {@code mc_tmpl.c} and {@code mc.h}.
 * <p>
 * Pixel buffers are {@code short[]} with strides in pixels (unsigned samples masked with {@code & 0xFFFF}).
 * Intermediate {@code int16_t} buffers are signed {@code short[]} (not masked).
 */
public final class Dav1dMc {

    private Dav1dMc() {}

    // Vector API species for SIMD acceleration with scalar tail
    private static final VectorSpecies<Integer> INT_SPECIES = IntVector.SPECIES_PREFERRED;
    private static final int INT_LANES = INT_SPECIES.length();
    private static final VectorSpecies<Short> SHORT_FOR_INT =
            INT_LANES >= 4 ? VectorSpecies.of(short.class, VectorShape.forBitSize(INT_LANES * 16)) : null;

    // Thread-local scratch buffer for 2D intermediate filtering (max 128 * 135)
    private static final ThreadLocal<short[]> MID_BUF = ThreadLocal.withInitial(() -> new short[128 * 135]);

    // Mapping from Filter2d enum (0..8) to filter_type = type_h | (type_v << 2)
    private static final int[] FILTER_2D_TYPE = {
            DAV1D_FILTER_8TAP_REGULAR | (DAV1D_FILTER_8TAP_REGULAR << 2), // FILTER_2D_8TAP_REGULAR
            DAV1D_FILTER_8TAP_REGULAR | (DAV1D_FILTER_8TAP_SMOOTH  << 2), // FILTER_2D_8TAP_REGULAR_SMOOTH
            DAV1D_FILTER_8TAP_REGULAR | (DAV1D_FILTER_8TAP_SHARP   << 2), // FILTER_2D_8TAP_REGULAR_SHARP
            DAV1D_FILTER_8TAP_SHARP   | (DAV1D_FILTER_8TAP_REGULAR << 2), // FILTER_2D_8TAP_SHARP_REGULAR
            DAV1D_FILTER_8TAP_SHARP   | (DAV1D_FILTER_8TAP_SMOOTH  << 2), // FILTER_2D_8TAP_SHARP_SMOOTH
            DAV1D_FILTER_8TAP_SHARP   | (DAV1D_FILTER_8TAP_SHARP   << 2), // FILTER_2D_8TAP_SHARP
            DAV1D_FILTER_8TAP_SMOOTH  | (DAV1D_FILTER_8TAP_REGULAR << 2), // FILTER_2D_8TAP_SMOOTH_REGULAR
            DAV1D_FILTER_8TAP_SMOOTH  | (DAV1D_FILTER_8TAP_SMOOTH  << 2), // FILTER_2D_8TAP_SMOOTH
            DAV1D_FILTER_8TAP_SMOOTH  | (DAV1D_FILTER_8TAP_SHARP   << 2), // FILTER_2D_8TAP_SMOOTH_SHARP
    };

    // ---- Bitdepth helpers ----

    /** 4 for 8-bit and 10-bit; 2 for 12-bit. */
    private static int getIntermediateBits(int bitdepth_max) {
        return bitdepth_max == 255 ? 4 : (14 - bitdepth_from_max(bitdepth_max));
    }

    /** 0 for 8-bit; 8192 for 10/12-bit. */
    private static int getPrepBias(int bitdepth_max) {
        return bitdepth_max == 255 ? 0 : 8192;
    }

    // ---- Vector load/store helpers ----

    private static IntVector loadSignedShorts(short[] arr, int off) {
        return (IntVector) ShortVector.fromArray(SHORT_FOR_INT, arr, off).castShape(INT_SPECIES, 0);
    }

    private static IntVector loadUnsignedPixels(short[] arr, int off) {
        return ((IntVector) ShortVector.fromArray(SHORT_FOR_INT, arr, off).castShape(INT_SPECIES, 0)).and(0xFFFF);
    }

    private static void storeShorts(short[] arr, int off, IntVector v) {
        ((ShortVector) v.castShape(SHORT_FOR_INT, 0)).intoArray(arr, off);
    }

    // ---- Subpel filter helpers ----

    private static int[] getHFilter(int mx, int w, int filter_type) {
        if (mx == 0) return null;
        return w > 4
                ? dav1d_mc_subpel_filters[filter_type & 3][mx - 1]
                : dav1d_mc_subpel_filters[3 + (filter_type & 1)][mx - 1];
    }

    private static int[] getVFilter(int my, int h, int filter_type) {
        if (my == 0) return null;
        return h > 4
                ? dav1d_mc_subpel_filters[filter_type >> 2][my - 1]
                : dav1d_mc_subpel_filters[3 + ((filter_type >> 2) & 1)][my - 1];
    }

    private static int filter8tapUnsigned(short[] src, int idx, int[] f, int stride) {
        return f[0] * (src[idx - 3 * stride] & 0xFFFF)
             + f[1] * (src[idx - 2 * stride] & 0xFFFF)
             + f[2] * (src[idx -     stride] & 0xFFFF)
             + f[3] * (src[idx             ] & 0xFFFF)
             + f[4] * (src[idx +     stride] & 0xFFFF)
             + f[5] * (src[idx + 2 * stride] & 0xFFFF)
             + f[6] * (src[idx + 3 * stride] & 0xFFFF)
             + f[7] * (src[idx + 4 * stride] & 0xFFFF);
    }

    private static int filter8tapSigned(short[] src, int idx, int[] f, int stride) {
        return f[0] * src[idx - 3 * stride]
             + f[1] * src[idx - 2 * stride]
             + f[2] * src[idx -     stride]
             + f[3] * src[idx             ]
             + f[4] * src[idx +     stride]
             + f[5] * src[idx + 2 * stride]
             + f[6] * src[idx + 3 * stride]
             + f[7] * src[idx + 4 * stride];
    }

    private static int filter8tapMidPtrs(short[] mid, int[] midOffs, int x, int[] f) {
        return f[0] * mid[midOffs[0] + x]
             + f[1] * mid[midOffs[1] + x]
             + f[2] * mid[midOffs[2] + x]
             + f[3] * mid[midOffs[3] + x]
             + f[4] * mid[midOffs[4] + x]
             + f[5] * mid[midOffs[5] + x]
             + f[6] * mid[midOffs[6] + x]
             + f[7] * mid[midOffs[7] + x];
    }

    private static int filterBilinUnsigned(short[] src, int idx, int mxy, int stride) {
        int s0 = src[idx] & 0xFFFF;
        int s1 = src[idx + stride] & 0xFFFF;
        return 16 * s0 + mxy * (s1 - s0);
    }

    private static int filterBilinSigned(short[] src, int idx, int mxy, int stride) {
        int s0 = src[idx];
        int s1 = src[idx + stride];
        return 16 * s0 + mxy * (s1 - s0);
    }

    private static int filterBilin2Signed(short[] mid, int off1, int off2, int x, int mxy) {
        int s0 = mid[off1 + x];
        int s1 = mid[off2 + x];
        return 16 * s0 + mxy * (s1 - s0);
    }

    // ---- Basic copy / prep ----

    private static void put_c(short[] dst, int dstOff, int dst_stride,
                              short[] src, int srcOff, int src_stride,
                              int w, int h) {
        do {
            System.arraycopy(src, srcOff, dst, dstOff, w);
            dstOff += dst_stride;
            srcOff += src_stride;
        } while (--h != 0);
    }

    private static void prep_c(short[] tmp, int tmpOff,
                               short[] src, int srcOff, int src_stride,
                               int w, int h, int bitdepth_max) {
        int intermediate_bits = getIntermediateBits(bitdepth_max);
        int prep_bias = getPrepBias(bitdepth_max);
        do {
            int x = 0;
            if (SHORT_FOR_INT != null) {
                for (; x <= w - INT_LANES; x += INT_LANES) {
                    IntVector v = loadUnsignedPixels(src, srcOff + x)
                            .lanewise(VectorOperators.LSHL, intermediate_bits)
                            .sub(prep_bias);
                    storeShorts(tmp, tmpOff + x, v);
                }
            }
            for (; x < w; x++) {
                tmp[tmpOff + x] = (short) (((src[srcOff + x] & 0xFFFF) << intermediate_bits) - prep_bias);
            }
            tmpOff += w;
            srcOff += src_stride;
        } while (--h != 0);
    }

    // ---- 8-tap MC ----

    private static void put_8tap_c(short[] dst, int dstOff, int dst_stride,
                                   short[] src, int srcOff, int src_stride,
                                   int w, int h, int mx, int my,
                                   int filter_type, int bitdepth_max) {
        int intermediate_bits = getIntermediateBits(bitdepth_max);
        int intermediate_rnd = 32 + ((1 << (6 - intermediate_bits)) >> 1);

        int[] fh = getHFilter(mx, w, filter_type);
        int[] fv = getVFilter(my, h, filter_type);

        if (fh != null) {
            int fh0 = fh[0], fh1 = fh[1], fh2 = fh[2], fh3 = fh[3];
            int fh4 = fh[4], fh5 = fh[5], fh6 = fh[6], fh7 = fh[7];
            if (fv != null) {
                int fv0 = fv[0], fv1 = fv[1], fv2 = fv[2], fv3 = fv[3];
                int fv4 = fv[4], fv5 = fv[5], fv6 = fv[6], fv7 = fv[7];
                int tmp_h = h + 7;
                short[] mid = MID_BUF.get();
                int midOff = 0;
                int hSh = 6 - intermediate_bits;
                int hRnd = (1 << hSh) >> 1;

                srcOff -= src_stride * 3;
                do {
                    int x = 0;
                    if (SHORT_FOR_INT != null) {
                        for (; x <= w - INT_LANES; x += INT_LANES) {
                            int idx = srcOff + x;
                            IntVector acc = loadUnsignedPixels(src, idx - 3).mul(fh0)
                                    .add(loadUnsignedPixels(src, idx - 2).mul(fh1))
                                    .add(loadUnsignedPixels(src, idx - 1).mul(fh2))
                                    .add(loadUnsignedPixels(src, idx    ).mul(fh3))
                                    .add(loadUnsignedPixels(src, idx + 1).mul(fh4))
                                    .add(loadUnsignedPixels(src, idx + 2).mul(fh5))
                                    .add(loadUnsignedPixels(src, idx + 3).mul(fh6))
                                    .add(loadUnsignedPixels(src, idx + 4).mul(fh7))
                                    .add(hRnd).lanewise(VectorOperators.ASHR, hSh);
                            storeShorts(mid, midOff + x, acc);
                        }
                    }
                    for (; x < w; x++) {
                        mid[midOff + x] = (short) ((filter8tapUnsigned(src, srcOff + x, fh, 1) + hRnd) >> hSh);
                    }
                    midOff += 128;
                    srcOff += src_stride;
                } while (--tmp_h != 0);

                midOff = 128 * 3;
                int vSh = 6 + intermediate_bits;
                int vRnd = (1 << vSh) >> 1;
                do {
                    int x = 0;
                    if (SHORT_FOR_INT != null) {
                        for (; x <= w - INT_LANES; x += INT_LANES) {
                            int idx = midOff + x;
                            IntVector acc = loadSignedShorts(mid, idx - 3 * 128).mul(fv0)
                                    .add(loadSignedShorts(mid, idx - 2 * 128).mul(fv1))
                                    .add(loadSignedShorts(mid, idx -     128).mul(fv2))
                                    .add(loadSignedShorts(mid, idx          ).mul(fv3))
                                    .add(loadSignedShorts(mid, idx +     128).mul(fv4))
                                    .add(loadSignedShorts(mid, idx + 2 * 128).mul(fv5))
                                    .add(loadSignedShorts(mid, idx + 3 * 128).mul(fv6))
                                    .add(loadSignedShorts(mid, idx + 4 * 128).mul(fv7))
                                    .add(vRnd).lanewise(VectorOperators.ASHR, vSh)
                                    .max(0).min(bitdepth_max);
                            storeShorts(dst, dstOff + x, acc);
                        }
                    }
                    for (; x < w; x++) {
                        dst[dstOff + x] = (short) iclip_pixel(
                                (filter8tapSigned(mid, midOff + x, fv, 128) + vRnd) >> vSh, bitdepth_max);
                    }
                    midOff += 128;
                    dstOff += dst_stride;
                } while (--h != 0);
            } else {
                do {
                    int x = 0;
                    if (SHORT_FOR_INT != null) {
                        for (; x <= w - INT_LANES; x += INT_LANES) {
                            int idx = srcOff + x;
                            IntVector acc = loadUnsignedPixels(src, idx - 3).mul(fh0)
                                    .add(loadUnsignedPixels(src, idx - 2).mul(fh1))
                                    .add(loadUnsignedPixels(src, idx - 1).mul(fh2))
                                    .add(loadUnsignedPixels(src, idx    ).mul(fh3))
                                    .add(loadUnsignedPixels(src, idx + 1).mul(fh4))
                                    .add(loadUnsignedPixels(src, idx + 2).mul(fh5))
                                    .add(loadUnsignedPixels(src, idx + 3).mul(fh6))
                                    .add(loadUnsignedPixels(src, idx + 4).mul(fh7))
                                    .add(intermediate_rnd).lanewise(VectorOperators.ASHR, 6)
                                    .max(0).min(bitdepth_max);
                            storeShorts(dst, dstOff + x, acc);
                        }
                    }
                    for (; x < w; x++) {
                        dst[dstOff + x] = (short) iclip_pixel(
                                (filter8tapUnsigned(src, srcOff + x, fh, 1) + intermediate_rnd) >> 6, bitdepth_max);
                    }
                    dstOff += dst_stride;
                    srcOff += src_stride;
                } while (--h != 0);
            }
        } else if (fv != null) {
            int fv0 = fv[0], fv1 = fv[1], fv2 = fv[2], fv3 = fv[3];
            int fv4 = fv[4], fv5 = fv[5], fv6 = fv[6], fv7 = fv[7];
            do {
                int x = 0;
                if (SHORT_FOR_INT != null) {
                    for (; x <= w - INT_LANES; x += INT_LANES) {
                        int idx = srcOff + x;
                        IntVector acc = loadUnsignedPixels(src, idx - 3 * src_stride).mul(fv0)
                                .add(loadUnsignedPixels(src, idx - 2 * src_stride).mul(fv1))
                                .add(loadUnsignedPixels(src, idx -     src_stride).mul(fv2))
                                .add(loadUnsignedPixels(src, idx                 ).mul(fv3))
                                .add(loadUnsignedPixels(src, idx +     src_stride).mul(fv4))
                                .add(loadUnsignedPixels(src, idx + 2 * src_stride).mul(fv5))
                                .add(loadUnsignedPixels(src, idx + 3 * src_stride).mul(fv6))
                                .add(loadUnsignedPixels(src, idx + 4 * src_stride).mul(fv7))
                                .add(32).lanewise(VectorOperators.ASHR, 6)
                                .max(0).min(bitdepth_max);
                        storeShorts(dst, dstOff + x, acc);
                    }
                }
                for (; x < w; x++) {
                    dst[dstOff + x] = (short) iclip_pixel(
                            (filter8tapUnsigned(src, srcOff + x, fv, src_stride) + 32) >> 6, bitdepth_max);
                }
                dstOff += dst_stride;
                srcOff += src_stride;
            } while (--h != 0);
        } else {
            put_c(dst, dstOff, dst_stride, src, srcOff, src_stride, w, h);
        }
    }

    private static void put_8tap_scaled_c(short[] dst, int dstOff, int dst_stride,
                                          short[] src, int srcOff, int src_stride,
                                          int w, int h, int mx, int my,
                                          int dx, int dy, int filter_type,
                                          int bitdepth_max) {
        int intermediate_bits = getIntermediateBits(bitdepth_max);
        int intermediate_rnd = (1 << intermediate_bits) >> 1;
        int hSh = 6 - intermediate_bits;
        int hRnd = (1 << hSh) >> 1;
        int vSh = 6 + intermediate_bits;
        int vRnd = (1 << vSh) >> 1;

        short[] mid = MID_BUF.get();
        int[] midOffs = { 0, 128, 256, 384, 512, 640, 768, 896 };
        int in_y = -8;

        srcOff -= src_stride * 3;

        for (int y = 0; y < h; y++) {
            int src_y = my >> 10;
            int[] fv = getVFilter((my & 0x3ff) >> 6, h, filter_type);

            while (in_y < src_y) {
                int imx = mx, ioff = 0;
                int midOff = midOffs[0];
                for (int i = 0; i < 7; i++) {
                    midOffs[i] = midOffs[i + 1];
                }
                midOffs[7] = midOff;

                for (int x = 0; x < w; x++) {
                    int[] fh = getHFilter(imx >> 6, w, filter_type);
                    mid[midOff + x] = (short) (fh != null
                            ? (filter8tapUnsigned(src, srcOff + ioff, fh, 1) + hRnd) >> hSh
                            : (src[srcOff + ioff] & 0xFFFF) << intermediate_bits);
                    imx += dx;
                    ioff += imx >> 10;
                    imx &= 0x3ff;
                }

                srcOff += src_stride;
                in_y++;
            }

            if (fv != null) {
                for (int x = 0; x < w; x++) {
                    dst[dstOff + x] = (short) iclip_pixel(
                            (filter8tapMidPtrs(mid, midOffs, x, fv) + vRnd) >> vSh, bitdepth_max);
                }
            } else {
                int mid3 = midOffs[3];
                for (int x = 0; x < w; x++) {
                    dst[dstOff + x] = (short) iclip_pixel(
                            (mid[mid3 + x] + intermediate_rnd) >> intermediate_bits, bitdepth_max);
                }
            }

            my += dy;
            dstOff += dst_stride;
        }
    }

    private static void prep_8tap_c(short[] tmp, int tmpOff,
                                    short[] src, int srcOff, int src_stride,
                                    int w, int h, int mx, int my,
                                    int filter_type, int bitdepth_max) {
        int intermediate_bits = getIntermediateBits(bitdepth_max);
        int prep_bias = getPrepBias(bitdepth_max);
        int hSh = 6 - intermediate_bits;
        int hRnd = (1 << hSh) >> 1;

        int[] fh = getHFilter(mx, w, filter_type);
        int[] fv = getVFilter(my, h, filter_type);

        if (fh != null) {
            int fh0 = fh[0], fh1 = fh[1], fh2 = fh[2], fh3 = fh[3];
            int fh4 = fh[4], fh5 = fh[5], fh6 = fh[6], fh7 = fh[7];
            if (fv != null) {
                int fv0 = fv[0], fv1 = fv[1], fv2 = fv[2], fv3 = fv[3];
                int fv4 = fv[4], fv5 = fv[5], fv6 = fv[6], fv7 = fv[7];
                int tmp_h = h + 7;
                short[] mid = MID_BUF.get();
                int midOff = 0;

                srcOff -= src_stride * 3;
                do {
                    int x = 0;
                    if (SHORT_FOR_INT != null) {
                        for (; x <= w - INT_LANES; x += INT_LANES) {
                            int idx = srcOff + x;
                            IntVector acc = loadUnsignedPixels(src, idx - 3).mul(fh0)
                                    .add(loadUnsignedPixels(src, idx - 2).mul(fh1))
                                    .add(loadUnsignedPixels(src, idx - 1).mul(fh2))
                                    .add(loadUnsignedPixels(src, idx    ).mul(fh3))
                                    .add(loadUnsignedPixels(src, idx + 1).mul(fh4))
                                    .add(loadUnsignedPixels(src, idx + 2).mul(fh5))
                                    .add(loadUnsignedPixels(src, idx + 3).mul(fh6))
                                    .add(loadUnsignedPixels(src, idx + 4).mul(fh7))
                                    .add(hRnd).lanewise(VectorOperators.ASHR, hSh);
                            storeShorts(mid, midOff + x, acc);
                        }
                    }
                    for (; x < w; x++) {
                        mid[midOff + x] = (short) ((filter8tapUnsigned(src, srcOff + x, fh, 1) + hRnd) >> hSh);
                    }
                    midOff += 128;
                    srcOff += src_stride;
                } while (--tmp_h != 0);

                midOff = 128 * 3;
                do {
                    int x = 0;
                    if (SHORT_FOR_INT != null) {
                        for (; x <= w - INT_LANES; x += INT_LANES) {
                            int idx = midOff + x;
                            IntVector acc = loadSignedShorts(mid, idx - 3 * 128).mul(fv0)
                                    .add(loadSignedShorts(mid, idx - 2 * 128).mul(fv1))
                                    .add(loadSignedShorts(mid, idx -     128).mul(fv2))
                                    .add(loadSignedShorts(mid, idx          ).mul(fv3))
                                    .add(loadSignedShorts(mid, idx +     128).mul(fv4))
                                    .add(loadSignedShorts(mid, idx + 2 * 128).mul(fv5))
                                    .add(loadSignedShorts(mid, idx + 3 * 128).mul(fv6))
                                    .add(loadSignedShorts(mid, idx + 4 * 128).mul(fv7))
                                    .add(32).lanewise(VectorOperators.ASHR, 6)
                                    .sub(prep_bias);
                            storeShorts(tmp, tmpOff + x, acc);
                        }
                    }
                    for (; x < w; x++) {
                        tmp[tmpOff + x] = (short) (((filter8tapSigned(mid, midOff + x, fv, 128) + 32) >> 6) - prep_bias);
                    }
                    midOff += 128;
                    tmpOff += w;
                } while (--h != 0);
            } else {
                do {
                    int x = 0;
                    if (SHORT_FOR_INT != null) {
                        for (; x <= w - INT_LANES; x += INT_LANES) {
                            int idx = srcOff + x;
                            IntVector acc = loadUnsignedPixels(src, idx - 3).mul(fh0)
                                    .add(loadUnsignedPixels(src, idx - 2).mul(fh1))
                                    .add(loadUnsignedPixels(src, idx - 1).mul(fh2))
                                    .add(loadUnsignedPixels(src, idx    ).mul(fh3))
                                    .add(loadUnsignedPixels(src, idx + 1).mul(fh4))
                                    .add(loadUnsignedPixels(src, idx + 2).mul(fh5))
                                    .add(loadUnsignedPixels(src, idx + 3).mul(fh6))
                                    .add(loadUnsignedPixels(src, idx + 4).mul(fh7))
                                    .add(hRnd).lanewise(VectorOperators.ASHR, hSh)
                                    .sub(prep_bias);
                            storeShorts(tmp, tmpOff + x, acc);
                        }
                    }
                    for (; x < w; x++) {
                        tmp[tmpOff + x] = (short) (((filter8tapUnsigned(src, srcOff + x, fh, 1) + hRnd) >> hSh) - prep_bias);
                    }
                    tmpOff += w;
                    srcOff += src_stride;
                } while (--h != 0);
            }
        } else if (fv != null) {
            int fv0 = fv[0], fv1 = fv[1], fv2 = fv[2], fv3 = fv[3];
            int fv4 = fv[4], fv5 = fv[5], fv6 = fv[6], fv7 = fv[7];
            do {
                int x = 0;
                if (SHORT_FOR_INT != null) {
                    for (; x <= w - INT_LANES; x += INT_LANES) {
                        int idx = srcOff + x;
                        IntVector acc = loadUnsignedPixels(src, idx - 3 * src_stride).mul(fv0)
                                .add(loadUnsignedPixels(src, idx - 2 * src_stride).mul(fv1))
                                .add(loadUnsignedPixels(src, idx -     src_stride).mul(fv2))
                                .add(loadUnsignedPixels(src, idx                 ).mul(fv3))
                                .add(loadUnsignedPixels(src, idx +     src_stride).mul(fv4))
                                .add(loadUnsignedPixels(src, idx + 2 * src_stride).mul(fv5))
                                .add(loadUnsignedPixels(src, idx + 3 * src_stride).mul(fv6))
                                .add(loadUnsignedPixels(src, idx + 4 * src_stride).mul(fv7))
                                .add(hRnd).lanewise(VectorOperators.ASHR, hSh)
                                .sub(prep_bias);
                        storeShorts(tmp, tmpOff + x, acc);
                    }
                }
                for (; x < w; x++) {
                    tmp[tmpOff + x] = (short) (((filter8tapUnsigned(src, srcOff + x, fv, src_stride) + hRnd) >> hSh) - prep_bias);
                }
                tmpOff += w;
                srcOff += src_stride;
            } while (--h != 0);
        } else {
            prep_c(tmp, tmpOff, src, srcOff, src_stride, w, h, bitdepth_max);
        }
    }

    private static void prep_8tap_scaled_c(short[] tmp, int tmpOff,
                                           short[] src, int srcOff, int src_stride,
                                           int w, int h, int mx, int my,
                                           int dx, int dy, int filter_type,
                                           int bitdepth_max) {
        int intermediate_bits = getIntermediateBits(bitdepth_max);
        int prep_bias = getPrepBias(bitdepth_max);
        int hSh = 6 - intermediate_bits;
        int hRnd = (1 << hSh) >> 1;

        short[] mid = MID_BUF.get();
        int[] midOffs = { 0, 128, 256, 384, 512, 640, 768, 896 };
        int in_y = -8;

        srcOff -= src_stride * 3;

        for (int y = 0; y < h; y++) {
            int src_y = my >> 10;
            int[] fv = getVFilter((my & 0x3ff) >> 6, h, filter_type);

            while (in_y < src_y) {
                int imx = mx, ioff = 0;
                int midOff = midOffs[0];
                for (int i = 0; i < 7; i++) {
                    midOffs[i] = midOffs[i + 1];
                }
                midOffs[7] = midOff;

                for (int x = 0; x < w; x++) {
                    int[] fh = getHFilter(imx >> 6, w, filter_type);
                    mid[midOff + x] = (short) (fh != null
                            ? (filter8tapUnsigned(src, srcOff + ioff, fh, 1) + hRnd) >> hSh
                            : (src[srcOff + ioff] & 0xFFFF) << intermediate_bits);
                    imx += dx;
                    ioff += imx >> 10;
                    imx &= 0x3ff;
                }

                srcOff += src_stride;
                in_y++;
            }

            if (fv != null) {
                for (int x = 0; x < w; x++) {
                    tmp[tmpOff + x] = (short) (((filter8tapMidPtrs(mid, midOffs, x, fv) + 32) >> 6) - prep_bias);
                }
            } else {
                int mid3 = midOffs[3];
                for (int x = 0; x < w; x++) {
                    tmp[tmpOff + x] = (short) (mid[mid3 + x] - prep_bias);
                }
            }

            my += dy;
            tmpOff += w;
        }
    }

    // ---- Bilinear MC ----

    private static void put_bilin_c(short[] dst, int dstOff, int dst_stride,
                                    short[] src, int srcOff, int src_stride,
                                    int w, int h, int mx, int my,
                                    int bitdepth_max) {
        int intermediate_bits = getIntermediateBits(bitdepth_max);
        int intermediate_rnd = (1 << intermediate_bits) >> 1;
        int hSh = 4 - intermediate_bits;
        int hRnd = (1 << hSh) >> 1;

        if (mx != 0) {
            if (my != 0) {
                short[] mid = MID_BUF.get();
                int midOff = 0;
                int tmp_h = h + 1;

                do {
                    for (int x = 0; x < w; x++) {
                        mid[midOff + x] = (short) ((filterBilinUnsigned(src, srcOff + x, mx, 1) + hRnd) >> hSh);
                    }
                    midOff += 128;
                    srcOff += src_stride;
                } while (--tmp_h != 0);

                midOff = 0;
                int vSh = 4 + intermediate_bits;
                int vRnd = (1 << vSh) >> 1;
                do {
                    for (int x = 0; x < w; x++) {
                        dst[dstOff + x] = (short) iclip_pixel(
                                (filterBilinSigned(mid, midOff + x, my, 128) + vRnd) >> vSh, bitdepth_max);
                    }
                    midOff += 128;
                    dstOff += dst_stride;
                } while (--h != 0);
            } else {
                do {
                    for (int x = 0; x < w; x++) {
                        int px = (filterBilinUnsigned(src, srcOff + x, mx, 1) + hRnd) >> hSh;
                        dst[dstOff + x] = (short) iclip_pixel(
                                (px + intermediate_rnd) >> intermediate_bits, bitdepth_max);
                    }
                    dstOff += dst_stride;
                    srcOff += src_stride;
                } while (--h != 0);
            }
        } else if (my != 0) {
            do {
                for (int x = 0; x < w; x++) {
                    dst[dstOff + x] = (short) iclip_pixel(
                            (filterBilinUnsigned(src, srcOff + x, my, src_stride) + 8) >> 4, bitdepth_max);
                }
                dstOff += dst_stride;
                srcOff += src_stride;
            } while (--h != 0);
        } else {
            put_c(dst, dstOff, dst_stride, src, srcOff, src_stride, w, h);
        }
    }

    private static void put_bilin_scaled_c(short[] dst, int dstOff, int dst_stride,
                                           short[] src, int srcOff, int src_stride,
                                           int w, int h, int mx, int my,
                                           int dx, int dy, int bitdepth_max) {
        int intermediate_bits = getIntermediateBits(bitdepth_max);
        int hSh = 4 - intermediate_bits;
        int hRnd = (1 << hSh) >> 1;
        int vSh = 4 + intermediate_bits;
        int vRnd = (1 << vSh) >> 1;

        short[] mid = MID_BUF.get();
        int in_y = -2;

        do {
            int y = my >> 10;
            int mid1Off = (y & 1) * 128;
            int mid2Off = ((y + 1) & 1) * 128;
            int dmy = my & 0x3ff;

            while (in_y < y) {
                int imx = mx, ioff = 0;
                int midOff = (in_y & 1) * 128;

                for (int x = 0; x < w; x++) {
                    mid[midOff + x] = (short) ((filterBilinUnsigned(src, srcOff + ioff, imx >> 6, 1) + hRnd) >> hSh);
                    imx += dx;
                    ioff += imx >> 10;
                    imx &= 0x3ff;
                }

                srcOff += src_stride;
                in_y++;
            }

            int mxy = dmy >> 6;
            for (int x = 0; x < w; x++) {
                dst[dstOff + x] = (short) iclip_pixel(
                        (filterBilin2Signed(mid, mid1Off, mid2Off, x, mxy) + vRnd) >> vSh, bitdepth_max);
            }

            my += dy;
            dstOff += dst_stride;
        } while (--h != 0);
    }

    private static void prep_bilin_c(short[] tmp, int tmpOff,
                                     short[] src, int srcOff, int src_stride,
                                     int w, int h, int mx, int my,
                                     int bitdepth_max) {
        int intermediate_bits = getIntermediateBits(bitdepth_max);
        int prep_bias = getPrepBias(bitdepth_max);
        int hSh = 4 - intermediate_bits;
        int hRnd = (1 << hSh) >> 1;

        if (mx != 0) {
            if (my != 0) {
                short[] mid = MID_BUF.get();
                int midOff = 0;
                int tmp_h = h + 1;

                do {
                    for (int x = 0; x < w; x++) {
                        mid[midOff + x] = (short) ((filterBilinUnsigned(src, srcOff + x, mx, 1) + hRnd) >> hSh);
                    }
                    midOff += 128;
                    srcOff += src_stride;
                } while (--tmp_h != 0);

                midOff = 0;
                do {
                    for (int x = 0; x < w; x++) {
                        tmp[tmpOff + x] = (short) (((filterBilinSigned(mid, midOff + x, my, 128) + 8) >> 4) - prep_bias);
                    }
                    midOff += 128;
                    tmpOff += w;
                } while (--h != 0);
            } else {
                do {
                    for (int x = 0; x < w; x++) {
                        tmp[tmpOff + x] = (short) (((filterBilinUnsigned(src, srcOff + x, mx, 1) + hRnd) >> hSh) - prep_bias);
                    }
                    tmpOff += w;
                    srcOff += src_stride;
                } while (--h != 0);
            }
        } else if (my != 0) {
            do {
                for (int x = 0; x < w; x++) {
                    tmp[tmpOff + x] = (short) (((filterBilinUnsigned(src, srcOff + x, my, src_stride) + hRnd) >> hSh) - prep_bias);
                }
                tmpOff += w;
                srcOff += src_stride;
            } while (--h != 0);
        } else {
            prep_c(tmp, tmpOff, src, srcOff, src_stride, w, h, bitdepth_max);
        }
    }

    private static void prep_bilin_scaled_c(short[] tmp, int tmpOff,
                                            short[] src, int srcOff, int src_stride,
                                            int w, int h, int mx, int my,
                                            int dx, int dy, int bitdepth_max) {
        int intermediate_bits = getIntermediateBits(bitdepth_max);
        int prep_bias = getPrepBias(bitdepth_max);
        int hSh = 4 - intermediate_bits;
        int hRnd = (1 << hSh) >> 1;

        short[] mid = MID_BUF.get();
        int in_y = -2;

        do {
            int y = my >> 10;
            int mid1Off = (y & 1) * 128;
            int mid2Off = ((y + 1) & 1) * 128;
            int dmy = my & 0x3ff;

            while (in_y < y) {
                int imx = mx, ioff = 0;
                int midOff = (in_y & 1) * 128;

                for (int x = 0; x < w; x++) {
                    mid[midOff + x] = (short) ((filterBilinUnsigned(src, srcOff + ioff, imx >> 6, 1) + hRnd) >> hSh);
                    imx += dx;
                    ioff += imx >> 10;
                    imx &= 0x3ff;
                }

                srcOff += src_stride;
                in_y++;
            }

            int mxy = dmy >> 6;
            for (int x = 0; x < w; x++) {
                tmp[tmpOff + x] = (short) (((filterBilin2Signed(mid, mid1Off, mid2Off, x, mxy) + 8) >> 4) - prep_bias);
            }

            my += dy;
            tmpOff += w;
        } while (--h != 0);
    }

    // ---- Public Dav1dMCDSPContext API ----

    public static void mc(int filter2d, short[] dst, int dstOff, int dst_stride,
                          short[] src, int srcOff, int src_stride,
                          int w, int h, int mx, int my, int bitdepth_max) {
        if (filter2d == FILTER_2D_BILINEAR) {
            put_bilin_c(dst, dstOff, dst_stride, src, srcOff, src_stride, w, h, mx, my, bitdepth_max);
        } else {
            put_8tap_c(dst, dstOff, dst_stride, src, srcOff, src_stride, w, h, mx, my,
                    FILTER_2D_TYPE[filter2d], bitdepth_max);
        }
    }

    public static void mct(int filter2d, short[] tmp, int tmpOff,
                           short[] src, int srcOff, int src_stride,
                           int w, int h, int mx, int my, int bitdepth_max) {
        if (filter2d == FILTER_2D_BILINEAR) {
            prep_bilin_c(tmp, tmpOff, src, srcOff, src_stride, w, h, mx, my, bitdepth_max);
        } else {
            prep_8tap_c(tmp, tmpOff, src, srcOff, src_stride, w, h, mx, my,
                    FILTER_2D_TYPE[filter2d], bitdepth_max);
        }
    }

    public static void mc_scaled(int filter2d, short[] dst, int dstOff, int dst_stride,
                                 short[] src, int srcOff, int src_stride,
                                 int w, int h, int mx, int my, int dx, int dy, int bitdepth_max) {
        if (filter2d == FILTER_2D_BILINEAR) {
            put_bilin_scaled_c(dst, dstOff, dst_stride, src, srcOff, src_stride,
                    w, h, mx, my, dx, dy, bitdepth_max);
        } else {
            put_8tap_scaled_c(dst, dstOff, dst_stride, src, srcOff, src_stride,
                    w, h, mx, my, dx, dy, FILTER_2D_TYPE[filter2d], bitdepth_max);
        }
    }

    public static void mct_scaled(int filter2d, short[] tmp, int tmpOff,
                                  short[] src, int srcOff, int src_stride,
                                  int w, int h, int mx, int my, int dx, int dy, int bitdepth_max) {
        if (filter2d == FILTER_2D_BILINEAR) {
            prep_bilin_scaled_c(tmp, tmpOff, src, srcOff, src_stride,
                    w, h, mx, my, dx, dy, bitdepth_max);
        } else {
            prep_8tap_scaled_c(tmp, tmpOff, src, srcOff, src_stride,
                    w, h, mx, my, dx, dy, FILTER_2D_TYPE[filter2d], bitdepth_max);
        }
    }

    public static void avg(short[] dst, int dstOff, int dst_stride,
                           short[] tmp1, int tmp1Off, short[] tmp2, int tmp2Off,
                           int w, int h, int bitdepth_max) {
        int intermediate_bits = getIntermediateBits(bitdepth_max);
        int prep_bias = getPrepBias(bitdepth_max);
        int sh = intermediate_bits + 1;
        int rnd = (1 << intermediate_bits) + prep_bias * 2;
        do {
            int x = 0;
            if (SHORT_FOR_INT != null) {
                for (; x <= w - INT_LANES; x += INT_LANES) {
                    IntVector v1 = loadSignedShorts(tmp1, tmp1Off + x);
                    IntVector v2 = loadSignedShorts(tmp2, tmp2Off + x);
                    IntVector res = v1.add(v2).add(rnd)
                            .lanewise(VectorOperators.ASHR, sh)
                            .max(0).min(bitdepth_max);
                    storeShorts(dst, dstOff + x, res);
                }
            }
            for (; x < w; x++) {
                dst[dstOff + x] = (short) iclip_pixel(
                        (tmp1[tmp1Off + x] + tmp2[tmp2Off + x] + rnd) >> sh, bitdepth_max);
            }
            tmp1Off += w;
            tmp2Off += w;
            dstOff += dst_stride;
        } while (--h != 0);
    }

    public static void w_avg(short[] dst, int dstOff, int dst_stride,
                             short[] tmp1, int tmp1Off, short[] tmp2, int tmp2Off,
                             int w, int h, int weight, int bitdepth_max) {
        int intermediate_bits = getIntermediateBits(bitdepth_max);
        int prep_bias = getPrepBias(bitdepth_max);
        int sh = intermediate_bits + 4;
        int rnd = (8 << intermediate_bits) + prep_bias * 16;
        int weight2 = 16 - weight;
        do {
            int x = 0;
            if (SHORT_FOR_INT != null) {
                for (; x <= w - INT_LANES; x += INT_LANES) {
                    IntVector v1 = loadSignedShorts(tmp1, tmp1Off + x);
                    IntVector v2 = loadSignedShorts(tmp2, tmp2Off + x);
                    IntVector res = v1.mul(weight).add(v2.mul(weight2)).add(rnd)
                            .lanewise(VectorOperators.ASHR, sh)
                            .max(0).min(bitdepth_max);
                    storeShorts(dst, dstOff + x, res);
                }
            }
            for (; x < w; x++) {
                dst[dstOff + x] = (short) iclip_pixel(
                        (tmp1[tmp1Off + x] * weight + tmp2[tmp2Off + x] * weight2 + rnd) >> sh,
                        bitdepth_max);
            }
            tmp1Off += w;
            tmp2Off += w;
            dstOff += dst_stride;
        } while (--h != 0);
    }

    public static void mask(short[] dst, int dstOff, int dst_stride,
                            short[] tmp1, int tmp1Off, short[] tmp2, int tmp2Off,
                            int w, int h, byte[] mask, int maskOff, int bitdepth_max) {
        int intermediate_bits = getIntermediateBits(bitdepth_max);
        int prep_bias = getPrepBias(bitdepth_max);
        int sh = intermediate_bits + 6;
        int rnd = (32 << intermediate_bits) + prep_bias * 64;
        do {
            for (int x = 0; x < w; x++) {
                int m = mask[maskOff + x] & 0xFF;
                dst[dstOff + x] = (short) iclip_pixel(
                        (tmp1[tmp1Off + x] * m + tmp2[tmp2Off + x] * (64 - m) + rnd) >> sh,
                        bitdepth_max);
            }
            tmp1Off += w;
            tmp2Off += w;
            maskOff += w;
            dstOff += dst_stride;
        } while (--h != 0);
    }

    public static void w_mask(int layout_idx /*0=444,1=422,2=420*/,
                              short[] dst, int dstOff, int dst_stride,
                              short[] tmp1, int tmp1Off, short[] tmp2, int tmp2Off,
                              int w, int h, byte[] mask, int maskOff, int sign, int bitdepth_max) {
        int ss_hor = layout_idx == 0 ? 0 : 1;
        int ss_ver = layout_idx == 2 ? 1 : 0;

        // store mask at 2x2 resolution, i.e. store 2x1 sum for even rows,
        // and then load this intermediate to calculate final value for odd rows
        int intermediate_bits = getIntermediateBits(bitdepth_max);
        int prep_bias = getPrepBias(bitdepth_max);
        int bitdepth = bitdepth_from_max(bitdepth_max);
        int sh = intermediate_bits + 6;
        int rnd = (32 << intermediate_bits) + prep_bias * 64;
        int mask_sh = bitdepth + intermediate_bits - 4;
        int mask_rnd = 1 << (mask_sh - 5);
        do {
            for (int x = 0; x < w; x++) {
                int tmpdiff = tmp1[tmp1Off + x] - tmp2[tmp2Off + x];
                int m = imin(38 + ((Math.abs(tmpdiff) + mask_rnd) >> mask_sh), 64);
                dst[dstOff + x] = (short) iclip_pixel(
                        (tmpdiff * m + tmp2[tmp2Off + x] * 64 + rnd) >> sh, bitdepth_max);

                if (ss_hor != 0) {
                    x++;

                    int tmpdiff2 = tmp1[tmp1Off + x] - tmp2[tmp2Off + x];
                    int n = imin(38 + ((Math.abs(tmpdiff2) + mask_rnd) >> mask_sh), 64);
                    dst[dstOff + x] = (short) iclip_pixel(
                            (tmpdiff2 * n + tmp2[tmp2Off + x] * 64 + rnd) >> sh, bitdepth_max);

                    int mx = maskOff + (x >> 1);
                    if ((h & ss_ver) != 0) {
                        mask[mx] = (byte) ((m + n + (mask[mx] & 0xFF) + 2 - sign) >> 2);
                    } else if (ss_ver != 0) {
                        mask[mx] = (byte) (m + n);
                    } else {
                        mask[mx] = (byte) ((m + n + 1 - sign) >> 1);
                    }
                } else {
                    mask[maskOff + x] = (byte) m;
                }
            }

            tmp1Off += w;
            tmp2Off += w;
            dstOff += dst_stride;
            if (ss_ver == 0 || (h & 1) != 0) {
                maskOff += w >> ss_hor;
            }
        } while (--h != 0);
    }

    private static int blendPx(int a, int b, int m) {
        return ((a * (64 - m) + b * m) + 32) >> 6;
    }

    public static void blend(short[] dst, int dstOff, int dst_stride,
                             short[] tmp, int tmpOff, int w, int h,
                             byte[] mask, int maskOff) {
        do {
            for (int x = 0; x < w; x++) {
                dst[dstOff + x] = (short) blendPx(
                        dst[dstOff + x] & 0xFFFF, tmp[tmpOff + x] & 0xFFFF, mask[maskOff + x] & 0xFF);
            }
            dstOff += dst_stride;
            tmpOff += w;
            maskOff += w;
        } while (--h != 0);
    }

    public static void blend_v(short[] dst, int dstOff, int dst_stride,
                               short[] tmp, int tmpOff, int w, int h) {
        int maskOff = w;
        int lim = (w * 3) >> 2;
        do {
            for (int x = 0; x < lim; x++) {
                dst[dstOff + x] = (short) blendPx(
                        dst[dstOff + x] & 0xFFFF, tmp[tmpOff + x] & 0xFFFF, dav1d_obmc_masks[maskOff + x]);
            }
            dstOff += dst_stride;
            tmpOff += w;
        } while (--h != 0);
    }

    public static void blend_h(short[] dst, int dstOff, int dst_stride,
                               short[] tmp, int tmpOff, int w, int h) {
        int maskOff = h;
        h = (h * 3) >> 2;
        do {
            int m = dav1d_obmc_masks[maskOff++];
            int m2 = 64 - m;
            int x = 0;
            if (SHORT_FOR_INT != null) {
                for (; x <= w - INT_LANES; x += INT_LANES) {
                    IntVector a = loadUnsignedPixels(dst, dstOff + x);
                    IntVector b = loadUnsignedPixels(tmp, tmpOff + x);
                    IntVector res = a.mul(m2).add(b.mul(m)).add(32).lanewise(VectorOperators.ASHR, 6);
                    storeShorts(dst, dstOff + x, res);
                }
            }
            for (; x < w; x++) {
                dst[dstOff + x] = (short) blendPx(dst[dstOff + x] & 0xFFFF, tmp[tmpOff + x] & 0xFFFF, m);
            }
            dstOff += dst_stride;
            tmpOff += w;
        } while (--h != 0);
    }

    public static void warp8x8(short[] dst, int dstOff, int dst_stride,
                               short[] src, int srcOff, int src_stride,
                               short[] abcd, int mx, int my, int bitdepth_max) {
        int intermediate_bits = getIntermediateBits(bitdepth_max);
        int hSh = 7 - intermediate_bits;
        int hRnd = (1 << hSh) >> 1;
        int vSh = 7 + intermediate_bits;
        int vRnd = (1 << vSh) >> 1;

        short[] mid = MID_BUF.get();
        int midOff = 0;
        int alpha = abcd[0], beta = abcd[1], gamma = abcd[2], delta = abcd[3];

        srcOff -= 3 * src_stride;
        for (int y = 0; y < 15; y++, mx += beta) {
            for (int x = 0, tmx = mx; x < 8; x++, tmx += alpha) {
                int[] filter = dav1d_mc_warp_filter[64 + ((tmx + 512) >> 10)];
                mid[midOff + x] = (short) ((filter8tapUnsigned(src, srcOff + x, filter, 1) + hRnd) >> hSh);
            }
            srcOff += src_stride;
            midOff += 8;
        }

        midOff = 3 * 8;
        for (int y = 0; y < 8; y++, my += delta) {
            for (int x = 0, tmy = my; x < 8; x++, tmy += gamma) {
                int[] filter = dav1d_mc_warp_filter[64 + ((tmy + 512) >> 10)];
                dst[dstOff + x] = (short) iclip_pixel(
                        (filter8tapSigned(mid, midOff + x, filter, 8) + vRnd) >> vSh, bitdepth_max);
            }
            midOff += 8;
            dstOff += dst_stride;
        }
    }

    public static void warp8x8t(short[] tmp, int tmpOff, int tmp_stride,
                                short[] src, int srcOff, int src_stride,
                                short[] abcd, int mx, int my, int bitdepth_max) {
        int intermediate_bits = getIntermediateBits(bitdepth_max);
        int prep_bias = getPrepBias(bitdepth_max);
        int hSh = 7 - intermediate_bits;
        int hRnd = (1 << hSh) >> 1;

        short[] mid = MID_BUF.get();
        int midOff = 0;
        int alpha = abcd[0], beta = abcd[1], gamma = abcd[2], delta = abcd[3];

        srcOff -= 3 * src_stride;
        for (int y = 0; y < 15; y++, mx += beta) {
            for (int x = 0, tmx = mx; x < 8; x++, tmx += alpha) {
                int[] filter = dav1d_mc_warp_filter[64 + ((tmx + 512) >> 10)];
                mid[midOff + x] = (short) ((filter8tapUnsigned(src, srcOff + x, filter, 1) + hRnd) >> hSh);
            }
            srcOff += src_stride;
            midOff += 8;
        }

        midOff = 3 * 8;
        for (int y = 0; y < 8; y++, my += delta) {
            for (int x = 0, tmy = my; x < 8; x++, tmy += gamma) {
                int[] filter = dav1d_mc_warp_filter[64 + ((tmy + 512) >> 10)];
                tmp[tmpOff + x] = (short) (((filter8tapSigned(mid, midOff + x, filter, 8) + 64) >> 7) - prep_bias);
            }
            midOff += 8;
            tmpOff += tmp_stride;
        }
    }

    public static void emu_edge(int bw, int bh, int iw, int ih, int x, int y,
                                short[] dst, int dstOff, int dst_stride,
                                short[] src, int srcOff, int src_stride) {
        // find offset in reference of visible block to copy
        srcOff += iclip(y, 0, ih - 1) * src_stride + iclip(x, 0, iw - 1);

        // number of pixels to extend (left, right, top, bottom)
        int left_ext = iclip(-x, 0, bw - 1);
        int right_ext = iclip(x + bw - iw, 0, bw - 1);
        int top_ext = iclip(-y, 0, bh - 1);
        int bottom_ext = iclip(y + bh - ih, 0, bh - 1);

        // copy visible portion first
        int blkOff = dstOff + top_ext * dst_stride;
        int center_w = bw - left_ext - right_ext;
        int center_h = bh - top_ext - bottom_ext;
        for (int row = 0; row < center_h; row++) {
            System.arraycopy(src, srcOff, dst, blkOff + left_ext, center_w);
            // extend left edge for this line
            if (left_ext != 0) {
                Arrays.fill(dst, blkOff, blkOff + left_ext, dst[blkOff + left_ext]);
            }
            // extend right edge for this line
            if (right_ext != 0) {
                int rightStart = blkOff + left_ext + center_w;
                Arrays.fill(dst, rightStart, rightStart + right_ext, dst[rightStart - 1]);
            }
            srcOff += src_stride;
            blkOff += dst_stride;
        }

        // copy top
        blkOff = dstOff + top_ext * dst_stride;
        for (int row = 0; row < top_ext; row++) {
            System.arraycopy(dst, blkOff, dst, dstOff, bw);
            dstOff += dst_stride;
        }

        // copy bottom
        dstOff += center_h * dst_stride;
        for (int row = 0; row < bottom_ext; row++) {
            System.arraycopy(dst, dstOff - dst_stride, dst, dstOff, bw);
            dstOff += dst_stride;
        }
    }

    public static void resize(short[] dst, int dstOff, int dst_stride,
                              short[] src, int srcOff, int src_stride,
                              int dst_w, int h, int src_w, int dx, int mx0, int bitdepth_max) {
        int maxX = src_w - 1;
        do {
            int mx = mx0, src_x = -1;
            for (int x = 0; x < dst_w; x++) {
                int[] f = dav1d_resize_filter[mx >> 8];
                int sum = f[0] * (src[srcOff + iclip(src_x - 3, 0, maxX)] & 0xFFFF)
                        + f[1] * (src[srcOff + iclip(src_x - 2, 0, maxX)] & 0xFFFF)
                        + f[2] * (src[srcOff + iclip(src_x - 1, 0, maxX)] & 0xFFFF)
                        + f[3] * (src[srcOff + iclip(src_x,     0, maxX)] & 0xFFFF)
                        + f[4] * (src[srcOff + iclip(src_x + 1, 0, maxX)] & 0xFFFF)
                        + f[5] * (src[srcOff + iclip(src_x + 2, 0, maxX)] & 0xFFFF)
                        + f[6] * (src[srcOff + iclip(src_x + 3, 0, maxX)] & 0xFFFF)
                        + f[7] * (src[srcOff + iclip(src_x + 4, 0, maxX)] & 0xFFFF);
                dst[dstOff + x] = (short) iclip_pixel((-sum + 64) >> 7, bitdepth_max);
                mx += dx;
                src_x += mx >> 14;
                mx &= 0x3fff;
            }
            dstOff += dst_stride;
            srcOff += src_stride;
        } while (--h != 0);
    }
}
