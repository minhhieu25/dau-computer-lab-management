package com.dau.labmanagement.server.controller;

import com.dau.labmanagement.server.model.service.LoginSession;
import com.dau.labmanagement.server.model.service.dashboard.MachineSessionRegistry;
import com.dau.labmanagement.server.network.tcp.ProjectionGateway;
import com.dau.labmanagement.shared.protocol.VideoQuality;

import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.util.Duration;
import javafx.util.StringConverter;

import java.util.Locale;
import java.util.Objects;

/** Teacher-facing projection controls and reception statistics. */
public final class ProjectionView extends VBox {

    private final ProjectionGateway gateway;
    private final LoginSession teacher;
    private final MachineSessionRegistry machineRegistry;

    private final Label statusValue = new Label();
    private final Label clientsValue = new Label();
    private final Label fpsValue = new Label();
    private final Label bandwidthValue = new Label();
    private final Label feedback = new Label();

    private final Button startButton =
            new Button("Bắt đầu trình chiếu");

    private final Button stopButton =
            new Button("Dừng trình chiếu");

    private final TableView<ClientRow> table = new TableView<>();
    private final ComboBox<VideoQuality> qualitySelector = new ComboBox<>();

    private final Timeline refreshTimer;

    private boolean busy;

    public ProjectionView(
            ProjectionGateway gateway,
            LoginSession teacher,
            MachineSessionRegistry machineRegistry
    ) {
        this.gateway = Objects.requireNonNull(gateway);
        this.teacher = Objects.requireNonNull(teacher);
        this.machineRegistry = machineRegistry;

        setSpacing(16);
        setPadding(new Insets(4));
        setFillWidth(true);

        Label heading = new Label("Điều khiển trình chiếu");
        heading.getStyleClass().add("section-title");

        Label description = new Label(
                "Chia sẻ màn hình giảng viên đến toàn bộ máy đang kết nối.");

        description.getStyleClass().add("muted");
        description.setWrapText(true);

        HBox metrics = new HBox(
                12,
                metricCard("Trạng thái", statusValue),
                metricCard("Máy kết nối", clientsValue),
                metricCard("Tốc độ phát", fpsValue),
                metricCard("Băng thông", bandwidthValue));

        startButton.getStyleClass().add("primary-button");
        qualitySelector.getItems().setAll(VideoQuality.values());
        qualitySelector.setValue(VideoQuality.P480);
        qualitySelector.setConverter(new StringConverter<>() {
            @Override
            public String toString(VideoQuality quality) {
                return quality == null ? "" : quality.label();
            }

            @Override
            public VideoQuality fromString(String value) {
                return java.util.Arrays.stream(VideoQuality.values())
                        .filter(quality -> quality.label().equals(value))
                        .findFirst()
                        .orElseThrow(() -> new IllegalArgumentException(
                                "Unsupported video quality: " + value));
            }
        });
        qualitySelector.setPrefWidth(120);

        stopButton.setStyle(
                "-fx-background-color: #DC2626;"
                + "-fx-text-fill: white;"
                + "-fx-font-weight: bold;"
                + "-fx-background-radius: 6;"
                + "-fx-padding: 10 16;");

        startButton.setOnAction(event -> startProjection());
        stopButton.setOnAction(event -> stopProjection());

        HBox controls = new HBox(
                12,
                new Label("Chất lượng"),
                qualitySelector,
                startButton,
                stopButton);
        controls.setAlignment(Pos.CENTER_LEFT);

        feedback.setWrapText(true);
        feedback.getStyleClass().add("body-text");

        VBox controlPanel = new VBox(
                12, heading, description,
                controls, feedback);

        controlPanel.getStyleClass().add("surface");

        Label qualityTitle = new Label(
                "Chất lượng truyền nhận theo máy");

        qualityTitle.getStyleClass().add("section-title");

        configureTable();

        VBox qualityPanel = new VBox(
                12, qualityTitle, table);

        qualityPanel.getStyleClass().add("surface");

        VBox.setVgrow(table, Priority.ALWAYS);
        VBox.setVgrow(qualityPanel, Priority.ALWAYS);

        getChildren().addAll(metrics, controlPanel, qualityPanel);

        refreshTimer = new Timeline(
                new KeyFrame(Duration.seconds(1),
                        event -> refreshAsync()));

        refreshTimer.setCycleCount(Timeline.INDEFINITE);

        sceneProperty().addListener((observable, oldScene, newScene) -> {
            if (newScene == null) {
                refreshTimer.stop();
            } else {
                refreshAsync();
                refreshTimer.play();
            }
        });

        statusValue.setText("Đang tải...");
        clientsValue.setText("--");
        fpsValue.setText("--");
        bandwidthValue.setText("--");
        startButton.setDisable(true);
        stopButton.setDisable(true);
    }

