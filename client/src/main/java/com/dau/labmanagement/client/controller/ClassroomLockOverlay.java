package com.dau.labmanagement.client.controller;

import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

public final class ClassroomLockOverlay {

    private final StackPane root;
    private final Node content;
    private final StackPane overlay = new StackPane();
    private final Label message = new Label();

    private final AtomicLong revision = new AtomicLong();

    public ClassroomLockOverlay(
            StackPane root, Node content) {

        this.root = root;
        this.content = content;

        Label icon = new Label("🔒");
        icon.setStyle(
                "-fx-font-size: 56px;"
                + "-fx-text-fill: white;");

        Label title = new Label("MÁY TÍNH ĐANG BỊ KHÓA");
        title.setStyle(
                "-fx-font-size: 30px;"
                + "-fx-font-weight: bold;"
                + "-fx-text-fill: white;");

        message.setWrapText(true);
        message.setMaxWidth(700);
        message.setAlignment(Pos.CENTER);
        message.setStyle(
                "-fx-font-size: 22px;"
                + "-fx-text-fill: #E2E8F0;");

        Label status = new Label(
                "Đang chờ giảng viên mở khóa...");

        status.setStyle(
                "-fx-font-size: 15px;"
                + "-fx-text-fill: #94A3B8;");

        VBox panel = new VBox(
                22, icon, title, message, status);

        panel.setAlignment(Pos.CENTER);
        panel.setPadding(new Insets(30));

        overlay.setStyle("-fx-background-color: black;");
        overlay.getChildren().add(panel);
        overlay.setFocusTraversable(true);

        overlay.setVisible(false);
        overlay.setManaged(false);

        root.getChildren().add(overlay);
    }

    public void apply(boolean locked, String notice) {
        long token = revision.incrementAndGet();

        Runnable update = () -> {
            if (revision.get() != token) {
                return;
            }

            if (locked) {
                message.setText(
                        notice == null || notice.isBlank()
                                ? "Vui lòng tập trung nghe giảng."
                                : notice);

                content.setDisable(true);

                overlay.setManaged(true);
                overlay.setVisible(true);
                overlay.toFront();
                overlay.requestFocus();

            } else {
                overlay.setVisible(false);
                overlay.setManaged(false);
                content.setDisable(false);
            }
        };

        if (Platform.isFxApplicationThread()) {
            update.run();
            return;
        }

        FutureTask<Void> task =
                new FutureTask<>(update, null);

        Platform.runLater(task);

        try {
            task.get(3, TimeUnit.SECONDS);

        } catch (Exception exception) {
            revision.compareAndSet(token, token + 1);
            task.cancel(false);

            Platform.runLater(() -> {
                if (revision.get() == token + 1) {
                    overlay.setVisible(false);
                    overlay.setManaged(false);
                    content.setDisable(false);
                }
            });

            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }

            throw new IllegalStateException(
                    "Cannot update classroom overlay",
                    exception);
        }
    }
}