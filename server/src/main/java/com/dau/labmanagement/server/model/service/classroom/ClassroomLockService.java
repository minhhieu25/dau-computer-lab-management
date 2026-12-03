package com.dau.labmanagement.server.model.service.classroom;

import com.dau.labmanagement.server.model.entity.UserRole;
import com.dau.labmanagement.server.model.service.LoginSession;
import com.dau.labmanagement.shared.protocol.classroom.LockCommand;
import com.dau.labmanagement.shared.protocol.classroom.LockCommandResult;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Tracks desired classroom state and command progress.
 * Network delivery is handled by the integration layer.
 */
public final class ClassroomLockService {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final int HISTORY_LIMIT = 100;

    private final Clock clock;

    private final Map<String, LockCommand> desired =
            new HashMap<>();

    private final Map<UUID, Batch> batches =
            new LinkedHashMap<>();

    private LockCommand defaultCommand;
    private long sequence;

    public ClassroomLockService() {
        this(Clock.systemUTC());
    }

    public ClassroomLockService(Clock clock) {
        this.clock = Objects.requireNonNull(clock);
    }

    public synchronized LockCommand issue(
            LoginSession session,
            Collection<String> clientIds,
            boolean wholeClass,
            boolean locked,
            String message) {

        requireTeacher(session);

        Set<String> targets = Set.copyOf(clientIds);

        if (!wholeClass && targets.isEmpty()) {
            throw new IllegalArgumentException(
                    "Select at least one machine");
        }

        if (targets.stream().anyMatch(String::isBlank)) {
            throw new IllegalArgumentException(
                    "Invalid client ID");
        }

        LockCommand command = new LockCommand(
                UUID.randomUUID(),
                ++sequence,
                locked,
                message);

        expire();

        if (wholeClass) {
            for (Batch batch : batches.values()) {
                batch.targets.replaceAll((id, status) ->
                        status == LockTargetStatus.PENDING
                                ? LockTargetStatus.SUPERSEDED
                                : status);
            }

            defaultCommand = command;
            desired.clear();
        }

        Batch batch = new Batch(command, clock.instant());

        for (String clientId : targets) {
            supersede(clientId);

            desired.put(clientId, command);

            batch.targets.put(
                    clientId, LockTargetStatus.PENDING);
        }

        batches.put(command.commandId(), batch);

        while (batches.size() > HISTORY_LIMIT) {
            batches.remove(batches.keySet().iterator().next());
        }

        return command;
    }

    public synchronized Optional<LockCommand> desiredFor(
            String clientId) {

        return Optional.ofNullable(
                desired.getOrDefault(clientId, defaultCommand));
    }

    /**
     * Returns the latest state for a newly connected machine.
     */
    public synchronized Optional<LockCommand> synchronize(
            String clientId) {

        expire();

        Optional<LockCommand> current = desiredFor(clientId);

        current.ifPresent(command -> {
            Batch batch = batches.get(command.commandId());

            if (batch != null) {
                batch.targets.put(
                        clientId, LockTargetStatus.PENDING);

                batch.deadlines.put(
                        clientId,
                        clock.instant().plus(TIMEOUT));
            }
        });

        return current;
    }

    public synchronized boolean acknowledge(
            String clientId,
            LockCommandResult result) {

        expire();

        LockCommand current = desiredFor(clientId).orElse(null);

        if (current == null
                || !current.commandId().equals(result.commandId())
                || current.sequence() != result.sequence()) {
            return false;
        }

        Batch batch = batches.get(result.commandId());

        if (batch == null
                || batch.targets.get(clientId)
                        != LockTargetStatus.PENDING) {
            return false;
        }

        boolean applied = result.success()
                && result.locked() == current.locked();

        batch.targets.put(clientId, applied
                ? LockTargetStatus.APPLIED
                : LockTargetStatus.FAILED);

        return true;
    }

    public synchronized void disconnected(String clientId) {
        for (Batch batch : batches.values()) {
            LockTargetStatus status = batch.targets.get(clientId);

            if (status == LockTargetStatus.PENDING
                    || status == LockTargetStatus.APPLIED) {
                batch.targets.put(
                        clientId,
                        LockTargetStatus.DISCONNECTED);
            }
        }
    }

    public synchronized Optional<LockProgress> progress(
            UUID commandId) {

        expire();

        Batch batch = batches.get(commandId);

        if (batch == null) {
            return Optional.empty();
        }

        return Optional.of(new LockProgress(
                commandId,
                batch.command.locked(),
                batch.targets));
    }

    private void supersede(String clientId) {
        for (Batch batch : batches.values()) {
            if (batch.targets.get(clientId)
                    == LockTargetStatus.PENDING) {

                batch.targets.put(
                        clientId,
                        LockTargetStatus.SUPERSEDED);
            }
        }
    }

    private void expire() {
        Instant now = clock.instant();

        for (Batch batch : batches.values()) {
            batch.targets.replaceAll((id, status) -> {

                Instant deadline = batch.deadlines.getOrDefault(
                        id, batch.createdAt.plus(TIMEOUT));

                if (status == LockTargetStatus.PENDING
                        && !now.isBefore(deadline)) {
                    return LockTargetStatus.TIMED_OUT;
                }

                return status;
            });
        }
    }

    private static void requireTeacher(LoginSession session) {
        if (session == null
                || session.role() != UserRole.TEACHER) {
            throw new SecurityException(
                    "Only teachers may control classroom screens");
        }
    }

    private static final class Batch {

        private final LockCommand command;
        private final Instant createdAt;

        private final Map<String, LockTargetStatus> targets =
                new LinkedHashMap<>();

        private final Map<String, Instant> deadlines =
                new HashMap<>();

        private Batch(LockCommand command, Instant createdAt) {
            this.command = command;
            this.createdAt = createdAt;
        }
    }
}