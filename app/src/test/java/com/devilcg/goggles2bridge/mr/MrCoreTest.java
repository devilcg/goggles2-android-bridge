// SPDX-License-Identifier: GPL-3.0-or-later
// MR gates core (no Android, no OpenCV): marker corners, projection, smoothing, gate passes and laps.
package com.devilcg.goggles2bridge.mr;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class MrCoreTest {
    /** courses/room.json: four 20 cm floor markers, four gates. */
    static Course room() {
        List<Course.Marker> m = Arrays.asList(
                new Course.Marker(0, 0.2, new double[]{0, 0, 0}, false, 0),
                new Course.Marker(1, 0.2, new double[]{1.5, 0, 0}, false, 0),
                new Course.Marker(2, 0.2, new double[]{0, 1.5, 0}, false, 0),
                new Course.Marker(3, 0.2, new double[]{1.5, 1.5, 0}, false, 0));
        List<Course.GateSpec> g = Arrays.asList(
                new Course.GateSpec(0.75, 0.6, 0.2, 0, 0.5, 0.5),
                new Course.GateSpec(1.6, 2.2, 0.3, 60, 0.5, 0.5),
                new Course.GateSpec(0.6, 2.6, 0.4, 180, 0.5, 0.5),
                new Course.GateSpec(-0.3, 1.2, 0.2, 220, 0.6, 0.6));
        return new Course("room", "Room basic", "Beginner", "", m, g, 1.0);
    }

    /** A camera at {@code c} looking along +y (x right, image y down = world -z). */
    static Pose lookingForward(double[] c) {
        double[] R = {1, 0, 0, 0, 0, -1, 0, 1, 0};
        return new Pose(R, V.mul(V.mv(R, c), -1));
    }

    @Test public void floorMarkerCornersInArucoOrder() {
        double[][] k = Course.corners(new Course.Marker(0, 0.2, new double[]{1, 2, 0}, false, 0), 1.0);
        assertArrayEquals(new double[]{0.9, 2.1, 0}, k[0]);   // TL: left, toward +y
        assertArrayEquals(new double[]{1.1, 2.1, 0}, k[1]);
        assertArrayEquals(new double[]{1.1, 1.9, 0}, k[2]);
        assertArrayEquals(new double[]{0.9, 1.9, 0}, k[3]);
        double[][] w = Course.corners(new Course.Marker(0, 0.2, new double[]{0, 0, 0.5}, true, 0), 1.0);
        assertArrayEquals(new double[]{-0.1, 0, 0.6}, w[0]);  // wall: top edge up
    }

    @Test public void poseAndProjection() {
        Pose p = lookingForward(new double[]{0.75, -1, 0.45});
        assertArrayEquals(new double[]{0.75, -1, 0.45}, p.position());
        CameraModel cam = CameraModel.fromHfov(960, 540, 70);
        double[] px = cam.project(p, new double[]{0.75, 0.6, 0.45});   // straight ahead
        assertEquals(480, px[0], 1e-6);
        assertEquals(270, px[1], 1e-6);
        double[] up = cam.project(p, new double[]{0.75, 0.6, 0.7});    // higher -> smaller y
        assertTrue(up[1] < 270);
        assertNull(cam.project(p, new double[]{0.75, -2, 0.45}));      // behind
        assertEquals(0, cam.reprojError(p, new double[][]{{0.75, 0.6, 0.45}}, new double[][]{{480, 270}}), 1e-9);
    }

    @Test public void nearPlaneClipping() {
        Pose p = lookingForward(new double[]{0, 0, 0});
        CameraModel cam = CameraModel.fromHfov(960, 540, 70);
        double[][] across = {{-1, -1, -0.5}, {1, -1, -0.5}, {1, 1, -0.5}, {-1, 1, -0.5}};   // floor quad around the camera
        List<double[]> poly = cam.projectPoly(p, across, 0.02);
        assertNotNull(poly);
        assertEquals(4, poly.size());
        double[][] behind = {{-1, -2, 0}, {1, -2, 0}, {0, -1, 1}};
        assertNull(cam.projectPoly(p, behind, 0.02));
    }

    @Test public void rotationRoundTripAndSmoothing() {
        double[] R = V.rodrigues(new double[]{0.3, -1.1, 0.7});
        double[] back = V.rotm(V.quat(R));
        for (int i = 0; i < 9; i++) assertEquals(R[i], back[i], 1e-9);
        double[] R2 = V.rodrigues(new double[]{3.0, 0.1, 0.05});      // near 180 degrees: the other quat branch
        double[] back2 = V.rotm(V.quat(R2));
        for (int i = 0; i < 9; i++) assertEquals(R2[i], back2[i], 1e-9);
        Pose p = new Pose(R, new double[]{0.1, 0.2, 1.5});
        Pose s = p.smoothTo(p);
        for (int i = 0; i < 9; i++) assertEquals(p.R[i], s.R[i], 1e-9);
        for (int i = 0; i < 3; i++) assertEquals(p.t[i], s.t[i], 1e-9);
    }

    @Test public void gatePassOnlyThroughTheOpening() {
        Course c = room();
        Gate g = c.gates().get(0);                                     // frame: centre (0.75, 0.6), z 0.2..0.7, faces +y
        assertFalse(g.checkPass(new double[]{0.75, 0.4, 0.45}));
        assertTrue(g.checkPass(new double[]{0.75, 0.8, 0.45}));
        Gate h = room().gates().get(0);
        assertFalse(h.checkPass(new double[]{0.75, 0.4, 0.1}));        // under the bottom bar
        assertFalse(h.checkPass(new double[]{0.75, 0.8, 0.1}));
    }

    /** The AERORUSH gate kit, all at the origin facing +y. */
    static Course kit() {
        List<Course.GateSpec> g = Arrays.asList(
                new Course.GateSpec("ring", 0, 0, 0), new Course.GateSpec("small", 0, 0, 0), new Course.GateSpec("cube", 0, 0, 0),
                new Course.GateSpec("double", 0, 0, 0), new Course.GateSpec("flag", 0, 0, 0), new Course.GateSpec("hex", 0, 0, 0),
                new Course.GateSpec("square", 0, 0, 0));
        return new Course("kit", null, null, null, Arrays.asList(new Course.Marker(0, 0.2, new double[]{0, -1, 0}, false, 0)), g, 1.0);
    }

    static boolean through(Gate g, double s, double z) {
        g.resetCrossing();
        g.checkPass(new double[]{s, -0.2, z});
        return g.checkPass(new double[]{s, 0.2, z});
    }

    @Test public void gateKitOpenings() {
        List<Gate> k = kit().gates();
        Gate ring = k.get(0), small = k.get(1), cube = k.get(2), dbl = k.get(3), flag = k.get(4), hex = k.get(5), sq = k.get(6);
        assertTrue(through(ring, 0, 0.62));
        assertFalse(through(ring, 0, 0.30));                            // under the ring, between the poles
        assertTrue(through(small, 0.05, 0.23));
        assertFalse(through(small, 0, 0.45));                           // over the small ring
        assertTrue(through(cube, 0.1, 0.42));
        assertTrue(through(dbl, 0, dbl.zcTop));                         // the top square counts
        assertFalse(through(dbl, 0, dbl.zc));                           // the hexagon does not (take: top)
        assertTrue(through(flag, 0.4, 0.5));                            // round the flag on its +u side
        assertFalse(through(flag, -0.4, 0.5));                          // wrong side
        assertTrue(through(hex, 0, 0.33));
        assertTrue(through(sq, 0.1, 0.36));
        assertFalse(through(sq, 0.4, 0.36));                            // beside it
        assertTrue(dbl.zcTop > 0.7 && dbl.zcTop < 0.8);
    }

    @Test public void everyGateTypeHasPieces() {
        for (Gate g : kit().gates())
            for (int st = 0; st < 3; st++) {
                List<GateModel.Prim> p = new java.util.ArrayList<>();
                GateModel.build(g, st, p);
                assertTrue(g.type, p.size() > 3);
                for (GateModel.Prim q : p) for (double[] x : q.pts) for (double v : x) assertFalse(Double.isNaN(v));
            }
    }

    @Test public void trackFollowsTheLineAndFindsGates() {
        Course c = room();
        Track t = new Track(c);                                        // no line: through the gates
        assertTrue(t.pts.length > 20);
        assertTrue(t.length > 4);
        for (int i = 0; i < c.gates().size(); i++) {
            double[] p = t.pts[t.gateAt[i]], g = c.gates().get(i).centre();
            assertTrue(Math.hypot(p[0] - g[0], p[1] - g[1]) < 0.15);
        }
        assertTrue(t.onLeg(t.gateAt[1], 0, 1));
        assertFalse(t.onLeg(t.gateAt[2], 0, 1));
    }

    /** Through gate i along its normal, at its opening's height. */
    static void fly(Game game, Course c, int i, double[] t) {
        Gate g = c.gates().get(i);
        double[] mid = g.centre();
        for (double o : new double[]{-0.2, -0.2, 0.2}) {
            t[0] += 0.6;                                               // > POSE_HOLD_S: no smoothing between steps
            game.update(lookingForward(V.add(mid, V.mul(g.n, o))), new int[]{0}, t[0]);
        }
    }

    @Test public void gameStartsAtGateZeroAndTimesLaps() {
        Course c = room();
        Game game = new Game(c, 0);
        double[] t = {0};
        assertEquals(Game.Status.LOST, game.snapshot(t[0]).status);
        fly(game, c, 2, t);                                            // a gate before the start: nothing
        assertFalse(game.snapshot(t[0]).started);
        fly(game, c, 0, t);                                            // start
        Game.Snapshot s = game.snapshot(t[0]);
        assertTrue(s.started);
        assertEquals(1, s.lap);
        assertEquals(1, s.next);
        assertEquals("GO!", s.toast);
        for (int i = 1; i < c.gates().size(); i++) fly(game, c, i, t);
        assertEquals(0, game.snapshot(t[0]).next);                     // back to the finish
        assertTrue(game.laps().isEmpty());
        fly(game, c, 0, t);                                            // finish = lap 1 done, lap 2 starts
        s = game.snapshot(t[0]);
        assertEquals(1, game.laps().size());
        assertEquals(2, s.lap);
        assertEquals(1, s.next);
        assertEquals(1, s.gatesDone);                                  // the start gate of the new lap
        assertEquals(s.best, s.last, 1e-9);
        assertEquals("★ FIRST STAR!", s.toast);                         // the first lap of a course earns its first star
        for (int i = 1; i < c.gates().size(); i++) fly(game, c, i, t);
        fly(game, c, 0, t);
        s = game.snapshot(t[0]);
        assertEquals(2, game.laps().size());
        assertFalse(Double.isNaN(s.delta));
        game.update(null, null, t[0] + 0.1);
        assertEquals(Game.Status.HOLDING, game.snapshot(t[0] + 0.1).status);
        game.update(null, null, t[0] + 1);
        assertEquals(Game.Status.LOST, game.snapshot(t[0] + 1).status);
        assertNull(game.snapshot(t[0] + 1).pose);
        game.restart(t[0] + 2);
        assertTrue(game.laps().isEmpty());
        assertFalse(game.snapshot(t[0] + 2).started);
    }

    /** Hover in front of the start gate (tracked, not crossing) for {@code secs}. */
    static void hover(Game game, Course c, double secs, double[] t) {
        Gate g = c.gates().get(0);
        double[] at = V.add(g.centre(), V.mul(g.n, -0.4));
        for (double e = 0; e < secs; e += 0.1) {
            t[0] += 0.1;
            game.update(lookingForward(at), new int[]{0}, t[0]);
        }
    }

    @Test public void raceCountdownFalseStartLapsAndResult() {
        Course c = room();
        Game game = new Game(c, 0, 2);
        double[] t = {0};
        assertEquals(Game.Phase.WAITING, game.snapshot(t[0]).phase);
        hover(game, c, 1.2, t);                                        // markers seen 1 s: countdown
        Game.Snapshot s = game.snapshot(t[0]);
        assertEquals(Game.Phase.COUNTDOWN, s.phase);
        assertEquals(3, s.countdown);
        fly(game, c, 0, t);                                            // through the start before GO
        s = game.snapshot(t[0]);
        assertEquals(Game.Phase.COUNTDOWN, s.phase);
        assertEquals("FALSE START", s.toast);
        assertFalse(s.started);
        hover(game, c, 3.2, t);                                        // countdown again, then GO
        s = game.snapshot(t[0]);
        assertEquals(Game.Phase.RACING, s.phase);
        assertEquals("GO!", s.toast);
        double go = t[0];
        for (int lap = 0; lap < 2; lap++) {
            fly(game, c, 0, t);
            for (int i = 1; i < c.gates().size(); i++) fly(game, c, i, t);
            if (lap == 0) {
                fly(game, c, 0, t);                                    // lap 1 done -> final lap
                assertEquals("FINAL LAP", game.snapshot(t[0]).toast);
                assertEquals(2, game.snapshot(t[0]).lap);
                for (int i = 1; i < c.gates().size(); i++) fly(game, c, i, t);
                break;
            }
        }
        fly(game, c, 0, t);                                            // finish of lap 2
        s = game.snapshot(t[0]);
        assertEquals(Game.Phase.FINISHED, s.phase);
        assertEquals(2, s.lapTimes.length);
        assertEquals("FINISH", s.toast);
        double total = s.raceTime;
        assertTrue(total > 0 && total <= t[0] - go + 1e-9);
        assertEquals(total, game.snapshot(t[0] + 5).raceTime, 1e-9);   // clock stopped
        assertTrue(game.snapshot(t[0] + 5).resultLeft > 3);
        hover(game, c, 10.5, t);                                       // result shown, then the next countdown
        assertEquals(Game.Phase.COUNTDOWN, game.snapshot(t[0]).phase);
    }

    @Test public void motionPredictsPositionAndTurn() {
        Motion m = new Motion();
        // camera moving +y at 2 m/s and turning about z at 1 rad/s, measured every 1/30 s
        for (int i = 0; i <= 6; i++) {
            double t = i / 30.0;
            double[] Rz = V.rodrigues(new double[]{0, 0, t});                // camera-to-world turn
            double[] R = V.mm(V.tr(V.mm(Rz, V.tr(lookingForward(new double[]{0, 0, 0}).R))), new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1});
            Pose p = new Pose(R, V.mul(V.mv(R, new double[]{0, 2 * t, 0.5}), -1));
            m.measured(p, t);
        }
        Pose q = m.predict(0.2 + 0.1, 0.5);                                  // 0.1 s after the last measurement
        assertEquals(2 * 0.3, q.position()[1], 0.01);            // the speed is smoothed in over a few frames
        double[] turn = V.rotvec(V.mm(V.tr(q.R), V.tr(V.tr(lookingForward(new double[]{0, 0, 0}).R))));
        assertEquals(0.3, turn[2], 0.01);
        assertEquals(2 * 0.7, m.predict(5, 0.5).position()[1], 0.02);       // capped at 0.5 s past
    }

    @Test public void passesCountThroughABriefMarkerGap() {
        Course c = room();
        Game game = new Game(c, 0);
        Gate g = c.gates().get(0);
        double[] mid = g.centre();
        double t = 0;
        for (double o = -0.5; o <= -0.1 + 1e-9; o += 0.1) {                  // flying at 3 m/s toward the start gate
            t += 1 / 30.0;
            game.update(lookingForward(V.add(mid, V.mul(g.n, o))), new int[]{0}, t);
        }
        assertFalse(game.snapshot(t).started);
        for (int k = 0; k < 6; k++) { t += 1 / 30.0; game.update(null, null, t); }   // markers lost: blur in the gate
        Game.Snapshot s = game.snapshot(t);
        assertEquals(Game.Status.HOLDING, s.status);
        assertTrue(s.started);                                              // the predicted path crossed the gate
    }

    @Test public void calibrationJsonScalesToTheDetectionSize() {
        String json = "{\"K\": [[400.0, 0, 360.0], [0, 410.0, 240.0], [0, 0, 1]], \"dist\": [-0.31, 0.12, 0.001, -0.002, -0.02],"
                + " \"size\": [720, 480], \"rms\": 0.41}";
        CameraModel c = CameraModel.fromCalib(json, 720, 480);
        assertEquals(400, c.fx, 1e-9);
        assertEquals(-0.31, c.dist[0], 1e-12);
        CameraModel half = CameraModel.fromCalib(json, 360, 240);
        assertEquals(200, half.fx, 1e-9);
        assertEquals(120, half.cy, 1e-9);
        assertNull(CameraModel.fromCalib(json, 1280, 720));                // another picture shape: not used
        assertNull(CameraModel.fromCalib("{broken", 720, 480));
        double[] p = c.toPixel(new double[]{0.5, 0.3, 1});                  // barrel distortion pulls edge points in
        assertTrue(p[0] < 400 * 0.5 + 360);
    }

    @Test public void crsfFramesDecodeWithResyncAndCrc() {
        final double[] got = new double[4];
        Crsf c = new Crsf((p, r, y, t) -> { got[0] = p; got[1] = r; got[2] = y; got[3] = t; });
        byte[] att = Crsf.encode(0xEA, Crsf.ATTITUDE, new byte[]{(byte) 0x0F, (byte) 0xA0, (byte) 0xF0, (byte) 0x60, 0x00, 0x64});
        byte[] bat = Crsf.encode(0xEA, Crsf.BATTERY, new byte[]{0x00, (byte) 0xA5, 0x00, 0x0C, 0, 0, 0x10, 77});
        byte[] link = Crsf.encode(0xEA, Crsf.LINK_STATS, new byte[]{60, 62, 98, 9, 0, 4, 3, 70, 99, 8});
        byte[] junk = {0x55, 0x12, (byte) 0xEA};          // noise, then a false start
        byte[] all = new byte[junk.length + att.length + bat.length + link.length];
        int o = 0;
        for (byte[] b : new byte[][]{junk, att, bat, link}) { System.arraycopy(b, 0, all, o, b.length); o += b.length; }
        for (int i = 0; i < all.length; i += 5) c.feed(all, i, Math.min(5, all.length - i), 1.5);   // in pieces
        assertEquals(0.4, c.state.pitch, 1e-9);
        assertEquals(-0.4, c.state.roll, 1e-9);
        assertEquals(0.01, c.state.yaw, 1e-9);
        assertEquals(0.4, got[0], 1e-9);
        assertEquals(16.5, c.state.voltage, 1e-9);
        assertEquals(77, c.state.remaining);
        assertEquals(98, c.state.linkQuality);
        assertEquals(-60, c.state.rssiDbm);
        att[att.length - 1] ^= 1;                         // a broken CRC is dropped
        c.feed(att, 0, att.length, 2);
        assertEquals(1, c.badCrc);
    }

    @Test public void attitudeFusionLearnsSignsMountAndYaw() {
        java.util.Random rnd = new java.util.Random(3);
        double tilt = 27, psi = Math.toRadians(40);
        double[] F = {0, 1, 0, 1, 0, 0, 0, 0, -1};
        AttitudeFusion f = new AttitudeFusion();
        for (int i = 0; i < 80; i++) {
            double p = (rnd.nextDouble() - 0.5) * 1.2, r = (rnd.nextDouble() - 0.5) * 1.4, y = rnd.nextDouble() * 6;
            // this firmware: pitch sign flipped
            double[] B = V.mm(AttitudeFusion.rotZ(y), V.mm(AttitudeFusion.rotY(-p), AttitudeFusion.rotX(r)));
            double[] C = V.mm(AttitudeFusion.rotZ(psi + i * 0.002), V.mm(F, V.mm(B, AttitudeFusion.mount(tilt))));   // slow yaw drift
            f.observe(V.tr(C), p, r, y);
        }
        assertTrue(f.ready());
        assertEquals(tilt, f.tiltDeg(), 1.5);
        double p = 0.3, r = -0.5, y = 2.0;
        double[] B = V.mm(AttitudeFusion.rotZ(y), V.mm(AttitudeFusion.rotY(-p), AttitudeFusion.rotX(r)));
        double[] Ctrue = V.mm(AttitudeFusion.rotZ(psi + 80 * 0.002), V.mm(F, V.mm(B, AttitudeFusion.mount(tilt))));
        double[] R = f.cameraR(p, r, y);
        double errDeg = Math.toDegrees(V.norm(V.rotvec(V.mm(R, Ctrue))));
        assertTrue("error " + errDeg, errDeg < 2.5);
    }

    @Test public void attitudeKeepsTheGatesTurningWithoutMarkers() {
        Course c = room();
        Game game = new Game(c, 0);
        double[] F = {0, 1, 0, 1, 0, 0, 0, 0, -1};
        double t = 0;
        java.util.Random rnd = new java.util.Random(5);
        for (int i = 0; i < 60; i++) {                                     // markers and attitude together
            t += 1 / 30.0;
            double p = (rnd.nextDouble() - 0.5), r = (rnd.nextDouble() - 0.5), y = rnd.nextDouble() * 6;
            double[] B = V.mm(AttitudeFusion.rotZ(y), V.mm(AttitudeFusion.rotY(p), AttitudeFusion.rotX(r)));
            double[] C = V.mm(F, V.mm(B, AttitudeFusion.mount(20)));
            double[] R = V.tr(C);
            game.attitude(p, r, y, t);
            game.update(new Pose(R, V.mul(V.mv(R, new double[]{0.7, -1, 0.5}), -1)), new int[]{0}, t + 1e-6);
        }
        assertTrue(game.gyroReady());
        t += 0.1;
        game.update(null, null, t);                                        // markers gone
        double p = 0.2, r = 0.1, y = 1.0;
        game.attitude(p, r, y, t);
        Game.Snapshot s = game.snapshot(t);
        assertTrue(s.gyro);
        double[] B = V.mm(AttitudeFusion.rotZ(y), V.mm(AttitudeFusion.rotY(p), AttitudeFusion.rotX(r)));
        double[] Ctrue = V.mm(F, V.mm(B, AttitudeFusion.mount(20)));
        assertTrue(Math.toDegrees(V.norm(V.rotvec(V.mm(s.pose.R, Ctrue)))) < 3);
    }

    @Test public void recordsRankSaveAndLoad() {
        Records r = new Records();
        int[] saved = {0};
        r.onChange(() -> saved[0]++);
        assertEquals(1, r.addLap(12.5, 1000));
        assertEquals(1, r.addLap(11.0, 2000));
        assertEquals(3, r.addLap(13.0, 3000));
        for (int i = 0; i < 8; i++) r.addLap(20 + i, 4000);
        assertEquals(0, r.addLap(99, 5000));                          // not in the ten
        assertEquals(Records.KEEP, r.laps().size());
        assertEquals(1, r.addRace(3, 40.0, 6000));
        assertEquals(2, r.addRace(3, 41.0, 7000));
        float[] trail = {0, 0, 0, 1, 1, 1, 0, 1, 2, 2, 0, 1, 3, 3, 0, 1, 4, 4, 0, 1, 5, 5, 0, 1, 6, 6, 0, 1, 7, 7, 0, 1};
        assertTrue(r.offerGhost(trail, trail.length, 7));
        assertFalse(r.offerGhost(trail, trail.length, 8));            // slower: the old ghost stays
        Records b = Records.load(r.save() + "garbage line\n");
        assertEquals(11.0, b.bestLap(), 1e-6);
        assertEquals(Records.KEEP, b.laps().size());
        assertEquals(2000, b.laps().get(0).when);
        assertEquals(2, b.races(3).size());
        assertEquals(7, b.ghostTime(), 1e-6);
        assertArrayEquals(new double[]{2.5, 0, 1}, b.ghostAt(2.5));
        assertNull(b.ghostAt(7.5));
        assertTrue(saved[0] > 0);
    }

    @Test public void ghostReplaysTheBestLapAndSoundsFollowTheGame() {
        Course c = room();
        Records rec = new Records();
        Game game = new Game(c, 0, 0, rec);
        double[] t = {0};
        assertNull(game.snapshot(t[0]).ghost);
        fly(game, c, 0, t);
        assertEquals(Game.Music.ON, game.snapshot(t[0]).music);
        for (int i = 1; i < c.gates().size(); i++) fly(game, c, i, t);
        fly(game, c, 0, t);                                            // lap 1 done: it becomes the ghost
        assertFalse(Double.isNaN(rec.ghostTime()));
        assertEquals(1, rec.laps().size());
        Game.Snapshot s = game.snapshot(t[0] + 0.5);
        assertNotNull(s.ghost);
        assertEquals(rec.bestLap(), s.courseRecord, 1e-9);
        List<Game.Sound> snd = game.sounds();
        snd.removeIf(x -> x == Game.Sound.PERFECT || x == Game.Sound.COIN);
        assertEquals(Game.Sound.GO, snd.get(0));
        assertEquals(Game.Sound.GATE, snd.get(1));
        assertEquals(Game.Sound.STAR, snd.get(snd.size() - 1));          // the first lap: its first star
        assertTrue(game.sounds().isEmpty());

        // a race on the same records: 3-2-1 beeps, GO, final lap music, finish on the board
        Game race = new Game(c, 0, 2, rec);
        double[] u = {0};
        hover(race, c, 3.5, u);
        long counts = race.sounds().stream().filter(x -> x == Game.Sound.COUNT).count();
        assertEquals(3, counts);
        hover(race, c, 1, u);
        assertTrue(race.sounds().contains(Game.Sound.GO));
        for (int lap = 0; lap < 2; lap++) {
            fly(race, c, 0, u);
            for (int i = 1; i < c.gates().size(); i++) fly(race, c, i, u);
            if (lap == 0) {
                fly(race, c, 0, u);
                assertEquals(Game.Music.FAST, race.snapshot(u[0]).music);
                assertTrue(race.sounds().contains(Game.Sound.FINAL));
                for (int i = 1; i < c.gates().size(); i++) fly(race, c, i, u);
            }
        }
        fly(race, c, 0, u);
        s = race.snapshot(u[0]);
        assertEquals(Game.Phase.FINISHED, s.phase);
        assertEquals(Game.Music.OFF, s.music);
        assertEquals(1, s.raceRank);
        assertEquals(1, s.raceBoard.length);
        assertTrue(race.sounds().contains(Game.Sound.FINISH));
    }

    @Test public void chiptuneVoicesLineUp() {
        assertEquals(Chiptune.LEAD.trim().split("\\s+").length, Chiptune.BASS.trim().split("\\s+").length);
        assertEquals(60, Chiptune.midi("C4"));
        assertEquals(69, Chiptune.midi("A4"));
        short[] m = Chiptune.music(150);
        assertEquals(128 * Chiptune.ms(0.1), m.length, 128 * 2);       // 8 bars of sixteenths at 150 bpm
        int peak = 0;
        for (short v : m) peak = Math.max(peak, Math.abs(v));
        assertTrue(peak > 3000 && peak < 32001);
        for (Game.Sound snd : Game.Sound.values()) assertTrue(Chiptune.effect(snd).length > 1000);
    }

    /** Marker pose (R columns = marker x, y, z in the world; t = centre) from its world corners. */
    static double[][] markerPose(double[][] c) {
        double[] ctr = MarkerMap.centre(c);
        double[] ux = V.mul(V.sub(c[1], c[0]), 1 / V.norm(V.sub(c[1], c[0])));
        double[] uy = V.mul(V.sub(c[0], c[3]), 1 / V.norm(V.sub(c[0], c[3])));
        double[] uz = {ux[1] * uy[2] - ux[2] * uy[1], ux[2] * uy[0] - ux[0] * uy[2], ux[0] * uy[1] - ux[1] * uy[0]};
        return new double[][]{{ux[0], uy[0], uz[0], ux[1], uy[1], uz[1], ux[2], uy[2], uz[2]}, ctr};
    }

    @Test public void markerMapMeasuresMovedAndExtraMarkers() {
        Course c = room();
        // the markers as really placed: #1 30 cm off and turned 20°, #3 10 cm off, an extra #10 on the wall
        java.util.Map<Integer, double[][]> truth = new java.util.TreeMap<>();
        truth.put(0, Course.corners(new Course.Marker(0, 0.2, new double[]{0, 0, 0}, false, 0), 1));
        truth.put(1, Course.corners(new Course.Marker(1, 0.2, new double[]{1.8, 0.1, 0}, false, 20), 1));
        truth.put(2, Course.corners(new Course.Marker(2, 0.2, new double[]{0, 1.5, 0}, false, 0), 1));
        truth.put(3, Course.corners(new Course.Marker(3, 0.2, new double[]{1.6, 1.55, 0}, false, -5), 1));
        truth.put(10, Course.corners(new Course.Marker(10, 0.2, new double[]{0.8, 2.4, 0.5}, true, 0), 1));
        MarkerMap map = new MarkerMap(c);
        java.util.Random rnd = new java.util.Random(7);
        int[][] views = {{0, 1}, {1, 3}, {3, 2}, {2, 0}, {0, 3}, {2, 10}, {3, 10}};
        for (int[] v : views)
            for (int k = 0; k < 12; k++) {
                // a camera somewhere above: R_wc random yaw, looking down-ish
                double yaw = rnd.nextDouble() * 6.28, tilt = 0.6 + rnd.nextDouble() * 0.5;
                double[] Rcw = V.mm(V.rodrigues(new double[]{Math.PI - tilt, 0, 0}), V.rodrigues(new double[]{0, 0, yaw}));
                double[] cpos = {0.8 + rnd.nextGaussian() * 0.3, 0.8 + rnd.nextGaussian() * 0.3, 1.6};
                double[][] R = new double[v.length][], t = new double[v.length][];
                for (int i = 0; i < v.length; i++) {
                    double[][] mp = markerPose(truth.get(v[i]));
                    double[] noise = V.rodrigues(new double[]{rnd.nextGaussian() * 0.01, rnd.nextGaussian() * 0.01, rnd.nextGaussian() * 0.01});
                    R[i] = V.mm(noise, V.mm(Rcw, mp[0]));
                    t[i] = V.add(V.mv(Rcw, V.sub(mp[1], cpos)), new double[]{rnd.nextGaussian() * 0.004, rnd.nextGaussian() * 0.004, rnd.nextGaussian() * 0.004});
                }
                if (k == 5) R[0] = V.mm(V.rodrigues(new double[]{0.5, 0, 0}), R[0]);   // a flipped pose: dropped
                map.add(v, R, t);
            }
        assertTrue(map.complete());
        MarkerMap.Result r = map.solve();
        assertNotNull(r);
        assertEquals(5, r.corners.size());
        // the measured layout keeps the true distances between markers
        int[] ids = {0, 1, 2, 3, 10};
        for (int i = 0; i < ids.length; i++)
            for (int j = i + 1; j < ids.length; j++) {
                double want = V.norm(V.sub(MarkerMap.centre(truth.get(ids[i])), MarkerMap.centre(truth.get(ids[j]))));
                double got = V.norm(V.sub(MarkerMap.centre(r.corners.get(ids[i])), MarkerMap.centre(r.corners.get(ids[j]))));
                assertEquals("markers " + ids[i] + "-" + ids[j], want, got, 0.02);
            }
        double moved = r.offPlan.get(1);
        for (int id : new int[]{0, 2, 3}) assertTrue(r.offPlan.get(id) < moved);
        assertTrue(MarkerMap.centre(r.corners.get(10))[2] > 0.4);          // the wall marker stands up
        // saved and loaded; the course tracks on the measured corners, the extra marker included
        java.util.Map<Integer, double[][]> back = MarkerMap.load(MarkerMap.save(r.corners));
        assertEquals(r.corners.get(10)[2][1], back.get(10)[2][1], 1e-3);
        c.useMeasured(back);
        assertTrue(c.hasMarker(10));
        assertEquals(5, c.measured());
        c.usePlan();
        assertFalse(c.hasMarker(10));
    }

    @Test public void hornFitsARigidMotion() {
        java.util.List<double[]> a = new java.util.ArrayList<>(), b = new java.util.ArrayList<>();
        double[] R = V.rodrigues(new double[]{0.3, -0.5, 1.1}), t = {0.4, -1, 2};
        double[][] pts = {{0, 0, 0}, {1, 0, 0}, {0, 2, 0}, {0, 0, 3}, {1, 1, 1}};
        for (double[] p : pts) { a.add(p); b.add(V.add(V.mv(R, p), t)); }
        double[][] f = MarkerMap.horn(a, b);
        for (int i = 0; i < 9; i++) assertEquals(R[i], f[0][i], 1e-9);
        assertArrayEquals(t, f[1]);
    }

    @Test public void courseDraftEditsAndWritesTheCourseFormat() {
        CourseDraft d = CourseDraft.blank("my_test", "Test \"loop\"");
        CourseDraft.G g1 = d.addGate("cube", 1.0, 1.8, -1);
        assertEquals(-45, g1.yaw, 1e-9);                       // faces from the start ring toward it (rounded to 15°)
        d.addGate("flag", 0, 2.6, -1);
        d.addGate("hex", -1.0, 1.6, -1);
        d.faceAlongCourse();
        assertTrue(d.problems().isEmpty());
        assertEquals(1, d.freeMarkerId());
        d.addMarker(1.5, 0.5);
        d.gates.get(2).zc = 1.1;
        Course c = d.toCourse();
        assertEquals(4, c.gates().size());
        assertEquals(2, c.markerList().size());
        assertEquals(1.1, c.gates().get(2).zc, 1e-9);
        Track t = new Track(c);
        assertTrue(t.pts.length > 20);
        String j = d.toJson();
        assertTrue(j.contains("\"title\": \"Test \\\"loop\\\"\""));
        assertTrue(j.contains("\"type\": \"flag\", \"pos\": [0.000, 2.600]"));
        assertTrue(j.contains("\"zc\": 1.100"));
        d.addGate("ring", 1.1, 1.8, -1);                        // too close to the cube
        assertEquals(1, d.problems().size());
        assertEquals("my_room_loop_2", CourseDraft.slug("Room loop #2!"));
        assertEquals("my_course", CourseDraft.slug("방 코스"));
        // a course copied with its measured markers: they move, an extra one is added
        java.util.Map<Integer, double[][]> measured = new java.util.TreeMap<>();
        measured.put(1, Course.corners(new Course.Marker(1, 0.2, new double[]{1.7, 0.1, 0}, false, 30), 1));
        measured.put(12, Course.corners(new Course.Marker(12, 0.2, new double[]{0.5, 2.5, 0.6}, true, 0), 1));
        CourseDraft e = CourseDraft.of(room(), measured);
        assertEquals(5, e.markers.size());
        assertEquals(1.7, e.marker(1).x, 1e-9);
        assertEquals(30, e.marker(1).yaw, 1e-6);
        assertTrue(e.marker(12).wall);
        assertEquals(0.6, e.marker(12).z, 1e-9);
        assertEquals(4, e.gates.size());
        assertEquals("square", e.gates.get(0).type);              // old frames become LED squares at their height
        assertEquals(0.45, e.gates.get(0).zc, 1e-9);
    }

    @Test public void lobbyPacketsStandingsAndSharedStart() {
        Course c = room();
        Game ga = new Game(c, 0, 3), gb = new Game(room(), 0, 3);
        ga.holdStart(true);
        gb.holdStart(true);
        Lobby a = new Lobby(100, "Alice", "room", 3), b = new Lobby(200, "보람", "room", 3);
        Lobby other = new Lobby(300, "Carl", "desk", 3);
        double[] t = {0};
        hover(ga, c, 1.5, t);                                   // both hold at the start
        double[] u = {0};
        hover(gb, c, 1.5, u);
        a.fill(ga.snapshot(t[0]), ga.progress(t[0]));
        b.fill(gb.snapshot(u[0]), gb.progress(u[0]));
        assertTrue(a.me.ready);
        assertEquals(0, a.receive(b.state(1), b.state(1).length, 10));
        assertEquals(0, b.receive(a.state(1), a.state(1).length, 10));
        assertEquals(0, a.receive(other.state(1), other.state(1).length, 10));
        assertEquals(2, a.heard(10).size());
        assertEquals(1, a.rivals(10).size());                   // the desk pilot races elsewhere
        assertEquals("보람", a.rivals(10).get(0).name);
        assertTrue(a.holdStart(10));
        assertArrayEquals(new double[]{2, 2}, new double[]{a.readyCount(10)[0], a.readyCount(10)[1]});
        assertNull(b.maybeStart(10, 50_000));                   // only the lowest id starts
        byte[] st = a.maybeStart(10, 50_000);
        assertNotNull(st);
        assertNull(a.maybeStart(10.5, 50_500));                 // once
        long go = b.receive(st, st.length, 10.01);
        assertEquals(50_000 + (long) ((Game.COUNTDOWN_S + Lobby.START_LEAD_S) * 1000), go);
        // a phone holding for others does not count down alone; the shared GO starts it
        Game g = new Game(room(), 0, 3);
        g.holdStart(true);
        double[] w = {0};
        hover(g, c, 3, w);
        assertEquals(Game.Phase.WAITING, g.snapshot(w[0]).phase);
        g.syncStart(w[0] + 4.5, w[0]);
        assertEquals(Game.Phase.COUNTDOWN, g.snapshot(w[0]).phase);
        assertEquals(3, g.snapshot(w[0]).countdown);
        hover(g, c, 4.6, w);
        assertEquals(Game.Phase.RACING, g.snapshot(w[0]).phase);
        assertTrue(g.snapshot(w[0]).raceTime < 0.2);
        fly(g, c, 0, w);
        fly(g, c, 1, w);
        assertEquals(2, g.progress(w[0]).gates);
        // standings: more gates ahead; finished first
        a.me.phase = Game.Phase.RACING.ordinal();
        a.me.progress = 5;
        a.me.progT = 9;
        Lobby.Pilot pb = a.rivals(10).get(0);
        pb.phase = Game.Phase.RACING.ordinal();
        pb.progress = 5;
        pb.progT = 8;
        assertEquals(2, a.place(10));
        a.me.progress = 6;
        assertEquals(1, a.place(10));
        pb.phase = Game.Phase.FINISHED.ordinal();
        pb.total = 30;
        assertEquals(2, a.place(10));
        assertEquals(0, a.place(20));                           // not heard for 10 s: racing alone again
    }

    @Test public void courseShareSurvivesShuffledDroppedAndDamagedPieces() {
        CourseDraft d = CourseDraft.blank("my_big", "큰 방 루프");
        for (int i = 0; i < 80; i++) d.addGate(CourseDraft.TYPES[i % 7], i * 0.5, (i % 5) * 0.6 + 1, -1);
        String json = d.toJson();
        java.util.List<byte[]> pk = CourseShare.packets("my_big", d.title, "Alice", json);
        assertTrue(pk.size() > 3);
        for (byte[] p : pk) assertTrue(p.length < 1100);
        CourseShare.Assembler asm = new CourseShare.Assembler();
        java.util.List<byte[]> order = new java.util.ArrayList<>(pk);
        java.util.Collections.shuffle(order, new java.util.Random(3));
        byte[] bad = order.get(0).clone();
        bad[bad.length - 5] ^= 0x55;                              // one damaged piece in the first round
        assertNull(asm.add(bad, bad.length));
        CourseShare.Offer got = null;
        for (int i = 1; i < order.size(); i++) assertNull(asm.add(order.get(i), order.get(i).length));
        // round two: everything again; the course completes once, checked
        for (byte[] p : pk) { CourseShare.Offer o = asm.add(p, p.length); if (o != null) { assertNull(got); got = o; } }
        assertNotNull(got);
        assertEquals(json, got.json);
        assertEquals("큰 방 루프", got.title);
        assertEquals("Alice", got.from);
        assertEquals("my_big", got.name);
        for (byte[] p : pk) assertNull(asm.add(p, p.length));      // offered once
        assertNull(asm.add(new byte[]{1, 2, 3}, 3));
    }

    @Test public void coinsPerfectCombosAndTimeAttack() {
        Course c = room();
        Records rec = new Records();
        Game g = new Game(c, 0, -1, rec);                        // arcade
        double[] t = {0};
        Game.Snapshot s = g.snapshot(t[0]);
        assertTrue(s.arcade);
        assertTrue(Double.isNaN(s.timeLeft));
        assertTrue(g.coins().length > 5);
        fly(g, c, 0, t);                                           // start: the clock runs
        s = g.snapshot(t[0]);
        assertEquals(Game.ARCADE_START_S, s.timeLeft, 2.0);
        assertEquals(200, s.score);                                // dead centre: perfect (100 + 100) x1
        // fly along some coins
        for (int i = 0; i < 3; i++) {
            t[0] += 0.1;
            g.update(lookingForward(g.coins()[i]), new int[]{0}, t[0]);
        }
        s = g.snapshot(t[0]);
        assertEquals(3, s.coinsLap);
        int before = s.score, combo = s.combo;
        assertTrue(before >= 230);
        fly(g, c, s.passed.length > 1 && s.passed[1] ? 2 : 1, t);   // the next gate within 4.5 s: the combo grows
        s = g.snapshot(t[0]);
        assertEquals(combo + 1, s.combo);
        assertTrue(s.score >= before + 200 * s.combo);
        assertTrue(s.bursts.isEmpty());                            // bursts fade in 0.7 s
        List<Game.Sound> snd = g.sounds();
        assertTrue(snd.contains(Game.Sound.COIN));
        assertTrue(snd.contains(Game.Sound.PERFECT));
        double left = s.timeLeft;
        assertTrue(left > Game.ARCADE_START_S - 3);                 // the gate gave time back
        // time runs out: ticks, then TIME UP and a high score
        int score = s.score;
        for (double e = 0; e < left + 0.5; e += 0.25) { t[0] += 0.25; g.update(lookingForward(new double[]{3, 3, 0.5}), new int[]{0}, t[0]); }
        s = g.snapshot(t[0]);
        assertEquals(Game.Phase.FINISHED, s.phase);
        assertEquals(1, s.arcadeRank);
        assertEquals(score, rec.bestScore());
        assertTrue(g.sounds().contains(Game.Sound.TIMEUP));
        assertEquals(score, Records.load(rec.save()).bestScore());
        t[0] += Game.RESULT_S + 0.1;
        assertEquals(Game.Phase.PRACTICE, g.snapshot(t[0]).phase); // ready for another run
    }

    @Test public void printPlanPutsMarkersOnPagesAndTilesBigOnes() {
        PrintPlan p = new PrintPlan(new int[]{0, 1, 7}, new double[]{0.2, 0.1, 0.5}, 210, 297);
        // 20 cm: a full white cell (26.7 cm) does not fit, half a cell (23.3 cm): 2 x 1 tiles; 10 cm: one page;
        // 50 cm (58.3 cm): 4 cols x 3 rows
        assertEquals(190, p.areaW, 1e-9);
        assertEquals(249, p.areaH, 1e-9);
        int one = 0, zero = 0, seven = 0;
        for (PrintPlan.Page g : p.pages) { if (g.id == 0) zero++; if (g.id == 1) one++; if (g.id == 7) seven++; }
        assertEquals(1, one);
        assertEquals(2, zero);
        assertEquals(12, seven);
        assertFalse(p.pages.get(2).tiled());
        assertEquals(200 * 14 / 12.0, p.pages.get(0).wholeMm, 1e-9);
        assertEquals(100 * 8 / 6.0, p.pages.get(2).wholeMm, 1e-9);           // the 10 cm one keeps a full cell
        PrintPlan small = new PrintPlan(new int[]{3}, new double[]{0.14}, 210, 297);
        assertEquals(1, small.pages.size());                       // 14 cm markers (18.7 cm) fit one A4 page
        boolean[][] c = PrintPlan.cells(new int[]{1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1});
        for (int i = 0; i < 6; i++) { assertTrue(c[0][i]); assertTrue(c[5][i]); assertTrue(c[i][0]); assertTrue(c[i][5]); }
        assertFalse(c[1][1]);                                       // a white bit
        assertTrue(c[1][2]);
    }

    @Test public void vtxPlanKeepsGoodChannelsAndSpreadsTheRest() {
        assertEquals(5658, Vtx.mhz(Vtx.code("R1")));
        assertEquals(5880, Vtx.mhz(Vtx.code("F8")));
        assertEquals("E5", Vtx.name(Vtx.code("e5")));
        assertEquals(0, Vtx.code("X9"));
        assertTrue(Vtx.clash(Vtx.code("R7"), Vtx.code("F8")));                // both 5880
        assertFalse(Vtx.clash(Vtx.code("R1"), Vtx.code("R2")));
        // three pilots: one already on R8 keeps it, the others get R1 and R4 by id; same on every phone (any order)
        int[] p = Vtx.plan(new int[]{30, 10, 20}, new int[]{Vtx.code("R8"), 0, Vtx.code("F3")});
        assertEquals("R8", Vtx.name(p[0]));
        assertEquals("R1", Vtx.name(p[1]));
        assertEquals("R4", Vtx.name(p[2]));
        int[] q = Vtx.plan(new int[]{20, 30, 10}, new int[]{Vtx.code("F3"), Vtx.code("R8"), 0});
        assertEquals("R4", Vtx.name(q[0]));
        assertEquals("R8", Vtx.name(q[1]));
        assertEquals("R1", Vtx.name(q[2]));
        // two pilots both on R1: the lower id keeps it
        int[] r = Vtx.plan(new int[]{5, 9}, new int[]{Vtx.code("R1"), Vtx.code("R1")});
        assertEquals("R1", Vtx.name(r[0]));
        assertEquals("R8", Vtx.name(r[1]));
        assertEquals(6, Vtx.set(6).length);
        assertEquals(8, Vtx.set(12).length);
    }

    @Test public void obstaclesTouchAndCostTime() {
        Obstacle bar = new Obstacle(new Obstacle.Spec("bar", 0, 0, 0, Double.NaN, Double.NaN, Double.NaN));   // 0.9 m at 0.45 m, 70°/s
        assertTrue(bar.touches(new double[]{0.4, 0, 0.45}, 0));           // on the arm at t = 0 (along x)
        assertFalse(bar.touches(new double[]{0.4, 0, 0.75}, 0));          // above it
        assertFalse(bar.touches(new double[]{0.4, 0, 0.45}, 90 / 70.0));  // the arm has turned to y
        assertTrue(bar.touches(new double[]{0, 0.4, 0.45}, 90 / 70.0));
        Obstacle wall = new Obstacle(new Obstacle.Spec("wall", 0, 0, 0, Double.NaN, Double.NaN, Double.NaN));
        double zb0 = wall.wallBottom(0), zb1 = wall.wallBottom(wall.speed / 4);  // a quarter period later: at the top
        assertTrue(zb1 > zb0 + 0.2);
        assertTrue(wall.touches(new double[]{0, 0, zb0 + 0.1}, 0));
        assertFalse(wall.touches(new double[]{0, 0, zb0 + 0.1}, wall.speed / 4));   // it has moved up out of the way
        Obstacle laser = new Obstacle(new Obstacle.Spec("laser", 0, 0, 0, Double.NaN, Double.NaN, Double.NaN));
        assertEquals(2, laser.laser(0.1));
        assertEquals(0, laser.laser(laser.speed * 0.7));
        assertEquals(1, laser.laser(laser.speed * 0.95));
        assertFalse(laser.touches(new double[]{0, -0.2, 0.5}, 0.1));
        assertTrue(laser.touches(new double[]{0, 0.2, 0.5}, 0.2));       // crossed while on
        assertFalse(laser.touches(new double[]{0, -0.2, 0.5}, laser.speed * 0.7));   // back through while off: free

        // in a game: a hit adds 2 s to the lap, ends the combo, says HIT
        Course c = room();
        c.setObstacles(java.util.Arrays.asList(new Obstacle.Spec("wall", 0.75, 1.4, 0, 0.45, 2.0, 1000)));   // slow, wide
        Game g = new Game(c, 0);
        double[] t = {0};
        fly(g, c, 0, t);
        double lapBefore = g.snapshot(t[0]).lapTime;
        Obstacle w = c.obstacles().get(0);
        double zb = w.wallBottom(t[0] + 0.1);
        t[0] += 0.1;
        g.update(lookingForward(new double[]{0.75, 1.35, zb + 0.15}), new int[]{0}, t[0]);
        t[0] += 0.05;
        g.update(lookingForward(new double[]{0.75, 1.4, zb + 0.15}), new int[]{0}, t[0]);
        Game.Snapshot s = g.snapshot(t[0]);
        assertEquals(1, s.hits);
        assertEquals(lapBefore + 0.15 + Game.HIT_PENALTY_S, s.lapTime, 1e-6);
        assertEquals(0, s.combo);
        assertTrue(s.hitAge < 0.1);
        assertTrue(g.sounds().contains(Game.Sound.HIT));
        t[0] += 0.2;                                                 // still inside: no second hit within 1 s
        g.update(lookingForward(new double[]{0.75, 1.41, zb + 0.15}), new int[]{0}, t[0]);
        assertEquals(1, g.snapshot(t[0]).hits);
    }

    @Test public void hoverStillToPlaceGatesAndObstacles() {
        Course c = room();
        c.clearGates();
        Game g = new Game(c, 0);
        g.placing("cube");
        double[] t = {0};
        int v0 = c.version;
        for (int i = 0; i < 25; i++) {                               // 2.5 s hovering at (1, 1, 0.6), facing +y
            t[0] += 0.1;
            g.update(lookingForward(new double[]{1 + (i % 2) * 0.02, 1, 0.6}), new int[]{0}, t[0]);
        }
        assertEquals(1, c.gates().size());
        assertTrue(c.version > v0);
        Gate g0 = c.gates().get(0);
        assertEquals("cube", g0.type);
        assertEquals(1.0, g0.base[0], 0.03);
        assertEquals(0.6, g0.zc, 0.01);                              // at the drone's height
        assertArrayEquals(new double[]{0, 1, 0}, g0.normal());       // facing where the drone faces
        assertTrue(g.sounds().contains(Game.Sound.STAR));
        for (int i = 0; i < 25; i++) {                               // staying put: nothing more (60 cm apart first)
            t[0] += 0.1;
            g.update(lookingForward(new double[]{1, 1, 0.6}), new int[]{0}, t[0]);
        }
        assertEquals(1, c.gates().size());
        // a moving drone drops nothing; a new hover 1 m on drops a laser obstacle
        g.placing("laser");
        for (int i = 0; i < 10; i++) { t[0] += 0.1; g.update(lookingForward(new double[]{1 + i * 0.1, 1.5, 0.5}), new int[]{0}, t[0]); }
        assertEquals(0, c.obstacles().size());
        for (int i = 0; i < 25; i++) { t[0] += 0.1; g.update(lookingForward(new double[]{2, 2, 0.5}), new int[]{0}, t[0]); }
        assertEquals(1, c.obstacles().size());
        assertEquals("laser", c.obstacles().get(0).type);
        Game.Snapshot s = g.snapshot(t[0]);
        assertEquals(2, s.placed);
        assertEquals("laser", s.placing);
        assertTrue(g.undoPlaced());
        assertEquals(0, c.obstacles().size());
        assertTrue(g.undoPlaced());
        assertEquals(0, c.gates().size());
        assertFalse(g.undoPlaced());
        // a double: the camera height is the top square
        g.placing("double");
        for (int i = 0; i < 25; i++) { t[0] += 0.1; g.update(lookingForward(new double[]{3, 3, 0.9}), new int[]{0}, t[0]); }
        assertEquals(0.9, c.gates().get(0).centre()[2], 0.02);
        g.placing(null);
    }

    @Test public void starsAndCampaignUnlocks() {
        Course c = room();
        double[] g = Stars.goals(c);
        assertTrue(g[0] >= 1 && g[1] >= g[0] + 0.5);
        assertEquals(0, Stars.count(c, Double.NaN));
        assertEquals(3, Stars.count(c, g[0]));
        assertEquals(2, Stars.count(c, g[1]));
        assertEquals(1, Stars.count(c, g[1] + 5));
        c.gold = 4; c.silver = 6;                                        // from the course file
        assertEquals(2, Stars.count(c, 5));
        int before = new Track(c).pts.length;
        c.setObstacles(java.util.Arrays.asList(new Obstacle.Spec("bar", 0, 0, 0, Double.NaN, Double.NaN, Double.NaN)));
        assertEquals(before, new Track(c).pts.length);
        assertEquals(10, Stars.CAMPAIGN.length);
        assertEquals(4, Stars.level("room_gauntlet"));
        int[] st = new int[10];
        assertTrue(Stars.open(0, st));
        assertFalse(Stars.open(1, st));
        st[0] = 1;
        assertTrue(Stars.open(1, st));
        assertFalse(Stars.open(2, st));
        assertEquals("★★☆", Stars.text(2));
        // a first lap gives a star: FIRST STAR in the goggles
        Course r = room();
        Records rec = new Records();
        Game game = new Game(r, 0, 0, rec);
        double[] t = {0};
        fly(game, r, 0, t);
        for (int i = 1; i < r.gates().size(); i++) fly(game, r, i, t);
        fly(game, r, 0, t);
        Game.Snapshot s = game.snapshot(t[0]);
        assertTrue(s.stars >= 1);
        assertTrue(s.toast.startsWith("★"));
        assertTrue(game.sounds().contains(Game.Sound.STAR));
    }

    private static int count(boolean[] b) {
        int n = 0;
        for (boolean x : b) if (x) n++;
        return n;
    }

    private static void assertArrayEquals(double[] want, double[] got) {
        assertEquals(want.length, got.length);
        for (int i = 0; i < want.length; i++) assertEquals("index " + i, want[i], got[i], 1e-9);
    }
}
