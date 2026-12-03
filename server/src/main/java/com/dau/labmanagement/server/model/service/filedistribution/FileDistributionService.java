package com.dau.labmanagement.server.model.service.filedistribution;

import com.dau.labmanagement.server.model.service.dashboard.MachineSessionRegistry;
import com.dau.labmanagement.server.model.service.dashboard.MachineSnapshot;
import com.dau.labmanagement.server.model.service.dashboard.MachineStatus;
import com.dau.labmanagement.server.network.tcp.ClientConnectionRegistry;
import com.dau.labmanagement.shared.protocol.message.FileBeginMessage;
import com.dau.labmanagement.shared.protocol.message.FileTransferResultMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Coordinates SC-010 transfers for selected authenticated Client connections. */
public final class FileDistributionService implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(FileDistributionService.class);
    private static final Duration RESULT_TIMEOUT = Duration.ofMinutes(2);

    private final MachineSessionRegistry machines;
    private final ClientConnectionRegistry connections;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ConcurrentMap<String, FileTransferProgress> progressByClient =
            new ConcurrentHashMap<>();
    private final AtomicBoolean batchActive = new AtomicBoolean();

    public FileDistributionService(
            MachineSessionRegistry machines, ClientConnectionRegistry connections) {
        this.machines = Objects.requireNonNull(machines, "machines");
        this.connections = Objects.requireNonNull(connections, "connections");
    }

    public void startTransfer(Path source, List<String> selectedClientIds) throws IOException {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(selectedClientIds, "selectedClientIds");
        if (!Files.isRegularFile(source) || !Files.isReadable(source)) {
            throw new IOException("Chọn một file có thể đọc để phát.");
        }
        String fileName = source.getFileName().toString();
        long fileSize = Files.size(source);
        if (selectedClientIds.isEmpty()
                || selectedClientIds.stream().anyMatch(id -> id == null || id.isBlank())) {
            throw new IllegalArgumentException("Chọn ít nhất một máy nhận hợp lệ.");
        }
        if (!batchActive.compareAndSet(false, true)) {
            throw new IllegalStateException("Một lượt phát tài liệu vẫn đang chạy.");
        }

        try {
            progressByClient.clear();
            Map<String, MachineSnapshot> availableMachines = machines.snapshots().stream()
                    .collect(java.util.stream.Collectors.toMap(
                            MachineSnapshot::clientId, machine -> machine, (left, right) -> right));
            List<String> targets = selectedClientIds.stream().distinct().toList();
            List<CompletableFuture<Void>> tasks = new ArrayList<>();

            for (String clientId : targets) {
                MachineSnapshot machine = availableMachines.get(clientId);
                FileTransferProgress progress = new FileTransferProgress(
                        clientId,
                        machine == null ? null : machine.hostname(),
                        machine == null ? null : machine.studentId(),
                        fileName,
                        fileSize);
                progressByClient.put(clientId, progress);
                tasks.add(CompletableFuture.runAsync(
                        () -> sendToMachine(source, fileSize, machine, progress),
                        executor));
            }
            CompletableFuture.allOf(tasks.toArray(CompletableFuture[]::new))
                    .whenComplete((ignored, failure) -> batchActive.set(false));
        } catch (RuntimeException exception) {
            batchActive.set(false);
            throw exception;
        }
    }

    public List<FileTransferSnapshot> snapshots() {
        return progressByClient.values().stream()
                .map(FileTransferProgress::snapshot)
                .sorted(Comparator.comparing(
                        snapshot -> snapshot.hostname() == null
                                ? snapshot.clientId() : snapshot.hostname()))
                .toList();
    }

    public boolean isBatchActive() {
        return batchActive.get();
    }

    public List<MachineSnapshot> eligibleRecipients() {
        return machines.snapshots().stream()
                .filter(this::canReceive)
                .toList();
    }

    public List<MachineSnapshot> recipientMachines() {
        return machines.snapshots();
    }

    public boolean canReceive(MachineSnapshot machine) {
        return machine != null
                && machine.status() != MachineStatus.OFFLINE
                && machine.studentId() != null
                && !machine.studentId().isBlank()
                && connections.findAuthenticated(
                        machine.clientId(), machine.studentId()).isPresent();
    }

    private void sendToMachine(
            Path source,
            long fileSize,
            MachineSnapshot initialMachine,
            FileTransferProgress progress) {
        ClientConnectionRegistry.ClientConnection connection = null;
        ClientConnectionRegistry.TransferHandle handle = null;
        try {
            MachineSnapshot machine = currentMachine(progress.snapshot().clientId());
            if (machine == null || machine.status() == MachineStatus.OFFLINE
                    || machine.studentId() == null || machine.studentId().isBlank()) {
                throw new IOException("Máy không còn kết nối hoặc chưa đăng nhập sinh viên.");
            }
            if (initialMachine == null
                    || !Objects.equals(initialMachine.studentId(), machine.studentId())) {
                throw new IOException("Danh tính sinh viên trên máy đã thay đổi.");
            }
            connection = connections.findAuthenticated(
                            machine.clientId(), machine.studentId())
                    .orElseThrow(() -> new IOException(
                            "Không tìm thấy kết nối TCP đang hoạt động của máy đã chọn."));

            String transferId = UUID.randomUUID().toString();
            handle = connection.beginTransfer(transferId, machine.studentId());
            progress.startSending();
            connection.sendFile(
                    handle,
                    source,
                    new FileBeginMessage(
                            transferId, source.getFileName().toString(), fileSize),
                    progress::recordBytesSent);
            progress.awaitingConfirmation();

            FileTransferResultMessage result = connection.awaitResult(handle, RESULT_TIMEOUT);
            handle = null;
            if (result.success()) {
                progress.complete();
            } else {
                progress.reject(result.message() == null
                        ? "Client từ chối lưu file." : result.message());
            }
        } catch (IOException | RuntimeException exception) {
            if (connection != null && handle != null) {
                connection.cancelTransfer(handle, exception);
            }
            String reason = exception.getMessage() == null
                    ? "Lỗi khi phát file tới máy."
                    : exception.getMessage();
            progress.fail(reason);
            LOG.warn("SC-010 transfer to client {} failed: {}",
                    progress.snapshot().clientId(), reason, exception);
        }
    }

    private MachineSnapshot currentMachine(String clientId) {
        return machines.snapshots().stream()
                .filter(machine -> machine.clientId().equals(clientId))
                .findFirst()
                .orElse(null);
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
