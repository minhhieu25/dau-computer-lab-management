package com.dau.labmanagement.server.controller;

import com.dau.labmanagement.server.model.service.dashboard.MachineSnapshot;
import com.dau.labmanagement.server.model.service.dashboard.MachineStatus;
import com.dau.labmanagement.server.model.service.filedistribution.FileDistributionService;
import com.dau.labmanagement.server.model.service.filedistribution.FileTransferSnapshot;
import com.dau.labmanagement.server.model.service.filedistribution.FileTransferStatus;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.beans.property.ReadOnlyDoubleWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.util.Duration;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** JavaFX controls for selecting recipients and monitoring SC-010 transfers. */
public final class FileDistributionView extends VBox {

    private final FileDistributionService service;
    private final Map<String, CheckBox> recipientChecks = new LinkedHashMap<>();
    private List<RecipientKey> previousRecipientKeys = List.of();
    private final VBox recipientPane = new VBox(8);
    private final Label selectedFileLabel = new Label("Chưa chọn file");
    private final Label recipientHint = new Label();
    private final Label messageLabel = new Label();
    private final ProgressBar totalProgressBar = new ProgressBar(0);
    private final Label totalProgressLabel = new Label("Tổng tiến độ: 0.0% · 0.00 Mbps");
    private final Button sendButton = new Button("Phát tài liệu");
    private final TableView<FileTransferSnapshot> progressTable = new TableView<>();
    private final Timeline refreshTimer;

    private Path selectedFile;

    public FileDistributionView(FileDistributionService service) {
        this.service = Objects.requireNonNull(service, "service");
        setSpacing(14);

        Label fileHeading = new Label("Tài liệu cần phát");
        fileHeading.getStyleClass().add("section-title");
        selectedFileLabel.setWrapText(true);
        selectedFileLabel.getStyleClass().add("muted");

        Button chooseButton = new Button("Chọn file");
        chooseButton.getStyleClass().add("primary-button");
        chooseButton.setOnAction(event -> chooseFile());

        HBox fileControls = new HBox(14, selectedFileLabel, chooseButton);
        fileControls.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(selectedFileLabel, Priority.ALWAYS);

        VBox fileCard = new VBox(10, fileHeading, fileControls);
        fileCard.getStyleClass().add("surface");

        Label recipientHeading = new Label("Máy nhận");
        recipientHeading.getStyleClass().add("section-title");
        recipientHint.getStyleClass().add("muted");
        recipientHint.setWrapText(true);
        recipientPane.setPadding(new Insets(2));
        ScrollPane recipientScroll = new ScrollPane(recipientPane);
        recipientScroll.setFitToWidth(true);
        recipientScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        recipientScroll.setStyle(
                "-fx-background-color: transparent; -fx-background: transparent;");
        VBox.setVgrow(recipientScroll, Priority.ALWAYS);
        VBox recipients = new VBox(10, recipientHeading, recipientHint, recipientScroll);
        recipients.getStyleClass().add("surface");
        recipients.setPrefWidth(300);
        recipients.setMinWidth(240);
        HBox.setHgrow(recipients, Priority.NEVER);

        Label progressHeading = new Label("Tiến độ phát theo từng máy");
        progressHeading.getStyleClass().add("section-title");
        configureProgressTable();
        totalProgressBar.setPrefWidth(200);
        HBox totalProgress = new HBox(10, totalProgressBar, totalProgressLabel);
        totalProgress.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(totalProgressBar, Priority.ALWAYS);
        VBox progress = new VBox(10, progressHeading, totalProgress, progressTable);
        progress.getStyleClass().add("surface");
        HBox.setHgrow(progress, Priority.ALWAYS);
        VBox.setVgrow(progressTable, Priority.ALWAYS);

        HBox transferDetails = new HBox(14, recipients, progress);
        VBox.setVgrow(transferDetails, Priority.ALWAYS);

        messageLabel.setWrapText(true);
        messageLabel.setStyle("-fx-text-fill: #B91C1C;");
        sendButton.getStyleClass().add("primary-button");
        sendButton.setDisable(true);
        sendButton.setOnAction(event -> startTransfer());
        HBox actions = new HBox(12, sendButton, messageLabel);
        actions.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(messageLabel, Priority.ALWAYS);

        getChildren().addAll(fileCard, transferDetails, actions);

        refreshTimer = new Timeline(new KeyFrame(
                Duration.millis(500), event -> refresh()));
        refreshTimer.setCycleCount(Timeline.INDEFINITE);
        sceneProperty().addListener((observable, oldScene, newScene) -> {
            if (newScene == null) {
                refreshTimer.stop();
            } else {
                refresh();
                refreshTimer.play();
            }
        });
        refresh();
    }

