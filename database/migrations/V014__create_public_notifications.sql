-- Public D inbox; M1 tables, grants, and mail outbox are unchanged.
CREATE TABLE d_notification_delivery (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 source varchar(8) NOT NULL CHECK(source IN ('M1','M2','M3')),
 event_key varchar(200) NOT NULL,
 recipient_id bigint NOT NULL REFERENCES iam_user(id),
 type varchar(80) NOT NULL,
 title varchar(160) NOT NULL, content varchar(2000) NOT NULL,
 object_type varchar(60) NOT NULL, object_id varchar(128) NOT NULL,
 target_path varchar(245) NOT NULL CHECK(target_path ~ '^/app/[a-zA-Z0-9/_-]+$'),
 occurred_at timestamptz NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
 request_hash char(64) NOT NULL,
 attempts integer NOT NULL DEFAULT 0 CHECK(attempts>=0),
 next_retry_at timestamptz NOT NULL DEFAULT now(), delivered_at timestamptz,
 last_error varchar(120), UNIQUE(source,event_key,recipient_id,type)
);
CREATE INDEX d_notification_retry ON d_notification_delivery(next_retry_at) WHERE delivered_at IS NULL;
CREATE TABLE d_notification (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 delivery_id uuid NOT NULL UNIQUE REFERENCES d_notification_delivery(id),
 source varchar(8) NOT NULL, recipient_id bigint NOT NULL REFERENCES iam_user(id),
 type varchar(80) NOT NULL, title varchar(160) NOT NULL, content varchar(2000) NOT NULL,
 object_type varchar(60) NOT NULL, object_id varchar(128) NOT NULL,
 target_path varchar(245) NOT NULL,
 occurred_at timestamptz NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),read_at timestamptz
);
CREATE INDEX d_notification_recipient ON d_notification(recipient_id,occurred_at DESC,id DESC);
CREATE INDEX d_notification_unread ON d_notification(recipient_id) WHERE read_at IS NULL;
GRANT SELECT,INSERT,UPDATE ON d_notification_delivery TO campus_identity;
GRANT SELECT,INSERT,UPDATE ON d_notification TO campus_identity;
