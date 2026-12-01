package com.dau.labmanagement.client.controller;

import javafx.animation.AnimationTimer;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.stage.Stage;

import java.io.ByteArrayInputStream;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/** Full-screen lecture viewer with safe restoration of the Client shell. */
public final class ProjectionFocusView {

    private final Stage stage;
    private final Parent originalContent;

    private final StackPane root = new StackPane();
    private final BorderPane overlay = new BorderPane();

    private final ImageView imageView = new ImageView();

    private final Label waitingLabel =
            new Label("Đang chờ hình ảnh từ giảng viên...");

    private final Label streamStatus =
            new Label("Đang kết nối luồng trình chiếu");

    private final AtomicReference<byte[]> latestFrame =
            new AtomicReference<>();

    private final AnimationTimer renderTimer;

    private volatile boolean requestedActive;

    private boolean visible;
    private boolean previousFullscreen;
    private boolean previousDisabled;

    private long lastFrameAt;

    public ProjectionFocusView(Stage stage, Parent originalContent) {

        this.stage = Objects.requireNonNull(stage);
        this.originalContent = Objects.requireNonNull(originalContent);

        overlay.setStyle("-fx-background-color: #0F172A;");

        Label title = new Label("GIẢNG VIÊN ĐANG TRÌNH CHIẾU");

        title.setStyle(
                "-fx-text-fill: white;"
                + "-fx-font-size: 16px;"
                + "-fx-font-weight: bold;");

        Label badge = new Label("FOCUS MODE");

        badge.setStyle(
                "-fx-text-fill: #BFDBFE;"
                + "-fx-background-color: #1E40AF;"
                + "-fx-background-radius: 5;"
                + "-fx-padding: 7 12;");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox header = new HBox(12, title, spacer, badge);

        header.setAlignment(Pos.CENTER_LEFT);
        header.setPadding(new Insets(14, 20, 14, 20));
        header.setStyle("-fx-background-color: #1E293B;");

        imageView.setPreserveRatio(true);
        imageView.setSmooth(true);

        waitingLabel.setStyle(
                "-fx-text-fill: #CBD5E1;"
                + "-fx-font-size: 20px;");

        waitingLabel.setWrapText(true);

        StackPane viewer = new StackPane(
                imageView, waitingLabel);

        viewer.setPadding(new Insets(12));
        viewer.setMinSize(0, 0);

        imageView.fitWidthProperty().bind(
                viewer.widthProperty().subtract(24));

        imageView.fitHeightProperty().bind(
                viewer.heightProperty().subtract(24));

        streamStatus.setStyle("-fx-text-fill: #94A3B8;");

        Label safetyHint = new Label(
                "Esc: thoát toàn màn hình khi cần thiết");

        safetyHint.setStyle("-fx-text-fill: #94A3B8;");

        Region footerSpacer = new Region();
        HBox.setHgrow(footerSpacer, Priority.ALWAYS);

        HBox footer = new HBox(
                12, streamStatus, footerSpacer, safetyHint);

        footer.setAlignment(Pos.CENTER_LEFT);
        footer.setPadding(new Insets(12, 20, 12, 20));
        footer.setStyle("-fx-background-color: #1E293B;");

        overlay.setTop(header);
        overlay.setCenter(viewer);
        overlay.setBottom(footer);

        overlay.setVisible(false);
        overlay.setManaged(false);
        overlay.setFocusTraversable(true);

        root.getChildren().addAll(originalContent, overlay);

        renderTimer = new AnimationTimer() {
            @Override
            public void handle(long now) {

                byte[] data = latestFrame.getAndSet(null);

                if (data != null) {

                    Image image = new Image(
                            new ByteArrayInputStream(data),
                            0, 0, true, true);

                    if (!image.isError()) {
                        imageView.setImage(image);
                        waitingLabel.setVisible(false);

                        streamStatus.setText(
                                "Đang nhận bài giảng trực tiếp");

                        lastFrameAt = now;
                    }
                }

                if (lastFrameAt != 0
                        && now - lastFrameAt > 3_000_000_000L) {

                    streamStatus.setText(
                            "Tín hiệu hình ảnh bị gián đoạn");

                    waitingLabel.setText(
                            "Đang chờ khôi phục hình ảnh...");

                    waitingLabel.setVisible(true);
                    imageView.setImage(null);
                }
            }
        };
    }

    public Parent root() {
        return root;
    }

    /** Non-blocking callback invoked by the network runtime. */
    public void setActive(boolean active) {

        requestedActive = active;

        if (!active) {
            latestFrame.set(null);
        }

        Platform.runLater(() -> applyActive(requestedActive));
    }

    /** Retains only the newest frame to avoid flooding the FX queue. */
    public void acceptFrame(byte[] frame) {
        if (requestedActive && frame != null) {
            latestFrame.set(frame);
        }
    }

    private void applyActive(boolean active) {

        if (visible == active) {
            return;
        }

        visible = active;

        if (active) {

            previousFullscreen = stage.isFullScreen();
            previousDisabled = originalContent.isDisable();

            originalContent.setDisable(true);

            imageView.setImage(null);
            waitingLabel.setText(
                    "Đang chờ hình ảnh từ giảng viên...");

            waitingLabel.setVisible(true);
            lastFrameAt = 0;

            streamStatus.setText(
                    "Đang kết nối luồng trình chiếu");

            overlay.setManaged(true);
            overlay.setVisible(true);

            stage.setFullScreen(true);
            overlay.requestFocus();

            renderTimer.start();

        } else {

            renderTimer.stop();
            latestFrame.set(null);
            imageView.setImage(null);

            overlay.setVisible(false);
            overlay.setManaged(false);

            originalContent.setDisable(previousDisabled);

            stage.setFullScreen(previousFullscreen);

            originalContent.requestFocus();
        }
    }
}
