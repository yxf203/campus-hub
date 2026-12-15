-- M1 owns these delivery intents. They commit with the originating M1 business event;
-- public inbox D is called only after that transaction commits.
CREATE TABLE m1_bell_notification (
  id UUID PRIMARY KEY,
  booking_id BIGINT NOT NULL REFERENCES m1_booking(booking_id) ON DELETE RESTRICT,
  event_key VARCHAR(200) NOT NULL,
  recipient_id BIGINT NOT NULL CHECK (recipient_id > 0),
  type VARCHAR(80) NOT NULL,
  title VARCHAR(160) NOT NULL,
  content VARCHAR(2000) NOT NULL,
  object_type VARCHAR(60) NOT NULL,
  object_id VARCHAR(128) NOT NULL,
  target_path VARCHAR(245) NOT NULL,
  occurred_at TIMESTAMPTZ NOT NULL,
  original_ends_at TIMESTAMPTZ NOT NULL,
  state VARCHAR(16) NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING','SENT','SKIPPED')),
  attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0),
  available_at TIMESTAMPTZ NOT NULL,
  last_error VARCHAR(80),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  sent_at TIMESTAMPTZ,
  UNIQUE (event_key, recipient_id, type)
);
CREATE INDEX m1_bell_notification_ready_idx ON m1_bell_notification(available_at,id) WHERE state='PENDING';
CREATE INDEX m1_bell_notification_booking_idx ON m1_bell_notification(booking_id,type);

CREATE TABLE m1_fault_report_cursor (
  singleton BOOLEAN PRIMARY KEY DEFAULT true CHECK (singleton),
  last_cursor BIGINT NOT NULL DEFAULT 0 CHECK (last_cursor >= 0)
);
INSERT INTO m1_fault_report_cursor(singleton,last_cursor) VALUES (true,0);

REVOKE ALL ON m1_bell_notification, m1_fault_report_cursor FROM PUBLIC;
GRANT SELECT, INSERT, UPDATE ON m1_bell_notification TO campus_m1;
GRANT SELECT, UPDATE(last_cursor) ON m1_fault_report_cursor TO campus_m1;
