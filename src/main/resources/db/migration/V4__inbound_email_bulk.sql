-- Sent as bulk mail (List-Unsubscribe, List-Id or Precedence: bulk/list/junk): a hint that the email is a posting or newsletter.
ALTER TABLE inbound_emails ADD COLUMN is_bulk boolean NOT NULL DEFAULT false;
