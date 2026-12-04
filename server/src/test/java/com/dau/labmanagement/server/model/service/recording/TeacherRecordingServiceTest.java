package com.dau.labmanagement.server.model.service.recording;

import com.dau.labmanagement.server.model.dao.RecordingFileDao;
import com.dau.labmanagement.server.model.dao.RecordingLogDao;
import com.dau.labmanagement.server.model.entity.RecordingFileRow;
import com.dau.labmanagement.server.model.entity.UserRole;
import com.dau.labmanagement.server.model.service.LoginSession;
import com.dau.labmanagement.server.model.service.LoginSessionRegistry;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static com.dau.labmanagement.server.model.service.recording
        .RecordingAccessException.Reason.*;

class TeacherRecordingServiceTest {

    @TempDir
    Path storage;

    private final Clock clock = Clock.fixed(
            Instant.parse("2026-12-01T08:00:00Z"),
            ZoneOffset.UTC);

    private final Map<Long, RecordingFileRow> rows =
            new HashMap<>();

    private final List<String> audit = new ArrayList<>();

    private LoginSessionRegistry sessions;
    private LoginSession teacherA;
    private LoginSession teacherB;

    private TeacherRecordingService service;

    private Path fileA;
    private Path fileB;

    @BeforeEach
    void setup() throws Exception {

        sessions = new LoginSessionRegistry();

        teacherA = sessions.open(
                101L, "teacherA", "Teacher A", UserRole.TEACHER);

        teacherB = sessions.open(
                102L, "teacherB", "Teacher B", UserRole.TEACHER);

        fileA = Files.write(
                storage.resolve("teacher-a.mp4"),
                new byte[]{1, 2, 3});

        fileB = Files.write(
                storage.resolve("teacher-b.mp4"),
                new byte[]{4, 5, 6});

        rows.put(1L, row(
                1, 101, fileA, "stored", now().plusDays(30)));

        rows.put(2L, row(
                2, 102, fileB, "stored", now().plusDays(30)));

        RecordingFileDao fileDao = (RecordingFileDao)
                Proxy.newProxyInstance(
                        RecordingFileDao.class.getClassLoader(),
                        new Class<?>[]{RecordingFileDao.class},
                        (proxy, method, args) -> {

                            return switch (method.getName()) {

                                case "findByTeacher" ->
                                        rows.values().stream()
                                                .filter(r ->
                                                        r.userId()
                                                        .equals(args[0]))
                                                .toList();

                                case "findByIdAndTeacher" ->
                                        Optional.ofNullable(
                                                rows.get(args[0]))
                                                .filter(r ->
                                                        r.userId()
                                                        .equals(args[1]));

                                default ->
                                        throw new UnsupportedOperationException(
                                                method.getName());
                            };
                        });

        RecordingLogDao logDao = (RecordingLogDao)
                Proxy.newProxyInstance(
                        RecordingLogDao.class.getClassLoader(),
                        new Class<?>[]{RecordingLogDao.class},
                        (proxy, method, args) -> {

                            if ("insert".equals(method.getName())) {

                                audit.add(args[0] + ":"
                                        + args[1] + ":" + args[2]);

                                return 1L;
                            }

                            throw new UnsupportedOperationException(
                                    method.getName());
                        });

        service = new TeacherRecordingService(
                fileDao, logDao, sessions, storage, clock);
    }

    @Test
    void teacherASeesOnlyOwnRecordings() {
        var result = service.list(teacherA);

        assertEquals(1, result.size());
        assertEquals(1L, result.getFirst().recordingFileId());
    }

    @Test
    void teacherBSeesOnlyOwnRecordings() {
        var result = service.list(teacherB);

        assertEquals(1, result.size());
        assertEquals(2L, result.getFirst().recordingFileId());
    }

    @Test
    void ownerCanReadMetadata() {
        var metadata = service.metadata(teacherA, 1);

        assertEquals("teacher-a.mp4", metadata.fileName());
        assertEquals(60, metadata.duration().toSeconds());
    }

    @Test
    void otherTeacherCannotReadMetadata() {
        assertReason(NOT_FOUND,
                () -> service.metadata(teacherA, 2));
    }

    @Test
    void ownerCanOpenPlayback() throws Exception {
        assertEquals(
                fileA.toRealPath(),
                service.openPlayback(teacherA, 1));
    }

    @Test
    void otherTeacherCannotOpenPlayback() {
        assertReason(NOT_FOUND,
                () -> service.openPlayback(teacherA, 2));

        assertTrue(audit.isEmpty());
    }

    @Test
    void playbackCreatesAuditLog() {
        service.openPlayback(teacherA, 1);

        assertEquals(
                List.of("101:1:view"),
                audit);
    }

    @Test
    void metadataDoesNotCreatePlaybackLog() {
        service.metadata(teacherA, 1);

        assertTrue(audit.isEmpty());
    }

    @Test
    void loggedOutTeacherCannotList() {
        sessions.close(teacherA.sessionId());

        assertReason(UNAUTHORIZED,
                () -> service.list(teacherA));
    }

