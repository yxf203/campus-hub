-- C/M3 member 6. Additive objects only; no IAM/M1 business rows are changed.
-- V011 must be checked for collisions again before the human submits the branch.
-- Acceptance uses the existing m3_work_order columns; this migration adds durable
-- notification intents, trusted recipient contacts and one-time escalation records.

CREATE TABLE m3_notification (
  id UUID PRIMARY KEY,
  source VARCHAR(8) NOT NULL CHECK (source IN ('M1', 'M2', 'M3')),
  event_key VARCHAR(160) NOT NULL CHECK (length(btrim(event_key)) > 0),
  type VARCHAR(64) NOT NULL CHECK (length(btrim(type)) > 0),
  recipient_id BIGINT CHECK (recipient_id IS NULL OR recipient_id > 0),
  recipient_username VARCHAR(64) NOT NULL CHECK (recipient_username = lower(btrim(recipient_username)) AND length(recipient_username) > 0),
  subject VARCHAR(200) NOT NULL CHECK (length(btrim(subject)) > 0 AND subject !~ E'[\r\n]'),
  body VARCHAR(4000) NOT NULL CHECK (length(btrim(body)) > 0),
  state VARCHAR(16) NOT NULL CHECK (state IN ('PENDING', 'PROCESSING', 'RETRY', 'SENT', 'MANUAL')),
  attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0),
  available_at TIMESTAMPTZ NOT NULL,
  lease_until TIMESTAMPTZ,
  claim_token UUID,
  last_code VARCHAR(80),
  created_at TIMESTAMPTZ NOT NULL,
  sent_at TIMESTAMPTZ,
  UNIQUE (source, event_key)
);
COMMENT ON TABLE m3_notification IS
  'Durable notification intent. PERSISTED/ACCEPTED is not proof of delivery; SMTP is at-least-once across crash windows.';
COMMENT ON COLUMN m3_notification.recipient_username IS
  'Trusted M3 contact key. External callers may not supply an email address.';
CREATE INDEX m3_notification_ready_idx ON m3_notification(state, available_at, lease_until);
CREATE INDEX m3_notification_recipient_idx ON m3_notification(recipient_username, created_at DESC);

CREATE TABLE m3_notification_contact (
  username VARCHAR(64) PRIMARY KEY CHECK (username = lower(btrim(username)) AND length(username) > 0),
  email VARCHAR(254) NOT NULL CHECK (email = btrim(email) AND length(email) BETWEEN 3 AND 254
    AND email ~ '^[^@[:space:]]+@[^@[:space:]]+\.[^@[:space:]]+$'),
  updated_at TIMESTAMPTZ NOT NULL
);
COMMENT ON TABLE m3_notification_contact IS
  'Verified recipient addresses, written only by a trusted administrator SQL task. No default addresses and no browser write API.';

CREATE TABLE m3_escalation (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  work_order_id UUID NOT NULL REFERENCES m3_work_order(id),
  stage VARCHAR(24) NOT NULL CHECK (stage IN ('START_OVERDUE', 'REPAIR_OVERDUE', 'SYNC_STALLED')),
  level INTEGER NOT NULL CHECK (level BETWEEN 1 AND 2),
  deadline TIMESTAMPTZ NOT NULL,
  order_status VARCHAR(32) NOT NULL,
  assignee_username VARCHAR(64),
  target_username VARCHAR(64),
  notification_id UUID REFERENCES m3_notification(id),
  created_at TIMESTAMPTZ NOT NULL,
  -- The same stage/level/deadline is recorded and notified once. A rejected
  -- acceptance starts a new repair deadline, so a new row is allowed then.
  UNIQUE (work_order_id, stage, level, deadline)
);
COMMENT ON TABLE m3_escalation IS
  'Append-only escalation facts. notification_id IS NULL means no scoped escalation recipient was configured.';
CREATE INDEX m3_escalation_order_idx ON m3_escalation(work_order_id, id);

REVOKE ALL ON m3_notification, m3_notification_contact, m3_escalation FROM PUBLIC;
-- Original CI/bootstrap only creates identity/M1 roles. Keep that path compatible.
-- The M3 setup task grants the same privileges if campus_m3 is created after migration.
DO $$ BEGIN
  IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'campus_m3') THEN
    GRANT USAGE ON SCHEMA public TO campus_m3;
    GRANT SELECT ON m3_notification_contact TO campus_m3;
    GRANT SELECT, INSERT, UPDATE ON m3_notification TO campus_m3;
    GRANT SELECT, INSERT, UPDATE ON m3_escalation TO campus_m3;
    GRANT USAGE, SELECT ON SEQUENCE m3_escalation_id_seq TO campus_m3;
  END IF;
END $$;
