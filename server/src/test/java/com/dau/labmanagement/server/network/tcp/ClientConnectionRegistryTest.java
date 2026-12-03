package com.dau.labmanagement.server.network.tcp;

import com.dau.labmanagement.shared.protocol.message.FileTransferResultMessage;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientConnectionRegistryTest {

    @Test
    void resultTimeoutClearsPendingTransferAndLateResultCannotAcknowledgeNextTransfer()
            throws Exception {
        ClientConnectionRegistry registry = new ClientConnectionRegistry();
        try (SocketPair pair = socketPair()) {
            ClientConnectionRegistry.ClientConnection connection =
                    registry.register("client-1", pair.server());
            registry.authenticate("client-1", pair.server(), 7, "2101207");
            ClientConnectionRegistry.TransferHandle first =
                    connection.beginTransfer("transfer-first", "2101207");

            IOException timeout = assertThrows(IOException.class,
                    () -> connection.awaitResult(first, Duration.ofMillis(20)));
            assertTrue(timeout.getMessage().contains("result timeout"));

            FileTransferResultMessage lateResult =
                    new FileTransferResultMessage("transfer-first", true, null);
            assertFalse(connection.acceptResult(lateResult));

            ClientConnectionRegistry.TransferHandle next =
                    connection.beginTransfer("transfer-next", "2101207");
            assertFalse(connection.acceptResult(lateResult));
            FileTransferResultMessage currentResult =
                    new FileTransferResultMessage("transfer-next", true, null);
            assertTrue(connection.acceptResult(currentResult));
            assertEquals(currentResult, connection.awaitResult(next, Duration.ofSeconds(1)));
        }
    }

    @Test
    void resultFromOldSocketCannotConfirmTransferOnReconnectedClient() throws Exception {
        ClientConnectionRegistry registry = new ClientConnectionRegistry();
        try (SocketPair oldPair = socketPair();
             SocketPair newPair = socketPair()) {
            ClientConnectionRegistry.ClientConnection oldConnection =
                    registry.register("client-1", oldPair.server());
            registry.authenticate("client-1", oldPair.server(), 7, "2101207");
            oldConnection.beginTransfer("reused-transfer-id", "2101207");

            ClientConnectionRegistry.ClientConnection newConnection =
                    registry.register("client-1", newPair.server());
            registry.authenticate("client-1", newPair.server(), 8, "2101207");
            ClientConnectionRegistry.TransferHandle newTransfer =
                    newConnection.beginTransfer("reused-transfer-id", "2101207");

            FileTransferResultMessage result =
                    new FileTransferResultMessage("reused-transfer-id", true, null);
            assertFalse(oldConnection.acceptResult(result));
            assertTrue(newConnection.acceptResult(result));
            assertEquals(result, newConnection.awaitResult(newTransfer, Duration.ofSeconds(1)));
        }
    }

    private static SocketPair socketPair() throws IOException {
        try (ServerSocket listener =
                     new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Socket client = new Socket(
                    InetAddress.getLoopbackAddress(), listener.getLocalPort());
            return new SocketPair(client, listener.accept());
        }
    }

    private record SocketPair(Socket client, Socket server) implements AutoCloseable {

        @Override
        public void close() throws IOException {
            client.close();
            server.close();
        }
    }
}
