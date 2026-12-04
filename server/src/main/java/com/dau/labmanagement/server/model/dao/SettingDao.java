package com.dau.labmanagement.server.model.dao;

import org.jdbi.v3.sqlobject.customizer.Bind;
import org.jdbi.v3.sqlobject.statement.SqlQuery;
import org.jdbi.v3.sqlobject.statement.SqlUpdate;

import java.util.Optional;

/** Key/value application settings, including the recording retention period. */
public interface SettingDao {

    @SqlQuery("SELECT setting_value FROM app_setting WHERE setting_key = :key")
    Optional<String> findValue(@Bind("key") String key);

    @SqlUpdate("""
            INSERT INTO app_setting (setting_key, setting_value)
            VALUES (:key, :value)
            ON CONFLICT (setting_key)
            DO UPDATE SET setting_value = EXCLUDED.setting_value, updated_at = now()""")
    int upsert(@Bind("key") String key, @Bind("value") String value);
}
