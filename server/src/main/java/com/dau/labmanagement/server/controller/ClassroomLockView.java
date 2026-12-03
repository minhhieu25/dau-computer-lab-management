package com.dau.labmanagement.server.controller;

import com.dau.labmanagement.server.model.service.LoginSession;
import com.dau.labmanagement.server.model.service.dashboard.MachineSessionRegistry;
import com.dau.labmanagement.server.model.service.dashboard.MachineSnapshot;
import com.dau.labmanagement.server.model.service.classroom.LockProgress;
import com.dau.labmanagement.server.network.tcp.ClassroomLockGateway;

import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.util.Duration;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

public final class ClassroomLockView extends VBox {

    private final ClassroomLockGateway gateway;
    private final MachineSessionRegistry registry;
    private final LoginSession session;

    private final Set<String> selected = new HashSet<>();

    private final FlowPane machines = new FlowPane(10, 10);
    private final CheckBox wholeClass =
            new CheckBox("Toàn bộ phòng máy");

    private final TextArea message = new TextArea();
    private final Label summary = new Label();
    private final Label feedback = new Label("Chưa phát lệnh.");
    private final ProgressBar progress = new ProgressBar(0);

    private final Button lockButton = new Button("Khóa máy");
    private final Button unlockButton = new Button("Mở khóa");

    private final Timeline timer;

    private UUID currentCommand;
    private boolean busy;

    public ClassroomLockView(
            MachineSessionRegistry registry,
            ClassroomLockGateway gateway,
            LoginSession session) {

        this.registry = registry;
        this.gateway = gateway;
        this.session = session;

        setSpacing(16);
        setFillWidth(true);

        Label heading = new Label("Điều khiển phòng máy");
        heading.getStyleClass().add("section-title");

        Label description = new Label(
                "Chọn máy sinh viên hoặc áp dụng cho toàn bộ phòng.");
        description.getStyleClass().add("muted");
        description.setWrapText(true);

        summary.setStyle(
                "-fx-font-size: 16px; -fx-font-weight: bold;");

        VBox header = new VBox(8, heading, description, summary);
        header.getStyleClass().add("surface");

        Button selectAll = new Button("Chọn tất cả máy đang kết nối");
        Button clear = new Button("Bỏ chọn");

        selectAll.setOnAction(event -> {
            selected.addAll(gateway.connectedClientIds());
            refresh();
        });

        clear.setOnAction(event -> {
            selected.clear();
            wholeClass.setSelected(false);
            refresh();
        });

        HBox selectionActions = new HBox(10, selectAll, clear);
        selectionActions.setAlignment(Pos.CENTER_LEFT);

        wholeClass.selectedProperty().addListener(
                (obs, oldValue, newValue) -> refresh());

        ScrollPane machineScroll = new ScrollPane(machines);
        machineScroll.setFitToWidth(true);
        machineScroll.setPrefViewportHeight(200);
        machineScroll.setMinHeight(120);

        machines.setPadding(new Insets(8));

        VBox selectionPanel = new VBox(
                12, wholeClass, selectionActions, machineScroll);
        selectionPanel.getStyleClass().add("surface");

        message.setPromptText("Nhập thông báo cho sinh viên...");
        message.setText("Vui lòng tập trung nghe giảng.");
        message.setWrapText(true);
        message.setPrefRowCount(2);

        message.setTextFormatter(new TextFormatter<String>(
                change -> change.getControlNewText().length() <= 500
                        ? change : null));

        lockButton.setStyle(
                "-fx-background-color: #B91C1C;"
                + "-fx-text-fill: white;"
                + "-fx-padding: 12px 24px;"
                + "-fx-font-weight: bold;");

        unlockButton.setStyle(
                "-fx-background-color: #15803D;"
                + "-fx-text-fill: white;"
                + "-fx-padding: 12px 24px;"
                + "-fx-font-weight: bold;");

        lockButton.setMaxWidth(Double.MAX_VALUE);
        unlockButton.setMaxWidth(Double.MAX_VALUE);

        HBox.setHgrow(lockButton, Priority.ALWAYS);
        HBox.setHgrow(unlockButton, Priority.ALWAYS);

        lockButton.setOnAction(event -> submit(true));
        unlockButton.setOnAction(event -> submit(false));

        HBox actions = new HBox(12, lockButton, unlockButton);

        progress.setMaxWidth(Double.MAX_VALUE);
        feedback.setWrapText(true);

        Label progressTitle = new Label("Tiến độ thực hiện");
        progressTitle.getStyleClass().add("section-title");

        VBox commandPanel = new VBox(
                10,
                new Label("Thông báo gửi tới sinh viên"),
                message,
                actions,
                progressTitle,
                progress,
                feedback);

        commandPanel.getStyleClass().add("surface");

        VBox body = new VBox(
                14, header, selectionPanel, commandPanel);

        ScrollPane pageScroll = new ScrollPane(body);
        pageScroll.setFitToWidth(true);
        pageScroll.setStyle("-fx-background-color: transparent;");

        VBox.setVgrow(pageScroll, Priority.ALWAYS);
        getChildren().add(pageScroll);

        timer = new Timeline(
                new KeyFrame(Duration.seconds(1),
                        event -> refresh()));

        timer.setCycleCount(Timeline.INDEFINITE);

        sceneProperty().addListener((obs, oldScene, newScene) -> {
            if (newScene == null) {
                timer.stop();
            } else {
                refresh();
                timer.play();
            }
        });

        refresh();
    }

