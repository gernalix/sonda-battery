-- Derived values at export time. All measurements live in the independent archive tables.
CREATE TABLE export_info (
    exported_epoch_ms INTEGER PRIMARY KEY,
    schema_version INTEGER NOT NULL,
    simulated INTEGER NOT NULL,
    range_start_epoch_ms INTEGER NOT NULL,
    range_end_epoch_ms INTEGER NOT NULL,
    monitoring INTEGER NOT NULL,
    sample_minutes INTEGER NOT NULL,
    place TEXT NOT NULL,
    automatic_uid INTEGER NOT NULL,
    usage_access INTEGER NOT NULL,
    analysis_limited INTEGER NOT NULL
);

CREATE TABLE selected_discharge (
    covered_ms INTEGER NOT NULL,
    charge_covered_ms INTEGER NOT NULL,
    level_covered_ms INTEGER NOT NULL,
    excluded_intervals INTEGER NOT NULL,
    sleep_ms INTEGER NOT NULL,
    total_mah REAL,
    total_points INTEGER,
    mah_per_hour REAL,
    points_per_hour REAL
);

CREATE TABLE selected_uid (
    origin TEXT NOT NULL,
    cumulative INTEGER NOT NULL,
    rank INTEGER NOT NULL,
    start_epoch_ms INTEGER NOT NULL,
    end_epoch_ms INTEGER NOT NULL,
    battery_ms INTEGER NOT NULL,
    uid INTEGER NOT NULL,
    label TEXT NOT NULL,
    estimated_mah REAL,
    estimated_coverage_ms INTEGER,
    cpu_ms INTEGER,
    partial_wakelock_ms INTEGER,
    wakeup_alarms INTEGER,
    jobs INTEGER,
    job_ms INTEGER,
    mobile_bytes INTEGER,
    wifi_bytes INTEGER,
    gps_ms INTEGER,
    ble_scan_ms INTEGER,
    foreground_ms INTEGER,
    PRIMARY KEY (origin, cumulative, rank)
) WITHOUT ROWID;

CREATE TABLE selected_comparisons (
    origin TEXT,
    uid INTEGER,
    kind TEXT NOT NULL,
    interval_start_epoch_ms INTEGER NOT NULL,
    interval_end_epoch_ms INTEGER,
    elevated_since_epoch_ms INTEGER,
    elevated_intervals INTEGER NOT NULL,
    observed_mah_per_hour REAL NOT NULL,
    median_mah_per_hour REAL NOT NULL,
    mad_mah_per_hour REAL NOT NULL,
    baseline_n INTEGER NOT NULL,
    unusual INTEGER NOT NULL,
    matched_context INTEGER NOT NULL,
    previous_version TEXT,
    current_version TEXT
);

CREATE TABLE selected_app_usage (
    package_name TEXT PRIMARY KEY,
    label TEXT,
    foreground_ms INTEGER NOT NULL
) WITHOUT ROWID;

CREATE TABLE run_results (
    start_epoch_ms INTEGER PRIMARY KEY REFERENCES runs,
    duration_ms INTEGER,
    screen_sample_fraction REAL,
    mah_per_hour REAL,
    points_per_hour REAL,
    exclusion TEXT,
    pair_number INTEGER
);

CREATE TABLE ab_estimates (
    study_created_epoch_ms INTEGER NOT NULL REFERENCES studies,
    unit TEXT NOT NULL,
    pairs INTEGER NOT NULL,
    mean_a_minus_b REAL NOT NULL,
    ci95_low REAL,
    ci95_high REAL,
    PRIMARY KEY (study_created_epoch_ms, unit)
) WITHOUT ROWID;

-- Full history, independent of the selected window. No window functions required on Android 9.
-- Keep gap handling aligned with segment() in the measurement engine.
CREATE VIEW discharge_intervals AS
WITH edges AS (
    SELECT a.epoch_ms AS start_epoch_ms, b.epoch_ms AS end_epoch_ms,
           b.elapsed_realtime_ms - a.elapsed_realtime_ms AS duration_ms,
           b.uptime_ms - a.uptime_ms AS awake_ms,
           a.boot_count IS NOT b.boot_count AS rebooted,
           a.plugged OR b.plugged AS powered,
           (a.charge_uah - b.charge_uah) / 1000.0 AS mah,
           a.level_pct - b.level_pct AS points
    FROM samples b JOIN samples a ON a.epoch_ms = (
        SELECT max(t.epoch_ms) FROM samples t WHERE t.epoch_ms < b.epoch_ms
    )
), checked AS (
    SELECT *, CASE
        WHEN rebooted OR duration_ms <= 0 OR awake_ms < 0 OR awake_ms > duration_ms + 100 THEN 'REBOOT'
        WHEN abs(end_epoch_ms - start_epoch_ms - duration_ms) > 60000 THEN 'CLOCK'
        WHEN duration_ms > 10800000 THEN 'LONG'
        WHEN powered THEN 'POWER'
        WHEN powered IS NULL OR (mah IS NULL AND points IS NULL) THEN 'MISSING'
        WHEN mah < 0 OR points < 0 THEN 'RISE'
    END AS exclusion
    FROM edges
)
SELECT start_epoch_ms, end_epoch_ms, duration_ms, exclusion,
       CASE WHEN exclusion IS NULL THEN mah END AS discharge_mah,
       CASE WHEN exclusion IS NULL THEN points END AS level_drop_points,
       CASE WHEN exclusion IS NULL THEN max(0, duration_ms - awake_ms) END AS sleep_ms
