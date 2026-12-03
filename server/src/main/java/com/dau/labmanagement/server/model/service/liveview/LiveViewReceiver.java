package com.dau.labmanagement.server.model.service.liveview;

import com.dau.labmanagement.shared.protocol.liveview.LiveViewPacket;
import com.dau.labmanagement.shared.protocol.liveview.LiveViewPacketCodec;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class LiveViewReceiver implements AutoCloseable {

    private static final Logger LOG =
            LoggerFactory.getLogger(LiveViewReceiver.class);

    private final DatagramSocket socket;
    private final LiveViewFrameAssembler assembler;
    private final Consumer<byte[]> frameConsumer;
    private final AtomicBoolean running = new AtomicBoolean();

    private Thread worker;

    public LiveViewReceiver(
            int port,
            LiveViewFrameAssembler assembler,
            Consumer<byte[]> frameConsumer) throws IOException {

        this.assembler = Objects.requireNonNull(assembler);
        this.frameConsumer = Objects.requireNonNull(frameConsumer);

        socket = new DatagramSocket(null);

        try {
            socket.bind(new InetSocketAddress(port));
            socket.setSoTimeout(50);
            socket.setReceiveBufferSize(1024 * 1024);
        } catch (IOException exception) {
            socket.close();
            throw exception;
        }
    }

    public int localPort() {
        return socket.getLocalPort();
    }

    public synchronized void start() {
        if (socket.isClosed()) {
            throw new IllegalStateException("Receiver is closed");
        }

        if (!running.compareAndSet(false, true)) {
            return;
        }

        worker = Thread.ofVirtual()
                .name("live-view-receiver")
                .start(this::receiveLoop);
    }

    private void receiveLoop() {
        byte[] buffer = new byte[
                LiveViewPacketCodec.MAX_DATAGRAM + 1];

        try {
            while (running.get()) {
                DatagramPacket datagram =
                        new DatagramPacket(buffer, buffer.length);

                try {
                    socket.receive(datagram);

                    LiveViewPacket packet =
                            LiveViewPacketCodec.decode(
                                    buffer, datagram.getLength());

                    assembler.accept(
                            datagram.getAddress(),
                            packet,
                            System.nanoTime())
                            .ifPresent(frameConsumer);

                } catch (SocketTimeoutException timeout) {
                    assembler.expire(System.nanoTime());

                } catch (IllegalArgumentException invalid) {
                    // Ignore malformed or oversized video datagrams.

                } catch (IOException exception) {
                    if (running.get()) {
                        LOG.warn("Live-view receive failed", exception);
                    }
                    break;

                } catch (RuntimeException exception) {
                    LOG.warn("Live-view frame processing failed", exception);
                }
            }
        } finally {
            running.set(false);
        }
    }

    @Override
    public synchronized void close() {
        running.set(false);
        socket.close();
        assembler.stop();

        if (worker != null) {
            worker.interrupt();
        }
    }
}