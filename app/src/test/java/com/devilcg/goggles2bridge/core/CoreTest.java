// SPDX-License-Identifier: GPL-3.0-or-later
// Byte-for-byte checks against goggles-bridge (Python, commit b307f4d): the expected values below were printed
// by its control.py / pc_video.py / duml.py for the same inputs.
package com.devilcg.goggles2bridge.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.security.MessageDigest;
import java.util.List;
import org.junit.Test;

public class CoreTest {

    @Test public void annexBSplitsSpsAndPps() {
        byte[] cfg = {0, 0, 0, 1, 0x67, 1, 2, 3, 0, 0, 1, 0x68, 9, 8};
        byte[][] n = AnnexB.split(cfg);
        assertEquals(2, n.length);
        assertArrayEquals(new byte[]{0, 0, 0, 1, 0x67, 1, 2, 3}, n[0]);
        assertArrayEquals(new byte[]{0, 0, 0, 1, 0x68, 9, 8}, n[1]);
    }

    @Test public void controlRequestsMatchGogglesBridge() {
        assertEquals("551304032a1c0000400000000020000000b5b2", Duml.toHex(Duml.heartbeat(0).serialize()));
        assertEquals("550e04662a3c01004000ff002b4b", Duml.toHex(Duml.deviceInfo(1).serialize()));
        assertEquals("551104922a1c3412400b1a0101000039e3", Duml.toHex(Duml.simMode(0x1234).serialize()));
    }

    @Test public void checksumsMatchGogglesBridge() {
        byte[] d = new byte[300];
        for (int i = 0; i < d.length; i++) d[i] = (byte) (i * 7 + 3);
        assertEquals(58310, Duml.crc16(d, 0, d.length));
        assertEquals(30, Duml.crc8(d, 0, d.length));
    }

    @Test public void videoPacketsMatchGogglesBridge() throws Exception {
        byte[] frame = new byte[2500];
        frame[3] = 1;
        frame[4] = 0x65;
        for (int i = 0; i < 2495; i++) frame[5 + i] = (byte) (i * 13 + 1);
        int[] seq = {100};
        Duml.VideoPacketizer p = new Duml.VideoPacketizer(7);
        byte[] wire = p.packetize(frame, () -> seq[0]++, 1764900000123L);
        assertEquals(2635, wire.length);
        assertEquals(103, seq[0]);
        assertEquals("55ff07d92a3c6400000b5300010000070000007bd13cecffffffff20000000d203000001000000000000000000000165010e1b2835424f5c69768390",
                Duml.toHex(java.util.Arrays.copyOf(wire, 60)));
        byte[] sha = MessageDigest.getInstance("SHA-256").digest(wire);
        assertEquals("8be8fa33f990958484545628fadef5635bc5eb16286e39471650872463c8b2e1", Duml.toHex(sha));
        // the next frame's chunk ids go on from 10
        byte[] next = p.packetize(new byte[]{0, 0, 1, 0x41, 1}, () -> 0, 0);
        assertEquals(10, next[11 + 4] & 0xFF);
    }

    @Test public void streamReassemblesAcrossReadsAndSkipsNoise() {
        byte[] reply = Duml.hex("553104531c2a01008000ff00453354205a563930302041432044656320323420323032347c31323a33343a30340000e2d0");
        byte[] noisy = new byte[reply.length + 3];
        noisy[0] = 0x55;
        noisy[1] = 0x12;
        noisy[2] = 0x7f;
        System.arraycopy(reply, 0, noisy, 3, reply.length);
        Duml.Stream s = new Duml.Stream();
        assertTrue(s.feed(java.util.Arrays.copyOf(noisy, 20), 20).isEmpty());
        byte[] rest = java.util.Arrays.copyOfRange(noisy, 20, noisy.length);
        List<Duml.Packet> got = s.feed(rest, rest.length);
        assertEquals(1, got.size());
        assertEquals(Duml.DEVICE_INFO, got.get(0).command);
        assertTrue(got.get(0).isResponse);
        assertEquals(3, s.discarded);
    }

    private static Duml.Packet answer(Duml.Packet req, byte[] payload) {
        return new Duml.Packet(req.command, req.receiverType, req.receiverId, req.senderType, req.senderId,
                true, 0, req.sequence, payload);
    }

    @Test public void handshakeReachesReadyWithGoggles2() {
        ControlSession s = new ControlSession(0);
        List<Duml.Packet> out = s.poll(0);
        assertEquals(1, out.size());
        assertEquals(Duml.HEARTBEAT, out.get(0).command);
        List<Duml.Packet> next = s.receive(answer(out.get(0), new byte[]{0}), 0.01);
        assertEquals(Duml.DEVICE_INFO, next.get(0).command);
        next = s.receive(answer(next.get(0), ("\0E3T ZV900 AC Dec 24 2024|12:34:04\0\0").getBytes()), 0.02);
        assertEquals("DJI Goggles 2", s.model());
        assertEquals("E3T ZV900 AC Dec 24 2024|12:34:04", s.identity());
        assertEquals(Duml.SIM_MODE, next.get(0).command);
        s.receive(answer(next.get(0), new byte[]{0}), 0.03);
        assertEquals(ControlSession.State.READY, s.state());
    }

