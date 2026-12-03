package com.dau.labmanagement.shared.protocol.liveview;

import java.nio.ByteBuffer;
import java.util.UUID;

public final class LiveViewPacketCodec {

    public static final int MAX_DATAGRAM = 1200;
    public static final int HEADER_SIZE = 33;
    public static final int MAX_PAYLOAD = MAX_DATAGRAM - HEADER_SIZE;

    private static final int MAGIC = 0x4C563031;
    private static final byte VERSION = 1;

    private LiveViewPacketCodec() {
    }

    public static byte[] encode(LiveViewPacket packet) {
        byte[] payload = packet.payload();

        return ByteBuffer.allocate(HEADER_SIZE + payload.length)
                .putInt(MAGIC)
                .put(VERSION)
                .putLong(packet.streamId().getMostSignificantBits())
                .putLong(packet.streamId().getLeastSignificantBits())
                .putLong(packet.frameId())
                .putShort((short) packet.packetIndex())
                .putShort((short) packet.packetCount())
                .put(payload)
                .array();
    }

    public static LiveViewPacket decode(byte[] data, int length) {
        if (data == null
                || length <= HEADER_SIZE
                || length > MAX_DATAGRAM
                || length > data.length) {
            throw new IllegalArgumentException("Invalid datagram length");
        }

        ByteBuffer buffer = ByteBuffer.wrap(data, 0, length);

        if (buffer.getInt() != MAGIC || buffer.get() != VERSION) {
            throw new IllegalArgumentException("Invalid live-view header");
        }

        UUID streamId = new UUID(buffer.getLong(), buffer.getLong());
        long frameId = buffer.getLong();
        int packetIndex = Short.toUnsignedInt(buffer.getShort());
        int packetCount = Short.toUnsignedInt(buffer.getShort());

        byte[] payload = new byte[buffer.remaining()];
        buffer.get(payload);

        return new LiveViewPacket(
                streamId, frameId, packetIndex, packetCount, payload);
    }
}