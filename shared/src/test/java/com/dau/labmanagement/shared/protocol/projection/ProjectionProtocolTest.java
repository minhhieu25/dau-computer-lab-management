package com.dau.labmanagement.shared.protocol.projection;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ProjectionProtocolTest {

    private final UUID sessionId = UUID.randomUUID();

    @Test
    void usesConfiguredMulticastEndpoint() {
        var start = ProjectionStartMessage.create(sessionId);

        assertEquals("239.255.50.20", start.multicastGroup());
        assertEquals(50020, start.port());
    }

    @Test
    void rejectsUnsupportedEndpoint() {
        assertThrows(IllegalArgumentException.class, () ->
                new ProjectionStartMessage(
                        sessionId, "127.0.0.1",
                        50020, 854, 480, 5));
    }

    @Test
    void encodesAndDecodesPacket() {
        var original = new ProjectionPacket(
                sessionId, 10, 0, 1, new byte[]{1, 2, 3});

        var decoded = ProjectionPacketCodec.decode(
                ProjectionPacketCodec.encode(original));

        assertEquals(sessionId, decoded.sessionId());
        assertEquals(10, decoded.frameId());
        assertArrayEquals(original.payload(), decoded.payload());
    }

    @Test
    void keepsDatagramsWithinLimit() {
        var packets = ProjectionPacketizer.split(
                sessionId, 1, new byte[20000]);

        for (var packet : packets) {
            assertTrue(
                    ProjectionPacketCodec.encode(packet).length
                            <= 1200);
        }
    }

    @Test
    void rejectsInvalidHeader() {
        byte[] data = new byte[40];

        assertThrows(IllegalArgumentException.class,
                () -> ProjectionPacketCodec.decode(data));
    }

    @Test
    void rejectsOversizedDatagram() {
        assertThrows(IllegalArgumentException.class,
                () -> ProjectionPacketCodec.decode(new byte[1201]));
    }

    @Test
    void rejectsInvalidPacketIndex() {
        assertThrows(IllegalArgumentException.class, () ->
                new ProjectionPacket(
                        sessionId, 1, 2, 2, new byte[]{1}));
    }

    @Test
    void rejectsEmptyFrame() {
        assertThrows(IllegalArgumentException.class, () ->
                ProjectionPacketizer.split(
                        sessionId, 1, new byte[0]));
    }

    @Test
    void protectsPacketPayload() {
        byte[] data = {1, 2, 3};

        var packet = new ProjectionPacket(
                sessionId, 1, 0, 1, data);

        data[0] = 99;
        packet.payload()[1] = 99;

        assertArrayEquals(
                new byte[]{1, 2, 3}, packet.payload());
    }

    @Test
    void reassemblesOutOfOrderPackets() {
        byte[] image = new byte[10000];
        new Random(42).nextBytes(image);

        List<ProjectionPacket> packets =
                ProjectionPacketizer.split(sessionId, 1, image);

        var assembler = new ProjectionFrameAssembler(sessionId);

        byte[] result = null;

        for (int i = packets.size() - 1; i >= 0; i--) {
            var completed = assembler.accept(packets.get(i), 0);

            if (completed.isPresent()) {
                result = completed.get();
            }
        }

        assertArrayEquals(image, result);
        assertEquals(1, assembler.statistics().completedFrames());
    }

    @Test
    void ignoresDuplicatePackets() {
        var packets = ProjectionPacketizer.split(
                sessionId, 1, new byte[2000]);

        var assembler = new ProjectionFrameAssembler(sessionId);

        assembler.accept(packets.getFirst(), 0);
        assembler.accept(packets.getFirst(), 1);

        assertEquals(1, assembler.statistics().receivedPackets());
    }

    @Test
    void dropsIncompleteFrameAfterTimeout() {
        var packets = ProjectionPacketizer.split(
                sessionId, 1, new byte[2000]);

        var assembler = new ProjectionFrameAssembler(sessionId);

        assembler.accept(packets.getFirst(), 0);
        assembler.expire(201);

        var stats = assembler.statistics();

        assertEquals(1, stats.droppedFrames());
        assertEquals(1, stats.lostPackets());
        assertEquals(50.0, stats.lossPercent(), 0.001);
    }

    @Test
    void ignoresLatePackets() {
        var packets = ProjectionPacketizer.split(
                sessionId, 1, new byte[2000]);

        var assembler = new ProjectionFrameAssembler(sessionId);

        assembler.accept(packets.getFirst(), 0);
        assembler.expire(201);

        assertTrue(
                assembler.accept(packets.getLast(), 202).isEmpty());

        assertEquals(0, assembler.statistics().completedFrames());
    }

    @Test
    void ignoresOtherSessions() {
        var packet = new ProjectionPacket(
                UUID.randomUUID(), 1, 0, 1, new byte[]{1});

        var assembler = new ProjectionFrameAssembler(sessionId);

        assertTrue(assembler.accept(packet, 0).isEmpty());
        assertEquals(0, assembler.statistics().receivedPackets());
    }

    @Test
    void doesNotDisplayOldFrameAfterNewFrame() {
        var assembler = new ProjectionFrameAssembler(sessionId);

        var newer = new ProjectionPacket(
                sessionId, 2, 0, 1, new byte[]{2});

        var older = new ProjectionPacket(
                sessionId, 1, 0, 1, new byte[]{1});

        assertTrue(assembler.accept(newer, 0).isPresent());
        assertTrue(assembler.accept(older, 1).isEmpty());
    }

    @Test
    void boundsPendingFrames() {
        var assembler = new ProjectionFrameAssembler(sessionId);

        for (int i = 0; i < 9; i++) {
            assembler.accept(new ProjectionPacket(
                    sessionId, i, 0, 2, new byte[]{1}), 0);
        }

        assertEquals(1, assembler.statistics().droppedFrames());
    }

    @Test
    void calculatesLossReportPercentage() {
        var report = new ProjectionLossReport(
                sessionId, 90, 10, 20, 2, 5.0, 0.5);

        assertEquals(10.0, report.lossPercent(), 0.001);
    }

    @Test
    void rejectsInvalidLossReport() {
        assertThrows(IllegalArgumentException.class, () ->
                new ProjectionLossReport(
                        sessionId, -1, 0, 0, 0, 0, 0));
    }
}
