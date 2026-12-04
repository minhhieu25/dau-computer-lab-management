package com.dau.labmanagement.server.model.service.recording;

import com.dau.labmanagement.server.model.dao.RecordingFileDao;
import com.dau.labmanagement.server.model.dao.RecordingLogDao;
import com.dau.labmanagement.server.model.entity.RecordingFileRow;
import com.dau.labmanagement.server.model.entity.RecordingFileStatus;
import com.dau.labmanagement.server.model.entity.UserRole;
import com.dau.labmanagement.server.model.service.LoginSession;
import com.dau.labmanagement.server.model.service.LoginSessionRegistry;

import org.jdbi.v3.core.Jdbi;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import static com.dau.labmanagement.server.model.service.recording
        .RecordingAccessException.Reason.*;

/**
 * Owner-scoped access to recordings created by the authenticated teacher.
 */
public final class TeacherRecordingService {

    private final RecordingFileDao files;
    private final RecordingLogDao logs;
    private final LoginSessionRegistry sessions;
    private final Path storageRoot;
    private final Clock clock;

    public TeacherRecordingService(
            Jdbi jdbi,
            LoginSessionRegistry sessions,
            Path storageRoot
    ) {
        this(
                jdbi.onDemand(RecordingFileDao.class),
                jdbi.onDemand(RecordingLogDao.class),
                sessions,
                storageRoot,
                Clock.systemUTC());
    }

    public TeacherRecordingService(
            RecordingFileDao files,
            RecordingLogDao logs,
            LoginSessionRegistry sessions,
            Path storageRoot,
            Clock clock
    ) {
        this.files = Objects.requireNonNull(files);
        this.logs = Objects.requireNonNull(logs);
        this.sessions = Objects.requireNonNull(sessions);

        this.storageRoot = Objects.requireNonNull(storageRoot)
                .toAbsolutePath()
                .normalize();

        this.clock = Objects.requireNonNull(clock);
    }

    /** Lists non-deleted recordings owned by the active teacher. */
    public List<TeacherRecordingMetadata> list(
            LoginSession teacher
    ) {
        requireTeacher(teacher);

        long teacherId = teacher.userId();

        List<TeacherRecordingMetadata> result =
                files.findByTeacher(teacherId)
                        .stream()
                        .filter(row -> Objects.equals(
                                row.userId(), teacherId))
                        .filter(row -> !RecordingFileStatus.DELETED
                                .toDb().equals(row.status()))
                        .sorted(Comparator.comparing(
                                RecordingFileRow::startedAt)
                                .reversed())
                        .map(TeacherRecordingMetadata::fromRow)
                        .toList();

        requireTeacher(teacher);

        return result;
    }

    /** Returns metadata without exposing the storage path. */
    public TeacherRecordingMetadata metadata(
            LoginSession teacher,
            long recordingFileId
    ) {
        RecordingFileRow row =
                requireOwnedRecording(teacher, recordingFileId);

        requireTeacher(teacher);

        return TeacherRecordingMetadata.fromRow(row);
    }

    /**
     * Resolves an authorized MP4 file and audits playback access.
     * The returned path is intended only for the local Server player.
     */
    public Path openPlayback(
            LoginSession teacher,
            long recordingFileId
    ) {
        RecordingFileRow row =
                requireOwnedRecording(teacher, recordingFileId);

        if (!RecordingFileStatus.STORED.toDb()
                .equals(row.status())) {

            throw new RecordingAccessException(
                    NOT_READY,
                    "Recording is not ready for playback");
        }

        if (row.expiresAt() == null
                || !row.expiresAt().isAfter(
                        OffsetDateTime.now(clock))) {

            throw new RecordingAccessException(
                    EXPIRED,
                    "Recording has expired");
        }

        Path path = resolveFile(row.filePath());

        requireTeacher(teacher);

        logs.insert(
                teacher.userId(),
                recordingFileId,
                "view");

        requireTeacher(teacher);

        return path;
    }

    /** Verifies that the supplied login session is still active. */
    public void requireTeacher(LoginSession teacher) {

        if (teacher == null
                || teacher.role() != UserRole.TEACHER
                || sessions.find(teacher.sessionId())
                        .filter(teacher::equals)
                        .isEmpty()) {

            throw new RecordingAccessException(
                    UNAUTHORIZED,
                    "An active teacher session is required");
        }
    }

    private RecordingFileRow requireOwnedRecording(
            LoginSession teacher,
            long recordingFileId
    ) {
        requireTeacher(teacher);

        if (recordingFileId <= 0) {
            throw unavailable();
        }

        return files.findByIdAndTeacher(
                        recordingFileId,
                        teacher.userId())
                .filter(row -> Objects.equals(
                        row.userId(), teacher.userId()))
                .filter(row -> Objects.equals(
                        row.recordingFileId(), recordingFileId))
                .filter(row -> !RecordingFileStatus.DELETED
                        .toDb().equals(row.status()))
                .orElseThrow(
                        TeacherRecordingService::unavailable);
    }

    private Path resolveFile(String rawPath) {

        if (rawPath == null || rawPath.isBlank()) {
            throw invalidPath();
        }

        try {
            Path supplied = Path.of(rawPath);

            if (!supplied.isAbsolute()) {
                throw invalidPath();
            }

            Path normalized = supplied.normalize();

            if (!normalized.startsWith(storageRoot)) {
                throw invalidPath();
            }

            Path rootReal = storageRoot.toRealPath();

            if (!Files.exists(normalized)) {
                throw new RecordingAccessException(
                        FILE_MISSING,
                        "Recording file is unavailable");
            }

            Path real = normalized.toRealPath();

            if (!real.startsWith(rootReal)) {
                throw invalidPath();
            }

            if (!Files.isRegularFile(real)
                    || !Files.isReadable(real)) {

                throw new RecordingAccessException(
                        FILE_MISSING,
                        "Recording file is unavailable");
            }

            String fileName = real.getFileName()
                    .toString()
                    .toLowerCase(Locale.ROOT);

            if (!fileName.endsWith(".mp4")) {
                throw new RecordingAccessException(
                        UNSUPPORTED_FORMAT,
                        "Only MP4 recordings are supported");
            }

            return real;

        } catch (InvalidPathException exception) {
            throw invalidPath();

        } catch (IOException exception) {
            throw new RecordingAccessException(
                    FILE_MISSING,
                    "Recording file is unavailable");
        }
    }

    private static RecordingAccessException unavailable() {
        return new RecordingAccessException(
                NOT_FOUND,
                "Recording is unavailable");
    }

    private static RecordingAccessException invalidPath() {
        return new RecordingAccessException(
                INVALID_PATH,
                "Recording storage path is invalid");
    }
}
