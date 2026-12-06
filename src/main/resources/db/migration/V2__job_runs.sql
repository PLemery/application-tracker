CREATE TABLE job_runs (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  job_name text NOT NULL,
  started_at timestamptz NOT NULL,
  finished_at timestamptz,
  status text NOT NULL CHECK (status IN ('RUNNING','SUCCEEDED','FAILED')),
  items_processed integer,
  error text
);
CREATE UNIQUE INDEX job_runs_one_running_uq ON job_runs (job_name) WHERE status = 'RUNNING';
CREATE INDEX job_runs_name_started_idx ON job_runs (job_name, started_at DESC);
