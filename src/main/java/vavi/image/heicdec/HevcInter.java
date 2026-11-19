package vavi.image.heicdec;

/**
 * hevc_inter.c -- scalar HEVC P-picture motion compensation.
 */
public final class HevcInter {

    private HevcInter() {}

    private static final short[][] LUMA_FILTER = {
        {0, 0, 0, 64, 0, 0, 0, 0},
        {-1, 4, -10, 58, 17, -5, 1, 0},
        {-1, 4, -11, 40, 40, -11, 4, -1},
        {0, 1, -5, 17, 58, -10, 4, -1}
    };

    private static final short[][] CHROMA_FILTER = {
        {0, 64, 0, 0},
        {-2, 58, 10, -2},
        {-4, 54, 16, -2},
        {-6, 46, 28, -4},
        {-4, 36, 36, -4},
        {-4, 28, 46, -6},
        {-2, 16, 54, -4},
        {-2, 10, 58, -2}
    };

    private static int clipI(int v, int lo, int hi) {
        if (v < lo) return lo;
        if (v > hi) return hi;
        return v;
    }

    private static short clipSampleI64(long v, int maxVal) {
        if (v < 0) return 0;
        if (v > maxVal) return (short) maxVal;
        return (short) v;
    }

    public static int mcLuma(Heic.Frame ref, Heic.Frame dst, Heic.Mv mv,
                             int x, int y, int w, int h,
                             int[] scratch, int scratchN) {
        if (ref == null || dst == null || ref.y == null || dst.y == null || scratch == null || w <= 0 || h <= 0)
            return -1;
        if (w > 64 || h > 64 || x >= dst.width || y >= dst.height)
            return -1;
        int intX = x + (mv.x >> 2);
        int intY = y + (mv.y >> 2);
        int fracX = mv.x & 3;
        int fracY = mv.y & 3;
        int shift1 = 6; /* filter taps sum to 64; preserve native sample depth */
        int maxVal = (1 << ref.bitDepth) - 1;

        if (fracX == 0 && fracY == 0) {
            for (int j = 0; j < h && y + j < dst.height; j++) {
                for (int i = 0; i < w && x + i < dst.width; i++) {
                    int sx = clipI(intX + i, 0, ref.width - 1);
                    int sy = clipI(intY + j, 0, ref.height - 1);
                    dst.y[(y + j) * dst.yStride + x + i] =
                        ref.y[sy * ref.yStride + sx];
                }
            }
        } else if (fracY == 0) {
            int offset = 1 << (shift1 - 1);
            for (int j = 0; j < h && y + j < dst.height; j++) {
                int sy = clipI(intY + j, 0, ref.height - 1);
                for (int i = 0; i < w && x + i < dst.width; i++) {
                    int sum = 0;
                    for (int k = 0; k < 8; k++) {
                        int sx = clipI(intX + i + k - 3, 0, ref.width - 1);
                        sum += (ref.y[sy * ref.yStride + sx] & 0xFFFF) *
                               LUMA_FILTER[fracX][k];
                    }
                    dst.y[(y + j) * dst.yStride + x + i] =
                        clipSampleI64((sum + offset) >> shift1, maxVal);
                }
            }
        } else if (fracX == 0) {
            int offset = 1 << (shift1 - 1);
            for (int j = 0; j < h && y + j < dst.height; j++) {
                for (int i = 0; i < w && x + i < dst.width; i++) {
                    int sum = 0;
                    int sx = clipI(intX + i, 0, ref.width - 1);
                    for (int k = 0; k < 8; k++) {
                        int sy = clipI(intY + j + k - 3, 0, ref.height - 1);
                        sum += (ref.y[sy * ref.yStride + sx] & 0xFFFF) *
                               LUMA_FILTER[fracY][k];
                    }
                    dst.y[(y + j) * dst.yStride + x + i] =
                        clipSampleI64((sum + offset) >> shift1, maxVal);
                }
            }
        } else {
            int tmpH = h + 7;
            int totalShift = shift1 + 6;
            long offset = 1L << (totalShift - 1);
            if (w * tmpH > scratchN) return -1;
            for (int j = 0; j < tmpH; j++) {
                int sy = clipI(intY + j - 3, 0, ref.height - 1);
                for (int i = 0; i < w; i++) {
                    int sum = 0;
                    for (int k = 0; k < 8; k++) {
                        int sx = clipI(intX + i + k - 3, 0, ref.width - 1);
                        sum += (ref.y[sy * ref.yStride + sx] & 0xFFFF) *
                               LUMA_FILTER[fracX][k];
                    }
                    scratch[j * w + i] = sum;
                }
            }
            for (int j = 0; j < h && y + j < dst.height; j++) {
                for (int i = 0; i < w && x + i < dst.width; i++) {
                    long sum = 0;
                    for (int k = 0; k < 8; k++) {
                        sum += (long) scratch[(j + k) * w + i] *
                               LUMA_FILTER[fracY][k];
                    }
                    dst.y[(y + j) * dst.yStride + x + i] =
                        clipSampleI64((sum + offset) >> totalShift, maxVal);
                }
            }
        }
        return 0;
    }

