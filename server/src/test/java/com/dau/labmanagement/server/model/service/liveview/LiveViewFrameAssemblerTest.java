package com.dau.labmanagement.server.model.service.liveview;

import com.dau.labmanagement.shared.protocol.liveview.LiveViewPacket;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LiveViewFrameAssemblerTest {

    private LiveViewFrameAssembler assembler;
    private UUID stream;
    private InetAddress source;

    @BeforeEach
    void setup() throws Exception {
        assembler = new LiveViewFrameAssembler();
        stream = UUID.randomUUID();
        source = InetAddress.getByName("127.0.0.1");
        assembler.select(stream, source, 0);
    }

    private LiveViewPacket packet(
            long frame, int index, int count, byte value) {

        return new LiveViewPacket(
                stream, frame, index, count, new byte[]{value});
    }

    @Test
    void assemblesOutOfOrderPackets() {
        assertTrue(assembler.accept(
                source, packet(1, 1, 2, (byte) 2), 0).isEmpty());

        byte[] result = assembler.accept(
                source, packet(1, 0, 2, (byte) 1), 1)
                .orElseThrow();

        assertArrayEquals(new byte[]{1, 2}, result);
    }

    @Test
    void ignoresDuplicatePackets() {
        var first = packet(1, 0, 2, (byte) 1);

        assembler.accept(source, first, 0);
        assembler.accept(source, first, 1);

        assertEquals(1,
                assembler.metrics(2).receivedPackets());
    }

    @Test
    void dropsIncompleteFrameAfterTimeout() {
        assembler.accept(
                source, packet(1, 0, 2, (byte) 1), 0);

        var metrics = assembler.metrics(201_000_000);

        assertEquals(1, metrics.droppedFrames());
        assertEquals(1, metrics.lostPackets());
        assertEquals(50.0, metrics.packetLossPercent(), 0.001);
    }

    @Test
    void rejectsLatePacket() {
        assembler.accept(
                source, packet(1, 0, 2, (byte) 1), 0);

        assembler.expire(201_000_000);

        assertTrue(assembler.accept(
                source, packet(1, 1, 2, (byte) 2),
                202_000_000).isEmpty());
    }

    @Test
    void rejectsWrongSourceAddress() throws Exception {
        InetAddress wrong = InetAddress.getByName("127.0.0.2");

        assertTrue(assembler.accept(
                wrong, packet(1, 0, 1, (byte) 1), 0).isEmpty());

        assertEquals(0,
                assembler.metrics(1).receivedPackets());
    }

    @Test
    void rejectsWrongStream() {
        var wrong = new LiveViewPacket(
                UUID.randomUUID(), 1, 0, 1, new byte[]{1});

        assertTrue(assembler.accept(source, wrong, 0).isEmpty());
    }

    @Test
    void stopsReceivingAfterStop() {
        assembler.stop();

        assertTrue(assembler.accept(
                source, packet(1, 0, 1, (byte) 1), 0).isEmpty());
    }

    @Test
    void calculatesFps() {
        for (int i = 0; i < 5; i++) {
            assembler.accept(
                    source,
                    packet(i, 0, 1, (byte) 1),
                    i * 200_000_000L);
        }

        assertEquals(5.0,
                assembler.metrics(1_000_000_000L).fps(), 0.001);
    }

    @Test
    void calculatesBandwidth() {
        assembler.accept(
                source, packet(1, 0, 1, (byte) 1), 0);

        assertEquals(
                34 * 8.0 / 1_000_000.0,
                assembler.metrics(1_000_000_000L).bandwidthMbps(),
                0.00000001);
    }

    @Test
    void switchingStreamClearsOldFrames() {
        assembler.accept(
                source, packet(1, 0, 2, (byte) 1), 0);

        assembler.select(UUID.randomUUID(), source, 10);

        assertTrue(assembler.accept(
                source, packet(1, 1, 2, (byte) 2), 20).isEmpty());

        assertEquals(0,
                assembler.metrics(30).receivedPackets());
    }
}