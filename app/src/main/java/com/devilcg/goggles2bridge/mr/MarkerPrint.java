// SPDX-License-Identifier: GPL-3.0-or-later
// Prints a course's markers at their true size through Android's print screen (a printer, or "Save as PDF"): one page
// per marker, tiles with cut lines for markers bigger than the page, a label and a 10 cm ruler on every page to check
// the printer did not scale. Also the ChArUco board for the lens calibration.
package com.devilcg.goggles2bridge.mr;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.pdf.PdfDocument;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintManager;

import java.io.FileOutputStream;
import java.util.Locale;

import org.opencv.core.Mat;
import org.opencv.core.Size;
import org.opencv.objdetect.CharucoBoard;
import org.opencv.objdetect.Dictionary;
import org.opencv.objdetect.Objdetect;

public final class MarkerPrint extends PrintDocumentAdapter {
    static final float PT = 72f / 25.4f;                 // points per millimetre

    private final Context ctx;
    private final String title;
    private final int[] ids;
    private final double[] sizes;
    private final boolean board;                        // the ChArUco lens board instead of markers
    private final boolean ko;
    private PrintPlan plan;
    private double pageW = 210, pageH = 297;

    private MarkerPrint(Context ctx, String title, int[] ids, double[] sizes, boolean board) {
        this.ctx = ctx; this.title = title; this.ids = ids; this.sizes = sizes; this.board = board;
        this.ko = "ko".equals(Locale.getDefault().getLanguage());
    }

    /** Opens the print screen for the course's markers (A4, portrait). Needs OpenCV loaded. */
    public static void markers(Context c, Course course) {
        int n = course.markerList().size();
        int[] ids = new int[n];
        double[] s = new double[n];
        for (int i = 0; i < n; i++) { ids[i] = course.markerList().get(i).id; s[i] = course.markerList().get(i).size; }
        start(c, new MarkerPrint(c, course.title, ids, s, false), "AERORUSH markers - " + course.title);
    }

    /** Opens the print screen for the lens calibration board. */
    public static void lensBoard(Context c) {
        start(c, new MarkerPrint(c, "ChArUco", new int[0], new double[0], true), "AERORUSH lens calibration board");
    }

    private static void start(Context c, MarkerPrint a, String job) {
        PrintManager pm = (PrintManager) c.getSystemService(Context.PRINT_SERVICE);
        pm.print(job, a, new PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                .setColorMode(PrintAttributes.COLOR_MODE_MONOCHROME).setMinMargins(PrintAttributes.Margins.NO_MARGINS).build());
    }

    @Override public void onLayout(PrintAttributes old, PrintAttributes now, CancellationSignal cancel, LayoutResultCallback cb, Bundle extras) {
        if (cancel.isCanceled()) { cb.onLayoutCancelled(); return; }
        PrintAttributes.MediaSize ms = now.getMediaSize();
        if (ms != null) {
            pageW = ms.getWidthMils() * 0.0254;
            pageH = ms.getHeightMils() * 0.0254;
            if (!ms.isPortrait()) { double t = pageW; pageW = pageH; pageH = t; }
        }
        plan = new PrintPlan(ids, sizes, pageW, pageH);
        int pages = board ? 1 : plan.pages.size();
        cb.onLayoutFinished(new PrintDocumentInfo.Builder("aerorush-markers.pdf")
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(pages).build(), true);
    }

    @Override public void onWrite(PageRange[] ranges, ParcelFileDescriptor dest, CancellationSignal cancel, WriteResultCallback cb) {
        PdfDocument doc = new PdfDocument();
        try {
            int total = board ? 1 : plan.pages.size();
            for (int i = 0; i < total; i++) {
                if (cancel.isCanceled()) { cb.onWriteCancelled(); return; }
                if (!inRanges(ranges, i)) continue;
                PdfDocument.Page p = doc.startPage(new PdfDocument.PageInfo.Builder((int) Math.round(pageW * PT), (int) Math.round(pageH * PT), i).create());
                Canvas c = p.getCanvas();
                c.scale(PT, PT);                          // draw in millimetres
                if (board) drawBoard(c); else drawPage(c, plan.pages.get(i), i, total);
                doc.finishPage(p);
            }
            try (FileOutputStream out = new FileOutputStream(dest.getFileDescriptor())) { doc.writeTo(out); }
            cb.onWriteFinished(ranges);
        } catch (Exception e) {
            cb.onWriteFailed(e.getMessage());
        } finally {
            doc.close();
        }
    }