    private void refresh() {
        Set<String> connected = gateway.connectedClientIds();

        selected.retainAll(connected);

        summary.setText(
                "Đang kết nối: " + connected.size()
                + "     |     Đã chọn: "
                + (wholeClass.isSelected()
                        ? connected.size() : selected.size()));

        LockProgress latest = currentCommand == null
                ? null
                : gateway.progress(currentCommand).orElse(null);

        machines.getChildren().clear();

        for (MachineSnapshot machine : registry.snapshots()) {
            String id = machine.clientId();
            boolean online = connected.contains(id);

            CheckBox choice = new CheckBox(
                    machine.seatLabel() == null
                            || machine.seatLabel().isBlank()
                            ? machine.hostname()
                            : machine.seatLabel());

            choice.setSelected(
                    online && (wholeClass.isSelected()
                            || selected.contains(id)));

            choice.setDisable(
                    !online || wholeClass.isSelected() || busy);

            choice.setOnAction(event -> {
                if (choice.isSelected()) {
                    selected.add(id);
                } else {
                    selected.remove(id);
                }

                refresh();
            });

            Label student = new Label(machine.displayStudent());
            student.setWrapText(true);
            student.getStyleClass().add("muted");

            Label state = new Label(
                    online ? "Đang kết nối" : "Mất kết nối");

            state.getStyleClass().add(
                    online ? "status-online" : "status-offline");

            Label result = new Label();

            if (latest != null
                    && latest.targets().containsKey(id)) {

                result.setText(switch (latest.targets().get(id)) {
                    case APPLIED -> latest.locked()
                            ? "Đã khóa" : "Đã mở khóa";
                    case PENDING -> "Đang chờ phản hồi";
                    case FAILED -> "Thực hiện thất bại";
                    case DISCONNECTED -> "Mất kết nối";
                    case TIMED_OUT -> "Quá thời gian chờ";
                    case SUPERSEDED -> "Đã thay thế lệnh";
                });
            }

            VBox card = new VBox(
                    6, choice, student, state, result);

            card.setPrefWidth(180);
            card.setPadding(new Insets(12));

            card.setStyle(
                    "-fx-background-color: #F8FAFC;"
                    + "-fx-background-radius: 8;"
                    + "-fx-border-radius: 8;"
                    + "-fx-border-color: "
                    + (choice.isSelected()
                            ? "#0F766E;" : "#E2E8F0;"));

            machines.getChildren().add(card);
        }

        if (machines.getChildren().isEmpty()) {
            machines.getChildren().add(
                    new Label("Chưa có máy sinh viên kết nối."));
        }

        boolean disabled = busy
                || (!wholeClass.isSelected() && selected.isEmpty());

        lockButton.setDisable(disabled);
        unlockButton.setDisable(disabled);

        if (!busy && latest != null) {
            progress.setProgress(
                    latest.completionPercent() / 100.0);

            feedback.setText(
                    "Thành công: " + latest.applied()
                    + "/" + latest.total()
                    + "  |  Đang chờ: " + latest.pending()
                    + "  |  Không thành công: "
                    + (latest.finished() - latest.applied()));
        }
    }

    private void submit(boolean locked) {
        if (busy) {
            return;
        }

        boolean all = wholeClass.isSelected();
        Set<String> targets = Set.copyOf(selected);

        String action = locked ? "khóa" : "mở khóa";

        Alert confirm = new Alert(
                Alert.AlertType.CONFIRMATION);

        confirm.setTitle("Xác nhận lệnh");
        confirm.setHeaderText("Xác nhận " + action + " máy tính");
        confirm.setContentText(
                all
                    ? "Áp dụng cho toàn bộ phòng, kể cả máy kết nối sau."
                    : "Áp dụng cho " + targets.size() + " máy đã chọn.");

        if (confirm.showAndWait().orElse(ButtonType.CANCEL)
                != ButtonType.OK) {
            return;
        }

        String notice = message.getText();

        busy = true;
        progress.setProgress(-1);
        feedback.setText("Đang gửi lệnh...");
        lockButton.setDisable(true);
        unlockButton.setDisable(true);

        Thread.ofVirtual().start(() -> {
            try {
                var command = gateway.issue(
                        session, targets, all, locked, notice);

                Platform.runLater(() -> {
                    currentCommand = command.commandId();
                    busy = false;
                    refresh();
                });

            } catch (RuntimeException exception) {
                Platform.runLater(() -> {
                    busy = false;
                    currentCommand = null;
                    progress.setProgress(0);
                    feedback.setText(
                            "Không thể phát lệnh: "
                            + exception.getMessage());
                    refresh();
                });
            }
        });
    }
}