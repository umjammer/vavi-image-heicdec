/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec.dav1d;

import static vavi.image.heicdec.dav1d.Dav1dHeaders.*;


/**
 * Dav1dLoopFilter — Port of dav1d loopfilter.h and loopfilter_tmpl.c.
 */
public final class Dav1dLoopFilter {

    private Dav1dLoopFilter() {}

    private static void loop_filter(short[] dst, int dstOff, int E, int I, int H,
                                    int stridea, int strideb, int wd, int bitdepth_max) {
        int bitdepth_min_8 = bitdepth_from_max(bitdepth_max) - 8;
        int F = 1 << bitdepth_min_8;
        E <<= bitdepth_min_8;
        I <<= bitdepth_min_8;
        H <<= bitdepth_min_8;
        int diffMin = -128 << bitdepth_min_8;
        int diffMax = (128 << bitdepth_min_8) - 1;

        for (int i = 0; i < 4; i++, dstOff += stridea) {
            int p6 = 0, p5 = 0, p4 = 0, p3 = 0, p2 = 0;
            int p1 = dst[dstOff + strideb * -2] & 0xFFFF;
            int p0 = dst[dstOff + strideb * -1] & 0xFFFF;
            int q0 = dst[dstOff] & 0xFFFF;
            int q1 = dst[dstOff + strideb] & 0xFFFF;
            int q2 = 0, q3 = 0, q4 = 0, q5 = 0, q6 = 0;

            boolean fm = Math.abs(p1 - p0) <= I && Math.abs(q1 - q0) <= I &&
                         Math.abs(p0 - q0) * 2 + (Math.abs(p1 - q1) >> 1) <= E;

            if (wd > 4) {
                p2 = dst[dstOff + strideb * -3] & 0xFFFF;
                q2 = dst[dstOff + strideb * 2] & 0xFFFF;
                fm &= Math.abs(p2 - p1) <= I && Math.abs(q2 - q1) <= I;

                if (wd > 6) {
                    p3 = dst[dstOff + strideb * -4] & 0xFFFF;
                    q3 = dst[dstOff + strideb * 3] & 0xFFFF;
                    fm &= Math.abs(p3 - p2) <= I && Math.abs(q3 - q2) <= I;
                }
            }
            if (!fm) continue;

            boolean flat8out = false;
            if (wd >= 16) {
                p6 = dst[dstOff + strideb * -7] & 0xFFFF;
                p5 = dst[dstOff + strideb * -6] & 0xFFFF;
                p4 = dst[dstOff + strideb * -5] & 0xFFFF;
                q4 = dst[dstOff + strideb * 4] & 0xFFFF;
                q5 = dst[dstOff + strideb * 5] & 0xFFFF;
                q6 = dst[dstOff + strideb * 6] & 0xFFFF;

                flat8out = Math.abs(p6 - p0) <= F && Math.abs(p5 - p0) <= F &&
                           Math.abs(p4 - p0) <= F && Math.abs(q4 - q0) <= F &&
                           Math.abs(q5 - q0) <= F && Math.abs(q6 - q0) <= F;
            }

            boolean flat8in = false;
            if (wd >= 6) {
                flat8in = Math.abs(p2 - p0) <= F && Math.abs(p1 - p0) <= F &&
                          Math.abs(q1 - q0) <= F && Math.abs(q2 - q0) <= F;
            }
            if (wd >= 8) {
                flat8in &= Math.abs(p3 - p0) <= F && Math.abs(q3 - q0) <= F;
            }

            if (wd >= 16 && flat8out && flat8in) {
                dst[dstOff + strideb * -6] = (short) ((p6 * 7 + p5 * 2 + p4 * 2 + p3 + p2 + p1 + p0 + q0 + 8) >> 4);
                dst[dstOff + strideb * -5] = (short) ((p6 * 5 + p5 * 2 + p4 * 2 + p3 * 2 + p2 + p1 + p0 + q0 + q1 + 8) >> 4);
                dst[dstOff + strideb * -4] = (short) ((p6 * 4 + p5 + p4 * 2 + p3 * 2 + p2 * 2 + p1 + p0 + q0 + q1 + q2 + 8) >> 4);
                dst[dstOff + strideb * -3] = (short) ((p6 * 3 + p5 + p4 + p3 * 2 + p2 * 2 + p1 * 2 + p0 + q0 + q1 + q2 + q3 + 8) >> 4);
                dst[dstOff + strideb * -2] = (short) ((p6 * 2 + p5 + p4 + p3 + p2 * 2 + p1 * 2 + p0 * 2 + q0 + q1 + q2 + q3 + q4 + 8) >> 4);
                dst[dstOff + strideb * -1] = (short) ((p6 + p5 + p4 + p3 + p2 + p1 * 2 + p0 * 2 + q0 * 2 + q1 + q2 + q3 + q4 + q5 + 8) >> 4);
                dst[dstOff]                = (short) ((p5 + p4 + p3 + p2 + p1 + p0 * 2 + q0 * 2 + q1 * 2 + q2 + q3 + q4 + q5 + q6 + 8) >> 4);
                dst[dstOff + strideb]      = (short) ((p4 + p3 + p2 + p1 + p0 + q0 * 2 + q1 * 2 + q2 * 2 + q3 + q4 + q5 + q6 * 2 + 8) >> 4);
                dst[dstOff + strideb * 2]  = (short) ((p3 + p2 + p1 + p0 + q0 + q1 * 2 + q2 * 2 + q3 * 2 + q4 + q5 + q6 * 3 + 8) >> 4);
                dst[dstOff + strideb * 3]  = (short) ((p2 + p1 + p0 + q0 + q1 + q2 * 2 + q3 * 2 + q4 * 2 + q5 + q6 * 4 + 8) >> 4);
                dst[dstOff + strideb * 4]  = (short) ((p1 + p0 + q0 + q1 + q2 + q3 * 2 + q4 * 2 + q5 * 2 + q6 * 5 + 8) >> 4);
                dst[dstOff + strideb * 5]  = (short) ((p0 + q0 + q1 + q2 + q3 + q4 * 2 + q5 * 2 + q6 * 7 + 8) >> 4);
            } else if (wd >= 8 && flat8in) {
                dst[dstOff + strideb * -3] = (short) ((p3 * 3 + 2 * p2 + p1 + p0 + q0 + 4) >> 3);
                dst[dstOff + strideb * -2] = (short) ((p3 * 2 + p2 + 2 * p1 + p0 + q0 + q1 + 4) >> 3);
                dst[dstOff + strideb * -1] = (short) ((p3 + p2 + p1 + 2 * p0 + q0 + q1 + q2 + 4) >> 3);
                dst[dstOff]                = (short) ((p2 + p1 + p0 + 2 * q0 + q1 + q2 + q3 + 4) >> 3);
                dst[dstOff + strideb]      = (short) ((p1 + p0 + q0 + 2 * q1 + q2 + q3 * 2 + 4) >> 3);
                dst[dstOff + strideb * 2]  = (short) ((p0 + q0 + q1 + 2 * q2 + q3 * 3 + 4) >> 3);
            } else if (wd == 6 && flat8in) {
                dst[dstOff + strideb * -2] = (short) ((3 * p2 + 2 * p1 + 2 * p0 + q0 + 4) >> 3);
                dst[dstOff + strideb * -1] = (short) ((p2 + 2 * p1 + 2 * p0 + 2 * q0 + q1 + 4) >> 3);
                dst[dstOff]                = (short) ((p1 + 2 * p0 + 2 * q0 + 2 * q1 + q2 + 4) >> 3);
                dst[dstOff + strideb]      = (short) ((p0 + 2 * q0 + 2 * q1 + 3 * q2 + 4) >> 3);
            } else {
                boolean hev = Math.abs(p1 - p0) > H || Math.abs(q1 - q0) > H;
                if (hev) {
                    int f = iclip(p1 - q1, diffMin, diffMax);
                    f = iclip(3 * (q0 - p0) + f, diffMin, diffMax);
                    int f1 = imin(f + 4, diffMax) >> 3;
                    int f2 = imin(f + 3, diffMax) >> 3;
                    dst[dstOff + strideb * -1] = (short) iclip_pixel(p0 + f2, bitdepth_max);
                    dst[dstOff]                = (short) iclip_pixel(q0 - f1, bitdepth_max);
                } else {
                    int f = iclip(3 * (q0 - p0), diffMin, diffMax);
                    int f1 = imin(f + 4, diffMax) >> 3;
                    int f2 = imin(f + 3, diffMax) >> 3;
                    dst[dstOff + strideb * -1] = (short) iclip_pixel(p0 + f2, bitdepth_max);
                    dst[dstOff]                = (short) iclip_pixel(q0 - f1, bitdepth_max);
                    f = (f1 + 1) >> 1;
                    dst[dstOff + strideb * -2] = (short) iclip_pixel(p1 + f, bitdepth_max);
                    dst[dstOff + strideb]      = (short) iclip_pixel(q1 - f, bitdepth_max);
                }
            }
        }
    }

