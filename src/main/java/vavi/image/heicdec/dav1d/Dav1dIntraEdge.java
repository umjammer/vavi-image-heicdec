/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec.dav1d;

import static vavi.image.heicdec.dav1d.Dav1dHeaders.*;


/**
 * Dav1dIntraEdge — Port of dav1d intra_edge.h and intra_edge.c.
 */
public final class Dav1dIntraEdge {

    private Dav1dIntraEdge() {}

    public static class EdgeNode {
        public int o;
        public final int[] h = new int[2];
        public final int[] v = new int[2];
    }

    public static final class EdgeTip extends EdgeNode {
        public final int[] split = new int[3];
    }

    public static final class EdgeBranch extends EdgeNode {
        public int h4, v4;
        public final EdgeNode[] split = new EdgeNode[4];
    }

    public static final EdgeBranch[] dav1d_intra_edge_tree = new EdgeBranch[2];

    static {
        dav1d_intra_edge_tree[0] = buildBranch(BL_128X128, true, false);
        dav1d_intra_edge_tree[1] = buildBranch(BL_64X64, true, false);
    }

    private static void initEdges(EdgeNode node, int bl, int edgeFlags) {
        node.o = edgeFlags;
        node.h[0] = edgeFlags | EDGE_ALL_LEFT_HAS_BOTTOM;
        node.v[0] = edgeFlags | EDGE_ALL_TOP_HAS_RIGHT;

        if (bl == BL_8X8) {
            EdgeTip nt = (EdgeTip) node;
            node.h[1] = edgeFlags & (EDGE_ALL_LEFT_HAS_BOTTOM | EDGE_I420_TOP_HAS_RIGHT);
            node.v[1] = edgeFlags & (EDGE_ALL_TOP_HAS_RIGHT | EDGE_I420_LEFT_HAS_BOTTOM | EDGE_I422_LEFT_HAS_BOTTOM);
            nt.split[0] = (edgeFlags & EDGE_ALL_TOP_HAS_RIGHT) | EDGE_I422_LEFT_HAS_BOTTOM;
            nt.split[1] = edgeFlags | EDGE_I444_TOP_HAS_RIGHT;
            nt.split[2] = edgeFlags & (EDGE_I420_TOP_HAS_RIGHT | EDGE_I420_LEFT_HAS_BOTTOM | EDGE_I422_LEFT_HAS_BOTTOM);
        } else {
            EdgeBranch nwc = (EdgeBranch) node;
            node.h[1] = edgeFlags & EDGE_ALL_LEFT_HAS_BOTTOM;
            node.v[1] = edgeFlags & EDGE_ALL_TOP_HAS_RIGHT;
            nwc.h4 = EDGE_ALL_LEFT_HAS_BOTTOM;
            nwc.v4 = EDGE_ALL_TOP_HAS_RIGHT;
            if (bl == BL_16X16) {
                nwc.h4 |= edgeFlags & EDGE_I420_TOP_HAS_RIGHT;
                nwc.v4 |= edgeFlags & (EDGE_I420_LEFT_HAS_BOTTOM | EDGE_I422_LEFT_HAS_BOTTOM);
            }
        }
    }

    private static EdgeBranch buildBranch(int bl, boolean topHasRight, boolean leftHasBottom) {
        EdgeBranch nwc = new EdgeBranch();
        initEdges(nwc, bl, (topHasRight ? EDGE_ALL_TOP_HAS_RIGHT : 0) | (leftHasBottom ? EDGE_ALL_LEFT_HAS_BOTTOM : 0));
        if (bl == BL_16X16) {
            for (int n = 0; n < 4; n++) {
                EdgeTip nt = new EdgeTip();
                nwc.split[n] = nt;
                int flags = ((n == 3 || (n == 1 && !topHasRight)) ? 0 : EDGE_ALL_TOP_HAS_RIGHT) |
                            (!(n == 0 || (n == 2 && leftHasBottom)) ? 0 : EDGE_ALL_LEFT_HAS_BOTTOM);
                initEdges(nt, bl + 1, flags);
            }
        } else {
            for (int n = 0; n < 4; n++) {
                nwc.split[n] = buildBranch(bl + 1,
                        !(n == 3 || (n == 1 && !topHasRight)),
                        n == 0 || (n == 2 && leftHasBottom));
            }
        }
        return nwc;
    }
}