    public static int mcLumaInternal(Heic.Frame ref, Heic.Mv mv,
                                     int x, int y, int w, int h,
                                     short[] out, int outOff, int outStride,
                                     int[] scratch, int scratchN) {
        if (ref == null || ref.y == null || out == null || scratch == null || w <= 0 || h <= 0 ||
            w > 64 || h > 64 || outStride < w)
            return -1;
        int intX = x + (mv.x >> 2);
        int intY = y + (mv.y >> 2);
        int fracX = mv.x & 3;
        int fracY = mv.y & 3;
        int shift1 = ref.bitDepth - 8;
        int shift3 = 14 - ref.bitDepth;
        if (shift3 < 2) shift3 = 2;

        if (fracX == 0 && fracY == 0) {
            for (int j = 0; j < h; j++) {
                for (int i = 0; i < w; i++) {
                    int sx = clipI(intX + i, 0, ref.width - 1);
                    int sy = clipI(intY + j, 0, ref.height - 1);
                    out[outOff + j * outStride + i] =
                        (short) ((ref.y[sy * ref.yStride + sx] & 0xFFFF) << shift3);
                }
            }
        } else if (fracY == 0 || fracX == 0) {
            short[] coeff = LUMA_FILTER[fracX != 0 ? fracX : fracY];
            for (int j = 0; j < h; j++) {
                for (int i = 0; i < w; i++) {
                    int sum = 0;
                    for (int k = 0; k < 8; k++) {
                        int sx = fracX != 0
                            ? clipI(intX + i + k - 3, 0, ref.width - 1)
                            : clipI(intX + i, 0, ref.width - 1);
                        int sy = fracY != 0
                            ? clipI(intY + j + k - 3, 0, ref.height - 1)
                            : clipI(intY + j, 0, ref.height - 1);
                        sum += (ref.y[sy * ref.yStride + sx] & 0xFFFF) * coeff[k];
                    }
                    out[outOff + j * outStride + i] = (short) (sum >> shift1);
                }
            }
        } else {
            int tmpH = h + 7;
            if (w * tmpH > scratchN) return -1;
            for (int j = 0; j < tmpH; j++) {
                int sy = clipI(intY + j - 3, 0, ref.height - 1);
                for (int i = 0; i < w; i++) {
                    int sum = 0;
                    for (int k = 0; k < 8; k++) {
                        int sx = clipI(intX + i + k - 3, 0, ref.width - 1);
                        sum += (ref.y[sy * ref.yStride + sx] & 0xFFFF) *
                               LUMA_FILTER[fracX][k];
                    }
                    scratch[j * w + i] = sum >> shift1;
                }
            }
            for (int j = 0; j < h; j++) {
                for (int i = 0; i < w; i++) {
                    long sum = 0;
                    for (int k = 0; k < 8; k++) {
                        sum += (long) scratch[(j + k) * w + i] *
                               LUMA_FILTER[fracY][k];
                    }
                    out[outOff + j * outStride + i] = (short) (sum >> 6);
                }
            }
        }
        return 0;
    }

