-- Dashboard analytics read one user's *effective* status history (not undone, not reverted).
-- Benchmarked on 10K applications across 50 users, the planner seq-scanned all of status_history
-- for every dashboard query and ignored status_history_app_idx: with the default
-- random_page_cost (4, tuned for spinning disks) ~200 index probes looked dearer than one full scan.

-- Covering partial index: only effective rows, carrying the columns the stats CTE reads,
-- so the dashboard is served by index-only scans.
CREATE INDEX status_history_effective_idx
    ON status_history (application_id)
    INCLUDE (new_status, occurred_at, changed_by)
    WHERE is_undo = false AND reverted_by_id IS NULL;

-- Postgres and Neon run on SSDs, where random reads cost about the same as sequential ones.
-- Set on the app's own role (allowed without owning the database); applies to new sessions.
ALTER ROLE CURRENT_USER SET random_page_cost = 1.1;
