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
