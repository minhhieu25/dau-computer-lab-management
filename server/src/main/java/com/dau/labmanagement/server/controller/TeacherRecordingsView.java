package com.dau.labmanagement.server.controller;

import com.dau.labmanagement.server.model.entity.RecordingFileStatus;
import com.dau.labmanagement.server.model.service.LoginSession;
import com.dau.labmanagement.server.model.service.recording.RecordingAccessException;
import com.dau.labmanagement.server.model.service.recording.TeacherRecordingMetadata;
import com.dau.labmanagement.server.model.service.recording.TeacherRecordingService;

import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.transformation.FilteredList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.media.Media;
import javafx.scene.media.MediaPlayer;
import javafx.scene.media.MediaView;
import javafx.util.Duration;

import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * SC-012: owner-scoped recording library for teachers.
 */
public final class TeacherRecordingsView extends VBox {

    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");

    private final LoginSession session;
    private final TeacherRecordingService service;

    private final javafx.collections.ObservableList<TeacherRecordingMetadata>
            recordings = FXCollections.observableArrayList();

    private final FilteredList<TeacherRecordingMetadata> filtered =
            new FilteredList<>(recordings, item -> true);

    private final TableView<TeacherRecordingMetadata> table =
            new TableView<>();

    private final TextField search = new TextField();

    private final Label totalValue = new Label("0");
    private final Label playableValue = new Label("0");
    private final Label storageValue = new Label("0 B");

    private final Label detail = new Label(
            "Chọn một bản ghi để xem thông tin.");

    private final Label status = new Label(
            "Đang chuẩn bị kho ghi hình...");

    private final Label playerTitle = new Label(
            "Chưa chọn bản ghi");

    private final Label playerHint = new Label(
            "Chọn bản ghi và bấm Phát lại");

    private final Label timeLabel = new Label(
            "00:00 / 00:00");

    private final Button refreshButton = new Button("Làm mới");
    private final Button openButton = new Button("Phát lại");
    private final Button playButton = new Button("Phát");
    private final Button pauseButton = new Button("Tạm dừng");
    private final Button stopButton = new Button("Dừng");
    private final Button expandButton = new Button("Mở rộng");

    private final Slider seek = new Slider(0, 100, 0);

    private final MediaView mediaView = new MediaView();

    private final StackPane videoPane = new StackPane();

    private final VBox libraryPanel = new VBox(12);

    private final Timeline sessionGuard;

    private MediaPlayer player;

    private TeacherRecordingMetadata playingRecording;

    private boolean active;
    private boolean loading;
    private boolean opening;
    private boolean updatingSeek;
    private boolean expanded;

    private long loadVersion;
    private long playbackVersion;

