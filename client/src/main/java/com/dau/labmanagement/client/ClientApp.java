package com.dau.labmanagement.client;

import com.dau.labmanagement.client.controller.ClientShellController;
import com.dau.labmanagement.client.controller.MonitoringWarning;
import com.dau.labmanagement.client.controller.ProjectionFocusView;
import com.dau.labmanagement.client.model.net.ClientNetworkRuntime;
import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Stage;
import javafx.scene.layout.StackPane;
import com.dau.labmanagement.client.controller.ClassroomLockOverlay;
import com.dau.labmanagement.client.model.service.WindowsInputBlocker;

import java.io.IOException;

/** JavaFX entry point for the client shell and network runtime. */
public final class ClientApp extends Application {

    private ClientNetworkRuntime networkRuntime;
    private WindowsInputBlocker inputBlocker;

    @Override
    public void start(Stage stage) throws IOException {
        FXMLLoader loader = new FXMLLoader(
                ClientApp.class.getResource("/fxml/client-shell.fxml"));
        Parent root = loader.load();
        ClientShellController controller = loader.getController();
        inputBlocker = new WindowsInputBlocker();
        networkRuntime = new ClientNetworkRuntime(controller::setNetworkStatus);
        controller.setLoginAction(networkRuntime::loginStudent);
        networkRuntime.setAuthenticationRequiredConsumer(
                controller::requireAuthentication);

        MonitoringWarning monitoringWarning =
                new MonitoringWarning();

        networkRuntime.setMonitoringWarning(
                monitoringWarning::show,
                monitoringWarning::hide);
        networkRuntime.setRecordingStatusConsumer(
                monitoringWarning::setRecordingActive);

        StackPane shell = new StackPane(root);

        ClassroomLockOverlay lockOverlay =
                new ClassroomLockOverlay(shell, root);

        networkRuntime.setLockOverlay((locked, message) -> {
            if (locked) {
                lockOverlay.apply(true, message);
                try {
                    inputBlocker.setBlocked(
                            WindowsInputBlocker.Reason.CLASSROOM_LOCK, true);
                } catch (RuntimeException exception) {
                    lockOverlay.apply(false, "");
                    throw exception;
                }
            } else {
                inputBlocker.setBlocked(
                        WindowsInputBlocker.Reason.CLASSROOM_LOCK, false);
                lockOverlay.apply(false, message);
            }
        });

        ProjectionFocusView projection =
                new ProjectionFocusView(stage, shell);

        networkRuntime.setProjectionCallbacks(
                active -> {
                    if (active) {
                        projection.setActive(true);
                        try {
                            inputBlocker.setBlocked(
                                    WindowsInputBlocker.Reason.PROJECTION, true);
                        } catch (RuntimeException exception) {
                            projection.setActive(false);
                            throw exception;
                        }
                    } else {
                        inputBlocker.setBlocked(
                                WindowsInputBlocker.Reason.PROJECTION, false);
                        projection.setActive(false);
                    }
                },
                projection::acceptFrame);

        Scene scene = new Scene(projection.root(), 1180, 760);
        scene.getStylesheets().add(ClientApp.class.getResource("/css/client.css").toExternalForm());
        stage.setTitle("DAU Lab Management - Client");
        stage.setMinWidth(960);
        stage.setMinHeight(640);
        stage.setScene(scene);
        stage.show();
        networkRuntime.start();
    }

    @Override
    public void stop() throws IOException {
        IOException failure = null;
        try {
            if (networkRuntime != null) {
                networkRuntime.close();
            }
        } catch (IOException exception) {
            failure = exception;
        }
        try {
            if (inputBlocker != null) {
                inputBlocker.close();
            }
        } catch (RuntimeException exception) {
            if (failure == null) {
                throw exception;
            }
            failure.addSuppressed(exception);
        }
        if (failure != null) {
            throw failure;
        }
    }

    public static void main(String[] args) {
        launch(args);
    }
}
