-- TEST-008: cumulative counters of the perf database, read before and after a run; run.sh prints the difference.
SELECT xact_commit, xact_rollback, deadlocks, tup_inserted, tup_updated, tup_deleted, tup_fetched,
       blks_read, blks_hit, temp_bytes, conflicts
  FROM pg_stat_database WHERE datname = current_database();
