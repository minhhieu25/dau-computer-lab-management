package com.dau.labmanagement.server.model.service;

import com.dau.labmanagement.server.model.dao.MachineDao;
import com.dau.labmanagement.server.model.dao.RecordingFileDao;
import com.dau.labmanagement.server.model.dao.StudentSessionDao;
import com.dau.labmanagement.server.model.dao.UserDao;
import com.dau.labmanagement.server.model.entity.RecordingFileRow;
import com.dau.labmanagement.server.model.entity.UserRole;
import com.dau.labmanagement.server.testsupport.LoginTestDatabase;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.io.UncheckedIOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecordingManagementServiceTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void doesNotReportDeleteWhenPhysicalFileCannotBeRemoved() throws Exception {
        try (LoginTestDatabase database = LoginTestDatabase.start()) {
            Jdbi jdbi = database.jdbi();
            long adminId = userId(jdbi, "admin");
            long teacherId = userId(jdbi, "gv01");
            long studentId = userId(jdbi, "sv01");
            long machineId = jdbi.withExtension(MachineDao.class,
                    dao -> dao.insert(UUID.randomUUID(), "pc-delete-failure", "127.0.0.1", null));
            long sessionId = jdbi.withExtension(StudentSessionDao.class,
                    dao -> dao.insert(studentId, machineId));
            Path nonEmptyDirectory = Files.createDirectory(
                    temporaryDirectory.resolve("not-a-file.mp4"));
            Files.writeString(nonEmptyDirectory.resolve("keep.txt"), "keep");
            long recordingId = insert(
                    jdbi, teacherId, sessionId, "not-a-file.mp4",
                    nonEmptyDirectory, OffsetDateTime.now(),
                    OffsetDateTime.now().plusDays(30));

            RecordingManagementService service =
                    new RecordingManagementService(jdbi);
            LoginSession admin = session(adminId, "admin", UserRole.ADMIN);

            assertThrows(UncheckedIOException.class,
                    () -> service.delete(admin, recordingId));

            assertEquals("stored", find(jdbi, recordingId).status());
            assertTrue(service.logs(admin).stream()
                    .noneMatch(entry -> entry.recordingFileId() == recordingId
                            && "delete".equals(entry.action())));
        }
    }

    @Test
    void listsPurgesDeletesAndLogsRecordingsWithRetention() throws Exception {
        try (LoginTestDatabase database = LoginTestDatabase.start()) {
            Jdbi jdbi = database.jdbi();
            long adminId = userId(jdbi, "admin");
            long teacherId = userId(jdbi, "gv01");
            long studentId = userId(jdbi, "sv01");
            long machineId = jdbi.withExtension(MachineDao.class,
                    dao -> dao.insert(UUID.randomUUID(), "pc-01", "127.0.0.1", null));
            long sessionId = jdbi.withExtension(StudentSessionDao.class,
                    dao -> dao.insert(studentId, machineId));

            OffsetDateTime now = OffsetDateTime.now();
            Path expired = Files.createTempFile("rec-expired", ".mp4");
            Path kept = Files.createTempFile("rec-kept", ".mp4");
            Files.writeString(expired, "expired");
            Files.writeString(kept, "kept");
            long expiredId = insert(jdbi, teacherId, sessionId, "expired.mp4", expired, now.minusDays(40), now.minusDays(1));
            long keptId = insert(jdbi, teacherId, sessionId, "kept.mp4", kept, now, now.plusDays(30));

            LoginSession admin = session(adminId, "admin", UserRole.ADMIN);
            LoginSession teacher = session(teacherId, "gv01", UserRole.TEACHER);
            RecordingManagementService service = new RecordingManagementService(jdbi);

            assertEquals(30, service.retentionDays(admin));
            assertThrows(SecurityException.class, () -> service.list(teacher));

            assertEquals(1, service.purgeExpired());
            assertFalse(Files.exists(expired));
            assertEquals("deleted", find(jdbi, expiredId).status());

            assertEquals(1, service.list(admin).size());
            assertFalse(service.list(admin).stream()
                    .anyMatch(file -> file.recordingFileId() == expiredId));
            service.setRetentionDays(admin, 45);
            assertEquals(45, service.retentionDays(admin));
            assertTrue(find(jdbi, keptId).expiresAt().isAfter(find(jdbi, keptId).startedAt().plusDays(44)));

            RecordingFileRow viewed = service.markViewed(admin, keptId);
            assertEquals("kept.mp4", viewed.fileName());
            assertTrue(service.logs(admin).stream().anyMatch(entry -> "view".equals(entry.action())));

            service.delete(admin, keptId);
            assertFalse(Files.exists(kept));
            assertEquals("deleted", find(jdbi, keptId).status());
            assertTrue(service.list(admin).isEmpty());
            assertTrue(service.logs(admin).stream().anyMatch(entry -> "delete".equals(entry.action())));
        }
    }

    private static long insert(Jdbi jdbi, long userId, long sessionId, String name,
                               Path path, OffsetDateTime startedAt, OffsetDateTime expiresAt) {
        long id = jdbi.withExtension(RecordingFileDao.class, dao -> dao.insert(
                userId, sessionId, name, path.toAbsolutePath().toString(), startedAt, expiresAt));
        jdbi.useExtension(RecordingFileDao.class,
                dao -> dao.finishRecording(id, startedAt.plusMinutes(5), 10L));
        return id;
    }

    private static RecordingFileRow find(Jdbi jdbi, long id) {
        return jdbi.withExtension(RecordingFileDao.class, dao -> dao.findById(id).orElseThrow());
    }

    private static long userId(Jdbi jdbi, String username) {
        return jdbi.withExtension(UserDao.class,
                dao -> dao.findActiveByUsername(username).orElseThrow().userId());
    }

    private static LoginSession session(long id, String username, UserRole role) {
        return new LoginSession(UUID.randomUUID(), id, username, username, role, OffsetDateTime.now());
    }

}