    private static int mcChromaPlane(Heic.Frame ref, Heic.Frame dst,
                                     short[] src, short[] out, Heic.Mv mv,
                                     int x, int y, int w, int h,
                                     int subX, int subY, int[] scratch,
                                     int scratchN) {
        int cx = x / subX, cy = y / subY;
        int cw = w / subX, ch = h / subY;
        int cmvX = subX > 1 ? mv.x : (int) mv.x * 2;
        int cmvY = subY > 1 ? mv.y : (int) mv.y * 2;
        int intX = cx + (cmvX >> 3);
        int intY = cy + (cmvY >> 3);
        int fracX = cmvX & 7, fracY = cmvY & 7;
        int shift1 = 6; /* filter taps sum to 64; preserve native sample depth */
        int maxVal = (1 << ref.chromaBitDepth) - 1;
        if (cw <= 0 || ch <= 0 || cx >= dst.cWidth || cy >= dst.cHeight)
            return 0;

        if (fracX == 0 && fracY == 0) {
            for (int j = 0; j < ch && cy + j < dst.cHeight; j++) {
                for (int i = 0; i < cw && cx + i < dst.cWidth; i++) {
                    int sx = clipI(intX + i, 0, ref.cWidth - 1);
                    int sy = clipI(intY + j, 0, ref.cHeight - 1);
                    out[(cy + j) * dst.cStride + cx + i] =
                        src[sy * ref.cStride + sx];
                }
            }
        } else if (fracY == 0 || fracX == 0) {
            int offset = 1 << (shift1 - 1);
            for (int j = 0; j < ch && cy + j < dst.cHeight; j++) {
                for (int i = 0; i < cw && cx + i < dst.cWidth; i++) {
                    int sum = 0;
                    for (int k = 0; k < 4; k++) {
                        int sx = fracX != 0
                            ? clipI(intX + i + k - 1, 0, ref.cWidth - 1)
                            : clipI(intX + i, 0, ref.cWidth - 1);
                        int sy = fracY != 0
                            ? clipI(intY + j + k - 1, 0, ref.cHeight - 1)
                            : clipI(intY + j, 0, ref.cHeight - 1);
                        sum += (src[sy * ref.cStride + sx] & 0xFFFF) *
                               (fracX != 0 ? CHROMA_FILTER[fracX][k]
                                           : CHROMA_FILTER[fracY][k]);
                    }
                    out[(cy + j) * dst.cStride + cx + i] =
                        clipSampleI64((sum + offset) >> shift1, maxVal);
                }
            }
        } else {
            int tmpH = ch + 3;
            int totalShift = shift1 + 6;
            long offset = 1L << (totalShift - 1);
            if (cw * tmpH > scratchN) return -1;
            for (int j = 0; j < tmpH; j++) {
                for (int i = 0; i < cw; i++) {
                    int sum = 0;
                    int sy = clipI(intY + j - 1, 0, ref.cHeight - 1);
                    for (int k = 0; k < 4; k++) {
                        int sx = clipI(intX + i + k - 1, 0, ref.cWidth - 1);
                        sum += (src[sy * ref.cStride + sx] & 0xFFFF) *
                               CHROMA_FILTER[fracX][k];
                    }
                    scratch[j * cw + i] = sum;
                }
            }
            for (int j = 0; j < ch && cy + j < dst.cHeight; j++) {
                for (int i = 0; i < cw && cx + i < dst.cWidth; i++) {
                    long sum = 0;
                    for (int k = 0; k < 4; k++) {
                        sum += (long) scratch[(j + k) * cw + i] *
                               CHROMA_FILTER[fracY][k];
                    }
                    out[(cy + j) * dst.cStride + cx + i] =
                        clipSampleI64((sum + offset) >> totalShift, maxVal);
                }
            }
        }
        return 0;
    }

