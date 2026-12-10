package com.dau.labmanagement.server.view;

import com.dau.labmanagement.server.model.service.dashboard.MachineSessionRegistry;
import com.dau.labmanagement.server.model.service.dashboard.MachineSnapshot;
import com.dau.labmanagement.server.model.service.dashboard.MachineStatus;
import com.dau.labmanagement.server.model.service.liveview.LiveViewService;
import com.dau.labmanagement.server.model.service.liveview.LiveViewMetrics;
import com.dau.labmanagement.server.model.service.LoginSession;
import com.dau.labmanagement.server.model.service.recording.ScreenRecordingService;
import com.dau.labmanagement.server.model.service.recording.ScreenRecordingService.RecordingSession;
import com.dau.labmanagement.shared.protocol.VideoQuality;

import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.util.Duration;
import javafx.util.StringConverter;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class LiveViewPage extends VBox {

    private static final Logger LOG = LoggerFactory.getLogger(LiveViewPage.class);

    private final MachineSessionRegistry registry;
    private final LiveViewService service;
    private final LoginSession teacher;
    private final ScreenRecordingService recordingService;

    private final ListView<MachineSnapshot> machines =
            new ListView<>();

    private final TextField search = new TextField();

    private final ImageView preview = new ImageView();

    private final Label selectedLabel =
            new Label("Chưa chọn máy");

    private final Label status =
            new Label("Sẵn sàng");

    private final Label placeholder =
            new Label("Chọn máy và bắt đầu giám sát");

    private final Label fps = new Label("0.0");
    private final Label bandwidth = new Label("0.00");
    private final Label loss = new Label("0.0%");

    private final Button start =
            new Button("Bắt đầu giám sát");

    private final Button stop =
            new Button("Dừng giám sát");

    private final Button startRecording =
            new Button("Bắt đầu ghi hình");

    private final Button stopRecording =
            new Button("Dừng ghi hình");

    private final Label recordingStatus =
            new Label("Chưa ghi hình");
    private final ComboBox<VideoQuality> qualitySelector = new ComboBox<>();

    private final Timeline frameTimer;
    private final Timeline machineTimer;

    private byte[] displayedFrame;
    private RecordingSession recording;

    public LiveViewPage(
            MachineSessionRegistry registry,
            LiveViewService service) {
        this(registry, service, null, null);
    }

    public LiveViewPage(
            MachineSessionRegistry registry,
            LiveViewService service,
            LoginSession teacher,
            ScreenRecordingService recordingService) {

        this.registry = Objects.requireNonNull(registry);
        this.service = Objects.requireNonNull(service);
        this.teacher = teacher;
        this.recordingService = recordingService;

        setSpacing(14);
        setPadding(new Insets(16));

        Label heading = new Label("Giám sát màn hình");
        heading.setStyle(
                "-fx-font-size: 22px;"
                + "-fx-font-weight: bold;");

        Label description = new Label(
                "Theo dõi trực tiếp một máy Client được chọn.");

        description.setStyle(
                "-fx-text-fill: #64748B;");

        HBox workspace = new HBox(
                16, createMachinePanel(), createPreviewPanel());

        VBox.setVgrow(workspace, Priority.ALWAYS);

        getChildren().addAll(
                heading, description, workspace);

        start.setOnAction(event -> startMonitoring());
        stop.setOnAction(event -> stopMonitoring());
        startRecording.setOnAction(event -> startRecording());
        stopRecording.setOnAction(event -> stopRecording(true));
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

        search.textProperty().addListener(
                (observable, oldValue, newValue) ->
                        refreshMachines());

        machines.getSelectionModel()
                .selectedItemProperty()
                .addListener((observable, oldValue, newValue) -> {
                    updateButtons();
                });

        frameTimer = new Timeline(
                new KeyFrame(
                        Duration.millis(100),
                        event -> refreshFrame()));

        frameTimer.setCycleCount(Timeline.INDEFINITE);

        machineTimer = new Timeline(
                new KeyFrame(
                        Duration.seconds(1),
                        event -> refreshMachines()));

        machineTimer.setCycleCount(Timeline.INDEFINITE);

        sceneProperty().addListener(
                (observable, oldScene, newScene) -> {

                    if (newScene == null) {
                        dispose();
                    } else {
                        refreshMachines();
                        frameTimer.play();
                        machineTimer.play();
                    }
                });

        refreshMachines();
        updateButtons();
    }

    private VBox createMachinePanel() {

        Label title = new Label("Danh sách máy");

        title.setStyle(
                "-fx-font-size: 15px;"
                + "-fx-font-weight: bold;");

        search.setPromptText("Tên máy, MSSV, địa chỉ IP...");

        machines.setPlaceholder(
                new Label("Không có máy phù hợp"));

        machines.setCellFactory(list -> new ListCell<>() {
            @Override
            protected void updateItem(
                    MachineSnapshot machine,
                    boolean empty) {

                super.updateItem(machine, empty);

                if (empty || machine == null) {
                    setText(null);
                    setGraphic(null);
                    return;
                }

                Label name = new Label(machine.hostname());

                name.setStyle(
                        "-fx-font-weight: bold;");

                Label student = new Label(
                        machine.displayStudent());

                Label machineStatus = new Label(
                        machine.status().getLabel());

                machineStatus.setStyle(
                        "-fx-text-fill: "
                        + machine.status().getColor()
                        + "; -fx-font-weight: bold;");

                Label ip = new Label(machine.ipAddress());

                VBox content = new VBox(
                        4, name, student, ip, machineStatus);

                content.setPadding(new Insets(8));

                setText(null);
                setGraphic(content);
            }
        });

        VBox panel = new VBox(
                10, title, search, machines);

        panel.setPrefWidth(255);
        panel.setMinWidth(210);

        VBox.setVgrow(machines, Priority.ALWAYS);

        return panel;
    }

    private VBox createPreviewPanel() {

        selectedLabel.setStyle(
                "-fx-font-size: 16px;"
                + "-fx-font-weight: bold;");

        status.setStyle(
                "-fx-text-fill: #64748B;");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox header = new HBox(
                12, selectedLabel, spacer, status);

        header.setAlignment(Pos.CENTER_LEFT);

        preview.setPreserveRatio(true);
        preview.setSmooth(true);

        placeholder.setStyle(
                "-fx-text-fill: #CBD5E1;"
                + "-fx-font-size: 14px;");

        StackPane screen = new StackPane(
                preview, placeholder);

        screen.setStyle(
                "-fx-background-color: #111827;"
                + "-fx-background-radius: 8;");

        screen.setMinHeight(220);
        screen.setPrefHeight(360);

        preview.fitWidthProperty().bind(
                screen.widthProperty().subtract(16));

        preview.fitHeightProperty().bind(
                screen.heightProperty().subtract(16));

        VBox.setVgrow(screen, Priority.ALWAYS);

        HBox metrics = new HBox(
                10,
                metricCard("FPS", fps),
                metricCard("Băng thông (Mbps)", bandwidth),
                metricCard("Mất gói (%)", loss));

        start.setStyle(
                "-fx-background-color: #1E40AF;"
                + "-fx-text-fill: white;"
                + "-fx-font-weight: bold;");

        stop.setStyle(
                "-fx-background-color: #B91C1C;"
                + "-fx-text-fill: white;"
                + "-fx-font-weight: bold;");

        HBox actions = new HBox(
                10, new Label("Chất lượng"), qualitySelector, start, stop);
        startRecording.setStyle(
                "-fx-background-color: #7F1D1D;"
                + "-fx-text-fill: white;"
                + "-fx-font-weight: bold;");
        stopRecording.setStyle(
                "-fx-background-color: #475569;"
                + "-fx-text-fill: white;");
        HBox recordingActions = new HBox(10, startRecording, stopRecording, recordingStatus);
        recordingActions.setAlignment(Pos.CENTER_LEFT);

        VBox panel = new VBox(
                12, header, screen, metrics, actions, recordingActions);

        HBox.setHgrow(panel, Priority.ALWAYS);

        return panel;
    }

    private VBox metricCard(String title, Label value) {

        Label label = new Label(title);

        label.setStyle(
                "-fx-text-fill: #64748B;");

        value.setStyle(
                "-fx-font-size: 22px;"
                + "-fx-font-weight: bold;"
                + "-fx-text-fill: #0F766E;");

        VBox card = new VBox(6, label, value);

        card.setPadding(new Insets(12));

        card.setStyle(
                "-fx-background-color: #FFFFFF;"
                + "-fx-border-color: #E2E8F0;"
                + "-fx-border-radius: 8;"
                + "-fx-background-radius: 8;");

        card.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(card, Priority.ALWAYS);

        return card;
    }

    private void refreshMachines() {

        MachineSnapshot previous =
                machines.getSelectionModel().getSelectedItem();

        String selectedId = previous == null
                ? null : previous.clientId();

        String query = search.getText() == null
                ? ""
                : search.getText().trim()
                        .toLowerCase(Locale.ROOT);

        var snapshots = registry.snapshots();

        machines.getItems().setAll(
                snapshots.stream()
                        .filter(machine -> matches(machine, query))
                        .toList());

        if (selectedId != null) {
            for (MachineSnapshot machine : machines.getItems()) {
                if (selectedId.equals(machine.clientId())) {
                    machines.getSelectionModel().select(machine);
                    break;
                }
            }
        }

        String active = service.selectedClientId();

        if (active != null) {
            boolean available = snapshots.stream()
                    .anyMatch(machine ->
                            active.equals(machine.clientId())
                            && machine.status()
                                    != MachineStatus.OFFLINE);

            if (!available) {
                stopRecording(false);
                stopMonitoring();
                status.setText("Máy đã mất kết nối");
            }
        }

        updateButtons();
    }

    private boolean matches(
            MachineSnapshot machine, String query) {

        String searchable =
                machine.hostname() + " "
                + machine.ipAddress() + " "
                + machine.displayStudent() + " "
                + machine.studentId();

        return searchable.toLowerCase(Locale.ROOT)
                .contains(query);
    }

    private void startMonitoring() {

        MachineSnapshot selected =
                machines.getSelectionModel().getSelectedItem();

        if (selected == null
                || selected.status() == MachineStatus.OFFLINE) {
            return;
        }

        try {
            service.startMonitoring(selected.clientId(), qualitySelector.getValue());

            clearPreview();

            selectedLabel.setText(selected.hostname());
            status.setText("Đang chờ luồng hình ảnh...");

        } catch (Exception exception) {

            clearPreview();

            status.setText(
                    "Không thể bắt đầu giám sát");

            Alert alert = new Alert(
                    Alert.AlertType.WARNING);

            alert.setTitle("Live View");

            alert.setHeaderText(
                    "Không thể kết nối máy Client");

            alert.setContentText(exception.getMessage());

            alert.show();
        }

        updateButtons();
    }

    private void stopMonitoring() {

        stopRecording(false);
        service.stopMonitoring();

        clearPreview();

        selectedLabel.setText("Chưa chọn máy");
        status.setText("Đã dừng giám sát");

        updateButtons();
    }

    private void refreshFrame() {

        if (service.selectedClientId() == null) {

            stopRecording(false);
            if (displayedFrame != null) {
                clearPreview();
                status.setText("Đã ngắt luồng giám sát");
            }

            updateButtons();
            return;
        }

        byte[] jpeg = service.latestFrame();

        if (recording != null && jpeg != null) {
            try {
                recordingService.appendFrame(recording, jpeg);
            } catch (IOException | RuntimeException exception) {
                LOG.error("Recording frame could not be written.", exception);
                stopRecording(true);
                showRecordingError(exception.getMessage());
            }
        }

        if (jpeg != null
                && !java.util.Arrays.equals(
                        displayedFrame, jpeg)) {

            Image image = new Image(
                    new ByteArrayInputStream(jpeg));

            if (!image.isError()) {
                preview.setImage(image);
                displayedFrame = jpeg;
                placeholder.setVisible(false);
                status.setText("Đang giám sát");
            }
        }

        LiveViewMetrics metrics = service.metrics();

        fps.setText(String.format(
                Locale.ROOT, "%.1f", metrics.fps()));

        bandwidth.setText(String.format(
                Locale.ROOT, "%.2f",
                metrics.bandwidthMbps()));

        loss.setText(String.format(
                Locale.ROOT, "%.1f%%",
                metrics.packetLossPercent()));
    }

    private void clearPreview() {

        displayedFrame = null;
        preview.setImage(null);
        placeholder.setVisible(true);

        fps.setText("0.0");
        bandwidth.setText("0.00");
        loss.setText("0.0%");
    }

    private void updateButtons() {

        MachineSnapshot selected =
                machines.getSelectionModel().getSelectedItem();
        String activeClientId = service.selectedClientId();
        boolean streamMatchesSelection = selected != null
                && selected.clientId().equals(activeClientId);

        start.setDisable(
                selected == null
                || selected.status() == MachineStatus.OFFLINE);

        stop.setDisable(activeClientId == null);
        startRecording.setDisable(recordingService == null
                || teacher == null
                || !streamMatchesSelection
                || service.latestFrame() == null
                || recording != null);
        stopRecording.setDisable(recording == null);
        qualitySelector.setDisable(activeClientId != null || recording != null);
    }

    private void startRecording() {
        String clientId = service.selectedClientId();
        if (recordingService == null || teacher == null || clientId == null
                || service.latestFrame() == null) {
            return;
        }
        try {
            VideoQuality quality = qualitySelector.getValue();
            recording = recordingService.start(teacher, clientId, quality);
            recordingStatus.setText(
                    "ĐANG GHI HÌNH · " + quality.label() + " · 5 FPS");
        } catch (IOException | RuntimeException exception) {
            recordingStatus.setText("Không thể bắt đầu ghi hình.");
            showRecordingError(exception.getMessage());
        }
        updateButtons();
    }

    private void stopRecording(boolean showError) {
        RecordingSession active = recording;
        if (active == null) {
            return;
        }
        recording = null;
        try {
            var path = recordingService.stop(active);
            recordingStatus.setText("Đã lưu: " + path.getFileName());
        } catch (IOException | RuntimeException exception) {
            LOG.error("Could not finalize screen recording {}.", active.recordingId(), exception);
            recordingStatus.setText("Ghi hình thất bại.");
            if (showError) {
                showRecordingError(exception.getMessage());
            }
        }
        updateButtons();
    }

    private void showRecordingError(String message) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.setTitle("Ghi hình");
        alert.setHeaderText("Không thể hoàn tất ghi hình màn hình");
        alert.setContentText(message == null || message.isBlank()
                ? "Đã xảy ra lỗi khi lưu video MP4."
                : message);
        alert.show();
    }

    public void dispose() {

        frameTimer.stop();
        machineTimer.stop();

        stopRecording(false);
        service.stopMonitoring();
        clearPreview();
    }
}