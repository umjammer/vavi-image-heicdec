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
 * Dav1dQm — Port of dav1d qm.h and qm.c.
 */
public final class Dav1dQm {

    private Dav1dQm() {}

    /** [qm_idx 0..15][0=y, 1=uv][tx_size]; index 15 entries are null. */
    public static final byte[][][][] dav1d_qm_tbl = new byte[16][2][N_RECT_TX_SIZES][];

    static {
        try (InputStream is = Dav1dQm.class.getResourceAsStream("qm.bin")) {
            if (is == null) throw new IllegalStateException("Missing dav1d qm.bin resource");
            DataInputStream in = new DataInputStream(is);
            for (int qm = 0; qm < 15; qm++) {
                for (int p = 0; p < 2; p++) {
                    for (int tx = 0; tx < N_RECT_TX_SIZES; tx++) {
                        int w = imin(Dav1dTables.dav1d_txfm_dimensions[tx].w(), 8) * 4;
                        int h = imin(Dav1dTables.dav1d_txfm_dimensions[tx].h(), 8) * 4;
                        byte[] buf = new byte[w * h];
                        in.readFully(buf);
                        dav1d_qm_tbl[qm][p][tx] = buf;
                    }
                }
            }
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }
}
