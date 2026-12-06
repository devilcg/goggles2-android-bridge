// SPDX-License-Identifier: GPL-3.0-or-later
// Lens calibration in the app, with the same ChArUco board as bangguseok-drone-ar's tools/calibrate.py (7 x 5 squares,
// ArUco 5x5_100, so it never mixes with the course markers). The pilot shows the printed board to the camera from many
// angles; a view is kept when enough of the board is seen and it moved since the last one; with 15 views OpenCV
// computes the focal length, centre and lens distortion. The result is stored as calib.json text (same format as the
// PC tool: K, dist, size), so the gates stay on the floor out to the edges of a wide FPV lens. The printed size does
// not matter for this: only the board's shape is used.
package com.devilcg.goggles2bridge.mr;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.opencv.calib3d.Calib3d;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.MatOfPoint2f;
import org.opencv.core.MatOfPoint3f;
import org.opencv.core.Point;
import org.opencv.core.Point3;
import org.opencv.core.Size;
import org.opencv.objdetect.CharucoBoard;
import org.opencv.objdetect.CharucoDetector;
import org.opencv.objdetect.Objdetect;

public final class LensCalibrator {
    public static final int VIEWS = 15, MIN_CORNERS = 8;
    static final double MIN_GAP_S = 0.7;

    private final CharucoBoard board = new CharucoBoard(new Size(7, 5), 0.035f, 0.035f * 0.75f,
            Objdetect.getPredefinedDictionary(Objdetect.DICT_5X5_100));
    private final CharucoDetector detector = new CharucoDetector(board);
    private final Point3[] boardCorners = board.getChessboardCorners().toArray();
    private final List<Mat> objViews = new ArrayList<>(), imgViews = new ArrayList<>();
    private final Mat corners = new Mat(), ids = new Mat();
    private double lastKeep = -1e9, lastCx = -1, lastCy = -1;
    private final int width, height;
    /** Board corners seen in the last picture (x, y pairs, pixels), for drawing. */
    public volatile float[] seen = new float[0];

    public LensCalibrator(int width, int height) { this.width = width; this.height = height; }

    public int views() { return objViews.size(); }

    /** Looks for the board in {@code gray}; keeps the view when it is new enough. Returns the number of views kept. */
    public int add(Mat gray, double t) {
        detector.detectBoard(gray, corners, ids);
        int n = ids.empty() ? 0 : (int) ids.total();
        if (n == 0 || corners.empty()) { seen = new float[0]; return views(); }
        float[] c = new float[n * 2];
        corners.get(0, 0, c);
        int[] id = new int[n];
        ids.get(0, 0, id);
        seen = c;
        if (n < MIN_CORNERS || t - lastKeep < MIN_GAP_S) return views();
        double cx = 0, cy = 0;
        for (int i = 0; i < n; i++) { cx += c[i * 2]; cy += c[i * 2 + 1]; }
        cx /= n; cy /= n;
        if (lastCx >= 0 && Math.hypot(cx - lastCx, cy - lastCy) < 0.04 * width) return views();   // same view as before
        List<Point3> obj = new ArrayList<>();
        List<Point> img = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (id[i] < 0 || id[i] >= boardCorners.length) continue;
            obj.add(boardCorners[id[i]]);
            img.add(new Point(c[i * 2], c[i * 2 + 1]));
        }
        if (obj.size() < MIN_CORNERS) return views();
        MatOfPoint3f o = new MatOfPoint3f();
        o.fromList(obj);
        MatOfPoint2f p = new MatOfPoint2f();
        p.fromList(img);
        objViews.add(o);
        imgViews.add(p);
        lastKeep = t; lastCx = cx; lastCy = cy;
        return views();
    }

    /** Solves the lens from the kept views: calib.json text, or null if OpenCV could not. */
    public String solve() {
        Mat K = new Mat(3, 3, CvType.CV_64F), dist = new Mat(), r = new Mat(), tv = new Mat();
        List<Mat> rvecs = new ArrayList<>(), tvecs = new ArrayList<>();
        try {
            double rms = Calib3d.calibrateCamera(objViews, imgViews, new Size(width, height), K, dist, rvecs, tvecs);
            double[] k = new double[9];
            K.get(0, 0, k);
            double[] d = new double[(int) dist.total()];
            dist.get(0, 0, d);
            if (!(k[0] > 0) || Double.isNaN(rms)) return null;
            StringBuilder ds = new StringBuilder();
            for (int i = 0; i < Math.min(5, d.length); i++) ds.append(i > 0 ? ", " : "").append(String.format(Locale.US, "%.8f", d[i]));
            return String.format(Locale.US, "{\"K\": [[%.4f, 0, %.4f], [0, %.4f, %.4f], [0, 0, 1]], \"dist\": [%s], "
                    + "\"size\": [%d, %d], \"rms\": %.4f, \"views\": %d, \"source\": \"goggles2-android-bridge\"}",
                    k[0], k[2], k[4], k[5], ds, width, height, rms, objViews.size());
        } catch (RuntimeException e) {
            return null;
        } finally {
            K.release(); dist.release(); r.release(); tv.release();
            for (Mat m : rvecs) m.release();
            for (Mat m : tvecs) m.release();
        }
    }

    public void release() {
        for (Mat m : objViews) m.release();
        for (Mat m : imgViews) m.release();
        corners.release();
        ids.release();
    }
}