    public TeacherRecordingsView(
            LoginSession session,
            TeacherRecordingService service
    ) {
        this.session = session;
        this.service = service;

        setSpacing(16);
        setPadding(new Insets(4));
        setFillWidth(true);

        buildLibrary();

        VBox playbackPanel = buildPlayer();

        VBox content = new VBox(
                16, libraryPanel, playbackPanel, status);

        content.setFillWidth(true);

        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(
                ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setStyle("-fx-background-color: transparent;");

        VBox.setVgrow(scroll, Priority.ALWAYS);

        getChildren().add(scroll);

        sessionGuard = new Timeline(
                new KeyFrame(
                        Duration.seconds(1),
                        event -> verifySession()));

        sessionGuard.setCycleCount(Timeline.INDEFINITE);

        sceneProperty().addListener(
                (observable, oldScene, newScene) -> {

                    if (newScene == null) {
                        deactivate();
                    } else {
                        activate();
                    }
                });

        updateButtons();
    }

    private void buildLibrary() {

        Label heading = new Label("Kho ghi hình cá nhân");
        heading.getStyleClass().add("section-title");

        Label subtitle = new Label(
                "Chỉ hiển thị bản ghi do chính bạn thực hiện.");
        subtitle.getStyleClass().add("muted");
        subtitle.setWrapText(true);

        HBox metrics = new HBox(
                12,
                metric("Tổng bản ghi", totalValue),
                metric("Đủ điều kiện phát", playableValue),
                metric("Dung lượng", storageValue));

        search.setPromptText("Tìm tên file hoặc mã bản ghi...");
        HBox.setHgrow(search, Priority.ALWAYS);

        search.textProperty().addListener(
                (observable, oldValue, newValue) -> {

                    String query = newValue == null
                            ? ""
                            : newValue.strip()
                                    .toLowerCase(Locale.ROOT);

                    filtered.setPredicate(item ->
                            query.isEmpty()
                            || item.fileName()
                                    .toLowerCase(Locale.ROOT)
                                    .contains(query)
                            || Long.toString(
                                    item.recordingFileId())
                                    .contains(query)
                            || Long.toString(
                                    item.studentSessionId())
                                    .contains(query));
                });

        refreshButton.setOnAction(event -> refresh());

        HBox toolbar = new HBox(10, search, refreshButton);
        toolbar.setAlignment(Pos.CENTER_LEFT);

        table.setItems(filtered);

        table.setPlaceholder(
                new Label("Không có bản ghi phù hợp."));

        table.setPrefHeight(240);
        table.setMinHeight(200);

        table.setColumnResizePolicy(
                TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        table.getColumns().addAll(
                column("Tên bản ghi", 230,
                        TeacherRecordingMetadata::fileName),
                column("Thời gian ghi", 160,
                        item -> date(item.startedAt())),
                column("Thời lượng", 90,
                        item -> durationText(
                                item.duration().toSeconds())),
                column("Dung lượng", 95,
                        item -> sizeText(item.fileSizeBytes())),
                column("Trạng thái", 110,
                        this::recordingStatus));

        table.getSelectionModel()
                .selectedItemProperty()
                .addListener((observable, oldValue, selected) -> {

                    if (opening) {
                        playbackVersion++;
                        opening = false;
                    }

                    showDetail(selected);
                    updateButtons();
                });

        table.setRowFactory(view -> {

            TableRow<TeacherRecordingMetadata> row =
                    new TableRow<>();

            row.setOnMouseClicked(event -> {

                if (event.getClickCount() == 2
                        && !row.isEmpty()
                        && !openButton.isDisabled()) {
                    openSelected();
                }
            });

            return row;
        });

        detail.setWrapText(true);
        detail.setMaxWidth(Double.MAX_VALUE);
        detail.setStyle(
                "-fx-text-fill: #334155;"
                + "-fx-padding: 12;"
                + "-fx-background-color: #F1F5F9;"
                + "-fx-background-radius: 8;");

        openButton.getStyleClass().add("primary-button");
        openButton.setOnAction(event -> openSelected());

        HBox actions = new HBox(openButton);
        actions.setAlignment(Pos.CENTER_RIGHT);

        libraryPanel.getStyleClass().add("surface");

        libraryPanel.getChildren().addAll(
                heading, subtitle, metrics, toolbar,
                table, detail, actions);
    }

    private VBox metric(String title, Label value) {

        Label caption = new Label(title);
        caption.getStyleClass().add("muted");

        value.setStyle(
                "-fx-font-size: 24px;"
                + "-fx-font-weight: bold;"
                + "-fx-text-fill: #1E40AF;");

        VBox card = new VBox(5, caption, value);

        card.setPadding(new Insets(12));
        card.setMaxWidth(Double.MAX_VALUE);
        card.setStyle(
                "-fx-background-color: #F8FAFC;"
                + "-fx-border-color: #E2E8F0;"
                + "-fx-border-radius: 8;"
                + "-fx-background-radius: 8;");

        HBox.setHgrow(card, Priority.ALWAYS);

        return card;
    }

    private TableColumn<TeacherRecordingMetadata, String> column(
            String title,
            double width,
            Function<TeacherRecordingMetadata, String> value
    ) {
        TableColumn<TeacherRecordingMetadata, String> column =
                new TableColumn<>(title);

        column.setPrefWidth(width);

        column.setCellValueFactory(cell ->
                new ReadOnlyStringWrapper(
                        value.apply(cell.getValue())));

        return column;
    }

    private VBox buildPlayer() {

        Label heading = new Label("Trình phát bản ghi");
        heading.getStyleClass().add("section-title");

        playerTitle.getStyleClass().add("muted");
        playerTitle.setWrapText(true);

        mediaView.setPreserveRatio(true);
        mediaView.setSmooth(true);

        videoPane.setPrefHeight(300);
        videoPane.setMinHeight(220);
        videoPane.setMaxWidth(Double.MAX_VALUE);

        videoPane.setStyle(
                "-fx-background-color: #0F172A;"
                + "-fx-background-radius: 8;");

        mediaView.fitWidthProperty().bind(
                videoPane.widthProperty().subtract(12));

        mediaView.fitHeightProperty().bind(
                videoPane.heightProperty().subtract(12));

        playerHint.setStyle(
                "-fx-text-fill: #CBD5E1;"
                + "-fx-font-size: 15px;");

        playerHint.setWrapText(true);

        videoPane.getChildren().addAll(
                mediaView, playerHint);

        seek.setBlockIncrement(1);

        seek.valueChangingProperty().addListener(
                (observable, oldValue, changing) -> {

                    if (!changing) {
                        seekToPosition();
                    }
                });

        seek.valueProperty().addListener(
                (observable, oldValue, newValue) -> {

                    if (!updatingSeek
                            && !seek.isValueChanging()) {
                        seekToPosition();
                    }
                });

        playButton.setOnAction(event -> {

            if (player != null && verifySession()) {
                player.play();
            }
        });

        pauseButton.setOnAction(event -> {

            if (player != null) {
                player.pause();
            }
        });

        stopButton.setOnAction(event -> {

            if (player != null) {
                player.stop();
            }
        });

        expandButton.setOnAction(event -> {

            expanded = !expanded;

            libraryPanel.setVisible(!expanded);
            libraryPanel.setManaged(!expanded);

            videoPane.setPrefHeight(
                    expanded ? 480 : 300);

            expandButton.setText(
                    expanded ? "Thu nhỏ" : "Mở rộng");
        });

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox controls = new HBox(
                8, playButton, pauseButton,
                stopButton, timeLabel,
                spacer, expandButton);

        controls.setAlignment(Pos.CENTER_LEFT);

        VBox panel = new VBox(
                12, heading, playerTitle,
                videoPane, seek, controls);

        panel.getStyleClass().add("surface");

        status.getStyleClass().add("muted");
        status.setWrapText(true);

        return panel;
    }

    private void activate() {

        if (active) {
            return;
        }

        active = true;
        sessionGuard.play();

        refresh();
    }

    private void deactivate() {

        active = false;

        loadVersion++;
        playbackVersion++;

        loading = false;
        opening = false;

        sessionGuard.stop();

        disposePlayer();

        recordings.clear();
    }

    private boolean verifySession() {

        if (!active) {
            return false;
        }

        try {
            service.requireTeacher(session);

            if (playingRecording != null
                    && !playingRecording.isPlayableAt(
                            OffsetDateTime.now())) {

                disposePlayer();

                status.setText(
                        "Bản ghi đã hết hạn phát lại.");
            }

            return true;

        } catch (RecordingAccessException exception) {

            deactivate();

            status.setText(
                    "Phiên đăng nhập không còn hiệu lực.");

            updateButtons();

            return false;
        }
    }

    private void refresh() {

        if (!verifySession() || loading) {
            return;
        }

        loading = true;

        long request = ++loadVersion;

        status.setText("Đang tải danh sách bản ghi...");
        updateButtons();

        Thread.startVirtualThread(() -> {

            try {

                List<TeacherRecordingMetadata> result =
                        service.list(session);

                Platform.runLater(() -> {

                    if (!active || request != loadVersion
                            || !verifySession()) {
                        return;
                    }

                    loading = false;

                    TeacherRecordingMetadata selected =
                            table.getSelectionModel()
                                    .getSelectedItem();

                    Long selectedId = selected == null
                            ? null
                            : selected.recordingFileId();

                    recordings.setAll(result);

                    if (playingRecording != null) {

                        long playingId =
                                playingRecording.recordingFileId();

                        var current = result.stream()
                                .filter(item ->
                                        item.recordingFileId()
                                                == playingId)
                                .findFirst();

                        if (current.isEmpty()
                                || !current.get().isPlayableAt(
                                        OffsetDateTime.now())) {

                            disposePlayer();

                        } else {
                            playingRecording = current.get();
                        }
                    }

                    if (selectedId != null) {

                        filtered.stream()
                                .filter(item ->
                                        item.recordingFileId()
                                                == selectedId)
                                .findFirst()
                                .ifPresent(item ->
                                        table.getSelectionModel()
                                                .select(item));
                    }

                    updateMetrics();

                    status.setText(
                            "Đã tải " + result.size()
                            + " bản ghi của bạn.");

                    updateButtons();
                });

            } catch (RuntimeException exception) {

                Platform.runLater(() -> {

                    if (!active || request != loadVersion) {
                        return;
                    }

                    loading = false;

                    disposePlayer();
                    recordings.clear();

                    updateMetrics();

                    status.setText(errorMessage(exception));

                    updateButtons();
                });
            }
        });
    }

    private void updateMetrics() {

        totalValue.setText(
                Integer.toString(recordings.size()));

        long playable = recordings.stream()
                .filter(item -> item.isPlayableAt(
                        OffsetDateTime.now()))
                .count();

        playableValue.setText(Long.toString(playable));

        long totalBytes = recordings.stream()
                .map(TeacherRecordingMetadata::fileSizeBytes)
                .filter(value -> value != null && value >= 0)
                .mapToLong(Long::longValue)
                .sum();

        storageValue.setText(sizeText(totalBytes));
    }

    private void showDetail(
            TeacherRecordingMetadata selected
    ) {
        if (selected == null) {

            detail.setText(
                    "Chọn một bản ghi để xem thông tin.");

            return;
        }

        detail.setText(
                "Tên file: " + selected.fileName()
                + "\nMã bản ghi: "
                + selected.recordingFileId()
                + "   |   Phiên sinh viên: "
                + selected.studentSessionId()
                + "\nBắt đầu: " + date(selected.startedAt())
                + "   |   Kết thúc: "
                + date(selected.endedAt())
                + "\nDung lượng: "
                + sizeText(selected.fileSizeBytes())
                + "   |   Thời lượng: "
                + durationText(
                        selected.duration().toSeconds())
                + "\nHết hạn: " + date(selected.expiresAt())
                + "   |   " + recordingStatus(selected));
    }

    private void openSelected() {

        if (!verifySession() || opening) {
            return;
        }

        TeacherRecordingMetadata selected =
                table.getSelectionModel().getSelectedItem();

        if (selected == null
                || !selected.isPlayableAt(
                        OffsetDateTime.now())) {
            return;
        }

        disposePlayer();

        opening = true;

        long request = ++playbackVersion;

        playerTitle.setText(selected.fileName());

        playerHint.setText("Đang kiểm tra quyền truy cập...");
        playerHint.setVisible(true);

        status.setText("Đang mở bản ghi...");

        updateButtons();

        Thread.startVirtualThread(() -> {

            try {

                TeacherRecordingMetadata metadata =
                        service.metadata(
                                session,
                                selected.recordingFileId());

                Path path = service.openPlayback(
                        session,
                        selected.recordingFileId());

                Platform.runLater(() -> {

                    if (!active
                            || request != playbackVersion
                            || !verifySession()) {
                        return;
                    }

                    opening = false;

                    if (!metadata.isPlayableAt(
                            OffsetDateTime.now())) {

                        playerHint.setText(
                                "Bản ghi không còn khả dụng.");

                        updateButtons();

                        return;
                    }

                    showDetail(metadata);

                    startPlayer(path, metadata);
                });

            } catch (RuntimeException exception) {

                Platform.runLater(() -> {

                    if (!active
                            || request != playbackVersion) {
                        return;
                    }

                    opening = false;

                    playerHint.setText(
                            errorMessage(exception));

                    status.setText(
                            errorMessage(exception));

                    updateButtons();
                });
            }
        });
    }

    private void startPlayer(
            Path path,
            TeacherRecordingMetadata metadata
    ) {
        try {

            Media media = new Media(
                    path.toUri().toString());

            MediaPlayer candidate =
                    new MediaPlayer(media);

            player = candidate;
            playingRecording = metadata;

            mediaView.setMediaPlayer(candidate);

            candidate.setAutoPlay(false);
            candidate.setMute(true);

            candidate.setOnReady(() -> {

                if (player != candidate
                        || !verifySession()
                        || player != candidate) {
                    return;
                }

                playerHint.setVisible(false);

                status.setText(
                        "Đang phát: " + metadata.fileName());

                candidate.play();

                updateTime(candidate);
                updateButtons();
            });

            candidate.currentTimeProperty().addListener(
                    (observable, oldValue, newValue) -> {

                        if (player == candidate) {
                            updateTime(candidate);
                        }
                    });

            candidate.statusProperty().addListener(
                    (observable, oldValue, newValue) -> {

                        if (player == candidate) {
                            updateButtons();
                        }
                    });

            candidate.setOnEndOfMedia(() -> {

                if (player == candidate) {

                    candidate.pause();
                    candidate.seek(Duration.ZERO);

                    status.setText("Đã phát hết bản ghi.");

                    updateButtons();
                }
            });

            candidate.setOnError(() ->
                    playbackFailed(candidate));

            media.setOnError(() ->
                    playbackFailed(candidate));

            updateButtons();

        } catch (RuntimeException exception) {

            disposePlayer();

            playerHint.setText(
                    "Không thể giải mã video MP4.");

            status.setText(
                    "Không thể mở video. Kiểm tra định dạng và codec.");

            updateButtons();
        }
    }

    private void playbackFailed(MediaPlayer candidate) {

        if (player != candidate) {
            return;
        }

        disposePlayer();

        playerHint.setText(
                "Không thể phát bản ghi này.");

        status.setText(
                "File video bị lỗi hoặc codec không được hỗ trợ.");

        updateButtons();
    }

    private void disposePlayer() {

        MediaPlayer old = player;

        player = null;
        playingRecording = null;

        mediaView.setMediaPlayer(null);

        if (old != null) {
            old.dispose();
        }

        updatingSeek = true;

        try {
            seek.setValue(0);
        } finally {
            updatingSeek = false;
        }

        timeLabel.setText("00:00 / 00:00");

        playerTitle.setText("Chưa chọn bản ghi");

        playerHint.setText(
                "Chọn bản ghi và bấm Phát lại");

        playerHint.setVisible(true);

        updateButtons();
    }

    private void updateTime(MediaPlayer current) {

        Duration total = current.getTotalDuration();
        Duration elapsed = current.getCurrentTime();

        if (total == null || total.isUnknown()
                || total.isIndefinite()
                || total.toMillis() <= 0) {
            return;
        }

        timeLabel.setText(
                durationText((long) elapsed.toSeconds())
                + " / "
                + durationText((long) total.toSeconds()));

        if (!seek.isValueChanging()) {

            updatingSeek = true;

            try {

                seek.setValue(
                        elapsed.toMillis()
                        / total.toMillis() * 100);

            } finally {
                updatingSeek = false;
            }
        }
    }

    private void seekToPosition() {

        if (updatingSeek || player == null) {
            return;
        }

        Duration total = player.getTotalDuration();

        if (total == null || total.isUnknown()
                || total.isIndefinite()
                || total.toMillis() <= 0) {
            return;
        }

        player.seek(total.multiply(
                seek.getValue() / 100.0));
    }

    private void updateButtons() {

        TeacherRecordingMetadata selected =
                table.getSelectionModel().getSelectedItem();

        refreshButton.setDisable(!active || loading);

        openButton.setDisable(
                !active || opening || loading
                || selected == null
                || !selected.isPlayableAt(
                        OffsetDateTime.now()));

        MediaPlayer.Status state = player == null
                ? MediaPlayer.Status.UNKNOWN
                : player.getStatus();

        boolean ready = player != null
                && state != MediaPlayer.Status.UNKNOWN
                && state != MediaPlayer.Status.HALTED
                && state != MediaPlayer.Status.DISPOSED;

        playButton.setDisable(
                !ready || state == MediaPlayer.Status.PLAYING);

        pauseButton.setDisable(
                !ready || state != MediaPlayer.Status.PLAYING);

        stopButton.setDisable(!ready);
        seek.setDisable(!ready);
    }

    private String recordingStatus(
            TeacherRecordingMetadata item
    ) {
        if (item.status() == RecordingFileStatus.RECORDING) {
            return "Đang ghi";
        }

        if (item.status() == RecordingFileStatus.DELETED) {
            return "Đã xóa";
        }

        if (!item.isPlayableAt(OffsetDateTime.now())) {
            return "Hết hạn";
        }

        return "Sẵn sàng";
    }

    private static String date(OffsetDateTime value) {

        return value == null
                ? "--"
                : value.atZoneSameInstant(
                        ZoneId.systemDefault())
                        .format(DATE_FORMAT);
    }

    private static String durationText(long seconds) {

        long safe = Math.max(0, seconds);

        return safe >= 3600
                ? String.format(
                        "%02d:%02d:%02d",
                        safe / 3600,
                        (safe / 60) % 60,
                        safe % 60)
                : String.format(
                        "%02d:%02d",
                        safe / 60,
                        safe % 60);
    }

    private static String sizeText(Long bytes) {

        if (bytes == null || bytes < 0) {
            return "--";
        }

        if (bytes < 1024) {
            return bytes + " B";
        }

        if (bytes < 1024L * 1024) {
            return String.format(
                    Locale.ROOT, "%.1f KB",
                    bytes / 1024.0);
        }

        if (bytes < 1024L * 1024 * 1024) {
            return String.format(
                    Locale.ROOT, "%.1f MB",
                    bytes / (1024.0 * 1024));
        }

        return String.format(
                Locale.ROOT, "%.2f GB",
                bytes / (1024.0 * 1024 * 1024));
    }

    private static String errorMessage(
            RuntimeException exception
    ) {
        if (exception instanceof RecordingAccessException access) {

            return switch (access.reason()) {

                case UNAUTHORIZED ->
                        "Phiên đăng nhập không có quyền truy cập.";

                case NOT_FOUND ->
                        "Bản ghi không tồn tại hoặc không được phép truy cập.";

                case NOT_READY ->
                        "Bản ghi chưa hoàn tất.";

                case EXPIRED ->
                        "Bản ghi đã hết hạn lưu trữ.";

                case FILE_MISSING ->
                        "Không tìm thấy file video trên Server.";

                case INVALID_PATH ->
                        "Đường dẫn lưu trữ bản ghi không hợp lệ.";

                case UNSUPPORTED_FORMAT ->
                        "Định dạng video không được hỗ trợ.";
            };
        }

        return "Không thể tải bản ghi. Kiểm tra kết nối cơ sở dữ liệu.";
    }
}
