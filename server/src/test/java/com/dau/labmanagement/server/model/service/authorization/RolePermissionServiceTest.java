package com.dau.labmanagement.server.model.service.authorization;

import com.dau.labmanagement.server.model.entity.UserRole;
import com.dau.labmanagement.server.model.service.LoginSession;

import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RolePermissionServiceTest {

    private final RolePermissionService service =
            new RolePermissionService();

    private LoginSession session(UserRole role) {
        return new LoginSession(
                UUID.randomUUID(),
                1L,
                "test-user",
                "Test User",
                role,
                OffsetDateTime.now()
        );
    }

    @Test
    void adminReceivesOnlyAdministrativeFeatures() {
        assertEquals(List.of(
                ServerFeature.ADMIN_DASHBOARD,
                ServerFeature.ACCOUNT_MANAGEMENT,
                ServerFeature.RECORDING_ADMINISTRATION
        ), service.allowedFeatures(UserRole.ADMIN));
    }

    @Test
    void teacherReceivesOnlyClassroomFeatures() {
        assertEquals(List.of(
                ServerFeature.TEACHER_DASHBOARD,
                ServerFeature.LIVE_VIEW,
                ServerFeature.SCREEN_LOCK,
                ServerFeature.LECTURE_BROADCAST,
                ServerFeature.FILE_DISTRIBUTION,
                ServerFeature.SUBMISSION_COLLECTION,
                ServerFeature.PERSONAL_RECORDINGS
        ), service.allowedFeatures(UserRole.TEACHER));
    }

    @Test
    void adminCannotControlClassroom() {
        for (ServerFeature feature :
                service.allowedFeatures(UserRole.TEACHER)) {
            assertFalse(service.isAllowed(UserRole.ADMIN, feature));
        }
    }

    @Test
    void teacherCannotAccessAdministration() {
        for (ServerFeature feature :
                service.allowedFeatures(UserRole.ADMIN)) {
            assertFalse(service.isAllowed(UserRole.TEACHER, feature));
        }
    }

    @Test
    void studentHasNoServerPermissions() {
        assertTrue(service.allowedFeatures(UserRole.STUDENT).isEmpty());

        for (ServerFeature feature : ServerFeature.values()) {
            assertFalse(service.isAllowed(UserRole.STUDENT, feature));
        }
    }

    @Test
    void nullRoleHasNoPermissions() {
        assertTrue(service.allowedFeatures(null).isEmpty());
    }

    @Test
    void nullSessionHasNoPermissions() {
        assertTrue(service.allowedFeaturesForSession(null).isEmpty());
        assertFalse(service.isAllowedForSession(
                null, ServerFeature.ADMIN_DASHBOARD));
    }

    @Test
    void nullFeatureIsDenied() {
        assertFalse(service.isAllowed(UserRole.ADMIN, null));
    }

    @Test
    void allowedFeaturesCannotBeModified() {
        assertThrows(UnsupportedOperationException.class,
                () -> service.allowedFeatures(UserRole.ADMIN)
                        .add(ServerFeature.LIVE_VIEW));
    }

    @Test
    void authorizedAdminOperationIsAccepted() {
        assertDoesNotThrow(() -> service.requirePermission(
                session(UserRole.ADMIN),
                ServerFeature.ACCOUNT_MANAGEMENT));
    }

    @Test
    void unauthorizedAdminOperationIsRejected() {
        LoginSession admin = session(UserRole.ADMIN);

        for (ServerFeature feature :
                service.allowedFeatures(UserRole.TEACHER)) {
            assertThrows(SecurityException.class,
                    () -> service.requirePermission(admin, feature));
        }
    }

    @Test
    void unauthorizedTeacherOperationIsRejected() {
        assertThrows(SecurityException.class,
                () -> service.requirePermission(
                        session(UserRole.TEACHER),
                        ServerFeature.ACCOUNT_MANAGEMENT));
    }

    @Test
    void unauthenticatedOperationIsRejected() {
        assertThrows(SecurityException.class,
                () -> service.requirePermission(
                        null, ServerFeature.ADMIN_DASHBOARD));
    }

    @Test
    void studentOperationIsRejected() {
        assertThrows(SecurityException.class,
                () -> service.requirePermission(
                        session(UserRole.STUDENT),
                        ServerFeature.LIVE_VIEW));
    }
}