    @Test
    void loggedOutTeacherCannotReadMetadata() {
        sessions.close(teacherA.sessionId());

        assertReason(UNAUTHORIZED,
                () -> service.metadata(teacherA, 1));
    }

    @Test
    void loggedOutTeacherCannotOpenPlayback() {
        sessions.close(teacherA.sessionId());

        assertReason(UNAUTHORIZED,
                () -> service.openPlayback(teacherA, 1));
    }

    @Test
    void forgedSessionIsRejected() {

        LoginSession forged = new LoginSession(
                UUID.randomUUID(),
                teacherA.userId(),
                teacherA.username(),
                teacherA.fullName(),
                UserRole.TEACHER,
                now());

        assertReason(UNAUTHORIZED,
                () -> service.list(forged));
    }

    @Test
    void alteredSessionOwnerIsRejected() {

        LoginSession forged = new LoginSession(
                teacherA.sessionId(),
                teacherB.userId(),
                teacherA.username(),
                teacherA.fullName(),
                UserRole.TEACHER,
                teacherA.loginAt());

        assertReason(UNAUTHORIZED,
                () -> service.list(forged));
    }

    @Test
    void adminCannotUseTeacherLibrary() {

        LoginSession admin = sessions.open(
                999, "admin", "Admin", UserRole.ADMIN);

        assertReason(UNAUTHORIZED,
                () -> service.list(admin));
    }

    @Test
    void studentCannotUseTeacherLibrary() {

        LoginSession student = sessions.open(
                888, "student", "Student", UserRole.STUDENT);

        assertReason(UNAUTHORIZED,
                () -> service.list(student));
    }

    @Test
    void nullSessionIsRejected() {
        assertReason(UNAUTHORIZED,
                () -> service.list(null));
    }

    @Test
    void unknownRecordingIsRejected() {
        assertReason(NOT_FOUND,
                () -> service.metadata(teacherA, 999));
    }

    @Test
    void deletedRecordingIsHidden() {

        rows.put(1L, row(
                1, 101, fileA, "deleted", now().plusDays(30)));

        assertTrue(service.list(teacherA).isEmpty());

        assertReason(NOT_FOUND,
                () -> service.metadata(teacherA, 1));

        assertReason(NOT_FOUND,
                () -> service.openPlayback(teacherA, 1));
    }

    @Test
    void unfinishedRecordingCannotPlay() {

        rows.put(1L, row(
                1, 101, fileA, "recording", now().plusDays(30)));

        assertReason(NOT_READY,
                () -> service.openPlayback(teacherA, 1));
    }

    @Test
    void expiredRecordingCannotPlay() {

        rows.put(1L, row(
                1, 101, fileA, "stored", now().minusSeconds(1)));

        assertReason(EXPIRED,
                () -> service.openPlayback(teacherA, 1));
    }

    @Test
    void missingFileCannotPlay() throws Exception {

        Files.delete(fileA);

        assertReason(FILE_MISSING,
                () -> service.openPlayback(teacherA, 1));
    }

    @Test
    void pathOutsideStorageIsRejected() {

        Path outside = storage.resolve("../outside.mp4")
                .normalize();

        rows.put(1L, row(
                1, 101, outside, "stored", now().plusDays(30)));

        assertReason(INVALID_PATH,
                () -> service.openPlayback(teacherA, 1));
    }

    @Test
    void relativePathIsRejected() {

        rows.put(1L, row(
                1, 101, Path.of("relative.mp4"),
                "stored", now().plusDays(30)));

        assertReason(INVALID_PATH,
                () -> service.openPlayback(teacherA, 1));
    }

    @Test
    void unsupportedFormatIsRejected() throws Exception {

        Path textFile = Files.writeString(
                storage.resolve("test.txt"), "test");

        rows.put(1L, row(
                1, 101, textFile, "stored", now().plusDays(30)));

        assertReason(UNSUPPORTED_FORMAT,
                () -> service.openPlayback(teacherA, 1));
    }

    @Test
    void recordingsAreSortedNewestFirst() {

        rows.put(3L, new RecordingFileRow(
                3L, 101L, 10L,
                "new.mp4", fileA.toString(),
                now().plusMinutes(1),
                now().plusMinutes(2),
                3L, "stored", now().plusDays(30)));

        var result = service.list(teacherA);

        assertEquals(2, result.size());
        assertEquals(3L, result.getFirst().recordingFileId());
    }

    private OffsetDateTime now() {
        return OffsetDateTime.now(clock);
    }

    private RecordingFileRow row(
            long id,
            long owner,
            Path path,
            String status,
            OffsetDateTime expires
    ) {
        return new RecordingFileRow(
                id,
                owner,
                10L,
                path.getFileName().toString(),
                path.toString(),
                now().minusMinutes(1),
                now(),
                3L,
                status,
                expires);
    }

    private void assertReason(
            RecordingAccessException.Reason reason,
            Runnable action
    ) {
        RecordingAccessException exception =
                assertThrows(
                        RecordingAccessException.class,
                        action::run);

        assertEquals(reason, exception.reason());
    }
}
