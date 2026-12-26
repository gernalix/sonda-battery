-- All absolute times are UTC Unix milliseconds. Null is an unavailable reading.
CREATE TABLE IF NOT EXISTS samples (
    epoch_ms INTEGER PRIMARY KEY,
    elapsed_realtime_ms INTEGER NOT NULL,
    uptime_ms INTEGER NOT NULL,
    boot_count INTEGER,
    level_pct INTEGER CHECK(level_pct BETWEEN 0 AND 100),
    charge_uah INTEGER,
    current_ua INTEGER,
    voltage_mv INTEGER,
    temperature_deci_c INTEGER,
    plugged INTEGER,
    screen_on INTEGER NOT NULL,
    network TEXT NOT NULL,
    cell_level INTEGER,
    wifi_level INTEGER,
    brightness_pct INTEGER,
    location_enabled INTEGER,
    power_saver INTEGER NOT NULL,
    device_idle INTEGER NOT NULL,
    place TEXT NOT NULL,
    night INTEGER NOT NULL,
    os_build TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS snapshots (
    epoch_ms INTEGER NOT NULL,
    origin TEXT NOT NULL,
    cycle_start_epoch_ms INTEGER NOT NULL,
    elapsed_ms INTEGER NOT NULL,
    battery_ms INTEGER NOT NULL,
    screen_off_ms INTEGER,
    os_build TEXT NOT NULL,
    capacity_mah INTEGER,
    ignored_lines INTEGER NOT NULL,
    screen_on INTEGER,
    network TEXT,
    night INTEGER,
    place TEXT,
    power_saver INTEGER,
    brightness_band INTEGER,
    weak_signal INTEGER,
    clock_source TEXT NOT NULL CHECK (clock_source IN ('DEVICE', 'CYCLE')),
    PRIMARY KEY (epoch_ms, origin),
    CHECK (clock_source = 'DEVICE' OR epoch_ms = cycle_start_epoch_ms + elapsed_ms)
) WITHOUT ROWID;

CREATE TABLE IF NOT EXISTS uid_stats (
    epoch_ms INTEGER NOT NULL,
    origin TEXT NOT NULL,
    uid INTEGER NOT NULL,
    ordinal INTEGER NOT NULL,
    version_code TEXT,
    estimated_mah REAL,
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
    is_system INTEGER NOT NULL,
    PRIMARY KEY (epoch_ms, origin, uid),
    FOREIGN KEY (epoch_ms, origin) REFERENCES snapshots ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX IF NOT EXISTS uid_history ON uid_stats(uid, origin, epoch_ms);
CREATE INDEX IF NOT EXISTS by_source ON snapshots(origin, epoch_ms);

CREATE TABLE IF NOT EXISTS uid_packages (
    epoch_ms INTEGER NOT NULL,
    origin TEXT NOT NULL,
    uid INTEGER NOT NULL,
    ordinal INTEGER NOT NULL,
    package_name TEXT NOT NULL,
    PRIMARY KEY (epoch_ms, origin, uid, ordinal),
    FOREIGN KEY (epoch_ms, origin, uid) REFERENCES uid_stats ON DELETE CASCADE
) WITHOUT ROWID;

CREATE TABLE IF NOT EXISTS uid_processes (
    epoch_ms INTEGER NOT NULL,
    origin TEXT NOT NULL,
    uid INTEGER NOT NULL,
    ordinal INTEGER NOT NULL,
    process_name TEXT NOT NULL,
    cpu_ms INTEGER NOT NULL,
    PRIMARY KEY (epoch_ms, origin, uid, ordinal),
    FOREIGN KEY (epoch_ms, origin, uid) REFERENCES uid_stats ON DELETE CASCADE
) WITHOUT ROWID;

CREATE TABLE IF NOT EXISTS traces (
    epoch_ms INTEGER PRIMARY KEY,
    origin TEXT NOT NULL,
    capture_start_epoch_ms INTEGER,
    capture_end_epoch_ms INTEGER,
    duration_ns INTEGER NOT NULL,
    min_khz INTEGER,
    max_khz INTEGER,
    incomplete INTEGER NOT NULL,
    cpu_ns INTEGER NOT NULL,
    thread_switches INTEGER NOT NULL,
    cpu_count INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS trace_threads (
    trace_epoch_ms INTEGER NOT NULL REFERENCES traces ON DELETE CASCADE,
    ordinal INTEGER NOT NULL,
    tid INTEGER NOT NULL,
    pid INTEGER,
    uid INTEGER,
    process_name TEXT,
    thread_name TEXT NOT NULL,
    cpu_ns INTEGER NOT NULL,
    PRIMARY KEY (trace_epoch_ms, ordinal)
) WITHOUT ROWID;

CREATE TABLE IF NOT EXISTS trace_rails (
    trace_epoch_ms INTEGER NOT NULL REFERENCES traces ON DELETE CASCADE,
    ordinal INTEGER NOT NULL,
    component TEXT NOT NULL,
    energy_uws INTEGER NOT NULL,
    PRIMARY KEY (trace_epoch_ms, ordinal)
) WITHOUT ROWID;

CREATE TABLE IF NOT EXISTS studies (
    created_epoch_ms INTEGER PRIMARY KEY,
    title TEXT NOT NULL,
    variant_a TEXT NOT NULL,
    variant_b TEXT NOT NULL,
    target_minutes INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS runs (
    start_epoch_ms INTEGER PRIMARY KEY REFERENCES samples,
    study_created_epoch_ms INTEGER NOT NULL REFERENCES studies ON DELETE CASCADE,
    variant TEXT NOT NULL CHECK(variant IN ('A','B')),
    end_epoch_ms INTEGER REFERENCES samples,
    automatic INTEGER NOT NULL
);

CREATE UNIQUE INDEX IF NOT EXISTS one_active ON runs((1)) WHERE end_epoch_ms IS NULL;
CREATE INDEX IF NOT EXISTS runs_by_study ON runs(study_created_epoch_ms, start_epoch_ms);

CREATE VIEW IF NOT EXISTS uid_history_named AS
SELECT u.*, s.cycle_start_epoch_ms, s.battery_ms,
       (SELECT group_concat(p.package_name, ', ') FROM uid_packages p
        WHERE p.epoch_ms=u.epoch_ms AND p.origin=u.origin AND p.uid=u.uid) AS packages
FROM uid_stats u JOIN snapshots s USING (epoch_ms, origin);

CREATE VIEW IF NOT EXISTS process_cpu AS
SELECT t.trace_epoch_ms, s.capture_start_epoch_ms, s.capture_end_epoch_ms, s.origin,
       t.uid, t.pid, t.process_name, SUM(t.cpu_ns) AS cpu_ns, COUNT(*) AS threads
FROM trace_threads t JOIN traces s ON s.epoch_ms=t.trace_epoch_ms
WHERE t.pid IS NOT NULL
GROUP BY t.trace_epoch_ms, t.uid, t.pid, t.process_name;
