package com.dau.labmanagement.server.controller;

import com.dau.labmanagement.server.model.service.LoginSession;
import com.dau.labmanagement.server.model.service.authorization.RolePermissionService;
import com.dau.labmanagement.server.model.service.authorization.ServerFeature;

import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * Administrative landing page for SC_004.
 */
public final class AdminDashboardView extends VBox {

    public AdminDashboardView(
            LoginSession session,
            RolePermissionService permissions,
            Consumer<ServerFeature> navigate) {

        Objects.requireNonNull(permissions, "permissions");
        Objects.requireNonNull(navigate, "navigate");

        permissions.requirePermission(
                session, ServerFeature.ADMIN_DASHBOARD);

        setSpacing(16);
        setMaxWidth(Double.MAX_VALUE);

        VBox content = new VBox(18);
        content.setPadding(new Insets(4, 8, 16, 4));

        VBox welcome = new VBox(10);
        welcome.getStyleClass().add("surface");
        welcome.setPadding(new Insets(22));

        Label heading = new Label(
                "Xin chào, " + session.fullName());
        heading.getStyleClass().add("section-title");
        heading.setWrapText(true);

        Label introduction = new Label(
                "Trung tâm quản trị hệ thống phòng máy.");
        introduction.getStyleClass().add("body-text");
        introduction.setWrapText(true);

        Label role = new Label("Vai trò: Admin");
        role.setStyle(
                "-fx-text-fill: #15803d;"
                + "-fx-font-weight: bold;");

        welcome.getChildren().addAll(
                heading, introduction, role);

        Label section = new Label("Chức năng quản trị");
        section.getStyleClass().add("section-title");

        VBox accountCard = featureCard(
                "01",
                "Quản lý tài khoản",
                "Quản lý tài khoản người dùng, trạng thái "
                        + "và mật khẩu trong hệ thống.",
                "Truy cập quản lý tài khoản",
                () -> navigate.accept(
                        ServerFeature.ACCOUNT_MANAGEMENT));

        VBox recordingCard = featureCard(
                "02",
                "Quản lý file ghi hình",
                "Quản lý bản ghi, thời hạn lưu trữ "
                        + "và nhật ký ghi hình.",
                "Truy cập quản lý bản ghi",
                () -> navigate.accept(
                        ServerFeature.RECORDING_ADMINISTRATION));

        HBox cards = new HBox(16, accountCard, recordingCard);

        HBox.setHgrow(accountCard, Priority.ALWAYS);
        HBox.setHgrow(recordingCard, Priority.ALWAYS);

        accountCard.setMaxWidth(Double.MAX_VALUE);
        recordingCard.setMaxWidth(Double.MAX_VALUE);

        VBox notice = new VBox(8);
        notice.getStyleClass().add("surface");
        notice.setPadding(new Insets(18));

        Label noticeTitle = new Label("Phạm vi quyền quản trị");
        noticeTitle.getStyleClass().add("section-title");

        Label noticeText = new Label(
                "Admin được quản lý tài khoản và file ghi hình. "
                + "Các chức năng giám sát, khóa màn hình, "
                + "trình chiếu và điều khiển lớp học "
                + "chỉ dành cho giảng viên.");

        noticeText.setWrapText(true);
        noticeText.getStyleClass().add("body-text");

        notice.getChildren().addAll(noticeTitle, noticeText);

        content.getChildren().addAll(
                welcome, section, cards, notice);

        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setStyle(
                "-fx-background-color: transparent;"
                + "-fx-background: transparent;");

        VBox.setVgrow(scroll, Priority.ALWAYS);
        getChildren().add(scroll);
    }

    private VBox featureCard(
            String number,
            String title,
            String description,
            String actionText,
            Runnable action) {

        VBox card = new VBox(14);
        card.getStyleClass().add("surface");
        card.setPadding(new Insets(22));
        card.setPrefWidth(320);
        card.setMinWidth(0);

        Label index = new Label(number);
        index.setStyle(
                "-fx-font-size: 24px;"
                + "-fx-font-weight: bold;"
                + "-fx-text-fill: #2563eb;");

        Label heading = new Label(title);
        heading.getStyleClass().add("section-title");
        heading.setWrapText(true);

        Label info = new Label(description);
        info.getStyleClass().add("body-text");
        info.setWrapText(true);

        VBox spacer = new VBox();
        VBox.setVgrow(spacer, Priority.ALWAYS);

        Button button = new Button(actionText);
        button.setMaxWidth(Double.MAX_VALUE);
        button.setWrapText(true);
        button.setStyle(
                "-fx-background-color: #2563eb;"
                + "-fx-text-fill: white;"
                + "-fx-background-radius: 8;"
                + "-fx-padding: 12;"
                + "-fx-font-weight: bold;"
                + "-fx-cursor: hand;");

        button.setOnAction(event -> action.run());

        card.getChildren().addAll(
                index, heading, info, spacer, button);

        return card;
    }
}