    private static boolean inRanges(PageRange[] r, int i) {
        for (PageRange p : r) if (p.equals(PageRange.ALL_PAGES) || (i >= p.getStart() && i <= p.getEnd())) return true;
        return false;
    }

    private String s(String en, String k) { return ko ? k : en; }

    private void drawPage(Canvas c, PrintPlan.Page pg, int index, int total) {
        double ax = PrintPlan.MARGIN, ay = PrintPlan.MARGIN, aw = plan.areaW, ah = plan.areaH;
        double whole = pg.wholeMm, cell = pg.sizeMm / 6, edge = pg.edgeMm;
        // where the whole marker sits: centred on a single page, else tile (row, col) shows its part
        double ox, oy;
        if (!pg.tiled()) { ox = ax + (aw - whole) / 2; oy = ay + Math.max(6, (ah - whole) / 2); }
        else {                                             // this tile's share, centred on the page
            ax += (aw - pg.tileW()) / 2;
            ay += Math.max(6, (ah - pg.tileH()) / 2);
            aw = pg.tileW();
            ah = pg.tileH();
            ox = ax - pg.col * aw;
            oy = ay - pg.row * ah;
        }
        c.save();
        c.clipRect((float) ax, (float) ay, (float) (ax + aw), (float) (ay + ah));
        Paint f = new Paint();
        f.setStyle(Paint.Style.FILL);
        f.setColor(Color.BLACK);
        boolean[][] cells = PrintPlan.cells(bits(pg.id));
        for (int y = 0; y < 6; y++)
            for (int x = 0; x < 6; x++)
                if (cells[y][x]) {
                    float x0 = (float) (ox + edge + x * cell), y0 = (float) (oy + edge + y * cell);
                    c.drawRect(x0, y0, x0 + (float) cell + 0.05f, y0 + (float) cell + 0.05f, f);   // tiny overlap: no hairline gaps
                }
        c.restore();
        Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        t.setColor(Color.BLACK);
        if (!pg.tiled()) {                                 // "top" above the marker, and a thin outline to cut along
            Paint cut = new Paint(Paint.ANTI_ALIAS_FLAG);
            cut.setStyle(Paint.Style.STROKE);
            cut.setStrokeWidth(0.2f);
            cut.setColor(0xFF9A9A9A);
            cut.setPathEffect(new DashPathEffect(new float[]{2, 2}, 0));
            c.drawRect((float) ox, (float) oy, (float) (ox + whole), (float) (oy + whole), cut);
            t.setTextSize(3.2f);
            t.setTextAlign(Paint.Align.CENTER);
            if (oy - 3 > PrintPlan.MARGIN) c.drawText(s("▲ top", "▲ 위쪽"), (float) (ox + whole / 2), (float) (oy - 2), t);
        } else {                                           // dashed edges to cut and tape, and the tile's place
            Paint cut = new Paint(Paint.ANTI_ALIAS_FLAG);
            cut.setStyle(Paint.Style.STROKE);
            cut.setStrokeWidth(0.25f);
            cut.setColor(0xFF7A7A7A);
            cut.setPathEffect(new DashPathEffect(new float[]{3, 2}, 0));
            c.drawRect((float) ax, (float) ay, (float) (ax + aw), (float) (ay + ah), cut);
            t.setTextSize(9);
            t.setColor(0x22000000);
            t.setTextAlign(Paint.Align.CENTER);
            c.drawText((pg.row + 1) + "-" + (pg.col + 1), (float) (ax + aw / 2), (float) (ay + ah / 2), t);
            t.setColor(Color.BLACK);
        }
        // footer: label, ruler
        double fy = pageH - PrintPlan.MARGIN - PrintPlan.FOOTER + 6;
        t.setTextAlign(Paint.Align.LEFT);
        t.setTextSize(4.2f);
        t.setFakeBoldText(true);
        c.drawText(String.format(Locale.US, s("Marker #%d  ·  %.0f cm", "마커 #%d  ·  %.0f cm"), pg.id, pg.sizeMm / 10), (float) PrintPlan.MARGIN, (float) fy, t);
        t.setFakeBoldText(false);
        t.setTextSize(3f);
        String line = title + "  ·  " + (pg.tiled()
                ? String.format(Locale.US, s("piece %d of %d (row %d, column %d): cut on the dashed lines, tape in order", "%d/%d조각 (%d행 %d열): 점선대로 잘라 순서대로 붙이기"),
                pg.row * pg.cols + pg.col + 1, pg.rows * pg.cols, pg.row + 1, pg.col + 1)
                : s("keep the white edge round the black square", "검은 사각형 둘레의 흰 테두리는 자르지 마세요"));
        c.drawText(line, (float) PrintPlan.MARGIN, (float) (fy + 5), t);
        c.drawText(String.format(Locale.US, s("Print at 100%% (actual size). Page %d / %d. The black square must measure %.0f mm.",
                "100%%(실제 크기)로 인쇄. %d / %d쪽. 검은 사각형이 %.0f mm여야 해요."), index + 1, total, pg.sizeMm), (float) PrintPlan.MARGIN, (float) (fy + 9.5), t);
        ruler(c, PrintPlan.MARGIN, fy + 16);
    }

