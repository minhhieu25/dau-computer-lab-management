package com.dau.labmanagement.server.model.dao;

import com.dau.labmanagement.server.model.entity.SubmissionRow;
import com.dau.labmanagement.server.model.entity.SubmissionTargetRow;
import org.jdbi.v3.sqlobject.customizer.Bind;
import org.jdbi.v3.sqlobject.config.RegisterConstructorMapper;
import org.jdbi.v3.sqlobject.statement.SqlQuery;
import org.jdbi.v3.sqlobject.statement.SqlUpdate;

import java.util.List;
import java.util.Optional;

/**
 * DAO for the {@code submission} table (BR-05). A submission starts as
 * 'submitting'; a dropped connection keeps that state so the transfer can resume.
 */
@RegisterConstructorMapper(SubmissionRow.class)
@RegisterConstructorMapper(SubmissionTargetRow.class)
public interface SubmissionDao {

    @SqlQuery("""
            INSERT INTO submission (submission_session_id, student_user_id, machine_id, status)
            VALUES (:submissionSessionId, :studentUserId, :machineId, 'submitting')
            RETURNING submission_id""")
    long insert(@Bind("submissionSessionId") long submissionSessionId,
                @Bind("studentUserId") long studentUserId,
                @Bind("machineId") long machineId);

    @SqlQuery("""
            SELECT submission_id, submission_session_id, student_user_id, machine_id, status, submitted_at
            FROM submission
            WHERE submission_id = :submissionId""")
    Optional<SubmissionRow> findById(@Bind("submissionId") long submissionId);

    @SqlQuery("""
            SELECT submission_id, submission_session_id, student_user_id, machine_id, status, submitted_at
            FROM submission
            WHERE submission_session_id = :submissionSessionId
            ORDER BY submitted_at NULLS LAST, submission_id""")
    List<SubmissionRow> findBySession(@Bind("submissionSessionId") long submissionSessionId);

    @SqlQuery("""
            SELECT s.submission_id,
                   u.username AS student_id,
                   u.full_name AS student_name,
                   m.hostname,
                   m.ip_address,
                   s.status,
                   (SELECT count(*) FROM submission_file sf
                    WHERE sf.submission_id = s.submission_id) AS files_stored,
                   (SELECT COALESCE(sum(sf.file_size_bytes), 0) FROM submission_file sf
                    WHERE sf.submission_id = s.submission_id) AS bytes_stored
            FROM submission s
            JOIN app_user u ON u.user_id = s.student_user_id
            JOIN machine m ON m.machine_id = s.machine_id
            WHERE s.submission_session_id = :submissionSessionId
            ORDER BY u.username""")
    List<SubmissionTargetRow> findTargetsBySession(
            @Bind("submissionSessionId") long submissionSessionId);

    @SqlQuery("""
            SELECT submission_id, submission_session_id, student_user_id, machine_id,
                   status, submitted_at
            FROM submission
            WHERE submission_session_id = :submissionSessionId
              AND student_user_id = :studentUserId
              AND machine_id = :machineId""")
    Optional<SubmissionRow> findBySessionAndTarget(
            @Bind("submissionSessionId") long submissionSessionId,
            @Bind("studentUserId") long studentUserId,
            @Bind("machineId") long machineId);

    @SqlQuery("""
            SELECT s.submission_id, s.submission_session_id, s.student_user_id, s.machine_id,
                   s.status, s.submitted_at
            FROM submission s JOIN submission_session ss USING (submission_session_id)
            WHERE ss.status = 'collecting' AND s.student_user_id = :studentUserId
              AND s.machine_id = :machineId AND s.status = 'submitting'
            ORDER BY ss.started_at DESC LIMIT 1""")
    Optional<SubmissionRow> findOpenForStudentMachine(
            @Bind("studentUserId") long studentUserId, @Bind("machineId") long machineId);

    @SqlUpdate("UPDATE submission SET status = :status WHERE submission_id = :submissionId")
    int updateStatus(@Bind("submissionId") long submissionId, @Bind("status") String status);

    @SqlUpdate("""
            UPDATE submission
            SET status = 'submitted', submitted_at = now()
            WHERE submission_id = :submissionId""")
    int markSubmitted(@Bind("submissionId") long submissionId);
}
