package com.dau.labmanagement.server.network.tcp;

import com.dau.labmanagement.shared.protocol.ProtocolFrame;
import com.dau.labmanagement.shared.protocol.codec.TcpFrameCodec;

import java.io.IOException;
import java.net.Socket;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class ClientConnectionRegistry {

    private final ConcurrentHashMap<String, Socket> connections =
            new ConcurrentHashMap<>();

    public void register(String clientId, Socket socket) {
        Socket previous = connections.put(clientId, socket);

        if (previous != null && previous != socket) {
            try {
                previous.close();
            } catch (IOException ignored) {
            }
        }
    }

    public void unregister(String clientId, Socket socket) {
        connections.remove(clientId, socket);
    }

    public Optional<Socket> find(String clientId) {
        Socket socket = connections.get(clientId);

        return socket == null || socket.isClosed()
                ? Optional.empty()
                : Optional.of(socket);
    }

    public Set<String> connectedClients() {
        return Set.copyOf(connections.keySet());
    }

    public static void send(Socket socket, ProtocolFrame frame)
            throws IOException {

        synchronized (socket) {
            TcpFrameCodec.write(socket.getOutputStream(), frame);
        }
    }
}