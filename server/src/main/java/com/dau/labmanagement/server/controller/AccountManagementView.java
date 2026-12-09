package com.dau.labmanagement.server.controller;

import com.dau.labmanagement.server.model.entity.UserRole;
import com.dau.labmanagement.server.model.entity.UserAccountSummary;
import com.dau.labmanagement.server.model.service.AccountManagementService;
import com.dau.labmanagement.server.model.service.LoginSession;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;

import java.util.List;

/** JavaFX account table and SC_005 account actions. */
final class AccountManagementView extends VBox {
    private final LoginSession session;
    private final AccountManagementService service;
    private final TableView<UserAccountSummary> table = new TableView<>();
    private final Label feedback = new Label();

    AccountManagementView(LoginSession session, AccountManagementService service) {
        super(12);
        this.session = session;
        this.service = service;
        getStyleClass().add("surface");
        Label title = new Label("Tài khoản người dùng");
        title.getStyleClass().add("section-title");
        Button create = new Button("Tạo tài khoản");
        create.getStyleClass().add("primary-button");
        create.setOnAction(event -> createAccount());
        Button refresh = new Button("Làm mới");
        refresh.setOnAction(event -> reload());
        ToolBar actions = new ToolBar(create, refresh);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        table.setPlaceholder(new Label("Không có tài khoản."));
        table.getColumns().add(column("Tên đăng nhập", "username"));
        table.getColumns().add(column("Họ tên", "fullName"));
        table.getColumns().add(column("Vai trò", "role"));
        table.getColumns().add(column("Trạng thái", "status"));
        TableColumn<UserAccountSummary, Void> controls = new TableColumn<>("Thao tác");
        controls.setCellFactory(col -> new TableCell<>() {
            private final Button lock = new Button();
            private final Button reset = new Button("Đặt lại mật khẩu");
            private final Button delete = new Button("Xóa");
            private final javafx.scene.layout.HBox buttons = new javafx.scene.layout.HBox(6, lock, reset, delete);
            {
                lock.setOnAction(event -> perform(() -> {
                    UserAccountSummary row = getTableView().getItems().get(getIndex());
                    service.setLocked(session, row.userId(), "active".equals(row.status()));
                    reload();
                }));
                reset.setOnAction(event -> resetPassword(getTableView().getItems().get(getIndex())));
                delete.setOnAction(event -> {
                    UserAccountSummary row = getTableView().getItems().get(getIndex());
                    if (confirm("Xóa tài khoản " + row.username() + "?")) {
                        perform(() -> { service.delete(session, row.userId()); reload(); });
                    }
                });
            }
            @Override protected void updateItem(Void item, boolean empty) {
                super.updateItem(item, empty);
                if (empty) { setGraphic(null); return; }
                UserAccountSummary row = getTableView().getItems().get(getIndex());
                lock.setText("active".equals(row.status()) ? "Khóa" : "Mở khóa");
                boolean self = row.userId() == session.userId();
                lock.setDisable(self && "active".equals(row.status()));
                delete.setDisable(self);
                setGraphic(buttons);
            }
        });
        table.getColumns().add(controls);
        feedback.getStyleClass().add("muted");
        getChildren().addAll(title, actions, table, feedback);
        VBox.setVgrow(table, javafx.scene.layout.Priority.ALWAYS);
        reload();
    }

    private TableColumn<UserAccountSummary, String> column(String title, String property) {
        TableColumn<UserAccountSummary, String> column = new TableColumn<>(title);
        column.setCellValueFactory(data -> new javafx.beans.property.SimpleStringProperty(switch (property) {
            case "username" -> data.getValue().username();
            case "fullName" -> data.getValue().fullName();
            case "role" -> data.getValue().role();
            default -> data.getValue().status();
        }));
        return column;
    }

    private void reload() {
        perform(() -> {
            List<UserAccountSummary> users = service.list(session);
            table.setItems(FXCollections.observableArrayList(users));
            feedback.setText("Đang hiển thị " + users.size() + " tài khoản.");
        });
    }

    private void createAccount() {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("Tạo tài khoản");
        ButtonType save = new ButtonType("Tạo", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
        TextField username = new TextField();
        TextField fullName = new TextField();
        ComboBox<UserRole> role = new ComboBox<>(FXCollections.observableArrayList(UserRole.values()));
        role.setValue(UserRole.STUDENT);
        PasswordField password = new PasswordField();
        GridPane form = formGrid();
        form.addRow(0, new Label("Tên đăng nhập"), username);
        form.addRow(1, new Label("Họ tên"), fullName);
        form.addRow(2, new Label("Vai trò"), role);
        form.addRow(3, new Label("Mật khẩu (tối thiểu 8 ký tự)"), password);
        dialog.getDialogPane().setContent(form);
        dialog.showAndWait().filter(save::equals).ifPresent(result -> perform(() -> {
            char[] secret = password.getText().toCharArray();
            try { service.create(session, username.getText(), fullName.getText(), role.getValue(), secret); }
            finally { java.util.Arrays.fill(secret, '\0'); password.clear(); }
            reload();
        }));
    }

    private void resetPassword(UserAccountSummary user) {
        PasswordField password = new PasswordField();
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("Đặt lại mật khẩu");
        ButtonType save = new ButtonType("Cập nhật", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
        dialog.getDialogPane().setContent(new VBox(8,
                new Label("Mật khẩu mới cho " + user.username() + " (tối thiểu 8 ký tự)"), password));
        dialog.showAndWait().filter(save::equals).ifPresent(result -> perform(() -> {
            char[] secret = password.getText().toCharArray();
            try { service.resetPassword(session, user.userId(), secret); }
            finally { java.util.Arrays.fill(secret, '\0'); password.clear(); }
            feedback.setText("Đã cập nhật mật khẩu cho " + user.username() + ".");
        }));
    }

    private static GridPane formGrid() {
        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(10);
        grid.setPadding(new Insets(12));
        return grid;
    }

    private boolean confirm(String message) {
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, message, ButtonType.YES, ButtonType.NO);
        alert.setHeaderText("Xác nhận xóa tài khoản");
        return alert.showAndWait().filter(ButtonType.YES::equals).isPresent();
    }

    private void perform(Runnable operation) {
        try { operation.run(); }
        catch (RuntimeException exception) {
            feedback.setText(exception.getMessage() == null ? "Thao tác thất bại." : exception.getMessage());
            feedback.getStyleClass().add("login-error");
        }
    }
}