    @Test public void rejectedSimulatorModeFailsWithoutRetry() {
        ControlSession s = new ControlSession(0);
        Duml.Packet hb = s.poll(0).get(0);
        Duml.Packet di = s.receive(answer(hb, new byte[]{0}), 0).get(0);
        Duml.Packet sm = s.receive(answer(di, "\0E3T ZV900 AC".getBytes()), 0).get(0);
        try {
            s.receive(answer(sm, new byte[]{(byte) 0xd6}), 0);
            fail("d6 must fail the session");
        } catch (ControlSession.SessionError e) {
            assertTrue(e.getMessage().contains("0b/1a") && e.getMessage().contains("d6"));
            assertFalse(e.retry);
        }
    }

    @Test public void goggles3IsRefusedAndSilentSimulatorModeSaysOpenVirtualFlight() {
        ControlSession s = new ControlSession(0);
        Duml.Packet hb = s.poll(0).get(0);
        Duml.Packet di = s.receive(answer(hb, new byte[]{0}), 0).get(0);
        try {
            s.receive(answer(di, "\0E3T ZV902 AC".getBytes()), 0);
            fail("Goggles 3 must be refused");
        } catch (ControlSession.SessionError e) {
            assertTrue(e.getMessage().contains("Unsupported"));
        }
        ControlSession t = new ControlSession(0);
        hb = t.poll(0).get(0);
        di = t.receive(answer(hb, new byte[]{0}), 0).get(0);
        t.receive(answer(di, "\0E3T ZV900".getBytes()), 0);
        try {
            for (double now = 0.1; now < 3.9; now += 0.1) {
                for (Duml.Packet p : t.poll(now))
                    if (p.command == Duml.HEARTBEAT) t.receive(answer(p, new byte[]{0}), now);
            }
            fail("unanswered simulator mode must fail");
        } catch (ControlSession.SessionError e) {
            assertTrue(e.getMessage().contains("Virtual Flight"));
            assertTrue(e.retry);
        }
    }

    @Test public void frameGuardDropsResyncsAndStops() {
        FrameGuard g = new FrameGuard();
        byte[] idrSmall = au(5, 30_000), pSmall = au(1, 5_000), idrBig = au(5, 60_000);
        assertEquals(FrameGuard.Verdict.SEND, g.check(idrSmall, 0));
        assertEquals(FrameGuard.Verdict.DROP_OVERSIZE, g.check(idrBig, 1));
        assertEquals(FrameGuard.Verdict.DROP_WAITING_FOR_KEYFRAME, g.check(pSmall, 1.1));
        assertEquals(FrameGuard.Verdict.SEND, g.check(idrSmall, 1.2));
        assertEquals(FrameGuard.Verdict.SEND, g.check(pSmall, 1.3));
        assertEquals(FrameGuard.Verdict.DROP_OVERSIZE, g.check(idrBig, 5));
        try {
            g.check(idrBig, 9);
            fail("third drop within 10 s must stop");
        } catch (FrameGuard.TooManyDrops e) {
            assertTrue(e.getMessage().contains("3 frames"));
        }
        FrameGuard far = new FrameGuard();
        for (double t : new double[]{0, 11, 22, 33}) assertEquals(FrameGuard.Verdict.DROP_OVERSIZE, far.check(idrBig, t));
        assertEquals(56_000, FrameGuard.MAX_FRAME_BYTES);
        assertEquals(FrameGuard.Verdict.SEND, new FrameGuard().check(au(5, 56_000), 0));
        // while waiting for a keyframe, a big P-frame is skipped, not counted as a drop (Fold4 run: two drops 0.1 s apart)
        FrameGuard w = new FrameGuard();
        assertEquals(FrameGuard.Verdict.DROP_OVERSIZE, w.check(idrBig, 0));
        assertEquals(FrameGuard.Verdict.DROP_WAITING_FOR_KEYFRAME, w.check(au(1, 60_000), 0.1));
        assertEquals(FrameGuard.Verdict.DROP_WAITING_FOR_KEYFRAME, w.check(au(1, 60_000), 0.2));
        assertEquals(FrameGuard.Verdict.SEND, w.check(idrSmall, 1));
        assertEquals(1, w.dropped);
    }

    @Test public void configIsPutInFrontOfKeyframesOnly() {
        byte[] cfg = {0, 0, 0, 1, 0x67, 1, 0, 0, 0, 1, 0x68, 2};
        byte[] idr = au(5, 20);
        byte[] out = AnnexB.withConfig(idr, cfg);
        assertEquals(cfg.length + idr.length, out.length);
        assertTrue(AnnexB.has(out, AnnexB.NAL_SPS) && AnnexB.isIdr(out));
        assertArrayEquals(out, AnnexB.withConfig(out, cfg));
        byte[] p = au(1, 20);
        assertArrayEquals(p, AnnexB.withConfig(p, cfg));
    }

    private static byte[] au(int nalType, int size) {
        byte[] b = new byte[size];
        b[3] = 1;
        b[4] = (byte) (0x60 | nalType);
        return b;
    }
}
