-- M2 owns its tables. This version is locally allocated; coordinate before merging.
-- No M1 state is modified and no applicant or real room policy is seeded.
CREATE VIEW v_m1_m2_room AS
SELECT room_code, name, department_code, active FROM m1_room;
CREATE VIEW v_m1_m2_opening_window AS
SELECT room_code, day_of_week, opens_at, closes_at FROM m1_opening_hour;
CREATE VIEW v_m1_m2_busy_window AS
SELECT room_code, starts_at, ends_at, 'PERSONAL'::varchar AS block_kind,
       NULL::varchar AS source_id, NULL::bigint AS source_version
FROM m1_booking WHERE status IN ('RESERVED', 'CHECKED_IN')
UNION ALL
SELECT room_code, starts_at, ends_at, source AS block_kind,
       CASE WHEN source = 'M2' THEN source_id END,
       CASE WHEN source = 'M2' THEN source_version END
FROM m1_occupancy_block WHERE state = 'ACTIVE';
REVOKE ALL ON v_m1_m2_room, v_m1_m2_opening_window, v_m1_m2_busy_window FROM PUBLIC;
GRANT SELECT ON v_m1_m2_room, v_m1_m2_opening_window, v_m1_m2_busy_window TO campus_identity;

CREATE TABLE m2_user_permission (
  user_id bigint NOT NULL CHECK (user_id > 0),
  permission_code varchar(80) NOT NULL CHECK (permission_code IN
    ('m2:classroom:read','m2:application:create','m2:application:self:read')),
  assigned_by varchar(120) NOT NULL CHECK (length(btrim(assigned_by)) > 0),
  assigned_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (user_id, permission_code)
);
CREATE TABLE m2_room_policy (
  room_code varchar(64) PRIMARY KEY,
  enabled boolean NOT NULL DEFAULT false,
  max_attendees integer NOT NULL CHECK (max_attendees > 0),
  verification_source varchar(500) NOT NULL CHECK (length(btrim(verification_source)) > 0),
  verified_by varchar(120) NOT NULL CHECK (length(btrim(verified_by)) > 0),
  verified_at timestamptz NOT NULL,
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE m2_application (
  id uuid PRIMARY KEY,
  application_no varchar(48) NOT NULL UNIQUE,
  applicant_id bigint NOT NULL CHECK (applicant_id > 0),
  applicant_name_snapshot varchar(80) NOT NULL,
  room_code varchar(64) NOT NULL,
  room_name_snapshot varchar(120) NOT NULL,
  max_attendees_snapshot integer NOT NULL CHECK (max_attendees_snapshot > 0),
  starts_at timestamptz NOT NULL,
  ends_at timestamptz NOT NULL,
  activity_name varchar(120) NOT NULL CHECK (length(btrim(activity_name)) > 0),
  purpose varchar(1000) NOT NULL CHECK (length(btrim(purpose)) > 0),
  expected_attendees integer NOT NULL CHECK (expected_attendees > 0 AND expected_attendees <= max_attendees_snapshot),
  remarks varchar(1000) NOT NULL DEFAULT '',
  status varchar(32) NOT NULL DEFAULT 'PENDING_REVIEW'
    CHECK (status IN ('PENDING_REVIEW','CONFIRMING','APPROVED','REJECTED','WITHDRAWN','EXPIRED')),
  resource_confirmation varchar(32) NOT NULL DEFAULT 'NOT_REQUESTED'
    CHECK (resource_confirmation IN ('NOT_REQUESTED','PENDING','UNKNOWN','CONFIRMED','CONFLICT','RELEASE_PENDING','RELEASED')),
  request_key uuid NOT NULL,
  request_hash char(64) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  version bigint NOT NULL DEFAULT 1 CHECK (version > 0),
  UNIQUE (applicant_id, request_key),
  CHECK (ends_at - starts_at BETWEEN interval '1 hour' AND interval '4 hours'),
  CHECK (date_trunc('hour', starts_at AT TIME ZONE 'Asia/Shanghai') = starts_at AT TIME ZONE 'Asia/Shanghai'),
  CHECK (date_trunc('hour', ends_at AT TIME ZONE 'Asia/Shanghai') = ends_at AT TIME ZONE 'Asia/Shanghai'),
  CHECK ((starts_at AT TIME ZONE 'Asia/Shanghai')::date = (ends_at AT TIME ZONE 'Asia/Shanghai')::date),
  CHECK (status <> 'APPROVED' OR resource_confirmation = 'CONFIRMED')
);
CREATE UNIQUE INDEX m2_application_active_intent ON m2_application(applicant_id,room_code,starts_at,ends_at)
 WHERE status IN ('PENDING_REVIEW','CONFIRMING','APPROVED');
CREATE INDEX m2_application_applicant_created ON m2_application(applicant_id,created_at DESC);
CREATE TABLE m2_application_event (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  application_id uuid NOT NULL REFERENCES m2_application(id) ON DELETE RESTRICT,
  event_type varchar(40) NOT NULL,
  actor_id bigint NOT NULL,
  request_id uuid NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE(application_id,event_type)
);
GRANT SELECT ON m2_user_permission,m2_room_policy TO campus_identity;
GRANT SELECT,INSERT ON m2_application,m2_application_event TO campus_identity;
GRANT USAGE,SELECT ON SEQUENCE m2_application_event_id_seq TO campus_identity;
