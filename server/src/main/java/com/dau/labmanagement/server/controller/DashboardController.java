package com.dau.labmanagement.server.controller;

import com.dau.labmanagement.server.model.entity.UserRole;
import com.dau.labmanagement.server.model.service.AccountManagementService;
import com.dau.labmanagement.server.model.service.LoginSession;
import com.dau.labmanagement.server.model.service.recording.TeacherRecordingService;
import com.dau.labmanagement.server.model.service.SubmissionService;
import com.dau.labmanagement.server.model.service.recording.ScreenRecordingService;
import com.dau.labmanagement.server.model.service.filedistribution.FileDistributionService;
import com.dau.labmanagement.server.model.service.authorization.RolePermissionService;
import com.dau.labmanagement.server.model.service.authorization.ServerFeature;
import com.dau.labmanagement.server.model.service.dashboard.MachineSessionRegistry;
import com.dau.labmanagement.server.network.tcp.ProjectionGateway;
import com.dau.labmanagement.server.network.tcp.ClassroomLockGateway;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * CONTROLLER for the post-login shell (SC_003 for teachers, SC_004 for admins).
 *
 * <p>Renders only the navigation entries allowed for the authenticated role
 * (BR-09: an admin never controls the class, a teacher never manages accounts).
 * Content areas are placeholders until the corresponding screen tasks land.</p>
 */
public final class DashboardController {

    private com.dau.labmanagement.server.model.service.liveview.LiveViewService liveViewService;
    private ScreenRecordingService screenRecordingService;

    public void setLiveViewService(
            com.dau.labmanagement.server.model.service.liveview.LiveViewService service) {
        this.liveViewService = service;
    }

    public void setScreenRecordingService(ScreenRecordingService service) {
        this.screenRecordingService = service;
    }

    private void showLiveView() {
        if (session == null || session.role() != UserRole.TEACHER) {
            return;
        }

        if (machineRegistry == null || liveViewService == null) {
            contentOutlet.getChildren().setAll(
                    new javafx.scene.control.Label(
                            "Dịch vụ giám sát chưa sẵn sàng."));
            return;
        }

        contentOutlet.getChildren().setAll(
                new com.dau.labmanagement.server.view.LiveViewPage(
                        machineRegistry, liveViewService, session, screenRecordingService));
    }

    @FXML private Label identityLabel;
    @FXML private Label roleLabel;
    @FXML private Label navigationTitle;
    @FXML private Label pageTitle;
    @FXML private Label statusLabel;
    @FXML private VBox navigation;
    @FXML private StackPane contentOutlet;
    @FXML private Button logoutButton;

    private final RolePermissionService permissions =
            new RolePermissionService();

    private final Map<ServerFeature, Button> navigationButtons =
            new EnumMap<>(ServerFeature.class);

    private LoginSession session;
    private MachineSessionRegistry machineRegistry;
    private FileDistributionService fileDistributionService;
    private ProjectionGateway projectionGateway;

    public void setProjectionGateway(ProjectionGateway gateway) {
        this.projectionGateway = gateway;
    }
    private ClassroomLockGateway lockGateway;
    private AccountManagementService accountManagementService;
    private SubmissionService submissionService;
    private com.dau.labmanagement.server.model.service.RecordingManagementService recordingManagementService;
    private TeacherRecordingService teacherRecordingService;

    public void setTeacherRecordingService(
            TeacherRecordingService service) {
        this.teacherRecordingService = service;
    }

    public void setLockGateway(ClassroomLockGateway lockGateway) {
        this.lockGateway = lockGateway;
    }

    private Runnable onLogout = () -> { };
    /** Applies the authenticated session and builds the role-scoped navigation. */
    public void setSession(LoginSession session) {
        Objects.requireNonNull(session, "session");

        if (permissions.allowedFeaturesForSession(session).isEmpty()) {
            throw new SecurityException(
                    "Account has no Server dashboard permissions");
        }

        this.session = session;
        identityLabel.setText(session.fullName() + " · " + session.roleLabel());
        roleLabel.setText("Vai trò: " + session.roleLabel() + " (" + session.username() + ")");
        statusLabel.setText("Server · Đang đăng nhập: " + session.username());
        navigationTitle.setText(session.role() == UserRole.ADMIN
                ? "QUẢN TRỊ HỆ THỐNG"
                : "ĐIỀU KHIỂN LỚP HỌC");
        renderNavigation();
    }

    /** Sets the callback invoked by the logout button. */
    public void setOnLogout(Runnable onLogout) {
        this.onLogout = Objects.requireNonNull(onLogout, "onLogout");
    }

    /** Supplies the live machine state used by the teacher dashboard. */
    public void setMachineRegistry(MachineSessionRegistry machineRegistry) {
        this.machineRegistry = machineRegistry;
    }