    private VBox metricCard(String title, Label value) {

        Label caption = new Label(title);
        caption.getStyleClass().add("muted");

        value.setStyle(
                "-fx-font-size: 19px;"
                + "-fx-font-weight: bold;"
                + "-fx-text-fill: #1E40AF;");

        value.setWrapText(true);

        VBox card = new VBox(8, caption, value);
        card.setPadding(new Insets(16));
        card.setMaxWidth(Double.MAX_VALUE);
        card.setMinWidth(0);

        card.setStyle(
                "-fx-background-color: white;"
                + "-fx-background-radius: 10;"
                + "-fx-border-color: #E2E8F0;"
                + "-fx-border-radius: 10;");

        HBox.setHgrow(card, Priority.ALWAYS);

        return card;
    }

    private void configureTable() {

        TableColumn<ClientRow, String> machine =
                new TableColumn<>("Máy tính");

        machine.setCellValueFactory(cell ->
                new ReadOnlyStringWrapper(cell.getValue().machine()));

        TableColumn<ClientRow, String> fps =
                new TableColumn<>("FPS");

        fps.setCellValueFactory(cell ->
                new ReadOnlyStringWrapper(cell.getValue().fps()));

        TableColumn<ClientRow, String> bandwidth =
                new TableColumn<>("Mbps");

        bandwidth.setCellValueFactory(cell ->
                new ReadOnlyStringWrapper(cell.getValue().bandwidth()));

        TableColumn<ClientRow, String> loss =
                new TableColumn<>("Mất gói");

        loss.setCellValueFactory(cell ->
                new ReadOnlyStringWrapper(cell.getValue().loss()));

        TableColumn<ClientRow, String> status =
                new TableColumn<>("Trạng thái");

        status.setCellValueFactory(cell ->
                new ReadOnlyStringWrapper(cell.getValue().status()));

        table.getColumns().setAll(
                machine, fps, bandwidth, loss, status);

        table.setColumnResizePolicy(
                TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        table.setPlaceholder(
                new Label("Chưa có máy Client kết nối."));

        table.setPrefHeight(260);
    }

    private void startProjection() {

        if (busy) {
            return;
        }

        Alert confirmation = new Alert(
                Alert.AlertType.CONFIRMATION);

        confirmation.setTitle("Bắt đầu trình chiếu");

        confirmation.setHeaderText(
                "Chia sẻ màn hình đến toàn bộ phòng máy?");

        confirmation.setContentText(
                "Các Client đang kết nối sẽ chuyển sang Focus Mode. "
                + "Toàn bộ nội dung trên màn hình chính của bạn "
                + "sẽ được chia sẻ.");

        ButtonType confirm = new ButtonType(
                "Bắt đầu", ButtonBar.ButtonData.OK_DONE);

        ButtonType cancel = new ButtonType(
                "Hủy bỏ", ButtonBar.ButtonData.CANCEL_CLOSE);

        confirmation.getButtonTypes().setAll(confirm, cancel);

        if (getScene() != null) {
            confirmation.initOwner(getScene().getWindow());
        }

        if (confirmation.showAndWait().orElse(cancel) != confirm) {
            return;
        }

        VideoQuality quality = Objects.requireNonNull(
                qualitySelector.getValue(), "quality");
        executeAction(() -> gateway.start(teacher, quality),
                "Đã bắt đầu trình chiếu.");
    }

    private void stopProjection() {
        executeAction(() -> gateway.stop(teacher),
                "Đã dừng trình chiếu.");
    }

    private void executeAction(
            ProjectionAction action,
            String successMessage
    ) {
        if (busy) {
            return;
        }

        busy = true;

        startButton.setDisable(true);
        stopButton.setDisable(true);

        feedback.setText("Đang xử lý...");
        feedback.setStyle("-fx-text-fill: #64748B;");

        Thread.ofVirtual().start(() -> {

            String message;
            boolean success;

            try {
                action.execute();
                message = successMessage;
                success = true;

            } catch (Exception exception) {
                message = "Không thể thực hiện: "
                        + exception.getMessage();
                success = false;
            }

            String result = message;
            boolean completed = success;

            Platform.runLater(() -> {
                busy = false;
                feedback.setText(result);

                feedback.setStyle(completed
                        ? "-fx-text-fill: #15803D;"
                        : "-fx-text-fill: #DC2626;");

                refreshAsync();
            });
        });
    }

    private boolean refreshing;

    private void refreshAsync() {

        if (refreshing || busy) {
            return;
        }

        refreshing = true;

        Thread.ofVirtual().start(() -> {
            try {
                boolean active = gateway.isActive();
                var connected = gateway.connectedClientIds();
                var reports = gateway.reports();
                var stats = gateway.statistics();

                var names = new java.util.HashMap<String, String>();

                if (machineRegistry != null) {
                    for (var machine : machineRegistry.snapshots()) {
                        names.put(
                                machine.clientId(),
                                machine.hostname());
                    }
                }

                var rows = new java.util.ArrayList<ClientRow>();

                for (String id : connected.stream().sorted().toList()) {

                    String name = names.getOrDefault(
                            id, id.substring(0, Math.min(8, id.length())));

                    var report = reports.get(id);

                    if (report == null || !active) {
                        rows.add(new ClientRow(
                                name, "--", "--", "--",
                                active ? "Chờ báo cáo" : "Sẵn sàng"));
                        continue;
                    }

                    String state = report.fps() == 0
                            ? "Không có hình"
                            : report.lossPercent() > 5
                            ? "Mất gói cao"
                            : "Đang nhận";

                    rows.add(new ClientRow(
                            name,
                            format(report.fps(), 1),
                            format(report.bandwidthMbps(), 2),
                            format(report.lossPercent(), 1) + "%",
                            state));
                }

                Platform.runLater(() -> {
                    refreshing = false;

                    statusValue.setText(active
                            ? "Đang phát" : "Sẵn sàng");

                    statusValue.setStyle(
                            "-fx-font-size: 19px;"
                            + "-fx-font-weight: bold;"
                            + "-fx-text-fill: "
                            + (active ? "#15803D" : "#64748B")
                            + ";");

                    clientsValue.setText(connected.size() + " máy");

                    fpsValue.setText(stats
                            .map(value -> format(value.fps(), 1) + " FPS")
                            .orElse("--"));

                    bandwidthValue.setText(stats
                            .map(value -> format(
                                    value.bandwidthMbps(), 2) + " Mbps")
                            .orElse("--"));

                    table.getItems().setAll(rows);

                    startButton.setDisable(
                            busy || active || connected.isEmpty());

                    stopButton.setDisable(busy || !active);
                    qualitySelector.setDisable(busy || active);
                });

            } catch (RuntimeException exception) {
                Platform.runLater(() -> {
                    refreshing = false;
                    feedback.setText(
                            "Không thể cập nhật trạng thái trình chiếu.");
                });
            }
        });
    }

    private static String format(double value, int digits) {
        return String.format(
                Locale.ROOT, "%." + digits + "f", value);
    }

    private record ClientRow(
            String machine,
            String fps,
            String bandwidth,
            String loss,
            String status
    ) {
    }

    @FunctionalInterface
    private interface ProjectionAction {
        void execute() throws Exception;
    }
}
