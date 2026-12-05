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
        Gate g = c.gates().get(0);                                     // centre (0.75, 0.6), z 0.2..0.7, faces +y
        assertFalse(g.checkPass(new double[]{0.75, 0.4, 0.45}));
        assertTrue(g.checkPass(new double[]{0.75, 0.8, 0.45}));
        Gate h = room().gates().get(0);
        assertFalse(h.checkPass(new double[]{0.75, 0.4, 0.1}));        // under the bottom bar
        assertFalse(h.checkPass(new double[]{0.75, 0.8, 0.1}));
        assertEquals(4, g.bars().length);
    }

    @Test public void gameCountsGatesAndLaps() {
        Course c = room();
        Game game = new Game(c, 0);
        double t = 0;
        assertEquals(Game.Status.LOST, game.snapshot(t).status);
        for (int i = 0; i < c.gates().size(); i++) {
            Gate g = c.gates().get(i);
            double[] before = V.sub(V.add(g.c, new double[]{0, 0, g.h / 2}), V.mul(g.n, 0.2));
            double[] after = V.add(V.add(g.c, new double[]{0, 0, g.h / 2}), V.mul(g.n, 0.2));
            for (double[] at : new double[][]{before, before, after}) {
                t += 0.5;                                              // > POSE_HOLD_S: no smoothing between steps
                game.update(lookingForward(at), new int[]{0}, t);
            }
            if (i < c.gates().size() - 1) assertEquals(i + 1, count(game.snapshot(t).passed));
        }
        assertEquals(1, game.laps().size());
        assertEquals(0, count(game.snapshot(t).passed));                // next lap started
        assertTrue(game.snapshot(t).hud.get(2).startsWith("LAST"));
        game.update(null, null, t + 0.1);
        assertEquals(Game.Status.HOLDING, game.snapshot(t + 0.1).status);
        game.update(null, null, t + 1);
        assertEquals(Game.Status.LOST, game.snapshot(t + 1).status);
        assertNull(game.snapshot(t + 1).pose);
        game.restart(t + 2);
        assertTrue(game.laps().isEmpty());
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
