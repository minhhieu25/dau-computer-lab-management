package com.dau.labmanagement.server.model.service.recording;

import com.dau.labmanagement.server.model.dao.MachineDao;
import com.dau.labmanagement.server.model.dao.RecordingFileDao;
import com.dau.labmanagement.server.model.dao.RecordingLogDao;
import com.dau.labmanagement.server.model.dao.SettingDao;
import com.dau.labmanagement.server.model.dao.StudentSessionDao;
import com.dau.labmanagement.server.model.dao.UserDao;
import com.dau.labmanagement.server.model.entity.MachineRow;
import com.dau.labmanagement.server.model.entity.StudentSessionRow;
import com.dau.labmanagement.server.model.entity.UserRole;
import com.dau.labmanagement.server.model.service.LoginSession;
import com.dau.labmanagement.server.network.tcp.ClientConnectionRegistry;
import com.dau.labmanagement.shared.protocol.MessageType;
import com.dau.labmanagement.shared.protocol.ProtocolFrame;
import com.dau.labmanagement.shared.protocol.ProtocolVersion;
import com.dau.labmanagement.shared.protocol.VideoQuality;
import com.dau.labmanagement.shared.protocol.message.RecordingStatusMessage;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jcodec.api.SequenceEncoder;
import org.jcodec.scale.AWTUtil;
import org.jdbi.v3.core.Jdbi;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Records the selected live-view stream as an MP4 and persists its audit metadata. */
public final class ScreenRecordingService {

    public static final int WIDTH = 854;
    public static final int HEIGHT = 480;
    public static final int FPS = 5;

