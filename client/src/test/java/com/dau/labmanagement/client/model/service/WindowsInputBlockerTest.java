package com.dau.labmanagement.client.model.service;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WindowsInputBlockerTest {

    @Test
    void blocksUntilAllReasonsHaveBeenReleased() {
        List<Boolean> calls = new ArrayList<>();
        try (WindowsInputBlocker blocker =
                     new WindowsInputBlocker(block -> {
                         calls.add(block);
                         return true;
                     })) {
            blocker.setBlocked(WindowsInputBlocker.Reason.CLASSROOM_LOCK, true);
            blocker.setBlocked(WindowsInputBlocker.Reason.PROJECTION, true);
            blocker.setBlocked(WindowsInputBlocker.Reason.CLASSROOM_LOCK, false);
            blocker.setBlocked(WindowsInputBlocker.Reason.PROJECTION, false);
        }

        assertEquals(List.of(true, false), calls);
    }

    @Test
    void retainsPreviousStateWhenWindowsRejectsTransition() {
        AtomicBoolean allow = new AtomicBoolean(true);
        List<Boolean> calls = new ArrayList<>();
        WindowsInputBlocker blocker = new WindowsInputBlocker(block -> {
            calls.add(block);
            return allow.get();
        });
        blocker.setBlocked(WindowsInputBlocker.Reason.CLASSROOM_LOCK, true);
        allow.set(false);

        assertThrows(IllegalStateException.class,
                () -> blocker.setBlocked(
                        WindowsInputBlocker.Reason.CLASSROOM_LOCK, false));
        allow.set(true);
        blocker.close();

        assertEquals(List.of(true, false, false), calls);
    }
}
