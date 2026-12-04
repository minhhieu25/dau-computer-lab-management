package com.dau.labmanagement.server.model.dao;

import com.dau.labmanagement.server.model.entity.RecordingLogEntry;
import com.dau.labmanagement.server.model.entity.RecordingLogRow;
import org.jdbi.v3.sqlobject.config.RegisterConstructorMapper;
import org.jdbi.v3.sqlobject.customizer.Bind;
import org.jdbi.v3.sqlobject.statement.SqlQuery;

import java.util.List;

/**
 * DAO for the {@code recording_log} table — audit log of sensitive actions (BR-10).
 */
@RegisterConstructorMapper(RecordingLogRow.class)
@RegisterConstructorMapper(RecordingLogEntry.class)
public interface RecordingLogDao {

    @SqlQuery("""
            INSERT INTO recording_log (user_id, recording_file_id, action)
            VALUES (:userId, :recordingFileId, :action)
            RETURNING recording_log_id""")
    long insert(@Bind("userId") long userId,
                @Bind("recordingFileId") long recordingFileId,
                @Bind("action") String action);

    @SqlQuery("""
            SELECT recording_log_id, user_id, recording_file_id, action, created_at
            FROM recording_log
            WHERE recording_file_id = :recordingFileId
            ORDER BY created_at DESC""")
    List<RecordingLogRow> findByRecordingFile(@Bind("recordingFileId") long recordingFileId);

    @SqlQuery("""
            SELECT l.recording_log_id, l.user_id, l.recording_file_id, l.action, l.created_at,
                   u.username, f.file_name
            FROM recording_log l
            JOIN app_user u USING (user_id)
            JOIN recording_file f USING (recording_file_id)
            ORDER BY l.created_at DESC, l.recording_log_id DESC
            LIMIT 500""")
    List<RecordingLogEntry> findAllWithDetails();
}
