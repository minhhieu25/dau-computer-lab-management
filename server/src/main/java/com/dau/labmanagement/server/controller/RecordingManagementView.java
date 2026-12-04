package com.dau.labmanagement.server.controller;

import com.dau.labmanagement.server.model.entity.RecordingFileRow;
import com.dau.labmanagement.server.model.entity.RecordingLogEntry;
import com.dau.labmanagement.server.model.service.LoginSession;
import com.dau.labmanagement.server.model.service.RecordingManagementService;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.awt.Desktop;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.format.DateTimeFormatter;

/** SC-013 admin screen: recording list, replay, delete, retention and log. */
final class RecordingManagementView extends VBox {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private final LoginSession session;
    private final RecordingManagementService service;
    private final TableView<RecordingFileRow> files = new TableView<>();
    private final TableView<RecordingLogEntry> logs = new TableView<>();
    private final Spinner<Integer> retention = new Spinner<>(1, 3650, 30);
    private final Label feedback = new Label();

    RecordingManagementView(LoginSession session, RecordingManagementService service) {
        super(10);
        this.session = session;
        this.service = service;
        getStyleClass().add("surface");
        setPadding(new Insets(16));

        Label heading = new Label("Quản lý file ghi hình");
        heading.getStyleClass().add("section-title");

        Button refresh = new Button("Làm mới");
        refresh.setOnAction(event -> reload());
        Button view = new Button("Xem lại");
        view.setOnAction(event -> viewSelected());
        Button delete = new Button("Xóa");
        delete.setOnAction(event -> deleteSelected());

        files.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        files.setPlaceholder(new Label("Chưa có bản ghi."));
        files.getColumns().add(fileColumn("Tên file", row -> row.fileName()));
        files.getColumns().add(fileColumn("Bắt đầu", row -> row.startedAt() == null ? "—" : TIME.format(row.startedAt())));
        files.getColumns().add(fileColumn("Kích thước", row -> formatSize(row.fileSizeBytes())));
        files.getColumns().add(fileColumn("Trạng thái", row -> row.status()));
        files.getColumns().add(fileColumn("Hết hạn", row -> row.expiresAt() == null ? "—" : TIME.format(row.expiresAt())));
        VBox.setVgrow(files, Priority.ALWAYS);

        retention.setEditable(true);
        retention.setPrefWidth(110);
        Button saveRetention = new Button("Lưu thời hạn");
        saveRetention.getStyleClass().add("primary-button");
        saveRetention.setOnAction(event -> saveRetention());
        HBox retentionRow = new HBox(8,
                new Label("Số ngày lưu (mặc định 30):"), retention, saveRetention);

        logs.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        logs.setPlaceholder(new Label("Chưa có nhật ký."));
        logs.getColumns().add(logColumn("Thời điểm", entry -> entry.createdAt() == null ? "—" : TIME.format(entry.createdAt())));
        logs.getColumns().add(logColumn("Người thực hiện", entry -> entry.username()));
        logs.getColumns().add(logColumn("Hành động", entry -> entry.action()));
        logs.getColumns().add(logColumn("File", entry -> entry.fileName()));
        logs.setPrefHeight(190);

        feedback.getStyleClass().add("muted");
        getChildren().addAll(heading, new HBox(8, refresh, view, delete),
                files, retentionRow, new Label("Nhật ký thao tác"), logs, feedback);

        reload();
    }

    private TableColumn<RecordingFileRow, String> fileColumn(
            String title, java.util.function.Function<RecordingFileRow, String> value) {
        TableColumn<RecordingFileRow, String> column = new TableColumn<>(title);
        column.setCellValueFactory(data -> new SimpleStringProperty(value.apply(data.getValue())));
        return column;
    }

    private TableColumn<RecordingLogEntry, String> logColumn(
            String title, java.util.function.Function<RecordingLogEntry, String> value) {
        TableColumn<RecordingLogEntry, String> column = new TableColumn<>(title);
        column.setCellValueFactory(data -> new SimpleStringProperty(value.apply(data.getValue())));
        return column;
    }

    private void reload() {
        try {
            files.setItems(FXCollections.observableArrayList(service.list(session)));
            logs.setItems(FXCollections.observableArrayList(service.logs(session)));
            retention.getValueFactory().setValue(service.retentionDays(session));
            feedback.setText("Đang hiển thị " + files.getItems().size() + " bản ghi.");
        } catch (RuntimeException exception) {
            feedback.setText(exception.getMessage());
        }
    }

    private void viewSelected() {
        RecordingFileRow selected = files.getSelectionModel().getSelectedItem();
        if (selected == null) {
            feedback.setText("Chọn một bản ghi để xem lại.");
            return;
        }
        try {
            RecordingFileRow file = service.markViewed(session, selected.recordingFileId());
            Path path = Path.of(file.filePath());
            if (!Files.isRegularFile(path)) {
                feedback.setText("File không còn trên ổ đĩa: " + path);
                return;
            }
            Desktop.getDesktop().open(new File(file.filePath()));
            reload();
        } catch (Exception exception) {
            feedback.setText("Không thể mở file: " + exception.getMessage());
        }
    }

    private void deleteSelected() {
        RecordingFileRow selected = files.getSelectionModel().getSelectedItem();
        if (selected == null) {
            feedback.setText("Chọn một bản ghi để xóa.");
            return;
        }
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION,
                "Xóa bản ghi " + selected.fileName() + "?", ButtonType.YES, ButtonType.NO);
        alert.setHeaderText("Xác nhận xóa");
        if (alert.showAndWait().filter(ButtonType.YES::equals).isEmpty()) {
            return;
        }
        try {
            service.delete(session, selected.recordingFileId());
            reload();
            feedback.setText("Đã xóa bản ghi.");
        } catch (RuntimeException exception) {
            feedback.setText(exception.getMessage());
        }
    }

    private void saveRetention() {
        try {
            service.setRetentionDays(session, retention.getValue());
            reload();
            feedback.setText("Đã lưu thời hạn lưu " + retention.getValue() + " ngày.");
        } catch (RuntimeException exception) {
            feedback.setText(exception.getMessage());
        }
    }

    private static String formatSize(Long bytes) {
        if (bytes == null) {
            return "—";
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format("%.1f KB", bytes / 1024.0);
        }
        return String.format("%.1f MB", bytes / (1024.0 * 1024.0));
    }
}