FROM checked;

-- Pair consecutive reports, not the last two sightings of an individual UID.
-- An absent or decreasing counter contributes NULL, never an invented zero.
CREATE VIEW uid_intervals AS
SELECT a.epoch_ms AS start_epoch_ms, b.epoch_ms AS end_epoch_ms, b.origin, q.uid, q.packages,
       b.cycle_start_epoch_ms, b.battery_ms - a.battery_ms AS battery_ms,
       CASE WHEN b.screen_off_ms - a.screen_off_ms BETWEEN 0 AND b.battery_ms - a.battery_ms
            THEN b.screen_off_ms - a.screen_off_ms END AS screen_off_ms,
       CASE WHEN a.os_build = b.os_build THEN b.os_build END AS os_build,
       CASE WHEN p.version_code = q.version_code THEN q.version_code END AS version_code,
       CASE WHEN q.estimated_mah >= p.estimated_mah THEN q.estimated_mah - p.estimated_mah END AS estimated_mah,
       CASE WHEN q.cpu_ms >= p.cpu_ms THEN q.cpu_ms - p.cpu_ms END AS cpu_ms,
       CASE WHEN q.partial_wakelock_ms >= p.partial_wakelock_ms THEN q.partial_wakelock_ms - p.partial_wakelock_ms END AS partial_wakelock_ms,
       CASE WHEN q.wakeup_alarms >= p.wakeup_alarms THEN q.wakeup_alarms - p.wakeup_alarms END AS wakeup_alarms,
       CASE WHEN q.jobs >= p.jobs THEN q.jobs - p.jobs END AS jobs,
       CASE WHEN q.job_ms >= p.job_ms THEN q.job_ms - p.job_ms END AS job_ms,
       CASE WHEN q.mobile_bytes >= p.mobile_bytes THEN q.mobile_bytes - p.mobile_bytes END AS mobile_bytes,
       CASE WHEN q.wifi_bytes >= p.wifi_bytes THEN q.wifi_bytes - p.wifi_bytes END AS wifi_bytes,
       CASE WHEN q.gps_ms >= p.gps_ms THEN q.gps_ms - p.gps_ms END AS gps_ms,
       CASE WHEN q.ble_scan_ms >= p.ble_scan_ms THEN q.ble_scan_ms - p.ble_scan_ms END AS ble_scan_ms,
       CASE WHEN q.foreground_ms >= p.foreground_ms THEN q.foreground_ms - p.foreground_ms END AS foreground_ms
FROM snapshots b
JOIN snapshots a ON a.origin=b.origin AND a.epoch_ms=(
    SELECT max(t.epoch_ms) FROM snapshots t WHERE t.origin=b.origin AND t.epoch_ms < b.epoch_ms
)
JOIN uid_history_named q ON q.epoch_ms=b.epoch_ms AND q.origin=b.origin
JOIN uid_history_named p ON p.epoch_ms=a.epoch_ms AND p.origin=a.origin AND p.uid=q.uid
WHERE a.cycle_start_epoch_ms=b.cycle_start_epoch_ms AND p.packages IS q.packages
  AND b.elapsed_ms > a.elapsed_ms
  AND abs(b.epoch_ms - a.epoch_ms - (b.elapsed_ms - a.elapsed_ms)) <= 60000
  AND b.battery_ms - a.battery_ms BETWEEN 1 AND b.elapsed_ms - a.elapsed_ms + 1000;

CREATE VIEW uid_process_intervals AS
SELECT u.start_epoch_ms, u.end_epoch_ms, u.origin, u.uid, u.packages,
       q.process_name, q.cpu_ms - p.cpu_ms AS cpu_ms
FROM uid_intervals u
JOIN uid_processes q ON q.epoch_ms=u.end_epoch_ms AND q.origin=u.origin AND q.uid=u.uid
JOIN uid_processes p ON p.epoch_ms=u.start_epoch_ms AND p.origin=u.origin AND p.uid=u.uid
    AND p.process_name=q.process_name
WHERE q.cpu_ms > p.cpu_ms;