    /** A 10 cm ruler with centimetre ticks: measure it to see the print is not scaled. */
    private void ruler(Canvas c, double x, double y) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.BLACK);
        p.setStrokeWidth(0.3f);
        c.drawLine((float) x, (float) y, (float) (x + 100), (float) y, p);
        for (int i = 0; i <= 10; i++) c.drawLine((float) (x + i * 10), (float) y, (float) (x + i * 10), (float) (y - (i % 5 == 0 ? 3 : 1.8)), p);
        p.setTextSize(2.8f);
        p.setTextAlign(Paint.Align.LEFT);
        c.drawText(s("← 10 cm: check with a ruler", "← 10 cm: 자로 재서 확인"), (float) (x + 104), (float) (y + 1), p);
    }

    /** The ChArUco board (7 x 5, ArUco 5x5_100): as big as the page allows. Its printed size does not matter. */
    private void drawBoard(Canvas c) {
        double aw = pageW - 2 * PrintPlan.MARGIN, ah = pageH - 2 * PrintPlan.MARGIN - PrintPlan.FOOTER;
        // the board is landscape (7 x 5): turn it on a portrait page
        int bw = 1400, bh = 1000;
        CharucoBoard b = new CharucoBoard(new Size(7, 5), 0.035f, 0.035f * 0.75f, Objdetect.getPredefinedDictionary(Objdetect.DICT_5X5_100));
        Mat img = new Mat();
        b.generateImage(new Size(bw, bh), img, 0, 1);
        byte[] px = new byte[bw * bh];
        img.get(0, 0, px);
        img.release();
        int[] argb = new int[bw * bh];
        for (int i = 0; i < px.length; i++) { int v = px[i] & 0xFF; argb[i] = 0xFF000000 | v << 16 | v << 8 | v; }
        Bitmap bm = Bitmap.createBitmap(argb, bw, bh, Bitmap.Config.ARGB_8888);
        double w = Math.min(ah, aw * bw / bh), h = w * bh / bw;      // rotated: board width runs down the page
        double cx = pageW / 2, cy = PrintPlan.MARGIN + ah / 2;
        c.save();
        c.rotate(90, (float) cx, (float) cy);
        Paint smooth = new Paint();
        smooth.setFilterBitmap(false);
        c.drawBitmap(bm, null, new RectF((float) (cx - w / 2), (float) (cy - h / 2), (float) (cx + w / 2), (float) (cy + h / 2)), smooth);
        c.restore();
        bm.recycle();
        Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        t.setColor(Color.BLACK);
        t.setTextSize(4.2f);
        t.setFakeBoldText(true);
        double fy = pageH - PrintPlan.MARGIN - PrintPlan.FOOTER + 6;
        c.drawText(s("Lens calibration board (ChArUco 7 × 5)", "렌즈 보정 보드 (ChArUco 7 × 5)"), (float) PrintPlan.MARGIN, (float) fy, t);
        t.setFakeBoldText(false);
        t.setTextSize(3f);
        c.drawText(s("Any size works. Keep it flat (tape it to a board). MR gates → 🔭 Lens, then show it from many angles.",
                "크기는 상관없어요. 평평하게(판에 붙여서). MR 게이트 → 🔭 렌즈, 그다음 여러 각도로 보여 주세요."), (float) PrintPlan.MARGIN, (float) (fy + 5), t);
    }

    /** The 4 x 4 inner bits of ArUco 4x4_50 marker {@code id} (1 = white), from OpenCV. */
    private static int[] bits(int id) {
        Dictionary d = Objdetect.getPredefinedDictionary(Objdetect.DICT_4X4_50);
        Mat m = new Mat();
        d.generateImageMarker(id, 6, m, 1);
        byte[] px = new byte[36];
        m.get(0, 0, px);
        m.release();
        int[] b = new int[16];
        for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++) b[y * 4 + x] = (px[(y + 1) * 6 + x + 1] & 0xFF) > 127 ? 1 : 0;
        return b;
    }
}
