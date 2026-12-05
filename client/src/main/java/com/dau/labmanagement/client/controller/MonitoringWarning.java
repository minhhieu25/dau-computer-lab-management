package com.dau.labmanagement.client.controller;

import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.StageStyle;

import java.util.concurrent.CompletableFuture;

public final class MonitoringWarning {

    private Stage warningStage;
    private Label titleLabel;
    private Label descriptionLabel;
    private volatile boolean recordingActive;

    public CompletableFuture<Void> show() {
        CompletableFuture<Void> result =
                new CompletableFuture<>();

        runOnFx(() -> {
            try {
                if (warningStage == null) {
                    warningStage = new Stage(
                            StageStyle.UNDECORATED);

                    titleLabel = new Label();

                    titleLabel.setStyle(
                            "-fx-text-fill: white;"
                            + "-fx-font-size: 14px;"
                            + "-fx-font-weight: bold;");

                    descriptionLabel = new Label();

                    descriptionLabel.setStyle(
                            "-fx-text-fill: white;"
                            + "-fx-font-size: 12px;");

                    VBox panel = new VBox(
                            5, titleLabel, descriptionLabel);

                    panel.setPadding(new Insets(12, 18, 12, 18));
                    panel.setAlignment(Pos.CENTER);

                    panel.setStyle(
                            "-fx-background-color: #B91C1C;");

                    warningStage.setScene(new Scene(panel));
                    warningStage.setAlwaysOnTop(true);
                    warningStage.setResizable(false);

                    warningStage.setOnCloseRequest(
                            event -> event.consume());
                }

                updateMessage();
                warningStage.show();
                warningStage.sizeToScene();

                Rectangle2D bounds =
                        Screen.getPrimary().getVisualBounds();

                warningStage.setX(
                        bounds.getMaxX()
                        - warningStage.getWidth() - 16);

                warningStage.setY(bounds.getMinY() + 16);

                // Wait until a subsequent JavaFX event cycle.
                Platform.runLater(() -> result.complete(null));

            } catch (RuntimeException exception) {
                result.completeExceptionally(exception);
            }
        });

        return result;
    }

    public void hide() {
        runOnFx(() -> {
            if (warningStage != null) {
                warningStage.hide();
            }
        });
    }

    public void setRecordingActive(boolean recordingActive) {
        this.recordingActive = recordingActive;
        runOnFx(this::updateMessage);
    }

    private void updateMessage() {
        if (titleLabel == null || descriptionLabel == null) {
            return;
        }
        titleLabel.setText(recordingActive
                ? "ĐANG GHI HÌNH MÀN HÌNH"
                : "ĐANG BỊ GIÁM SÁT MÀN HÌNH");
        descriptionLabel.setText(recordingActive
                ? "Giảng viên đang xem và ghi lại màn hình của bạn."
                : "Giảng viên đang xem màn hình của bạn.");
        if (warningStage != null && warningStage.isShowing()) {
            warningStage.sizeToScene();
        }
    }

    private static void runOnFx(Runnable action) {
        if (Platform.isFxApplicationThread()) {
            action.run();
        } else {
            Platform.runLater(action);
        }
    }
}