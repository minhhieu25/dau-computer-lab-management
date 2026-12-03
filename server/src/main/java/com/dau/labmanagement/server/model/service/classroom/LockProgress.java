package com.dau.labmanagement.server.model.service.classroom;

import java.util.Map;
import java.util.UUID;

public record LockProgress(
        UUID commandId,
        boolean locked,
        Map<String, LockTargetStatus> targets) {

    public LockProgress {
        targets = Map.copyOf(targets);
    }

    public long count(LockTargetStatus status) {
        return targets.values().stream()
                .filter(value -> value == status)
                .count();
    }

    public int total() {
        return targets.size();
    }

    public long applied() {
        return count(LockTargetStatus.APPLIED);
    }

    public long pending() {
        return count(LockTargetStatus.PENDING);
    }

    public long finished() {
        return total() - pending();
    }

    public double completionPercent() {
        return total() == 0
                ? 0.0
                : finished() * 100.0 / total();
    }
}