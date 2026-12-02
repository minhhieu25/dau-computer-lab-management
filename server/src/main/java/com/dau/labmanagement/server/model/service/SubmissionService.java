package com.dau.labmanagement.server.model.service;

import com.dau.labmanagement.server.model.dao.*;
import com.dau.labmanagement.server.model.entity.*;
import org.jdbi.v3.core.Jdbi;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.*;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Persists collection rounds and receives student files into ThuBai. */
public final class SubmissionService {
    private final Jdbi jdbi;
    private final Path root;

    public SubmissionService(Jdbi jdbi) {
        this(jdbi, Path.of(System.getProperty("user.dir"), "ThuBai"));
    }

    SubmissionService(Jdbi jdbi, Path root) {
        this.jdbi = Objects.requireNonNull(jdbi);
        this.root = Objects.requireNonNull(root).toAbsolutePath().normalize();
    }

    public long start(LoginSession teacher, String name, List<String> clientIds) {
        if (teacher == null || teacher.role() != UserRole.TEACHER) {
            throw new SecurityException("Chỉ giảng viên được bắt đầu thu bài.");
        }
        String sessionName = name == null ? "" : name.trim();
        if (sessionName.isBlank() || sessionName.length() > 200 || clientIds == null || clientIds.isEmpty()) {
            throw new IllegalArgumentException("Nhập tên đợt và chọn ít nhất một máy.");
        }
        return jdbi.inTransaction(handle -> {
            long sessionId = handle.attach(SubmissionSessionDao.class).insert(teacher.userId(), sessionName);
            SubmissionDao submissions = handle.attach(SubmissionDao.class);
            MachineDao machines = handle.attach(MachineDao.class);
            StudentSessionDao studentSessions = handle.attach(StudentSessionDao.class);
            for (String clientId : clientIds.stream().distinct().toList()) {
                UUID guid;
                try { guid = UUID.fromString(clientId); }
                catch (RuntimeException exception) { continue; }
                machines.findByGuid(guid).ifPresent(machine -> studentSessions
                        .findActiveByMachine(machine.machineId())
                        .ifPresent(student -> submissions.insert(sessionId, student.userId(), machine.machineId())));
            }
            return sessionId;
        });
    }

    public List<SubmissionSessionProgress> progress(LoginSession teacher) {
        requireTeacher(teacher);
        return jdbi.withExtension(SubmissionSessionDao.class,
                dao -> dao.progressForTeacher(teacher.userId()));
    }

    public void finishCollection(LoginSession teacher, long sessionId) {
        requireTeacher(teacher);
        int changed = jdbi.withExtension(SubmissionSessionDao.class,
                dao -> dao.endSession(sessionId, teacher.userId()));
        if (changed == 0) throw new IllegalArgumentException("Đợt thu không tồn tại hoặc đã kết thúc.");
    }

    public Upload begin(long studentSessionId, String relativeName) throws IOException {
        Path relative = Path.of(relativeName == null ? "" : relativeName).normalize();
        if (relative.isAbsolute() || relative.getNameCount() == 0 || relative.startsWith("..")) {
            throw new IOException("Invalid submitted file path");
        }
        StudentSessionRow studentSession = jdbi.withExtension(StudentSessionDao.class,
                dao -> dao.findById(studentSessionId).orElseThrow(() -> new IllegalArgumentException("Student session not found")));
        SubmissionRow submission = jdbi.withExtension(SubmissionDao.class,
                dao -> dao.findOpenForStudentMachine(studentSession.userId(), studentSession.machineId())
                        .orElseThrow(() -> new IllegalStateException("No active collection for this student")));
        UserRow student = jdbi.withExtension(UserDao.class,
                dao -> dao.findById(studentSession.userId()).orElseThrow());
        SubmissionSessionRow collection = jdbi.withExtension(SubmissionSessionDao.class,
                dao -> dao.findById(submission.submissionSessionId()).orElseThrow());
        UserRow teacher = jdbi.withExtension(UserDao.class,
                dao -> dao.findById(collection.userId()).orElseThrow());
        MachineRow machine = jdbi.withExtension(MachineDao.class,
                dao -> dao.findById(studentSession.machineId()).orElseThrow());
        String relativeDir = safe(teacher.username()) + "/" + safe(sessionName(submission.submissionSessionId()))
                + "/" + safe(machine.ipAddress()) + "_" + safe(student.username());
        Path directory = root.resolve(relativeDir).normalize();
        if (!directory.startsWith(root)) throw new IOException("Invalid storage path");
        Files.createDirectories(directory.resolve(relative.getParent() == null ? Path.of("") : relative.getParent()));
        Path destination = directory.resolve(relative).normalize();
        if (!destination.startsWith(directory)) throw new IOException("Invalid submitted file path");
        Path temporary = Files.createTempFile(directory, ".upload-", ".part");
        return new Upload(submission.submissionId(), destination, temporary,
                Files.newOutputStream(temporary, StandardOpenOption.WRITE));
    }

    public void finish(Upload upload, boolean lastFile) throws IOException {
        upload.output.close();
        try {
            Files.move(upload.temporary, upload.destination, StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(upload.temporary, upload.destination, StandardCopyOption.REPLACE_EXISTING);
        }
        jdbi.useExtension(SubmissionFileDao.class, dao -> dao.insert(upload.submissionId,
                upload.destination.getFileName().toString(), upload.destination.toString(), Files.size(upload.destination)));
        if (lastFile) jdbi.useExtension(SubmissionDao.class, dao -> dao.markSubmitted(upload.submissionId));
    }

    public void abort(Upload upload) {
        try { upload.output.close(); Files.deleteIfExists(upload.temporary); }
        catch (IOException ignored) { }
        jdbi.useExtension(SubmissionDao.class, dao -> dao.updateStatus(upload.submissionId, "failed"));
    }

    private String sessionName(long id) {
        return jdbi.withExtension(SubmissionSessionDao.class,
                dao -> dao.findById(id).orElseThrow().sessionName());
    }

    private static void requireTeacher(LoginSession teacher) {
        if (teacher == null || teacher.role() != UserRole.TEACHER) throw new SecurityException("Teacher role required");
    }

    private static String safe(String value) {
        return value == null ? "unknown" : value.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    public static final class Upload {
        private final long submissionId;
        private final Path destination;
        private final Path temporary;
        private final OutputStream output;
        private long bytes;
        Upload(long submissionId, Path destination, Path temporary, OutputStream output) {
            this.submissionId = submissionId;
            this.destination = destination; this.temporary = temporary; this.output = output;
        }
        public void write(byte[] chunk) throws IOException {
            if (chunk.length > 256 * 1024 || bytes + chunk.length > 2L * 1024 * 1024 * 1024) {
                throw new IOException("Submission file exceeds transfer limits");
            }
            output.write(chunk); bytes += chunk.length;
        }
    }
}
