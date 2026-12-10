package com.dau.labmanagement.server.model.service;

import com.dau.labmanagement.server.model.dao.RecordingFileDao;
import com.dau.labmanagement.server.model.dao.RecordingLogDao;
import com.dau.labmanagement.server.model.dao.SettingDao;
import com.dau.labmanagement.server.model.entity.RecordingFileRow;
import com.dau.labmanagement.server.model.entity.RecordingLogEntry;
import com.dau.labmanagement.server.model.entity.UserRole;
import org.jdbi.v3.core.Jdbi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Admin-only recording management for SC_013: listing, replay, deletion,
 * configurable retention and the automatic retention purge.
 */
public final class RecordingManagementService implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(RecordingManagementService.class);
    private static final String RETENTION_KEY = "recording.retention_days";
    public static final int DEFAULT_RETENTION_DAYS = 30;
    private static final int MAX_RETENTION_DAYS = 3650;

    private final Jdbi jdbi;
    private final ScheduledExecutorService purgeExecutor =
            Executors.newSingleThreadScheduledExecutor(task -> {
                Thread thread = new Thread(task, "recording-retention-purge");
                thread.setDaemon(true);
                return thread;
            });

    public RecordingManagementService(Jdbi jdbi) {
        this.jdbi = Objects.requireNonNull(jdbi, "jdbi");
    }

    /** Schedules the retention purge on startup and then every hour. */
    public void start() {
        purgeExpired();
        purgeExecutor.scheduleWithFixedDelay(this::purgeExpired, 1, 1, TimeUnit.HOURS);
    }

    public List<RecordingFileRow> list(LoginSession actor) {
        requireAdmin(actor);
        return jdbi.withExtension(RecordingFileDao.class, RecordingFileDao::findAll)
                .stream()
                .filter(file -> !"deleted".equalsIgnoreCase(file.status()))
                .toList();
    }

    public List<RecordingLogEntry> logs(LoginSession actor) {
        requireAdmin(actor);
        return jdbi.withExtension(RecordingLogDao.class, RecordingLogDao::findAllWithDetails);
    }

    public int retentionDays(LoginSession actor) {
        requireAdmin(actor);
        return jdbi.withExtension(SettingDao.class, dao -> dao.findValue(RETENTION_KEY))
                .map(RecordingManagementService::parseDays)
                .orElse(DEFAULT_RETENTION_DAYS);
    }

    public void setRetentionDays(LoginSession actor, int days) {
        requireAdmin(actor);
        if (days < 1 || days > MAX_RETENTION_DAYS) {
            throw new IllegalArgumentException("Số ngày lưu phải từ 1 đến " + MAX_RETENTION_DAYS + ".");
        }
        jdbi.useExtension(SettingDao.class, dao -> dao.upsert(RETENTION_KEY, Integer.toString(days)));
        jdbi.useExtension(RecordingFileDao.class, dao -> dao.updateExpiryForActive(days));
        List<RecordingFileRow> files = jdbi.withExtension(RecordingFileDao.class, RecordingFileDao::findAll);
        jdbi.useExtension(RecordingLogDao.class, dao -> files.stream()
                .filter(file -> !"deleted".equalsIgnoreCase(file.status()))
                .forEach(file -> dao.insert(actor.userId(), file.recordingFileId(), "set_retention")));
    }

    public RecordingFileRow markViewed(LoginSession actor, long recordingFileId) {
        requireAdmin(actor);
        RecordingFileRow file = requireFile(recordingFileId);
        jdbi.useExtension(RecordingLogDao.class,
                dao -> dao.insert(actor.userId(), recordingFileId, "view"));
        return file;
    }

    public void delete(LoginSession actor, long recordingFileId) {
        requireAdmin(actor);
        RecordingFileRow file = requireFile(recordingFileId);
        deletePhysicalFile(file);
        int changed = jdbi.withExtension(RecordingFileDao.class, dao -> dao.markDeleted(recordingFileId));
        if (changed == 0) {
            throw new IllegalArgumentException("Bản ghi đã bị xóa.");
        }
        jdbi.useExtension(RecordingLogDao.class,
                dao -> dao.insert(actor.userId(), recordingFileId, "delete"));
    }

    /** Deletes stored files whose retention period has expired (BR-10). */
    public int purgeExpired() {
        List<RecordingFileRow> expired = jdbi.withExtension(RecordingFileDao.class,
                dao -> dao.findExpired(OffsetDateTime.now()));
        int purged = 0;
        for (RecordingFileRow file : expired) {
            if ("recording".equalsIgnoreCase(file.status()) || "deleted".equalsIgnoreCase(file.status())) {
                continue;
            }
            try {
                deletePhysicalFile(file);
                if (jdbi.withExtension(RecordingFileDao.class,
                        dao -> dao.markDeleted(file.recordingFileId())) == 0) {
                    continue;
                }
                jdbi.useExtension(RecordingLogDao.class,
                        dao -> dao.insert(file.userId(), file.recordingFileId(), "retention_delete"));
                purged++;
            } catch (RuntimeException exception) {
                LOG.warn("Cannot purge expired recording {}", file.recordingFileId(), exception);
            }
        }
        if (purged > 0) {
            LOG.info("Retention purge removed {} expired recording(s)", purged);
        }
        return purged;
    }

    private RecordingFileRow requireFile(long recordingFileId) {
        return jdbi.withExtension(RecordingFileDao.class, dao -> dao.findById(recordingFileId))
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy bản ghi."));
    }

    private static void deletePhysicalFile(RecordingFileRow file) {
        try {
            Files.deleteIfExists(Path.of(file.filePath()));
        } catch (IOException | RuntimeException exception) {
            throw new UncheckedIOException(
                    "Không thể xóa file ghi hình: " + file.filePath(),
                    exception instanceof IOException ioException
                            ? ioException
                            : new IOException(exception));
        }
    }

    private static int parseDays(String value) {
        try {
            int days = Integer.parseInt(value);
            return days >= 1 && days <= MAX_RETENTION_DAYS ? days : DEFAULT_RETENTION_DAYS;
        } catch (NumberFormatException exception) {
            return DEFAULT_RETENTION_DAYS;
        }
    }

    private static void requireAdmin(LoginSession actor) {
        if (actor == null || actor.role() != UserRole.ADMIN) {
            throw new SecurityException("Chỉ Admin được quản lý bản ghi.");
        }
    }

    @Override
    public void close() {
        purgeExecutor.shutdownNow();
    }
}
