/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec.dav1d;

import java.util.Arrays;


/**
 * Dav1dPal — Port of dav1d pal.h and pal.c.
 */
public final class Dav1dPal {

    private Dav1dPal() {}

    /** Fill invisible edges and pack to 4-bit (2 pixels per byte). */
    public static void pal_idx_finish(byte[] dst, int dstOff, byte[] src, int srcOff,
                                      int bw, int bh, int w, int h) {
        int dstW = w >> 1;
        int dstBw = bw >> 1;
        int padW = dstBw - dstW;

        for (int y = 0; y < h; y++, srcOff += bw, dstOff += dstBw) {
            for (int x = 0; x < dstW; x++) {
                dst[dstOff + x] = (byte) ((src[srcOff + x * 2] & 0xF) | ((src[srcOff + x * 2 + 1] & 0xF) << 4));
            }
            if (padW > 0) {
                byte padVal = (byte) ((src[srcOff + w - 1] & 0xF) * 0x11);
                Arrays.fill(dst, dstOff + dstW, dstOff + dstW + padW, padVal);
            }
        }

        if (h < bh) {
            int lastRow = dstOff - dstBw;
            for (int y = h; y < bh; y++, dstOff += dstBw) {
                System.arraycopy(dst, lastRow, dst, dstOff, dstBw);
            }
        }
    }
}