    private void configureProgressTable() {
        TableColumn<FileTransferSnapshot, String> machineColumn =
                new TableColumn<>("Máy / MSSV");
        machineColumn.setCellValueFactory(cell -> new ReadOnlyStringWrapper(
                displayMachine(cell.getValue())));
        machineColumn.setPrefWidth(150);

        TableColumn<FileTransferSnapshot, Number> progressColumn =
                new TableColumn<>("Hoàn thành");
        progressColumn.setCellValueFactory(cell -> new ReadOnlyDoubleWrapper(
                cell.getValue().percentComplete()));
        progressColumn.setCellFactory(column -> new ProgressCell());
        progressColumn.setPrefWidth(160);

        TableColumn<FileTransferSnapshot, String> bytesColumn =
                new TableColumn<>("Đã gửi");
        bytesColumn.setCellValueFactory(cell -> new ReadOnlyStringWrapper(
                formatBytes(cell.getValue().bytesSent()) + " / "
                        + formatBytes(cell.getValue().totalBytes())));
        bytesColumn.setPrefWidth(150);

        TableColumn<FileTransferSnapshot, String> speedColumn =
                new TableColumn<>("Tốc độ");
        speedColumn.setCellValueFactory(cell -> new ReadOnlyStringWrapper(
                String.format(Locale.ROOT, "%.2f Mbps", cell.getValue().speedMbps())));
        speedColumn.setPrefWidth(105);

        TableColumn<FileTransferSnapshot, String> etaColumn = new TableColumn<>("ETA");
        etaColumn.setCellValueFactory(cell -> new ReadOnlyStringWrapper(
                formatEta(cell.getValue().etaSeconds())));
        etaColumn.setPrefWidth(75);

        TableColumn<FileTransferSnapshot, String> statusColumn =
                new TableColumn<>("Trạng thái");
        statusColumn.setCellValueFactory(cell -> new ReadOnlyStringWrapper(
                formatStatus(cell.getValue())));
        statusColumn.setPrefWidth(180);

        progressTable.getColumns().setAll(List.of(
                machineColumn, progressColumn, bytesColumn,
                speedColumn, etaColumn, statusColumn));
        progressTable.setPlaceholder(new Label("Chưa có lượt phát tài liệu."));
        progressTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        progressTable.setMinHeight(240);
    }