    public void setSubmissionService(SubmissionService service) {
        this.submissionService = service;
    }

    /** Supplies the SC-010 transfer service used by the teacher dashboard. */
    public void setFileDistributionService(
            FileDistributionService fileDistributionService) {
        this.fileDistributionService = fileDistributionService;
    }

    public void setAccountManagementService(AccountManagementService service) {
        this.accountManagementService = service;
    }

    public void setRecordingManagementService(
            com.dau.labmanagement.server.model.service.RecordingManagementService service) {
        this.recordingManagementService = service;
    }

    /** Returns the active session, or null before {@link #setSession(LoginSession)}. */
    public LoginSession getSession() {
        return session;
    }

    @FXML
    private void onLogout() {
        if (session != null
                && session.role() == UserRole.TEACHER
                && liveViewService != null
                && liveViewService.selectedClientId() != null) {

            javafx.scene.control.ButtonType confirm =
                    new javafx.scene.control.ButtonType(
                            "Đăng xuất",
                            javafx.scene.control.ButtonBar.ButtonData.OK_DONE);

            javafx.scene.control.ButtonType cancel =
                    new javafx.scene.control.ButtonType(
                            "Hủy bỏ",
                            javafx.scene.control.ButtonBar.ButtonData.CANCEL_CLOSE);

            javafx.scene.control.Alert alert =
                    new javafx.scene.control.Alert(
                            javafx.scene.control.Alert.AlertType.CONFIRMATION);

            alert.setTitle("Xác nhận đăng xuất");
            alert.setHeaderText("Bạn đang giám sát màn hình sinh viên");
            alert.setContentText(
                    "Đăng xuất sẽ kết thúc phiên giám sát hiện tại.\n"
                    + "Bạn có muốn tiếp tục không?");

            alert.initOwner(logoutButton.getScene().getWindow());
            alert.getButtonTypes().setAll(confirm, cancel);

            if (alert.showAndWait().orElse(cancel) != confirm) {
                return;
            }
        }

        if (session != null) {
            statusLabel.setText("Server · Đã đăng xuất");
        }
        session = null;
        navigationButtons.clear();
        navigation.getChildren().clear();
        contentOutlet.getChildren().clear();

        onLogout.run();
    }

    private void renderNavigation() {
        navigation.getChildren().clear();
        navigationButtons.clear();

        for (ServerFeature feature :
                permissions.allowedFeaturesForSession(session)) {

            Button button = new Button(feature.getTitle());

            button.getStyleClass().add("nav-button");
            button.setMaxWidth(Double.MAX_VALUE);
            button.setOnAction(event -> navigateTo(feature));

            navigationButtons.put(feature, button);
            navigation.getChildren().add(button);
        }

        if (!navigation.getChildren().isEmpty()) {
            ((Button) navigation.getChildren().get(0)).fire();
        }
    }

    /**
     * All dashboard navigation passes through the role policy.
     */
    public void navigateTo(ServerFeature feature) {
        permissions.requirePermission(session, feature);

        navigationButtons.values().forEach(
                button -> button.getStyleClass()
                        .remove("nav-active"));

        Button selected = navigationButtons.get(feature);

        if (selected != null) {
            selected.getStyleClass().add("nav-active");
        }

        pageTitle.setText(feature.getTitle());

        switch (feature) {
            case ADMIN_DASHBOARD ->
                    contentOutlet.getChildren().setAll(
                            new AdminDashboardView(
                                    session,
                                    permissions,
                                    this::navigateTo));

            case ACCOUNT_MANAGEMENT -> {
                if (accountManagementService == null) {
                    showUnavailable(
                            feature.getTitle(),
                            "Không có dịch vụ quản lý tài khoản. "
                                    + "Hãy kiểm tra kết nối cơ sở dữ liệu.");
                } else {
                    contentOutlet.getChildren().setAll(
                            new AccountManagementView(session, accountManagementService));
                }
            }

            case RECORDING_ADMINISTRATION -> {
                if (recordingManagementService == null) {
                    showUnavailable(
                            feature.getTitle(),
                            "Không có dịch vụ quản lý bản ghi. "
                                    + "Hãy kiểm tra kết nối cơ sở dữ liệu.");
                } else {
                    contentOutlet.getChildren().setAll(
                            new RecordingManagementView(session, recordingManagementService));
                }
            }

            case TEACHER_DASHBOARD ->
                    showTeacherDashboard(
                            feature.getTitle(),
                            feature.getDescription());

            case LIVE_VIEW -> showLiveView();

            case PERSONAL_RECORDINGS -> {
                if (teacherRecordingService == null) {
                    showUnavailable(
                            feature.getTitle(),
                            "Kho ghi hình chưa sẵn sàng. "
                                    + "Hãy kiểm tra cơ sở dữ liệu.");
                } else {
                    contentOutlet.getChildren().setAll(
                            new TeacherRecordingsView(
                                    session,
                                    teacherRecordingService));
                }
            }

            case FILE_DISTRIBUTION ->
                    showFileDistribution(
                            feature.getTitle(),
                            feature.getDescription());

            case SUBMISSION_COLLECTION -> {
                if (machineRegistry == null || submissionService == null) {
                    showUnavailable(
                            feature.getTitle(),
                            "Không thể tải chức năng thu bài vì Server hoặc cơ sở dữ liệu chưa sẵn sàng.");
                } else {
                    contentOutlet.getChildren().setAll(
                            new SubmissionManagementView(
                                    session,
                                    machineRegistry,
                                    submissionService));
                }
            }

            case SCREEN_LOCK -> {
                if (machineRegistry == null || lockGateway == null) {
                    showUnavailable(
                            feature.getTitle(),
                            "Không thể tải chức năng khóa/mở khóa vì Server network runtime chưa khởi động.");
                } else {
                    contentOutlet.getChildren().setAll(
                            new ClassroomLockView(
                                    machineRegistry,
                                    lockGateway,
                                    session));
                }
            }

            case LECTURE_BROADCAST ->
                    showProjection(
                            feature.getTitle(),
                            feature.getDescription());

            default ->
                    showPlaceholder(
                            feature.getTitle(),
                            feature.getDescription());
        }
    }

