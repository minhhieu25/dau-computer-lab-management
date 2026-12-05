package com.dau.labmanagement.client.model.liveview;

import com.dau.labmanagement.shared.protocol.MessageType;
import com.dau.labmanagement.shared.protocol.ProtocolFrame;
import com.dau.labmanagement.shared.protocol.ProtocolVersion;
import com.dau.labmanagement.shared.protocol.message.RecordingStatusMessage;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ClientLiveViewControllerRecordingTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void showsAndClearsRecordingWarningForMatchingRecordingId() throws Exception {
        ClientLiveViewController controller = new ClientLiveViewController();
        List<Boolean> statusChanges = new ArrayList<>();
        controller.setRecordingStatusConsumer(statusChanges::add);

        controller.handle(frame(MessageType.REC_START, 42), InetAddress.getLoopbackAddress());
        controller.handle(frame(MessageType.REC_STOP, 41), InetAddress.getLoopbackAddress());
        controller.handle(frame(MessageType.REC_STOP, 42), InetAddress.getLoopbackAddress());

        assertEquals(List.of(true, false), statusChanges);
    }

    private static ProtocolFrame frame(MessageType type, long recordingId) {
        return new ProtocolFrame(
                type,
                ProtocolVersion.CURRENT,
                MAPPER.valueToTree(new RecordingStatusMessage(recordingId)));
    }
}
