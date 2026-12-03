package com.dau.labmanagement.shared.protocol.liveview;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

public final class MjpegPacketizer {

    private MjpegPacketizer() {
    }

    public static List<LiveViewPacket> packetize(
            UUID streamId, long frameId, byte[] jpeg) {

        if (jpeg == null || jpeg.length == 0) {
            throw new IllegalArgumentException("Empty JPEG frame");
        }

        int max = LiveViewPacketCodec.MAX_PAYLOAD;

        if (jpeg.length > 512 * max) {
            throw new IllegalArgumentException("JPEG frame too large");
        }

        int count = (jpeg.length + max - 1) / max;
        List<LiveViewPacket> packets = new ArrayList<>(count);

        for (int index = 0; index < count; index++) {
            int from = index * max;
            int to = Math.min(from + max, jpeg.length);

            packets.add(new LiveViewPacket(
                    streamId,
                    frameId,
                    index,
                    count,
                    Arrays.copyOfRange(jpeg, from, to)));
        }

        return List.copyOf(packets);
    }
}