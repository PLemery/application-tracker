-- When the user last sent a handled email back to review. Set by reopen; email-requeue skips these rows,
-- because they wait for the user's decision, not for a rules change.
ALTER TABLE inbound_emails ADD COLUMN reopened_at timestamptz;
