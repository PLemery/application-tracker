-- Senders the user told the inbox to ignore or trust. A rule matches on address and display name together:
-- a shared ATS address (no-reply@us.greenhouse-mail.io) sends mail for every company, told apart by its name.
CREATE TABLE sender_rules (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id bigint NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  from_address text NOT NULL,           -- lowercased
  from_name text NOT NULL DEFAULT '',   -- '' when the email had none
  action text NOT NULL CHECK (action IN ('IGNORE','TRUST')),
  created_at timestamptz NOT NULL,
  CONSTRAINT sender_rules_user_sender_uq UNIQUE (user_id, from_address, from_name)
);
