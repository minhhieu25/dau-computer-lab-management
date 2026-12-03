package com.dau.labmanagement.client.config;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StudentDocumentPathsTest {

    @Test
    void resolvesTheAssignmentDirectoryUnderTheAuthenticatedStudentId() {
        assertEquals(
                Path.of("D:\\ThuMucDungChung\\2101207\\DeBai"),
                StudentDocumentPaths.deBaiDirectory("2101207"));
    }

    @Test
    void resolvesTheSubmissionDirectoryUnderTheAuthenticatedStudentId() {
        assertEquals(
                Path.of("D:\\ThuMucDungChung\\2101207\\NopBai"),
                StudentDocumentPaths.nopBaiDirectory("2101207"));
    }

    @Test
    void rejectsStudentIdsThatCouldEscapeTheSharedDirectory() {
        assertThrows(IllegalArgumentException.class,
                () -> StudentDocumentPaths.deBaiDirectory("..\\other-student"));
        assertThrows(IllegalArgumentException.class,
                () -> StudentDocumentPaths.deBaiDirectory("D:\\other-student"));
        assertThrows(IllegalArgumentException.class,
                () -> StudentDocumentPaths.nopBaiDirectory("..\\other-student"));
    }

    @Test
    void rejectsMissingStudentIds() {
        assertThrows(IllegalArgumentException.class,
                () -> StudentDocumentPaths.deBaiDirectory(" "));
        assertThrows(IllegalArgumentException.class,
                () -> StudentDocumentPaths.deBaiDirectory(null));
    }
}