    public static void loop_filter_h_sb128y(short[] dst, int dstOff, int stride,
                                            int[] vmask, byte[] l, int lOff, int b4_stride,
                                            Av1FilterLUT lut, int h, int bitdepth_max) {
        int vm = vmask[0] | vmask[1] | vmask[2];
        for (int y = 1; (vm & ~(y - 1)) != 0; y <<= 1, dstOff += 4 * stride, lOff += b4_stride * 2) {
            if ((vm & y) != 0) {
                int L = (l[lOff] & 0xFF) != 0 ? (l[lOff] & 0xFF) : (l[lOff - 2] & 0xFF);
                if (L == 0) continue;
                int H = L >> 4;
                int E = lut.e[L], I = lut.i[L];
                int idx = (vmask[2] & y) != 0 ? 2 : ((vmask[1] & y) != 0 ? 1 : 0);
                loop_filter(dst, dstOff, E, I, H, stride, 1, 4 << idx, bitdepth_max);
            }
        }
    }

    public static void loop_filter_v_sb128y(short[] dst, int dstOff, int stride,
                                            int[] vmask, byte[] l, int lOff, int b4_stride,
                                            Av1FilterLUT lut, int w, int bitdepth_max) {
        int vm = vmask[0] | vmask[1] | vmask[2];
        for (int x = 1; (vm & ~(x - 1)) != 0; x <<= 1, dstOff += 4, lOff += 2) {
            if ((vm & x) != 0) {
                int L = (l[lOff] & 0xFF) != 0 ? (l[lOff] & 0xFF) : (l[lOff - b4_stride * 2] & 0xFF);
                if (L == 0) continue;
                int H = L >> 4;
                int E = lut.e[L], I = lut.i[L];
                int idx = (vmask[2] & x) != 0 ? 2 : ((vmask[1] & x) != 0 ? 1 : 0);
                loop_filter(dst, dstOff, E, I, H, 1, stride, 4 << idx, bitdepth_max);
            }
        }
    }

