package com.dau.labmanagement.shared.protocol.liveview;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LiveViewPacketCodecTest {

    @Test
    void packetRoundTrip() {
        UUID stream = UUID.randomUUID();
        byte[] payload = {1, 2, 3};

        LiveViewPacket packet =
                new LiveViewPacket(stream, 10, 0, 1, payload);

        byte[] encoded = LiveViewPacketCodec.encode(packet);
        LiveViewPacket decoded =
                LiveViewPacketCodec.decode(encoded, encoded.length);

        assertEquals(stream, decoded.streamId());
        assertEquals(10, decoded.frameId());
        assertEquals(0, decoded.packetIndex());
        assertEquals(1, decoded.packetCount());
        assertArrayEquals(payload, decoded.payload());
    }

    @Test
    void rejectsOversizedDatagram() {
        byte[] invalid = new byte[1201];

        assertThrows(IllegalArgumentException.class,
                () -> LiveViewPacketCodec.decode(
                        invalid, invalid.length));
    }

    @Test
    void rejectsInvalidHeader() {
        byte[] invalid = new byte[40];

        assertThrows(IllegalArgumentException.class,
                () -> LiveViewPacketCodec.decode(
                        invalid, invalid.length));
    }

    @Test
    void rejectsInvalidPacketIndex() {
        assertThrows(IllegalArgumentException.class,
                () -> new LiveViewPacket(
                        UUID.randomUUID(), 1, 2, 2, new byte[]{1}));
    }

    @Test
    void packetizerPreservesFrameBytes() {
        byte[] frame = new byte[25000];
        Arrays.fill(frame, (byte) 42);

        var packets = MjpegPacketizer.packetize(
                UUID.randomUUID(), 1, frame);

        ByteArrayOutputStream output = new ByteArrayOutputStream();

        for (LiveViewPacket packet : packets) {
            assertTrue(
                    LiveViewPacketCodec.encode(packet).length <= 1200);

            output.writeBytes(packet.payload());
        }

        assertArrayEquals(frame, output.toByteArray());
    }

    @Test
    void rejectsEmptyFrame() {
        assertThrows(IllegalArgumentException.class,
                () -> MjpegPacketizer.packetize(
                        UUID.randomUUID(), 1, new byte[0]));
    }
}