    private void showProjection(String title, String description) {
        pageTitle.setText(title);

        if (projectionGateway == null) {
            showPlaceholder(title,
                    "Không thể trình chiếu vì Server network chưa khởi động.");
            return;
        }

        contentOutlet.getChildren().setAll(
                new ProjectionView(
                        projectionGateway,
                        session,
                        machineRegistry));
    }

    private void showPlaceholder(String title, String description) {
        pageTitle.setText(title);
        VBox panel = new VBox(14);
        panel.getStyleClass().add("surface");
        panel.setMaxWidth(Double.MAX_VALUE);
        Label heading = new Label(title);
        heading.getStyleClass().add("section-title");
        Label info = new Label(description);
        info.getStyleClass().add("body-text");
        info.setWrapText(true);
        Label note = new Label("Chức năng này hiện chưa khả dụng.");
        note.getStyleClass().add("muted");
        note.setWrapText(true);
        panel.getChildren().addAll(heading, info, note);
        contentOutlet.getChildren().setAll(panel);
    }

    private void showUnavailable(String title, String message) {
        VBox panel = new VBox(14);
        panel.getStyleClass().add("surface");
        panel.setMaxWidth(Double.MAX_VALUE);
        Label heading = new Label(title);
        heading.getStyleClass().add("section-title");
        Label note = new Label(message);
        note.getStyleClass().add("login-error");
        note.setWrapText(true);
        panel.getChildren().addAll(heading, note);
        contentOutlet.getChildren().setAll(panel);
    }

    private void showTeacherDashboard(String title, String description) {
        pageTitle.setText(title);
        if (machineRegistry != null) {
            contentOutlet.getChildren().setAll(new TeacherDashboardView(machineRegistry));
            return;
        }

        VBox panel = new VBox(14);
        panel.getStyleClass().add("surface");
        panel.setMaxWidth(Double.MAX_VALUE);
        Label heading = new Label(title);
        heading.getStyleClass().add("section-title");
        Label info = new Label(description);
        info.getStyleClass().add("body-text");
        info.setWrapText(true);
        Label note = new Label("Không thể tải trạng thái máy vì Server network runtime chưa khởi động.");
        note.getStyleClass().add("muted");
        note.setWrapText(true);
        panel.getChildren().addAll(heading, info, note);
        contentOutlet.getChildren().setAll(panel);
    }

    private void showFileDistribution(String title, String description) {
        pageTitle.setText(title);
        if (machineRegistry != null && fileDistributionService != null) {
            contentOutlet.getChildren().setAll(
                    new FileDistributionView(fileDistributionService));
            return;
        }

        VBox panel = new VBox(14);
        panel.getStyleClass().add("surface");
        Label heading = new Label(title);
        heading.getStyleClass().add("section-title");
        Label info = new Label(description);
        info.getStyleClass().add("body-text");
        info.setWrapText(true);
        Label note = new Label(
                "Không thể phát tài liệu vì kết nối TCP hoặc trạng thái máy chưa sẵn sàng.");
        note.getStyleClass().add("muted");
        note.setWrapText(true);
        panel.getChildren().addAll(heading, info, note);
        contentOutlet.getChildren().setAll(panel);
    }
}