    public static void loop_filter_h_sb128uv(short[] dst, int dstOff, int stride,
                                             int[] vmask, byte[] l, int lOff, int b4_stride,
                                             Av1FilterLUT lut, int h, int bitdepth_max) {
        int vm = vmask[0] | vmask[1];
        for (int y = 1; (vm & ~(y - 1)) != 0; y <<= 1, dstOff += 4 * stride, lOff += b4_stride * 2) {
            if ((vm & y) != 0) {
                int L = (l[lOff] & 0xFF) != 0 ? (l[lOff] & 0xFF) : (l[lOff - 2] & 0xFF);
                if (L == 0) continue;
                int H = L >> 4;
                int E = lut.e[L], I = lut.i[L];
                int idx = (vmask[1] & y) != 0 ? 1 : 0;
                loop_filter(dst, dstOff, E, I, H, stride, 1, 4 + 2 * idx, bitdepth_max);
            }
        }
    }

    public static void loop_filter_v_sb128uv(short[] dst, int dstOff, int stride,
                                             int[] vmask, byte[] l, int lOff, int b4_stride,
                                             Av1FilterLUT lut, int w, int bitdepth_max) {
        int vm = vmask[0] | vmask[1];
        for (int x = 1; (vm & ~(x - 1)) != 0; x <<= 1, dstOff += 4, lOff += 2) {
            if ((vm & x) != 0) {
                int L = (l[lOff] & 0xFF) != 0 ? (l[lOff] & 0xFF) : (l[lOff - b4_stride * 2] & 0xFF);
                if (L == 0) continue;
                int H = L >> 4;
                int E = lut.e[L], I = lut.i[L];
                int idx = (vmask[1] & x) != 0 ? 1 : 0;
                loop_filter(dst, dstOff, E, I, H, 1, stride, 4 + 2 * idx, bitdepth_max);
            }
        }
    }
}
