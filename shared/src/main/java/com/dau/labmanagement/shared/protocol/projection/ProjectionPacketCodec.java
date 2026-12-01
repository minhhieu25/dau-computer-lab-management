package com.dau.labmanagement.shared.protocol.projection;

import java.nio.ByteBuffer;
import java.util.UUID;

/** Binary codec for projection video datagrams. */
public final class ProjectionPacketCodec {

    private static final int MAGIC = 0x50524F4A;
    private static final byte VERSION = 1;

    private ProjectionPacketCodec() {
    }

    public static byte[] encode(ProjectionPacket packet) {
        byte[] payload = packet.payload();

        return ByteBuffer.allocate(
                        ProjectionConfig.HEADER_SIZE + payload.length)
                .putInt(MAGIC)
                .put(VERSION)
                .putLong(packet.sessionId().getMostSignificantBits())
                .putLong(packet.sessionId().getLeastSignificantBits())
                .putLong(packet.frameId())
                .putShort((short) packet.packetIndex())
                .putShort((short) packet.packetCount())
                .put(payload)
                .array();
    }

    public static ProjectionPacket decode(byte[] data) {
        if (data == null
                || data.length <= ProjectionConfig.HEADER_SIZE
                || data.length > ProjectionConfig.MAX_DATAGRAM) {
            throw new IllegalArgumentException(
                    "Invalid datagram length");
        }

        ByteBuffer buffer = ByteBuffer.wrap(data);

        if (buffer.getInt() != MAGIC
                || buffer.get() != VERSION) {
            throw new IllegalArgumentException(
                    "Invalid projection header");
        }

        UUID sessionId = new UUID(
                buffer.getLong(), buffer.getLong());

        long frameId = buffer.getLong();
        int index = Short.toUnsignedInt(buffer.getShort());
        int count = Short.toUnsignedInt(buffer.getShort());

        byte[] payload = new byte[buffer.remaining()];
        buffer.get(payload);

        return new ProjectionPacket(
                sessionId, frameId, index, count, payload);
    }
}