    private static int mcChromaPlaneInternal(Heic.Frame ref,
                                             short[] src, Heic.Mv mv,
                                             int x, int y,
                                             int w, int h,
                                             int subX, int subY,
                                             short[] out, int outOff, int outStride,
                                             int[] scratch, int scratchN) {
        int cx = x / subX, cy = y / subY;
        int cw = w / subX, ch = h / subY;
        int cmvX = subX > 1 ? mv.x : (int) mv.x * 2;
        int cmvY = subY > 1 ? mv.y : (int) mv.y * 2;
        int intX = cx + (cmvX >> 3);
        int intY = cy + (cmvY >> 3);
        int fracX = cmvX & 7, fracY = cmvY & 7;
        int shift1 = ref.chromaBitDepth - 8;
        int shift3 = 14 - ref.chromaBitDepth;
        if (cw <= 0 || ch <= 0) return 0;
        if (src == null || out == null || outStride < cw) return -1;
        if (shift3 < 2) shift3 = 2;

        if (fracX == 0 && fracY == 0) {
            for (int j = 0; j < ch; j++) {
                for (int i = 0; i < cw; i++) {
                    int sx = clipI(intX + i, 0, ref.cWidth - 1);
                    int sy = clipI(intY + j, 0, ref.cHeight - 1);
                    out[outOff + j * outStride + i] =
                        (short) ((src[sy * ref.cStride + sx] & 0xFFFF) << shift3);
                }
            }
        } else if (fracY == 0 || fracX == 0) {
            short[] coeff = CHROMA_FILTER[fracX != 0 ? fracX : fracY];
            for (int j = 0; j < ch; j++) {
                for (int i = 0; i < cw; i++) {
                    int sum = 0;
                    for (int k = 0; k < 4; k++) {
                        int sx = fracX != 0
                            ? clipI(intX + i + k - 1, 0, ref.cWidth - 1)
                            : clipI(intX + i, 0, ref.cWidth - 1);
                        int sy = fracY != 0
                            ? clipI(intY + j + k - 1, 0, ref.cHeight - 1)
                            : clipI(intY + j, 0, ref.cHeight - 1);
                        sum += (src[sy * ref.cStride + sx] & 0xFFFF) * coeff[k];
                    }
                    out[outOff + j * outStride + i] = (short) (sum >> shift1);
                }
            }
        } else {
            int tmpH = ch + 3;
            if (cw * tmpH > scratchN) return -1;
            for (int j = 0; j < tmpH; j++) {
                for (int i = 0; i < cw; i++) {
                    int sum = 0;
                    int sy = clipI(intY + j - 1, 0, ref.cHeight - 1);
                    for (int k = 0; k < 4; k++) {
                        int sx = clipI(intX + i + k - 1, 0, ref.cWidth - 1);
                        sum += (src[sy * ref.cStride + sx] & 0xFFFF) *
                               CHROMA_FILTER[fracX][k];
                    }
                    scratch[j * cw + i] = sum >> shift1;
                }
            }
            for (int j = 0; j < ch; j++) {
                for (int i = 0; i < cw; i++) {
                    long sum = 0;
                    for (int k = 0; k < 4; k++) {
                        sum += (long) scratch[(j + k) * cw + i] *
                               CHROMA_FILTER[fracY][k];
                    }
                    out[outOff + j * outStride + i] = (short) (sum >> 6);
                }
            }
        }
        return 0;
    }

    public static int mcChroma(Heic.Frame ref, Heic.Frame dst, Heic.Mv mv,
                               int x, int y, int w, int h,
                               int[] scratch, int scratchN) {
        if (ref == null || dst == null || ref.chromaFormat == 0) return 0;
        if (ref.cb == null || ref.cr == null || dst.cb == null || dst.cr == null) return -1;
        int subX = ref.chromaFormat == 3 ? 1 : 2;
        int subY = ref.chromaFormat == 1 ? 2 : 1;
        if (mcChromaPlane(ref, dst, ref.cb, dst.cb, mv, x, y, w, h,
                          subX, subY, scratch, scratchN) != 0)
            return -1;
        return mcChromaPlane(ref, dst, ref.cr, dst.cr, mv, x, y, w, h,
                             subX, subY, scratch, scratchN);
    }

    public static int mcChromaInternal(Heic.Frame ref, Heic.Mv mv,
                                       int x, int y, int w, int h,
                                       short[] outCb, int outCbOff,
                                       short[] outCr, int outCrOff,
                                       int outStride,
                                       int[] scratch, int scratchN) {
        if (ref == null || ref.chromaFormat == 0) return 0;
        if (ref.cb == null || ref.cr == null || outCb == null || outCr == null) return -1;
        int subX = ref.chromaFormat == 3 ? 1 : 2;
        int subY = ref.chromaFormat == 1 ? 2 : 1;
        if (mcChromaPlaneInternal(ref, ref.cb, mv, x, y, w, h,
                                  subX, subY, outCb, outCbOff, outStride,
                                  scratch, scratchN) != 0)
            return -1;
        return mcChromaPlaneInternal(ref, ref.cr, mv, x, y, w, h,
                                     subX, subY, outCr, outCrOff, outStride,
                                     scratch, scratchN);
    }
}
