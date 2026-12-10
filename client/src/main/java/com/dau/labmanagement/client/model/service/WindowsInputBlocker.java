package com.dau.labmanagement.client.model.service;

import com.sun.jna.Native;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;

import java.util.EnumSet;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Coordinates Windows system input blocking across classroom lock and projection. */
public final class WindowsInputBlocker implements AutoCloseable {

    public enum Reason {
        CLASSROOM_LOCK,
        PROJECTION
    }

    @FunctionalInterface
    interface InputApi {
        boolean blockInput(boolean block);
    }

    private final ExecutorService nativeThread =
            Executors.newSingleThreadExecutor(task -> {
                Thread thread = new Thread(task, "windows-input-blocker");
                thread.setDaemon(true);
                return thread;
            });
    private final EnumSet<Reason> reasons = EnumSet.noneOf(Reason.class);
    private final InputApi inputApi;
    private boolean blocked;
    private boolean closed;

    public WindowsInputBlocker() {
        this(WindowsInputBlocker::blockNativeInput);
    }

    WindowsInputBlocker(InputApi inputApi) {
        this.inputApi = Objects.requireNonNull(inputApi);
    }

    public void setBlocked(Reason reason, boolean shouldBlock) {
        Objects.requireNonNull(reason, "reason");
        runOnNativeThread(() -> {
            if (closed && shouldBlock) {
                throw new IllegalStateException("Input blocker is closed");
            }

            boolean wasRequested = reasons.contains(reason);
            if (shouldBlock) {
                reasons.add(reason);
            } else {
                reasons.remove(reason);
            }

            boolean shouldBlockInput = !reasons.isEmpty();
            if (shouldBlockInput == blocked) {
                return;
            }

            if (!inputApi.blockInput(shouldBlockInput)) {
                if (wasRequested) {
                    reasons.add(reason);
                } else {
                    reasons.remove(reason);
                }
                throw new IllegalStateException(
                        "Windows user32!BlockInput returned FALSE.");
            }
            blocked = shouldBlockInput;
        });
    }

    private static boolean blockNativeInput(boolean block) {
        if (!System.getProperty("os.name", "")
                .toLowerCase(java.util.Locale.ROOT).contains("windows")) {
            throw new IllegalStateException(
                    "System input blocking is supported only on Windows.");
        }
        try {
            return NativeUser32.INSTANCE.BlockInput(block ? 1 : 0) != 0;
        } catch (LinkageError error) {
            throw new IllegalStateException(
                    "Could not load or call Windows user32!BlockInput.", error);
        }
    }

    private interface NativeUser32 extends StdCallLibrary {
        NativeUser32 INSTANCE = Native.load(
                "user32", NativeUser32.class, W32APIOptions.DEFAULT_OPTIONS);

        int BlockInput(int block);
    }

    private void runOnNativeThread(Runnable operation) {
        FutureTask<Void> task = new FutureTask<>(operation, null);
        nativeThread.execute(task);
        try {
            task.get();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    "Interrupted while changing system input blocking.", exception);
        } catch (ExecutionException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new IllegalStateException(
                    "Could not change system input blocking.", cause);
        }
    }

    @Override
    public void close() {
        RuntimeException failure = null;
        try {
            runOnNativeThread(() -> {
                reasons.clear();
                if (blocked) {
                    if (!inputApi.blockInput(false)) {
                        throw new IllegalStateException(
                                "Windows could not release blocked input.");
                    }
                    blocked = false;
                }
                closed = true;
            });
        } catch (RuntimeException exception) {
            failure = exception;
        } finally {
            nativeThread.shutdown();
            try {
                if (!nativeThread.awaitTermination(3, TimeUnit.SECONDS)) {
                    nativeThread.shutdownNow();
                }
            } catch (InterruptedException exception) {
                nativeThread.shutdownNow();
                Thread.currentThread().interrupt();
                if (failure == null) {
                    failure = new IllegalStateException(
                            "Interrupted while stopping the input blocker.", exception);
                } else {
                    failure.addSuppressed(exception);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }
}
