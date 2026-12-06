// SPDX-License-Identifier: GPL-3.0-or-later
// Camera pose from every visible course marker (ArUco 4x4_50, OpenCV), like mr_gates.py Tracker: one marker ->
// IPPE (planar), several -> SQPnP + Levenberg-Marquardt refinement; a pose that reprojects worse than 8 px is dropped.
// The detector is tuned for analog FPV pictures (small, blurred, noisy markers).
package com.devilcg.goggles2bridge.mr;

import java.util.ArrayList;
import java.util.List;
import org.opencv.calib3d.Calib3d;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.MatOfDouble;
import org.opencv.core.MatOfPoint2f;
import org.opencv.core.MatOfPoint3f;
import org.opencv.core.Point;
import org.opencv.core.Point3;
import org.opencv.objdetect.ArucoDetector;
import org.opencv.objdetect.DetectorParameters;
import org.opencv.objdetect.Objdetect;

public final class MarkerTracker {
    static final double MAX_REPROJ_PX = 8.0;

    /** One picture's result. */
    public static final class Result {
        public final Pose pose;          // null: no usable marker
        public final int[] seen;
        public final double error;

        Result(Pose pose, int[] seen, double error) { this.pose = pose; this.seen = seen; this.error = error; }
    }

    private final Course course;
    private final CameraModel cam;
    private final ArucoDetector detector;
    private final Mat K = new Mat(3, 3, CvType.CV_64F);
    private final MatOfDouble dist;
    private final Mat ids = new Mat();

    public MarkerTracker(Course course, CameraModel cam) {
        this.course = course;
        this.cam = cam;
        DetectorParameters params = new DetectorParameters();
        // tuned for small, blurred and noisy analog pictures: smaller markers, a wider range of thresholds, sub-pixel
        // corners (steadier gates)
        params.set_minMarkerPerimeterRate(0.02);
        params.set_adaptiveThreshWinSizeMin(3);
        params.set_adaptiveThreshWinSizeMax(33);
        params.set_adaptiveThreshWinSizeStep(6);
        params.set_polygonalApproxAccuracyRate(0.04);
        params.set_cornerRefinementMethod(Objdetect.CORNER_REFINE_SUBPIX);
        detector = new ArucoDetector(Objdetect.getPredefinedDictionary(Objdetect.DICT_4X4_50), params);
        K.put(0, 0, cam.fx, 0, cam.cx, 0, cam.fy, cam.cy, 0, 0, 1);
        dist = new MatOfDouble(cam.dist);
    }

    /** {@code gray}: 8-bit picture, the camera model's size. */
    public Result update(Mat gray) {
        List<Mat> corners = new ArrayList<>();
        detector.detectMarkers(gray, corners, ids);
        List<Point3> obj = new ArrayList<>();
        List<Point> img = new ArrayList<>();
        List<Integer> seen = new ArrayList<>();
        int n = ids.empty() ? 0 : (int) ids.total();
        int[] idArr = new int[n];
        if (n > 0) ids.get(0, 0, idArr);
        for (int i = 0; i < n && i < corners.size(); i++) {
            double[][] world = course.markerCorners(idArr[i]);
            if (world == null) continue;
            float[] c = new float[8];
            corners.get(i).get(0, 0, c);
            for (int k = 0; k < 4; k++) {
                obj.add(new Point3(world[k][0], world[k][1], world[k][2]));
                img.add(new Point(c[k * 2], c[k * 2 + 1]));
            }
            seen.add(idArr[i]);
        }
        for (Mat m : corners) m.release();
        int[] seenArr = new int[seen.size()];
        for (int i = 0; i < seenArr.length; i++) seenArr[i] = seen.get(i);
        if (obj.isEmpty()) return new Result(null, seenArr, 0);

        MatOfPoint3f o = new MatOfPoint3f();
        o.fromList(obj);
        MatOfPoint2f p = new MatOfPoint2f();
        p.fromList(img);
        Mat rvec = new Mat(), tvec = new Mat();
        try {
            boolean ok;
            if (obj.size() == 4) {
                ok = Calib3d.solvePnP(o, p, K, dist, rvec, tvec, false, Calib3d.SOLVEPNP_IPPE);
            } else {
                ok = Calib3d.solvePnP(o, p, K, dist, rvec, tvec, false, Calib3d.SOLVEPNP_SQPNP);
                if (ok) Calib3d.solvePnPRefineLM(o, p, K, dist, rvec, tvec);
            }
            if (!ok) return new Result(null, seenArr, 0);
            double[] r = new double[3], t = new double[3];
            rvec.get(0, 0, r);
            tvec.get(0, 0, t);
            Pose pose = Pose.fromRvec(r, t);
            double[][] w = new double[obj.size()][], im = new double[img.size()][];
            for (int i = 0; i < w.length; i++) {
                Point3 a = obj.get(i);
                w[i] = new double[]{a.x, a.y, a.z};
                im[i] = new double[]{img.get(i).x, img.get(i).y};
            }
            double err = cam.reprojError(pose, w, im);
            return new Result(err < MAX_REPROJ_PX ? pose : null, seenArr, err);
        } catch (RuntimeException e) {         // a degenerate set of points
            return new Result(null, seenArr, 0);
        } finally {
            o.release();
            p.release();
            rvec.release();
            tvec.release();
        }
    }

