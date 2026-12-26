-- Eseguire con sqlite3 -readonly sonda.sqlite < tools/analisi.sql
.headers on
.mode column
PRAGMA query_only=ON;
PRAGMA integrity_check;
PRAGMA foreign_key_check;

SELECT schema_version, simulated, exported_epoch_ms, range_start_epoch_ms, range_end_epoch_ms, analysis_limited
FROM export_info;

SELECT count(*) AS samples, min(epoch_ms) AS first_epoch_ms, max(epoch_ms) AS last_epoch_ms
FROM samples;

SELECT origin, count(*) AS reports, min(epoch_ms) AS first_epoch_ms, max(epoch_ms) AS last_epoch_ms
FROM snapshots GROUP BY origin;

SELECT origin, rank, uid, label, round(estimated_mah, 3) AS mah,
       round(3600000.0 * estimated_mah / nullif(estimated_coverage_ms, 0), 3) AS mah_h,
       cpu_ms, partial_wakelock_ms, wakeup_alarms
FROM selected_uid WHERE cumulative=0 AND rank <= 10 ORDER BY origin, rank;

SELECT origin, uid, kind, interval_start_epoch_ms, elevated_since_epoch_ms,
       elevated_intervals, baseline_n, round(observed_mah_per_hour - median_mah_per_hour, 2) AS extra_mah_h
FROM selected_comparisons WHERE unusual = 1 ORDER BY extra_mah_h DESC;

SELECT title, unit, pairs, round(mean_a_minus_b, 3) AS saving,
       round(ci95_low, 3) AS low, round(ci95_high, 3) AS high
FROM ab_estimates JOIN studies ON study_created_epoch_ms=created_epoch_ms
ORDER BY created_epoch_ms DESC, unit;

SELECT trace_epoch_ms, uid, pid, process_name, round(cpu_ns / 1e6, 2) AS cpu_ms, threads
FROM process_cpu WHERE trace_epoch_ms = (SELECT max(epoch_ms) FROM traces)
ORDER BY cpu_ns DESC LIMIT 10;

-- Storico completo. Le viste sottraggono solo contatori compatibili.
SELECT start_epoch_ms, end_epoch_ms, duration_ms, exclusion,
       discharge_mah, level_drop_points, sleep_ms
FROM discharge_intervals ORDER BY end_epoch_ms DESC LIMIT 10;

SELECT origin, uid, packages, round(sum(estimated_mah), 3) AS mah,
       round(sum(battery_ms) / 3600000.0, 3) AS hours_with_estimate,
       round(3600000.0 * sum(estimated_mah) / sum(battery_ms), 3) AS mah_h
FROM uid_intervals WHERE estimated_mah IS NOT NULL
GROUP BY origin, uid, packages HAVING sum(battery_ms) >= 60000
ORDER BY mah DESC LIMIT 10;

SELECT origin, uid, packages, process_name, sum(cpu_ms) AS total_cpu_ms
FROM uid_process_intervals GROUP BY origin, uid, packages, process_name
ORDER BY total_cpu_ms DESC LIMIT 10;
