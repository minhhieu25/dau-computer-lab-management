package com.dau.labmanagement.server.network;

import com.dau.labmanagement.server.model.service.LoginSessionRegistry;
import com.dau.labmanagement.server.model.service.dashboard.MachineSessionRegistry;
import com.dau.labmanagement.server.model.service.filedistribution.FileDistributionService;
import com.dau.labmanagement.server.model.service.liveview.LiveViewService;
import com.dau.labmanagement.server.network.tcp.ClassroomLockGateway;
import com.dau.labmanagement.server.network.tcp.ClientConnectionRegistry;
import com.dau.labmanagement.server.network.tcp.ClientSessionHandler;
import com.dau.labmanagement.server.network.tcp.ProjectionGateway;
import com.dau.labmanagement.server.network.tcp.TcpServer;
import com.dau.labmanagement.server.network.udp.BeaconBroadcaster;
import com.dau.labmanagement.server.network.udp.HeartbeatReceiver;
import com.dau.labmanagement.shared.protocol.PortConstants;
import org.jdbi.v3.core.Jdbi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.Objects;
import java.util.UUID;

public final class ServerNetworkRuntime implements AutoCloseable {

    private static final Logger LOG =
            LoggerFactory.getLogger(ServerNetworkRuntime.class);

    private final String serverId = UUID.randomUUID().toString();
    private final Jdbi jdbi;
    private final ProjectionGateway projectionGateway;
    private final ClassroomLockGateway lockGateway;
    private final MachineSessionRegistry machineRegistry =
            new MachineSessionRegistry();
    private final ClientConnectionRegistry clientConnections =
            new ClientConnectionRegistry();
    private final FileDistributionService fileDistributionService =
            new FileDistributionService(machineRegistry, clientConnections);

    private TcpServer tcpServer;
    private HeartbeatReceiver heartbeatReceiver;
    private BeaconBroadcaster beaconBroadcaster;
    private LiveViewService liveViewService;

    public ServerNetworkRuntime(Jdbi jdbi) {
        this(jdbi, new LoginSessionRegistry());
    }

    public ServerNetworkRuntime(
            Jdbi jdbi,
            LoginSessionRegistry loginSessions) {
        this.jdbi = Objects.requireNonNull(jdbi, "jdbi");
        Objects.requireNonNull(loginSessions, "loginSessions");
        projectionGateway = new ProjectionGateway(loginSessions);
        lockGateway = new ClassroomLockGateway(loginSessions);
    }

    public ProjectionGateway getProjectionGateway() {
        return projectionGateway;
    }

    public ClassroomLockGateway getLockGateway() {
        return lockGateway;
    }

    public MachineSessionRegistry getMachineRegistry() {
        return machineRegistry;
    }

    public FileDistributionService getFileDistributionService() {
        return fileDistributionService;
    }

    public LiveViewService getLiveViewService() {
        return liveViewService;
    }

    public ClientConnectionRegistry getConnectionRegistry() {
        return clientConnections;
    }

    public void start() throws IOException {
        ClientSessionHandler handler = new ClientSessionHandler(
                jdbi,
                serverId,
                (hello, ipAddress) -> machineRegistry.register(
                        hello.clientId(),
                        hello.hostname(),
                        ipAddress,
                        null),
                clientConnections);

        handler.setProjectionGateway(projectionGateway);
        handler.setLockGateway(lockGateway);

        try {
            tcpServer = new TcpServer(
                    PortConstants.TCP_SERVER,
                    handler);
            liveViewService = new LiveViewService(
                    clientConnections,
                    PortConstants.UDP_LIVE_VIEW);
            heartbeatReceiver = new HeartbeatReceiver(
                    jdbi,
                    heartbeat -> machineRegistry.heartbeat(
                            heartbeat.clientId(),
                            heartbeat.sequence(),
                            heartbeat.rttMillis(),
                            heartbeat.packetLossPercent()));
            beaconBroadcaster = new BeaconBroadcaster(
                    serverId, tcpServer.localPort());
            tcpServer.start();
            heartbeatReceiver.start();
            beaconBroadcaster.start();
            LOG.info("Server network runtime started with id {}", serverId);
        } catch (IOException | RuntimeException exception) {
            closeAfterStartFailure(exception);
            throw exception;
        }
    }

    private void closeAfterStartFailure(Exception failure) {
        try {
            close();
        } catch (IOException closeFailure) {
            failure.addSuppressed(closeFailure);
        }
    }

    @Override
    public void close() throws IOException {
        IOException closeFailure = null;
        projectionGateway.close();

        if (liveViewService != null) {
            liveViewService.close();
            liveViewService = null;
        }
        if (beaconBroadcaster != null) {
            beaconBroadcaster.close();
        }
        if (heartbeatReceiver != null) {
            heartbeatReceiver.close();
        }
        if (tcpServer != null) {
            try {
                tcpServer.close();
            } catch (IOException exception) {
                closeFailure = exception;
            }
        }
        fileDistributionService.close();
        if (closeFailure != null) {
            throw closeFailure;
        }
    }
}
