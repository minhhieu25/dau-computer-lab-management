ALTER TABLE recording_file
    DROP CONSTRAINT ck_recording_file_status;

ALTER TABLE recording_file
    ADD CONSTRAINT ck_recording_file_status
        CHECK (status IN ('recording', 'stored', 'deleted', 'failed'));
