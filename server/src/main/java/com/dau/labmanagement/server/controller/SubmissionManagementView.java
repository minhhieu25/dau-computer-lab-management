package com.dau.labmanagement.server.controller;

import com.dau.labmanagement.server.model.entity.SubmissionSessionProgress;
import com.dau.labmanagement.server.model.service.LoginSession;
import com.dau.labmanagement.server.model.service.SubmissionService;
import com.dau.labmanagement.server.model.service.dashboard.MachineSessionRegistry;
import com.dau.labmanagement.server.model.service.dashboard.MachineSnapshot;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

import java.util.HashSet;
import java.util.Set;

/** Teacher controls and live progress for a homework collection round. */
final class SubmissionManagementView extends VBox {
    private final LoginSession teacher;
    private final MachineSessionRegistry machines;
    private final SubmissionService service;
    private final ListView<MachineSnapshot> machineList = new ListView<>();
    private final ListView<SubmissionSessionProgress> sessions = new ListView<>();
    private final Set<String> selected = new HashSet<>();
    private final TextField name = new TextField();
    private final Label feedback = new Label();
    private final Timeline refresh;

    SubmissionManagementView(LoginSession teacher, MachineSessionRegistry machines, SubmissionService service) {
        super(10);
        this.teacher = teacher;
        this.machines = machines;
        this.service = service;
        getStyleClass().add("surface");
        Label heading = new Label("Thu bài tập");
        heading.getStyleClass().add("section-title");
        name.setPromptText("Tên đợt thu (ví dụ: Bài tập chương 3)");
        Button start = new Button("Bắt đầu thu trên máy đã chọn");
        start.getStyleClass().add("primary-button");
        start.setOnAction(event -> startCollection());
        Button finish = new Button("Kết thúc đợt thu đã chọn");
        finish.setOnAction(event -> {
            SubmissionSessionProgress selectedSession = sessions.getSelectionModel().getSelectedItem();
            if (selectedSession == null) {
                feedback.setText("Chọn một đợt thu trước.");
                return;
            }
            try {
                service.finishCollection(teacher, selectedSession.submissionSessionId());
                feedback.setText("Đã kết thúc đợt thu.");
                reload();
            } catch (RuntimeException exception) { feedback.setText(exception.getMessage()); }
        });
        machineList.setCellFactory(list -> new ListCell<>() {
            private final CheckBox check = new CheckBox();
            {
                check.setOnAction(event -> {
                    MachineSnapshot item = getItem();
                    if (item != null) {
                        if (check.isSelected()) selected.add(item.clientId());
                        else selected.remove(item.clientId());
                    }
                });
            }
            @Override protected void updateItem(MachineSnapshot item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) setGraphic(null);
                else {
                    check.setText(item.hostname() + " · " + item.ipAddress() + " · "
                            + (item.studentId() == null ? "Chưa đăng nhập" : item.studentId()));
                    check.setSelected(selected.contains(item.clientId()));
                    check.setDisable(item.studentId() == null || item.studentId().isBlank());
                    setGraphic(check);
                }
            }
        });
        sessions.setPlaceholder(new Label("Chưa có đợt thu."));
        machineList.setPrefHeight(190);
        sessions.setPrefHeight(180);
        feedback.getStyleClass().add("muted");
        HBox buttons = new HBox(8, start, finish);
        getChildren().addAll(heading, new Label("Chọn máy sinh viên"), machineList,
                name, buttons, new Label("Đợt thu và tiến độ"), sessions, feedback);
        VBox.setVgrow(sessions, Priority.ALWAYS);
        setPadding(new Insets(16));
        refresh = new Timeline(new KeyFrame(Duration.seconds(2), event -> reload()));
        refresh.setCycleCount(Timeline.INDEFINITE);
        refresh.play();
        sceneProperty().addListener((obs, old, scene) -> { if (scene == null) refresh.stop(); });
        reload();
    }

    private void startCollection() {
        try {
            SubmissionService.StartResult result =
                    service.start(teacher, name.getText(), selected.stream().toList());
            feedback.setText("Đợt thu #" + result.sessionId() + ": đã gửi lệnh tới "
                    + result.dispatchedCount() + "/" + result.targetCount() + " máy; "
                    + result.failedCount() + " máy không nhận được lệnh.");
            name.clear();
            reload();
        } catch (RuntimeException exception) {
            feedback.setText(exception.getMessage());
        }
    }

    private void reload() {
        Set<String> now = new HashSet<>();
        machines.snapshots().forEach(snapshot -> now.add(snapshot.clientId()));
        selected.retainAll(now);
        machineList.setItems(FXCollections.observableArrayList(machines.snapshots()));
        try { sessions.setItems(FXCollections.observableArrayList(service.progress(teacher))); }
        catch (RuntimeException exception) { feedback.setText("Không thể tải tiến độ: " + exception.getMessage()); }
    }
}
