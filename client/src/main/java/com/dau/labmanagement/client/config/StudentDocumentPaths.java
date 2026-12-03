package com.dau.labmanagement.client.config;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/** Resolves the student document directories required by the Client features. */
public final class StudentDocumentPaths {

    private static final Path SHARED_ROOT = Path.of("D:\\ThuMucDungChung");

    private StudentDocumentPaths() {
    }

    /**
     * Resolves the fixed assignment directory for an authenticated student.
     *
     * @param studentId the authenticated student ID
     * @return the student's DeBai directory
     * @throws IllegalArgumentException if the ID is not a safe single directory name
     */
    public static Path deBaiDirectory(String studentId) {
        return studentDirectory(studentId, "DeBai");
    }

    /**
     * Resolves the fixed submission directory for an authenticated student.
     *
     * @param studentId the authenticated student ID
     * @return the student's NopBai directory
     * @throws IllegalArgumentException if the ID is not a safe single directory name
     */
    public static Path nopBaiDirectory(String studentId) {
        return studentDirectory(studentId, "NopBai");
    }

    private static Path studentDirectory(String studentId, String documentFolder) {
        if (studentId == null || studentId.isBlank()) {
            throw new IllegalArgumentException("Student ID is required");
        }

        try {
            Path studentDirectory = Path.of(studentId);
            if (studentDirectory.isAbsolute()
                    || studentDirectory.getNameCount() != 1
                    || ".".equals(studentId)
                    || "..".equals(studentId)) {
                throw new IllegalArgumentException("Student ID is not a valid directory name");
            }

            Path directory = SHARED_ROOT.resolve(studentDirectory)
                    .resolve(documentFolder)
                    .normalize();
            if (!directory.startsWith(SHARED_ROOT)
                    || !SHARED_ROOT.equals(directory.getParent().getParent())) {
                throw new IllegalArgumentException("Student ID is not a valid directory name");
            }
            return directory;
        } catch (InvalidPathException exception) {
            throw new IllegalArgumentException("Student ID is not a valid directory name", exception);
        }
    }
}
