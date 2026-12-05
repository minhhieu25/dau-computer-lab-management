-- V4 / SC-013: admin-configurable retention period for recording files (BR-10).
CREATE TABLE app_setting (
    setting_key   VARCHAR(100) NOT NULL,
    setting_value VARCHAR(255) NOT NULL,
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_app_setting PRIMARY KEY (setting_key)
);

INSERT INTO app_setting (setting_key, setting_value)
VALUES ('recording.retention_days', '30');