    private static final long FRAME_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(1) / FPS;
    private static final String RETENTION_SETTING_KEY = "recording.retention_days";
    private static final int MAX_RETENTION_DAYS = 3650;
    private static final byte[] END_OF_STREAM = new byte[0];
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter FILE_TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT);

    private final Jdbi jdbi;
    private final ClientConnectionRegistry connections;
    private final Path recordingRoot;
    private RecordingSession activeRecording;

    public ScreenRecordingService(
            Jdbi jdbi,
            ClientConnectionRegistry connections) {
        this(jdbi, connections, Path.of(System.getProperty("user.dir"), "Recordings"));
    }

    ScreenRecordingService(
            Jdbi jdbi,
            ClientConnectionRegistry connections,
            Path recordingRoot) {
        this.jdbi = Objects.requireNonNull(jdbi);
        this.connections = Objects.requireNonNull(connections);
        this.recordingRoot = Objects.requireNonNull(recordingRoot)
                .toAbsolutePath().normalize();
    }

    public synchronized RecordingSession start(LoginSession teacher, String clientId)
            throws IOException {
        return start(teacher, clientId, VideoQuality.P480);
    }

    public synchronized RecordingSession start(
            LoginSession teacher, String clientId, VideoQuality quality)
            throws IOException {
        requireTeacher(teacher);
        Objects.requireNonNull(quality, "quality");
        if (activeRecording != null) {
            throw new IllegalStateException("A recording is already active.");
        }
        UUID machineGuid;
        try {
            machineGuid = UUID.fromString(clientId);
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Invalid Client ID.", exception);
        }
        MachineRow machine = jdbi.withExtension(
                MachineDao.class,
                dao -> dao.findByGuid(machineGuid)
                        .orElseThrow(() -> new IllegalArgumentException("Machine not found.")));
        StudentSessionRow studentSession = jdbi.withExtension(
                StudentSessionDao.class,
                dao -> dao.findActiveByMachine(machine.machineId())
                        .orElseThrow(() -> new IllegalStateException(
                                "Selected Client has no active student session.")));
        String studentId = jdbi.withExtension(
                UserDao.class,
                dao -> dao.findById(studentSession.userId())
                        .filter(user -> user.deletedAt() == null)
                        .orElseThrow(() -> new IllegalStateException(
                                "Student account is unavailable."))
                        .username());
        ClientConnectionRegistry.ClientConnection connection =
                connections.findAuthenticated(clientId, studentId)
                        .orElseThrow(() -> new IOException("Client is not authenticated as the active student."));

        OffsetDateTime startedAt = OffsetDateTime.now();
        int retentionDays = recordingRetentionDays();
        OffsetDateTime expiresAt = startedAt.plusDays(retentionDays);
        String fileName = safe(teacher.username()) + "_" + safe(studentId) + "_"
                + FILE_TIMESTAMP.format(startedAt) + "_" + UUID.randomUUID() + ".mp4";
        Path teacherDirectory = recordingRoot.resolve(safe(teacher.username())).normalize();
        if (!teacherDirectory.startsWith(recordingRoot)) {
            throw new IOException("Invalid recording directory.");
        }
        Files.createDirectories(teacherDirectory);
        Path destination = teacherDirectory.resolve(fileName);
        Path temporary = teacherDirectory.resolve(fileName + ".part");

        long recordingId = jdbi.inTransaction(handle -> {
            long id = handle.attach(RecordingFileDao.class).insert(
                    teacher.userId(),
                    studentSession.studentSessionId(),
                    fileName,
                    destination.toString(),
                    startedAt,
                    expiresAt);
            handle.attach(RecordingLogDao.class).insert(teacher.userId(), id, "start");
            return id;
        });

        RecordingSession recording = new RecordingSession(
                recordingId, clientId, teacher.userId(), startedAt,
                destination, temporary, connection, quality);
        try {
            recording.startEncoder();
            sendStatus(connection, MessageType.REC_START, recordingId);
            activeRecording = recording;
            return recording;
        } catch (IOException | RuntimeException exception) {
            recording.abortEncoder();
            try {
                markFailed(recordingId, teacher.userId());
            } catch (RuntimeException databaseFailure) {
                exception.addSuppressed(databaseFailure);
            }
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException cleanupFailure) {
                exception.addSuppressed(cleanupFailure);
            }
            if (exception instanceof IOException ioException) {
                throw ioException;
            }
            throw new IOException("Could not start the MP4 recording.", exception);
        }
    }

    public synchronized void appendFrame(RecordingSession recording, byte[] jpeg)
            throws IOException {
        requireActive(recording);
        recording.append(jpeg);
    }

    public synchronized Path stop(RecordingSession recording) throws IOException {
        requireActive(recording);
        activeRecording = null;
        IOException failure = recording.finishEncoder();
        Path savedPath = recording.destination;
        try {
            if (failure != null || recording.frameCount.get() == 0) {
                throw failure == null
                        ? new IOException("The recording did not receive any video frames.")
                        : failure;
            }
            Files.move(recording.temporary, recording.destination,
                    StandardCopyOption.REPLACE_EXISTING);
            long fileSize = Files.size(recording.destination);
            jdbi.inTransaction(handle -> {
                handle.attach(RecordingFileDao.class).finishRecording(
                        recording.recordingId, OffsetDateTime.now(), fileSize);
                handle.attach(RecordingLogDao.class).insert(
                        recording.userId, recording.recordingId, "stop");
                return null;
            });
        } catch (IOException | RuntimeException exception) {
            try {
                markFailed(recording.recordingId, recording.userId);
            } catch (RuntimeException databaseFailure) {
                exception.addSuppressed(databaseFailure);
            }
            if (exception instanceof IOException ioException) {
                failure = ioException;
            } else {
                failure = new IOException("Could not finalize the MP4 recording.", exception);
            }
            try {
                Files.deleteIfExists(recording.temporary);
            } catch (IOException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
        } finally {
            try {
                sendStatus(recording.connection, MessageType.REC_STOP, recording.recordingId);
            } catch (IOException exception) {
                if (failure == null) {
                    failure = exception;
                } else {
                    failure.addSuppressed(exception);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
        return savedPath;
    }

    public synchronized void stopActive() throws IOException {
        if (activeRecording != null) {
            stop(activeRecording);
        }
    }

    private void markFailed(long recordingId, long userId) {
        jdbi.inTransaction(handle -> {
            handle.attach(RecordingFileDao.class).updateStatus(recordingId, "failed");
            handle.attach(RecordingLogDao.class).insert(userId, recordingId, "stop_failed");
            return null;
        });
    }

    private int recordingRetentionDays() {
        String value = jdbi.withExtension(
                SettingDao.class,
                dao -> dao.findValue(RETENTION_SETTING_KEY).orElseThrow(
                        () -> new IllegalStateException(
                                "Recording retention setting is unavailable.")));
        final int days;
        try {
            days = Integer.parseInt(value);
        } catch (NumberFormatException exception) {
            throw new IllegalStateException("Recording retention setting is invalid.", exception);
        }
        if (days < 1 || days > MAX_RETENTION_DAYS) {
            throw new IllegalStateException("Recording retention setting is outside the supported range.");
        }
        return days;
    }

    private static void sendStatus(
            ClientConnectionRegistry.ClientConnection connection,
            MessageType type,
            long recordingId) throws IOException {
        connection.writeFrame(new ProtocolFrame(
                type,
                ProtocolVersion.CURRENT,
                MAPPER.valueToTree(new RecordingStatusMessage(recordingId))));
    }

    private void requireActive(RecordingSession recording) {
        if (recording == null || activeRecording != recording) {
            throw new IllegalStateException("Recording is not active.");
        }
    }

    private static void requireTeacher(LoginSession teacher) {
        if (teacher == null || teacher.role() != UserRole.TEACHER) {
            throw new SecurityException("Only a teacher can record a Client screen.");
        }
    }

    private static String safe(String value) {
        return value.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    public static final class RecordingSession {
        private final long recordingId;
        private final String clientId;
        private final long userId;
        private final OffsetDateTime startedAt;
        private final Path destination;
        private final Path temporary;
        private final ClientConnectionRegistry.ClientConnection connection;
        private final VideoQuality quality;
        private final ArrayBlockingQueue<byte[]> frames = new ArrayBlockingQueue<>(10);
        private final CountDownLatch encoderReady = new CountDownLatch(1);
        private final AtomicBoolean acceptingFrames = new AtomicBoolean(true);
        private final AtomicInteger frameCount = new AtomicInteger();
        private volatile IOException encoderFailure;
        private volatile Thread encoderThread;
        private long lastFrameAtNanos;

        private RecordingSession(
                long recordingId,
                String clientId,
                long userId,
                OffsetDateTime startedAt,
                Path destination,
                Path temporary,
                ClientConnectionRegistry.ClientConnection connection,
                VideoQuality quality) {
            this.recordingId = recordingId;
            this.clientId = clientId;
            this.userId = userId;
            this.startedAt = startedAt;
            this.destination = destination;
            this.temporary = temporary;
            this.connection = connection;
            this.quality = quality;
        }

        public long recordingId() {
            return recordingId;
        }

        public String clientId() {
            return clientId;
        }

        public OffsetDateTime startedAt() {
            return startedAt;
        }

        public int frameCount() {
            return frameCount.get();
        }

        private void startEncoder() throws IOException {
            encoderThread = Thread.ofVirtual()
                    .name("mp4-recording-" + recordingId)
                    .start(this::encodeFrames);
            try {
                if (!encoderReady.await(10, TimeUnit.SECONDS)) {
                    throw new IOException("Timed out while opening the MP4 encoder.");
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while opening the MP4 encoder.", exception);
            }
            if (encoderFailure != null) {
                throw encoderFailure;
            }
        }

        private void append(byte[] jpeg) throws IOException {
            Objects.requireNonNull(jpeg, "jpeg");
            if (!acceptingFrames.get()) {
                throw new IOException("The recording is stopping.");
            }
            if (encoderFailure != null) {
                throw encoderFailure;
            }
            long now = System.nanoTime();
            if (lastFrameAtNanos != 0 && now - lastFrameAtNanos < FRAME_INTERVAL_NANOS) {
                return;
            }
            if (!frames.offer(jpeg.clone())) {
                throw new IOException("The MP4 encoder cannot keep up with the live-view stream.");
            }
            lastFrameAtNanos = now;
        }

        private void encodeFrames() {
            SequenceEncoder encoder = null;
            try {
                encoder = SequenceEncoder.createSequenceEncoder(temporary.toFile(), FPS);
                encoderReady.countDown();
                byte[] jpeg;
                while ((jpeg = frames.take()) != END_OF_STREAM) {
                    BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(jpeg));
                    if (decoded == null) {
                        throw new IOException("Live-view frame is not a valid JPEG image.");
                    }
                    encoder.encodeNativeFrame(AWTUtil.fromBufferedImageRGB(
                            resize(decoded, quality.width(), quality.height())));
                    frameCount.incrementAndGet();
                }
                encoder.finish();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                encoderFailure = new IOException("MP4 encoding was interrupted.", exception);
            } catch (IOException | RuntimeException exception) {
                encoderFailure = exception instanceof IOException ioException
                        ? ioException
                        : new IOException("MP4 encoding failed.", exception);
            } finally {
                encoderReady.countDown();
            }
        }

        private IOException finishEncoder() {
            acceptingFrames.set(false);
            Thread worker = encoderThread;
            if (worker == null) {
                return new IOException("MP4 encoder was not started.");
            }
            while (worker.isAlive() && encoderFailure == null) {
                try {
                    if (frames.offer(END_OF_STREAM, 100, TimeUnit.MILLISECONDS)) {
                        break;
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    return new IOException("Interrupted while stopping MP4 encoding.", exception);
                }
            }
            try {
                worker.join(TimeUnit.SECONDS.toMillis(30));
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return new IOException("Interrupted while finalizing MP4.", exception);
            }
            if (worker.isAlive()) {
                worker.interrupt();
                return new IOException("Timed out while finalizing MP4.");
            }
            return encoderFailure;
        }

        private void abortEncoder() {
            acceptingFrames.set(false);
            Thread worker = encoderThread;
            if (worker != null) {
                worker.interrupt();
                try {
                    worker.join(TimeUnit.SECONDS.toMillis(5));
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        private static BufferedImage resize(
                BufferedImage source, int width, int height) {
            if (source.getWidth() == width && source.getHeight() == height) {
                return source;
            }
            BufferedImage resized = new BufferedImage(width, height, BufferedImage.TYPE_3BYTE_BGR);
            Graphics2D graphics = resized.createGraphics();
            try {
                graphics.setRenderingHint(
                        RenderingHints.KEY_INTERPOLATION,
                        RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                graphics.drawImage(source, 0, 0, width, height, null);
            } finally {
                graphics.dispose();
            }
            return resized;
        }
    }
}
