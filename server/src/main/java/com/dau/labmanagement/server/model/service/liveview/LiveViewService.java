package com.dau.labmanagement.server.model.service.liveview;

import com.dau.labmanagement.server.network.tcp.ClientConnectionRegistry;
import com.dau.labmanagement.shared.protocol.MessageType;
import com.dau.labmanagement.shared.protocol.ProtocolFrame;
import com.dau.labmanagement.shared.protocol.ProtocolVersion;
import com.dau.labmanagement.shared.protocol.VideoQuality;
import com.dau.labmanagement.shared.protocol.liveview.MonitorStartMessage;
import com.dau.labmanagement.shared.protocol.liveview.MonitorStopMessage;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.Socket;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

public final class LiveViewService implements AutoCloseable {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ClientConnectionRegistry connections;
    private final LiveViewFrameAssembler assembler =
            new LiveViewFrameAssembler();

    private final AtomicReference<byte[]> latestFrame =
            new AtomicReference<>();

    private final LiveViewReceiver receiver;

    private String selectedClientId;
    private UUID streamId;
    private Socket selectedSocket;

    public LiveViewService(
            ClientConnectionRegistry connections,
            int port) throws IOException {

        this.connections = connections;

        receiver = new LiveViewReceiver(
                port, assembler, latestFrame::set);

        receiver.start();
    }

    public synchronized void startMonitoring(String clientId)
            throws IOException {
        startMonitoring(clientId, VideoQuality.P480);
    }

    public synchronized void startMonitoring(
            String clientId, VideoQuality quality)
            throws IOException {

        stopMonitoring();

        Objects.requireNonNull(quality, "quality");
        Socket socket = connections.find(clientId)
                .orElseThrow(() ->
                        new IOException("Client is not connected"));

        UUID newStreamId = UUID.randomUUID();

        assembler.select(
                newStreamId,
                socket.getInetAddress(),
                System.nanoTime());

        latestFrame.set(null);

        try {
            ClientConnectionRegistry.send(socket,
                    new ProtocolFrame(
                            MessageType.MON_START,
                            ProtocolVersion.CURRENT,
                            MAPPER.valueToTree(
                                    new MonitorStartMessage(
                                            newStreamId,
                                            receiver.localPort(),
                                            quality))));

            selectedClientId = clientId;
            selectedSocket = socket;
            streamId = newStreamId;

        } catch (IOException exception) {
            assembler.stop();
            latestFrame.set(null);
            throw exception;
        }
    }

    public synchronized void stopMonitoring() {
        Socket socket = selectedSocket;
        UUID previousStream = streamId;

        selectedClientId = null;
        selectedSocket = null;
        streamId = null;

        assembler.stop();
        latestFrame.set(null);

        if (socket != null
                && !socket.isClosed()
                && previousStream != null) {

            try {
                ClientConnectionRegistry.send(socket,
                        new ProtocolFrame(
                                MessageType.MON_STOP,
                                ProtocolVersion.CURRENT,
                                MAPPER.valueToTree(
                                        new MonitorStopMessage(
                                                previousStream))));
            } catch (IOException exception) {
                try {
                    socket.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    public synchronized String selectedClientId() {
        if (selectedSocket != null && selectedSocket.isClosed()) {
            stopMonitoring();
        }

        return selectedClientId;
    }

    public synchronized byte[] latestFrame() {
        if (selectedClientId() == null) {
            return null;
        }

        byte[] frame = latestFrame.get();
        return frame == null ? null : frame.clone();
    }

    public synchronized LiveViewMetrics metrics() {
        if (selectedClientId() == null) {
            return new LiveViewMetrics(0, 0, 0, 0, 0, 0, 0);
        }

        return assembler.metrics(System.nanoTime());
    }

    @Override
    public synchronized void close() {
        stopMonitoring();
        receiver.close();
    }
}