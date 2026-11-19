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
 * Dav1dScan — Port of dav1d scan.h and scan.c.
 */
public final class Dav1dScan {

    private Dav1dScan() {}

    public static final int[][] dav1d_scans = new int[N_RECT_TX_SIZES][];
    public static final int[][] dav1d_last_nonzero_col_from_eob = new int[N_RECT_TX_SIZES][];

    static {
        try (InputStream is = Dav1dScan.class.getResourceAsStream("scan.bin")) {
            if (is == null) throw new IllegalStateException("Missing dav1d scan.bin resource");
            DataInputStream in = new DataInputStream(is);
            for (int tx = 0; tx < N_RECT_TX_SIZES; tx++) {
                int n = in.readInt();
                int[] scan = new int[n];
                for (int i = 0; i < n; i++) scan[i] = in.readUnsignedShort();
                dav1d_scans[tx] = scan;
                int[] lastCol = new int[n];
                for (int i = 0; i < n; i++) lastCol[i] = in.readUnsignedByte();
                dav1d_last_nonzero_col_from_eob[tx] = lastCol;
            }
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }
}
