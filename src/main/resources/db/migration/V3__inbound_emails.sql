-- Target of inbound_emails_application_fk: a composite FK needs a unique constraint on exactly (id, user_id).
ALTER TABLE applications ADD CONSTRAINT applications_id_user_uq UNIQUE (id, user_id);

CREATE TABLE inbound_emails (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id bigint NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  message_id text NOT NULL,
  from_address text NOT NULL,
  from_name text,
  subject text NOT NULL DEFAULT '',
  received_at timestamptz NOT NULL,           -- the email's Date header (clamped to fetch time)
  body_text text NOT NULL DEFAULT '',
  state text NOT NULL DEFAULT 'RECEIVED' CHECK (state IN
    ('RECEIVED','AUTO_APPLIED','LINKED','IGNORED','PENDING_REVIEW','ACCEPTED','DISMISSED')),
  detected_status text CHECK (detected_status IN ('APPLIED','OA','INTERVIEW','OFFER','REJECTED','IGNORE','UNKNOWN')),
  confidence numeric(3,2),
  rule text,                                   -- id of the rule that fired, for tuning
  extracted_company text,
  extracted_title text,
  application_id bigint,
  candidate_ids bigint[],                      -- possible matches shown in the inbox
  note text,                                   -- outcome or reason for review, shown in the UI
  fetched_at timestamptz NOT NULL,
  processed_at timestamptz,
  version bigint NOT NULL DEFAULT 0,
  CONSTRAINT inbound_emails_user_message_uq UNIQUE (user_id, message_id),
  CONSTRAINT inbound_emails_application_fk FOREIGN KEY (application_id, user_id)
    REFERENCES applications(id, user_id) ON DELETE SET NULL (application_id)
);
CREATE INDEX inbound_emails_user_state_idx ON inbound_emails (user_id, state, received_at, id);
CREATE INDEX inbound_emails_application_idx ON inbound_emails (application_id);

ALTER TABLE status_history ADD CONSTRAINT status_history_inbound_email_fk
  FOREIGN KEY (inbound_email_id) REFERENCES inbound_emails(id) ON DELETE SET NULL;

CREATE TABLE mail_sync_state (
  source_key text PRIMARY KEY,                 -- "<username>:<folder>"
  uid_validity bigint NOT NULL,
  last_uid bigint NOT NULL,
  updated_at timestamptz NOT NULL
);
