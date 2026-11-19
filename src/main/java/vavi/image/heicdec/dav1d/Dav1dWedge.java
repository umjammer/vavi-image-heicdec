/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec.dav1d;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;

import static vavi.image.heicdec.dav1d.Dav1dHeaders.*;


/**
 * Dav1dWedge — Port of dav1d wedge.h and wedge.c.
 */
public final class Dav1dWedge {

    private Dav1dWedge() {}

    private static final int[][][][] WEDGE_OFFSETS = new int[3][BS_8x8 - BS_32x32 + 1][2][16];
    private static final int[][][] II_OFFSETS = new int[3][BS_8x8 - BS_32x32 + 1][N_INTER_INTRA_PRED_MODES];
    public static final byte[] MASK_DATA;

    static {
        try (InputStream is = Dav1dWedge.class.getResourceAsStream("wedge.bin")) {
            if (is == null) throw new IllegalStateException("Missing dav1d wedge.bin resource");
            DataInputStream in = new DataInputStream(is);
            for (int c = 0; c < 3; c++) {
                for (int b = 0; b < BS_8x8 - BS_32x32 + 1; b++) {
                    for (int s = 0; s < 2; s++) {
                        for (int i = 0; i < 16; i++) {
                            WEDGE_OFFSETS[c][b][s][i] = in.readUnsignedShort() * 8;
                        }
                    }
                    for (int m = 0; m < N_INTER_INTRA_PRED_MODES; m++) {
                        II_OFFSETS[c][b][m] = in.readUnsignedShort() * 8;
                    }
                }
            }
            int size = in.readInt();
            MASK_DATA = new byte[size];
            in.readFully(MASK_DATA);
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    /** Returns offset into {@link #MASK_DATA} for WEDGE_MASK(c, bs, sign, idx). */
    public static int wedgeMaskOffset(int c, int bs, int sign, int idx) {
        return WEDGE_OFFSETS[c][bs - BS_32x32][sign][idx];
    }

    /** Returns offset into {@link #MASK_DATA} for II_MASK(c, bs, b). */
    public static int iiMaskOffset(int c, int bs, int interintra_type, int interintra_mode, int wedge_idx) {
        if (interintra_type == INTER_INTRA_BLEND) {
            return II_OFFSETS[c][bs - BS_32x32][interintra_mode];
        } else {
            return WEDGE_OFFSETS[c][bs - BS_32x32][0][wedge_idx];
        }
    }
}