    private void chooseFile() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Chọn tài liệu cần phát");
        File file = chooser.showOpenDialog(
                getScene() == null ? null : getScene().getWindow());
        if (file != null) {
            selectedFile = file.toPath();
            try {
                selectedFileLabel.setText(file.getName() + " · "
                        + formatBytes(Files.size(selectedFile)));
                messageLabel.setText("");
            } catch (IOException exception) {
                selectedFile = null;
                selectedFileLabel.setText("Không thể đọc thông tin file đã chọn.");
                messageLabel.setText(exception.getMessage());
            }
            updateSendButton();
        }
    }

    private void startTransfer() {
        if (selectedFile == null) {
            return;
        }
        List<String> selectedClients = recipientChecks.entrySet().stream()
                .filter(entry -> entry.getValue().isSelected())
                .map(Map.Entry::getKey)
                .toList();
        try {
            service.startTransfer(selectedFile, selectedClients);
            messageLabel.setText("");
            updateSendButton();
            refreshProgress();
        } catch (IOException | IllegalArgumentException | IllegalStateException exception) {
            messageLabel.setText(exception.getMessage() == null
                    ? "Không thể bắt đầu phát tài liệu." : exception.getMessage());
            updateSendButton();
        }
    }

    private void refresh() {
        refreshRecipients();
        refreshProgress();
        updateSendButton();
    }

    private void refreshRecipients() {
        List<MachineSnapshot> machines = service.recipientMachines();
        long eligibleCount = machines.stream().filter(service::canReceive).count();
        recipientHint.setText(machines.isEmpty()
                ? "Chưa có máy Client kết nối đến Server."
                : eligibleCount + " máy đủ điều kiện; máy ngoại tuyến hoặc chưa đăng nhập bị vô hiệu hóa.");
        List<RecipientKey> recipientKeys = machines.stream()
                .map(machine -> new RecipientKey(
                        machine.clientId(),
                        machine.hostname(),
                        machine.ipAddress(),
                        machine.seatLabel(),
                        machine.studentId(),
                        machine.studentName(),
                        machine.status(),
                        service.canReceive(machine)))
                .toList();
        if (recipientKeys.equals(previousRecipientKeys)) {
            return;
        }

        Map<String, Boolean> selected = new LinkedHashMap<>();
        recipientChecks.forEach((clientId, checkBox) ->
                selected.put(clientId, checkBox.isSelected()));
        previousRecipientKeys = List.copyOf(recipientKeys);
        recipientChecks.clear();
        recipientPane.getChildren().clear();
        for (MachineSnapshot machine : machines) {
            boolean eligible = service.canReceive(machine);
            String name = machine.hostname() == null || machine.hostname().isBlank()
                    ? machine.clientId() : machine.hostname();
            CheckBox checkBox = new CheckBox(name);
            checkBox.setWrapText(true);
            checkBox.setDisable(!eligible);
            checkBox.setSelected(eligible
                    && selected.getOrDefault(machine.clientId(), false));
            checkBox.setMaxWidth(Double.MAX_VALUE);
            checkBox.setOnAction(event -> updateSendButton());
            recipientChecks.put(machine.clientId(), checkBox);
            recipientPane.getChildren().add(recipientCard(machine, checkBox, eligible));
        }
    }

    private static VBox recipientCard(
            MachineSnapshot machine, CheckBox checkBox, boolean eligible) {
        String color = machine.status().getColor();
        Label status = new Label("Trạng thái máy: " + machine.status().getLabel());
        status.setStyle("-fx-text-fill: " + color + "; -fx-font-weight: bold;");
        status.setWrapText(true);
        Label availability = new Label(recipientAvailability(machine, eligible));
        availability.getStyleClass().add("muted");
        availability.setWrapText(true);

        Label seat = new Label(
                "Ghế máy: " + fallback(machine.seatLabel(), "Chưa gán"));
        Label ip = new Label("IP: " + fallback(machine.ipAddress(), "—"));
        Label student = new Label(machine.displayStudent());
        Label studentId = new Label("MSSV: " + fallback(machine.studentId(), "—"));
        for (Label detail : List.of(seat, ip, student, studentId)) {
            detail.getStyleClass().add("muted");
            detail.setWrapText(true);
        }
        student.setStyle("-fx-font-weight: bold; -fx-text-fill: #1F2937;");

        checkBox.setMaxWidth(Double.MAX_VALUE);
        checkBox.setMinWidth(0);
        VBox card = new VBox(6, checkBox, status, availability, seat, ip, student, studentId);
        card.setPadding(new Insets(9));
        card.setMaxWidth(Double.MAX_VALUE);
        card.setMinWidth(0);
        card.setStyle(
                "-fx-background-color: white;" +
                "-fx-background-radius: 8;" +
                "-fx-border-radius: 8;" +
                "-fx-border-width: 1 1 1 4;" +
                "-fx-border-color: #E2E8F0 #E2E8F0 #E2E8F0 " + color + ";");
        return card;
    }

    private static String recipientAvailability(
            MachineSnapshot machine, boolean eligible) {
        if (eligible) {
            return "Sẵn sàng nhận tài liệu";
        }
        if (machine.status() == MachineStatus.OFFLINE) {
            return "Không thể chọn: máy đang ngoại tuyến";
        }
        if (machine.studentId() == null || machine.studentId().isBlank()) {
            return "Không thể chọn: chưa có sinh viên đăng nhập";
        }
        return "Không thể chọn: kết nối sinh viên chưa xác thực";
    }

    private void refreshProgress() {
        List<FileTransferSnapshot> snapshots = service.snapshots();
        progressTable.getItems().setAll(snapshots);
        double totalBytes = snapshots.stream()
                .mapToDouble(FileTransferSnapshot::totalBytes)
                .sum();
        double bytesSent = snapshots.stream()
                .mapToDouble(FileTransferSnapshot::bytesSent)
                .sum();
        double percent = snapshots.isEmpty()
                ? 0
                : totalBytes == 0
                        ? snapshots.stream()
                                .mapToDouble(FileTransferSnapshot::percentComplete)
                                .average()
                                .orElse(0)
                        : bytesSent * 100.0 / totalBytes;
        double speedMbps = snapshots.stream()
                .mapToDouble(FileTransferSnapshot::speedMbps)
                .sum();
        totalProgressBar.setProgress(percent / 100.0);
        totalProgressLabel.setText(String.format(
                Locale.ROOT, "Tổng tiến độ: %.1f%% · %.2f Mbps", percent, speedMbps));
    }

    private void updateSendButton() {
        boolean hasRecipient = recipientChecks.values().stream()
                .anyMatch(CheckBox::isSelected);
        sendButton.setDisable(selectedFile == null
                || !hasRecipient
                || service.isBatchActive());
        long selectedCount = recipientChecks.values().stream()
                .filter(CheckBox::isSelected)
                .count();
        sendButton.setText(selectedCount == 0
                ? "Phát tài liệu"
                : "Phát tới " + selectedCount + " máy");
    }

    private static String displayMachine(FileTransferSnapshot snapshot) {
        String machine = snapshot.hostname() == null || snapshot.hostname().isBlank()
                ? snapshot.clientId() : snapshot.hostname();
        return snapshot.studentId() == null
                ? machine : machine + " · " + snapshot.studentId();
    }

    private static String fallback(String value, String defaultValue) {
        return value == null || value.isBlank() ? defaultValue : value;
    }

    private static String formatBytes(long bytes) {
        return String.format(Locale.ROOT, "%.2f MB", bytes / (1024.0 * 1024.0));
    }

    private static String formatEta(Long seconds) {
        if (seconds == null) {
            return "—";
        }
        long minutes = seconds / 60;
        return String.format(Locale.ROOT, "%d:%02d", minutes, seconds % 60);
    }

    private static String formatStatus(FileTransferSnapshot snapshot) {
        if (snapshot.message() != null && !snapshot.message().isBlank()) {
            return snapshot.status() + ": " + snapshot.message();
        }
        return switch (snapshot.status()) {
            case WAITING -> "Đang chờ";
            case SENDING -> "Đang gửi";
            case AWAITING_CONFIRMATION -> "Đang chờ xác nhận";
            case COMPLETED -> "Hoàn tất";
            case REJECTED -> "Bị từ chối";
            case FAILED -> "Thất bại";
        };
    }

    private record RecipientKey(
            String clientId,
            String hostname,
            String ipAddress,
            String seatLabel,
            String studentId,
            String studentName,
            MachineStatus status,
            boolean eligible) {
    }

    private static final class ProgressCell extends TableCell<FileTransferSnapshot, Number> {

        @Override
        protected void updateItem(Number value, boolean empty) {
            super.updateItem(value, empty);
            if (empty || value == null) {
                setGraphic(null);
                setText(null);
                return;
            }
            double percent = value.doubleValue();
            ProgressBar bar = new ProgressBar(percent / 100.0);
            bar.setMaxWidth(Double.MAX_VALUE);
            HBox row = new HBox(6, bar, new Label(
                    String.format(Locale.ROOT, "%.1f%%", percent)));
            row.setAlignment(Pos.CENTER_LEFT);
            HBox.setHgrow(bar, Priority.ALWAYS);
            setGraphic(row);
            setText(null);
        }
    }
}
