package com.dau.labmanagement.server;

import com.dau.labmanagement.server.config.AppConfig;
import com.dau.labmanagement.server.config.DataSourceProvider;
import com.dau.labmanagement.server.config.DatabaseMigrator;
import com.dau.labmanagement.server.config.JdbiProvider;
import com.dau.labmanagement.server.model.service.JdbiLoginService;
import com.dau.labmanagement.server.model.service.AccountManagementService;
import com.dau.labmanagement.server.model.service.LoginService;
import com.dau.labmanagement.server.model.service.LoginSession;
import com.dau.labmanagement.server.model.service.SubmissionService;
import com.dau.labmanagement.server.model.service.RecordingManagementService;
import com.dau.labmanagement.server.model.service.recording.ScreenRecordingService;
import com.dau.labmanagement.server.model.service.LoginSessionRegistry;
import com.dau.labmanagement.server.model.service.recording.TeacherRecordingService;
import com.dau.labmanagement.server.model.service.dashboard.DashboardDatabaseService;
import com.dau.labmanagement.server.network.ServerNetworkRuntime;
import com.dau.labmanagement.server.view.ServerNavigator;
import com.zaxxer.hikari.HikariDataSource;
import javafx.application.Application;
import javafx.stage.Stage;
import org.jdbi.v3.core.Jdbi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Entry point of the PC Server (teacher/admin desktop application).
 *
 * <p>The login window remains available when the database is not configured.
 * The network runtime starts only with a database-backed JDBI instance because
 * Client login and heartbeat handling persist their state.</p>
 */
public final class ServerApp extends Application {

    private static final Logger LOG = LoggerFactory.getLogger(ServerApp.class);

    private HikariDataSource dataSource;
    private Jdbi jdbi;
    private ServerNetworkRuntime networkRuntime;
    private DashboardDatabaseService dashboardDatabaseService;
    private RecordingManagementService recordingManagementService;
    private LoginSessionRegistry loginSessions;
    private LoginService loginService = LoginService.unavailable();
    private ServerNavigator navigator;
    private LoginSession currentSession;
    private ScreenRecordingService screenRecordingService;

    @Override
    public void start(Stage stage) {
        loginSessions = new LoginSessionRegistry();
        loginService = bootstrapDatabase();

        if (jdbi != null) {
            recordingManagementService = new RecordingManagementService(jdbi);
            recordingManagementService.start();
            networkRuntime = new ServerNetworkRuntime(jdbi, loginSessions);
            try {
                networkRuntime.start();
            } catch (IOException | RuntimeException exception) {
                LOG.error("Network runtime failed to start; login stays available", exception);
                networkRuntime = null;
            }
            if (networkRuntime != null) {
                dashboardDatabaseService = new DashboardDatabaseService(
                        jdbi, networkRuntime.getMachineRegistry());
                dashboardDatabaseService.start();
            }
        }

        navigator = new ServerNavigator(stage);
        navigator.showLogin(loginService, this::onLoginSuccess);
    }

    @Override
    public void stop() throws IOException {
        if (loginSessions != null) {
            loginSessions.closeAll();
        }
        if (dashboardDatabaseService != null) {
            dashboardDatabaseService.close();
        }
        if (recordingManagementService != null) {
            recordingManagementService.close();
        }

        IOException closeFailure = null;
        if (screenRecordingService != null) {
            try {
                screenRecordingService.stopActive();
            } catch (IOException exception) {
                closeFailure = exception;
            }
        }
        if (networkRuntime != null) {
            try {
                networkRuntime.close();
            } catch (IOException exception) {
                if (closeFailure == null) {
                    closeFailure = exception;
                } else {
                    closeFailure.addSuppressed(exception);
                }
            }
        }
        if (dataSource != null) {
            dataSource.close();
        }
        if (closeFailure != null) {
            throw closeFailure;
        }
    }

    /**
     * Applies migrations and builds the login service.
     *
     * @return a database-backed service, or a rejecting one when the database
     *         is not configured or cannot be reached
     */
    private LoginService bootstrapDatabase() {
        AppConfig config = AppConfig.fromEnv();
        if (config.dbPassword() == null || config.dbPassword().isBlank()) {
            LOG.warn("DB_PASSWORD is not set; Server login is unavailable");
            return LoginService.unavailable();
        }
        try {
            dataSource = DataSourceProvider.create(config);
            int applied = DatabaseMigrator.migrate(dataSource, config.migrationLocations());
            jdbi = JdbiProvider.create(dataSource);
            LOG.info("Database ready at {}; Flyway applied {} migration(s)", config.dbUrl(), applied);
            return new JdbiLoginService(jdbi, loginSessions);
        } catch (RuntimeException exception) {
            LOG.error("Database bootstrap failed; Server login is unavailable", exception);
            if (dataSource != null) {
                dataSource.close();
                dataSource = null;
            }
            jdbi = null;
            return LoginService.unavailable();
        }
    }

    private void onLoginSuccess(LoginSession session) {
        currentSession = session;
        screenRecordingService = jdbi == null || networkRuntime == null
                ? null
                : new ScreenRecordingService(
                        jdbi, networkRuntime.getConnectionRegistry());

        String recordingRoot = System.getenv("RECORDING_ROOT");

        if (recordingRoot == null || recordingRoot.isBlank()) {
            recordingRoot = "Recordings";
        }

        navigator.setTeacherRecordingService(
                jdbi == null
                        ? null
                        : new TeacherRecordingService(
                                jdbi,
                                loginSessions,
                                Path.of(recordingRoot)));

        navigator.setLiveViewService(
                networkRuntime == null
                        ? null
                        : networkRuntime.getLiveViewService());
        navigator.setRecordingManagementService(recordingManagementService);
        navigator.setScreenRecordingService(screenRecordingService);

        navigator.showDashboard(
                session,
                this::logout,
                networkRuntime == null ? null : networkRuntime.getMachineRegistry(),
                jdbi == null ? null : new AccountManagementService(jdbi),
                networkRuntime == null
                        ? null : networkRuntime.getLockGateway(),
                networkRuntime == null
                        ? null : networkRuntime.getProjectionGateway(),
                networkRuntime == null
                        ? null : networkRuntime.getFileDistributionService(),
                jdbi == null || networkRuntime == null
                        ? null
                        : new SubmissionService(
                                jdbi, networkRuntime.getConnectionRegistry()));
    }

    private void logout() {
        if (networkRuntime != null
                && networkRuntime.getLiveViewService() != null) {
            networkRuntime.getLiveViewService().stopMonitoring();
        }

        navigator.setLiveViewService(null);
        navigator.setTeacherRecordingService(null);

        if (currentSession != null) {
            if (networkRuntime != null) {
                networkRuntime.getProjectionGateway()
                        .ownerLoggedOut(currentSession.sessionId());
            }

            loginSessions.close(currentSession.sessionId());
            LOG.info("Closed Server login session {} for {}",
                    currentSession.sessionId(), currentSession.username());
            currentSession = null;
        }
        navigator.showLogin(loginService, this::onLoginSuccess);
    }

    public static void main(String[] args) {
        launch(args);
    }
}
