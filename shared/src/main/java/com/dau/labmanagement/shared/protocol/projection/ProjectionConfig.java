package com.dau.labmanagement.shared.protocol.projection;

import com.dau.labmanagement.shared.protocol.PortConstants;
import com.dau.labmanagement.shared.protocol.ProtocolLimits;

/** Shared projection stream configuration. */
public final class ProjectionConfig {

    public static final String GROUP = "239.255.50.20";
    public static final int PORT = PortConstants.UDP_MULTICAST;
    public static final int TTL = 1;

    public static final int WIDTH = 854;
    public static final int HEIGHT = 480;
    public static final int FPS = 5;

    public static final int MAX_DATAGRAM =
            ProtocolLimits.MAX_UDP_DATAGRAM_LENGTH;

    public static final int HEADER_SIZE = 33;
    public static final int MAX_PAYLOAD = MAX_DATAGRAM - HEADER_SIZE;
    public static final int MAX_PACKETS = 512;
    public static final int MAX_PENDING_FRAMES = 8;

    public static final long FRAME_TIMEOUT_MS = 200;
    public static final long REPORT_INTERVAL_MS = 5000;

    private ProjectionConfig() {
    }
}