    /** Lens calibration / map measuring: every marker seen on its own (any id), as its pose in the camera. */
    public static final class Seen {
        public final int[] ids;
        public final double[][] R, t;
        public final float[] corners;        // x, y of all corners (for the screen)
        Seen(int[] ids, double[][] R, double[][] t, float[] corners) { this.ids = ids; this.R = R; this.t = t; this.corners = corners; }
    }

    /** Each marker's own pose (IPPE square, the less ambiguous of its two solutions); small or ambiguous ones are left
     *  out of the poses but still shown. {@code sizeOf}: printed size per id. */
    public Seen observe(Mat gray, java.util.function.IntToDoubleFunction sizeOf) {
        List<Mat> corners = new ArrayList<>();
        detector.detectMarkers(gray, corners, ids);
        int n = ids.empty() ? 0 : (int) ids.total();
        int[] idArr = new int[n];
        if (n > 0) ids.get(0, 0, idArr);
        List<Integer> okIds = new ArrayList<>();
        List<double[]> Rs = new ArrayList<>(), ts = new ArrayList<>();
        float[] all = new float[n * 8];
        for (int i = 0; i < n && i < corners.size(); i++) {
            float[] c = new float[8];
            corners.get(i).get(0, 0, c);
            System.arraycopy(c, 0, all, i * 8, 8);
            double side = 0;
            for (int k = 0; k < 4; k++) side += Math.hypot(c[(k + 1) % 4 * 2] - c[k * 2], c[(k + 1) % 4 * 2 + 1] - c[k * 2 + 1]) / 4;
            if (side < 24) continue;                 // too small for a steady pose
            double s = sizeOf.applyAsDouble(idArr[i]) / 2;
            MatOfPoint3f o = new MatOfPoint3f(new Point3(-s, s, 0), new Point3(s, s, 0), new Point3(s, -s, 0), new Point3(-s, -s, 0));
            MatOfPoint2f p = new MatOfPoint2f(new Point(c[0], c[1]), new Point(c[2], c[3]), new Point(c[4], c[5]), new Point(c[6], c[7]));
            List<Mat> rv = new ArrayList<>(), tv = new ArrayList<>();
            Mat err = new Mat();
            try {
                int sol = Calib3d.solvePnPGeneric(o, p, K, dist, rv, tv, false, Calib3d.SOLVEPNP_IPPE_SQUARE, new Mat(), new Mat(), err);
                if (sol < 1) continue;
                double[] e = new double[(int) err.total()];
                err.get(0, 0, e);
                if (sol > 1 && e.length > 1 && e[0] > 0.6 * e[1]) continue;   // the two flips look alike: ambiguous
                if (e.length > 0 && e[0] > 2.5) continue;
                double[] r = new double[3], t = new double[3];
                rv.get(0).get(0, 0, r);
                tv.get(0).get(0, 0, t);
                okIds.add(idArr[i]);
                Rs.add(V.rodrigues(r));
                ts.add(t);
            } catch (RuntimeException ignored) {
                // skip this marker
            } finally {
                o.release();
                p.release();
                err.release();
                for (Mat m : rv) m.release();
                for (Mat m : tv) m.release();
            }
        }
        for (Mat m : corners) m.release();
        int[] oi = new int[okIds.size()];
        for (int i = 0; i < oi.length; i++) oi[i] = okIds.get(i);
        return new Seen(oi, Rs.toArray(new double[0][]), ts.toArray(new double[0][]), all);
    }

    public void release() {
        K.release();
        dist.release();
        ids.release();
    }
}
