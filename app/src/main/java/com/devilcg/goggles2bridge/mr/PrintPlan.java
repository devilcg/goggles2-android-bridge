// SPDX-License-Identifier: GPL-3.0-or-later
// How printed markers fall on pages: each marker is its black square plus a white edge (ArUco needs it): one cell all
// round when that fits a page, else half a cell (so a 20 cm marker takes two A4 pages, not four); one that is still
// bigger than the printable area is cut into tiles, row by row, to tape together. Millimetres.
// Pure Java (unit-tested); MarkerPrint draws it.
package com.devilcg.goggles2bridge.mr;

import java.util.ArrayList;
import java.util.List;

public final class PrintPlan {
    public static final double MARGIN = 10, FOOTER = 28;      // page edge to the printable area; label and ruler at the bottom

    /** One page: which marker, and which part of it (tile row / col of rows x cols). */
    public static final class Page {
        public final int id, row, col, rows, cols;
        public final double sizeMm, wholeMm, edgeMm;          // black square; with the white edge; the edge
        Page(int id, double sizeMm, double edgeMm, int row, int col, int rows, int cols) {
            this.id = id; this.sizeMm = sizeMm; this.edgeMm = edgeMm; this.wholeMm = sizeMm + 2 * edgeMm;
            this.row = row; this.col = col; this.rows = rows; this.cols = cols;
        }
        public boolean tiled() { return rows * cols > 1; }

        /** Each tile is an even share of the marker (so no page is nearly empty). */
        public double tileW() { return wholeMm / cols; }
        public double tileH() { return wholeMm / rows; }
    }

    public final double pageW, pageH, areaW, areaH;
    public final List<Page> pages = new ArrayList<>();

    /** {@code ids} and {@code sizesM} (black square, metres) on pages of {@code pageW} x {@code pageH} mm. */
    public PrintPlan(int[] ids, double[] sizesM, double pageW, double pageH) {
        this.pageW = pageW;
        this.pageH = pageH;
        this.areaW = pageW - 2 * MARGIN;
        this.areaH = pageH - 2 * MARGIN - FOOTER;
        for (int i = 0; i < ids.length; i++) {
            double mm = sizesM[i] * 1000, edge = mm / 6;
            if (mm + 2 * edge > Math.min(areaW, areaH)) edge = mm / 12;
            double whole = mm + 2 * edge;
            int cols = (int) Math.ceil(whole / areaW - 1e-9), rows = (int) Math.ceil(whole / areaH - 1e-9);
            for (int r = 0; r < rows; r++) for (int c = 0; c < cols; c++) pages.add(new Page(ids[i], mm, edge, r, c, rows, cols));
        }
    }

    /** The marker's 6 x 6 cells (border included) for ArUco 4x4_50 id: true = black. From OpenCV's dictionary bytes. */
    public static boolean[][] cells(int[] innerBits) {
        boolean[][] c = new boolean[6][6];
        for (int y = 0; y < 6; y++) for (int x = 0; x < 6; x++)
            c[y][x] = y == 0 || x == 0 || y == 5 || x == 5 || innerBits[(y - 1) * 4 + (x - 1)] == 0;
        return c;
    }
}
