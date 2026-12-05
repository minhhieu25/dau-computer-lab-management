package com.dau.labmanagement.server.view;

import com.dau.labmanagement.server.ServerApp;
import com.dau.labmanagement.server.controller.DashboardController;
import com.dau.labmanagement.server.controller.LoginController;
import com.dau.labmanagement.server.model.service.LoginService;
import com.dau.labmanagement.server.model.service.LoginSession;
import com.dau.labmanagement.server.model.service.recording.TeacherRecordingService;
import com.dau.labmanagement.server.model.service.SubmissionService;
import com.dau.labmanagement.server.model.service.recording.ScreenRecordingService;
import com.dau.labmanagement.server.model.service.AccountManagementService;
import com.dau.labmanagement.server.model.service.dashboard.MachineSessionRegistry;
import com.dau.labmanagement.server.model.service.filedistribution.FileDistributionService;
import com.dau.labmanagement.server.network.tcp.ProjectionGateway;
import com.dau.labmanagement.server.network.tcp.ClassroomLockGateway;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URL;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * VIEW helper that swaps the Server window between SC_001 (login) and the
 * role-scoped dashboard shell after a successful login.
 */
public final class ServerNavigator {

    private com.dau.labmanagement.server.model.service.liveview.LiveViewService liveViewService;
    private com.dau.labmanagement.server.model.service.RecordingManagementService recordingManagementService;
    private ScreenRecordingService screenRecordingService;
    private TeacherRecordingService teacherRecordingService;

    public void setLiveViewService(
            com.dau.labmanagement.server.model.service.liveview.LiveViewService service) {
        this.liveViewService = service;
    }

    public void setRecordingManagementService(
            com.dau.labmanagement.server.model.service.RecordingManagementService service) {
        this.recordingManagementService = service;
    }

    public void setTeacherRecordingService(
            TeacherRecordingService service) {
        this.teacherRecordingService = service;
    }

    public void setScreenRecordingService(ScreenRecordingService service) {
        this.screenRecordingService = service;
    }

    private static final String LOGIN_VIEW = "/fxml/login.fxml";
    private static final String DASHBOARD_VIEW = "/fxml/dashboard.fxml";
    private static final String STYLESHEET = "/css/server.css";

    private final Stage stage;
    private final Scene scene;

    /**
     * @param stage the primary Server window
     */
    public ServerNavigator(Stage stage) {
        this.stage = Objects.requireNonNull(stage, "stage");
        this.scene = new Scene(new StackPane(), 1000, 720);
        scene.getStylesheets().add(requireResource(STYLESHEET).toExternalForm());
        stage.setMinWidth(880);
        stage.setMinHeight(600);
        stage.setScene(scene);
    }

    /**
     * Shows the login form.
     *
     * @param loginService   service that authenticates teacher/admin accounts
     * @param onLoginSuccess callback receiving the opened session
     */
    public void showLogin(LoginService loginService, Consumer<LoginSession> onLoginSuccess) {
        View<LoginController> view = load(LOGIN_VIEW);
        view.controller().setLoginService(loginService);
        view.controller().setOnLoginSuccess(Objects.requireNonNull(onLoginSuccess, "onLoginSuccess"));
        stage.setTitle("DAU Lab Management - Server · Đăng nhập");
        scene.setRoot(view.root());
        stage.show();
    }

    /**
     * Shows the dashboard shell for an authenticated role.
     *
     * @param session  the authenticated session
     * @param onLogout callback invoked when the user logs out
     */
    public void showDashboard(LoginSession session, Runnable onLogout) {
        showDashboard(
                session, onLogout, null,
                null, null, null, null, null);
    }

    public void showDashboard(
            LoginSession session,
            Runnable onLogout,
            MachineSessionRegistry machineRegistry) {
        showDashboard(
                session, onLogout, machineRegistry,
                null, null, null, null, null);
    }

    public void showDashboard(
            LoginSession session,
            Runnable onLogout,
            MachineSessionRegistry machineRegistry,
            SubmissionService submissionService) {
        showDashboard(
                session, onLogout, machineRegistry,
                null, null, null, null, submissionService);
    }

    public void showDashboard(
            LoginSession session,
            Runnable onLogout,
            MachineSessionRegistry machineRegistry,
            FileDistributionService fileDistributionService) {
        showDashboard(
                session, onLogout, machineRegistry,
                null, null, null, fileDistributionService, null);
    }

    public void showDashboard(
            LoginSession session,
            Runnable onLogout,
            MachineSessionRegistry machineRegistry,
            ProjectionGateway projectionGateway) {
        showDashboard(
                session, onLogout, machineRegistry,
                null, null, projectionGateway, null, null);
    }

    public void showDashboard(
            LoginSession session,
            Runnable onLogout,
            MachineSessionRegistry machineRegistry,
            AccountManagementService accountManagementService,
            ClassroomLockGateway lockGateway) {
        showDashboard(
                session, onLogout, machineRegistry,
                accountManagementService, lockGateway, null, null, null);
    }

    public void showDashboard(
            LoginSession session,
            Runnable onLogout,
            MachineSessionRegistry machineRegistry,
            AccountManagementService accountManagementService,
            ClassroomLockGateway lockGateway,
            ProjectionGateway projectionGateway) {
        showDashboard(
                session, onLogout, machineRegistry,
                accountManagementService, lockGateway,
                projectionGateway, null, null);
    }

    public void showDashboard(
            LoginSession session,
            Runnable onLogout,
            MachineSessionRegistry machineRegistry,
            AccountManagementService accountManagementService,
            ClassroomLockGateway lockGateway,
            ProjectionGateway projectionGateway,
            FileDistributionService fileDistributionService) {
        showDashboard(
                session, onLogout, machineRegistry,
                accountManagementService, lockGateway,
                projectionGateway, fileDistributionService, null);
    }

    public void showDashboard(
            LoginSession session,
            Runnable onLogout,
            MachineSessionRegistry machineRegistry,
            AccountManagementService accountManagementService,
            ClassroomLockGateway lockGateway,
            ProjectionGateway projectionGateway,
            FileDistributionService fileDistributionService,
            SubmissionService submissionService) {
        View<DashboardController> view = load(DASHBOARD_VIEW);
        view.controller().setLockGateway(lockGateway);
        view.controller().setOnLogout(Objects.requireNonNull(onLogout, "onLogout"));
        view.controller().setMachineRegistry(machineRegistry);
        view.controller().setSubmissionService(submissionService);
        view.controller().setFileDistributionService(fileDistributionService);
        view.controller().setLiveViewService(liveViewService);
        view.controller().setScreenRecordingService(screenRecordingService);
        view.controller().setProjectionGateway(projectionGateway);
        view.controller().setAccountManagementService(accountManagementService);
        view.controller().setRecordingManagementService(recordingManagementService);
        view.controller().setTeacherRecordingService(teacherRecordingService);
        view.controller().setSession(session);
        stage.setTitle("DAU Lab Management - Server · " + session.roleLabel());
        scene.setRoot(view.root());
        stage.show();
    }

    private <T> View<T> load(String resource) {
        URL url = requireResource(resource);
        try {
            FXMLLoader loader = new FXMLLoader(url);
            Parent root = loader.load();
            return new View<>(root, loader.getController());
        } catch (IOException exception) {
            throw new UncheckedIOException("Cannot load view " + resource, exception);
        }
    }

    private static URL requireResource(String resource) {
        URL url = ServerApp.class.getResource(resource);
        if (url == null) {
            throw new IllegalStateException("Missing resource " + resource);
        }
        return url;
    }

    private record View<T>(Parent root, T controller) {
    }
}
