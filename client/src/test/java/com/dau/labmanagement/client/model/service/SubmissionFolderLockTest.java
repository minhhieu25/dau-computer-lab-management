package com.dau.labmanagement.client.model.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class SubmissionFolderLockTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void deniesWritesDuringCollectionAndRestoresOriginalPermissions() throws Exception {
        assumeTrue(System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("windows"));
        Path folder = Files.createDirectory(temporaryDirectory.resolve("NopBai"));
        Path file = Files.writeString(folder.resolve("work.txt"), "initial");

        try (SubmissionFolderLock ignored = SubmissionFolderLock.acquire(folder)) {
            assertArrayEquals("initial".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    Files.readAllBytes(file));
            assertThrows(IOException.class, () -> Files.writeString(file, "changed"));
            assertThrows(IOException.class,
                    () -> Files.writeString(folder.resolve("new-work.txt"), "new"));
        }

        assertTrue(Files.isWritable(file));
        Files.writeString(file, "restored");
    }
}
