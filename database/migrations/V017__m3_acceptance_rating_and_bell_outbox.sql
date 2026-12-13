-- C/M3 member 6, 2026-12-08 increment. Additive objects only.
-- 1) Acceptance stays a dispatcher decision; the 1-5 rating is a separate, later operation,
--    so it gets its own actor/time columns next to the existing V010 rating column.
-- 2) The public in-app inbox (D) is fed through a durable outbox that is written in the same
--    business transaction and delivered over the existing D service bearer.
-- 3) D delivers to a numeric identity id. M3 never reads identity tables; the mapping is either
--    recorded from a verified /auth/me session or written by a trusted administrator.

ALTER TABLE m3_work_order
  ADD COLUMN rating_by BIGINT,
  ADD COLUMN rated_at TIMESTAMPTZ;

-- Historical rows rated by the old combined form: keep their value, attribute it to the recorded
-- acceptance actor when one exists.
UPDATE m3_work_order SET rating_by = accepted_by, rated_at = accepted_at
WHERE rating IS NOT NULL AND rating_by IS NULL;

ALTER TABLE m3_work_order
  ADD CONSTRAINT m3_work_order_rating_time_check CHECK (
    (rating IS NULL AND rated_at IS NULL) OR (rating IS NOT NULL AND rated_at IS NOT NULL)
  );

CREATE TABLE m3_identity_link (
  username VARCHAR(64) PRIMARY KEY CHECK (username = lower(btrim(username)) AND length(username) > 0),
  user_id BIGINT NOT NULL CHECK (user_id > 0),
  linked_at TIMESTAMPTZ NOT NULL,
  source VARCHAR(16) NOT NULL CHECK (source IN ('SESSION', 'ADMIN'))
);
COMMENT ON TABLE m3_identity_link IS
  'Trusted username to identity id mapping for D recipients. SESSION rows come from a verified /auth/me, ADMIN rows from a trusted administrator task.';

CREATE TABLE m3_bell_notification (
  id UUID PRIMARY KEY,
  event_key VARCHAR(200) NOT NULL CHECK (length(btrim(event_key)) > 0),
  recipient_id BIGINT CHECK (recipient_id IS NULL OR recipient_id > 0),
  recipient_username VARCHAR(64) NOT NULL CHECK (recipient_username = lower(btrim(recipient_username)) AND length(recipient_username) > 0),
  type VARCHAR(80) NOT NULL CHECK (length(btrim(type)) > 0),
  title VARCHAR(160) NOT NULL CHECK (length(btrim(title)) > 0),
  content VARCHAR(2000) NOT NULL CHECK (length(btrim(content)) > 0),
  object_type VARCHAR(60) NOT NULL CHECK (length(btrim(object_type)) > 0),
  object_id VARCHAR(128) NOT NULL CHECK (length(btrim(object_id)) > 0),
  target_path VARCHAR(245) NOT NULL CHECK (target_path ~ '^/app/[a-zA-Z0-9/_-]{1,240}$'),
  occurred_at TIMESTAMPTZ NOT NULL,
  state VARCHAR(16) NOT NULL CHECK (state IN ('PENDING', 'RETRY', 'SENT', 'MANUAL')),
  attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0),
  available_at TIMESTAMPTZ NOT NULL,
  last_code VARCHAR(80),
  created_at TIMESTAMPTZ NOT NULL,
  sent_at TIMESTAMPTZ,
  -- Same logical event, recipient and type is one inbox item; D deduplicates on the same key.
  UNIQUE (event_key, recipient_username, type)
);
COMMENT ON TABLE m3_bell_notification IS
  'Durable M3 to D outbox. A persisted row is not proof of delivery; SENT is written only after D accepted the event.';
CREATE INDEX m3_bell_notification_ready_idx ON m3_bell_notification(state, available_at);

REVOKE ALL ON m3_identity_link, m3_bell_notification FROM PUBLIC;
DO $$ BEGIN
  IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'campus_m3') THEN
    GRANT SELECT, INSERT, UPDATE ON m3_identity_link TO campus_m3;
    GRANT SELECT, INSERT, UPDATE ON m3_bell_notification TO campus_m3;
  END IF;
END $$;
