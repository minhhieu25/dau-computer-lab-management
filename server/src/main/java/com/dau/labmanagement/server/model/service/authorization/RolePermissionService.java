package com.dau.labmanagement.server.model.service.authorization;

import com.dau.labmanagement.server.model.entity.UserRole;
import com.dau.labmanagement.server.model.service.LoginSession;

import java.util.List;

/**
 * Central Server feature authorization policy (SC_004, BR-09).
 *
 * <p>Administrators manage accounts and recordings.
 * Teachers control the classroom.
 * Students have no Server feature permissions.</p>
 */
public final class RolePermissionService {

    private static final List<ServerFeature> ADMIN_FEATURES = List.of(
            ServerFeature.ADMIN_DASHBOARD,
            ServerFeature.ACCOUNT_MANAGEMENT,
            ServerFeature.RECORDING_ADMINISTRATION
    );

    private static final List<ServerFeature> TEACHER_FEATURES = List.of(
            ServerFeature.TEACHER_DASHBOARD,
            ServerFeature.LIVE_VIEW,
            ServerFeature.SCREEN_LOCK,
            ServerFeature.LECTURE_BROADCAST,
            ServerFeature.FILE_DISTRIBUTION,
            ServerFeature.SUBMISSION_COLLECTION,
            ServerFeature.PERSONAL_RECORDINGS
    );

    /**
     * Returns an immutable, ordered list of allowed Server features.
     */
    public List<ServerFeature> allowedFeatures(UserRole role) {
        if (role == null) {
            return List.of();
        }

        return switch (role) {
            case ADMIN -> ADMIN_FEATURES;
            case TEACHER -> TEACHER_FEATURES;
            case STUDENT -> List.of();
        };
    }

    public List<ServerFeature> allowedFeaturesForSession(
            LoginSession session) {
        return session == null
                ? List.of()
                : allowedFeatures(session.role());
    }

    public boolean isAllowed(UserRole role, ServerFeature feature) {
        return feature != null
                && allowedFeatures(role).contains(feature);
    }

    public boolean isAllowedForSession(
            LoginSession session, ServerFeature feature) {
        return session != null
                && isAllowed(session.role(), feature);
    }

    /**
     * Rejects access before an unauthorized operation is performed.
     */
    public void requirePermission(
            LoginSession session, ServerFeature feature) {
        if (!isAllowedForSession(session, feature)) {
            throw new SecurityException(
                    "Access denied for Server feature: " + feature);
        }
    }
}