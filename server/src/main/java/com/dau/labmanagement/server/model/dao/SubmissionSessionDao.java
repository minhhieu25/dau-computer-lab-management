package com.dau.labmanagement.server.model.dao;

import com.dau.labmanagement.server.model.entity.SubmissionSessionRow;
import com.dau.labmanagement.server.model.entity.SubmissionSessionProgress;
import org.jdbi.v3.sqlobject.config.RegisterConstructorMapper;
import org.jdbi.v3.sqlobject.customizer.Bind;
import org.jdbi.v3.sqlobject.statement.SqlQuery;
import org.jdbi.v3.sqlobject.statement.SqlUpdate;

import java.util.List;
import java.util.Optional;

/**
 * DAO for the {@code submission_session} table — one "collect homework"
 * round opened by a teacher (BR-05).
 */
@RegisterConstructorMapper(SubmissionSessionRow.class)
public interface SubmissionSessionDao {

    @SqlQuery("""
            SELECT ss.submission_session_id, ss.session_name, ss.started_at, ss.status,
                   count(s.submission_id) AS target_count,
                   count(s.submission_id) FILTER (WHERE s.status = 'submitted') AS submitted_count,
                   count(s.submission_id) FILTER (WHERE s.status = 'failed') AS failed_count
            FROM submission_session ss LEFT JOIN submission s USING (submission_session_id)
            WHERE ss.user_id = :userId
            GROUP BY ss.submission_session_id
            ORDER BY ss.started_at DESC""")
    @RegisterConstructorMapper(SubmissionSessionProgress.class)
    List<SubmissionSessionProgress> progressForTeacher(@Bind("userId") long userId);

    @SqlQuery("""
            INSERT INTO submission_session (user_id, session_name, status)
            VALUES (:userId, :sessionName, 'collecting')
            RETURNING submission_session_id""")
    long insert(@Bind("userId") long userId, @Bind("sessionName") String sessionName);

    @SqlQuery("""
            SELECT submission_session_id, user_id, session_name, started_at, ended_at, status
            FROM submission_session
            WHERE submission_session_id = :submissionSessionId""")
    Optional<SubmissionSessionRow> findById(@Bind("submissionSessionId") long submissionSessionId);

    @SqlQuery("""
            SELECT submission_session_id, user_id, session_name, started_at, ended_at, status
            FROM submission_session
            ORDER BY started_at DESC""")
    List<SubmissionSessionRow> findAll();

    @SqlQuery("""
            SELECT submission_session_id, user_id, session_name, started_at, ended_at, status
            FROM submission_session WHERE user_id = :userId ORDER BY started_at DESC""")
    List<SubmissionSessionRow> findByTeacher(@Bind("userId") long userId);

    @SqlUpdate("""
            UPDATE submission_session
            SET ended_at = now(), status = 'completed'
            WHERE submission_session_id = :submissionSessionId AND user_id = :userId AND ended_at IS NULL""")
    int endSession(@Bind("submissionSessionId") long submissionSessionId, @Bind("userId") long userId);
}
