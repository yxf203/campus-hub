-- M1 owns these objects. Identity users and sessions are intentionally not referenced.
CREATE EXTENSION IF NOT EXISTS btree_gist WITH SCHEMA public;

CREATE TABLE m1_room (
  room_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  room_code VARCHAR(64) NOT NULL UNIQUE CHECK (length(btrim(room_code)) > 0),
  name VARCHAR(120) NOT NULL CHECK (length(btrim(name)) > 0),
  department_code VARCHAR(32),
  active BOOLEAN NOT NULL DEFAULT true,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE m1_opening_hour (
  opening_hour_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  room_code VARCHAR(64) NOT NULL REFERENCES m1_room(room_code) ON UPDATE RESTRICT ON DELETE RESTRICT,
  day_of_week SMALLINT NOT NULL CHECK (day_of_week BETWEEN 1 AND 7),
  opens_at TIME WITHOUT TIME ZONE NOT NULL,
  closes_at TIME WITHOUT TIME ZONE NOT NULL,
  CHECK (opens_at < closes_at),
  CONSTRAINT m1_opening_hour_no_overlap EXCLUDE USING gist (
    room_code WITH =,
    day_of_week WITH =,
    tsrange(DATE '2000-01-01' + opens_at, DATE '2000-01-01' + closes_at, '[)') WITH &&
  )
);

CREATE TABLE m1_seat (
  seat_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  seat_code VARCHAR(64) NOT NULL UNIQUE CHECK (length(btrim(seat_code)) > 0),
  room_code VARCHAR(64) NOT NULL REFERENCES m1_room(room_code) ON UPDATE RESTRICT ON DELETE RESTRICT,
  outlet_type VARCHAR(16) NOT NULL CHECK (outlet_type IN ('NONE', 'FIXED', 'TRACK')),
  active BOOLEAN NOT NULL DEFAULT true,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (seat_code, room_code)
);
CREATE INDEX m1_seat_room_active_idx ON m1_seat(room_code, active, seat_code);

CREATE TABLE m1_booking (
  booking_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id BIGINT NOT NULL,
  username VARCHAR(64) NOT NULL,
  display_name VARCHAR(80) NOT NULL,
  room_code VARCHAR(64) NOT NULL,
  seat_code VARCHAR(64) NOT NULL,
  starts_at TIMESTAMPTZ NOT NULL,
  ends_at TIMESTAMPTZ NOT NULL,
  status VARCHAR(32) NOT NULL CHECK (status IN (
    'RESERVED', 'CHECKED_IN', 'CANCELLED', 'CANCELLED_EXTERNAL', 'NO_SHOW', 'COMPLETED'
  )),
  checked_in_at TIMESTAMPTZ,
  cancelled_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CHECK (ends_at > starts_at),
  CHECK (ends_at - starts_at BETWEEN INTERVAL '1 hour' AND INTERVAL '24 hours'),
  CHECK (date_trunc('hour', starts_at AT TIME ZONE 'UTC') = starts_at AT TIME ZONE 'UTC'),
  CHECK (date_trunc('hour', ends_at AT TIME ZONE 'UTC') = ends_at AT TIME ZONE 'UTC'),
  FOREIGN KEY (seat_code, room_code) REFERENCES m1_seat(seat_code, room_code)
    ON UPDATE RESTRICT ON DELETE RESTRICT,
  CONSTRAINT m1_booking_no_overlap EXCLUDE USING gist (
    seat_code WITH =,
    tstzrange(starts_at, ends_at, '[)') WITH &&
  ) WHERE (status IN ('RESERVED', 'CHECKED_IN'))
);
CREATE INDEX m1_booking_user_history_idx ON m1_booking(user_id, starts_at DESC);
CREATE INDEX m1_booking_scheduler_idx ON m1_booking(status, starts_at, ends_at);

CREATE TABLE m1_booking_event (
  event_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  booking_id BIGINT NOT NULL REFERENCES m1_booking(booking_id) ON UPDATE RESTRICT ON DELETE RESTRICT,
  event_key VARCHAR(160) NOT NULL UNIQUE,
  from_status VARCHAR(32) CHECK (from_status IS NULL OR from_status IN (
    'RESERVED', 'CHECKED_IN', 'CANCELLED', 'CANCELLED_EXTERNAL', 'NO_SHOW', 'COMPLETED'
  )),
  to_status VARCHAR(32) NOT NULL CHECK (to_status IN (
    'RESERVED', 'CHECKED_IN', 'CANCELLED', 'CANCELLED_EXTERNAL', 'NO_SHOW', 'COMPLETED'
  )),
  actor_username VARCHAR(64),
  source VARCHAR(32) NOT NULL,
  details JSONB NOT NULL DEFAULT '{}'::jsonb,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX m1_booking_event_history_idx ON m1_booking_event(booking_id, created_at, event_id);

CREATE TABLE m1_no_show (
  no_show_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  booking_id BIGINT NOT NULL UNIQUE REFERENCES m1_booking(booking_id) ON UPDATE RESTRICT ON DELETE RESTRICT,
  user_id BIGINT NOT NULL,
  username VARCHAR(64) NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX m1_no_show_user_idx ON m1_no_show(user_id, created_at DESC);

CREATE TABLE m1_settings (
  singleton_id SMALLINT PRIMARY KEY CHECK (singleton_id = 1),
  max_continuous_hours SMALLINT NOT NULL DEFAULT 4 CHECK (max_continuous_hours BETWEEN 1 AND 24),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
INSERT INTO m1_settings(singleton_id, max_continuous_hours) VALUES (1, 4);

CREATE TABLE m1_permission (
  permission_code VARCHAR(80) PRIMARY KEY,
  description VARCHAR(160) NOT NULL
);
INSERT INTO m1_permission(permission_code, description) VALUES
  ('m1:availability:read', '搜索可预约房间与座位'),
  ('m1:booking:create', '创建座位预约'),
  ('m1:booking:self:read', '查看本人预约与历史'),
  ('m1:booking:self:cancel', '取消本人预约'),
  ('m1:booking:self:check-in', '本人预约签到'),
  ('m1:rooms:manage', '管理自习室和开放时段'),
  ('m1:seats:manage', '管理房间座位'),
  ('m1:bookings:any:read', '查看授权范围内预约'),
  ('m1:statistics:read', '查看授权范围统计'),
  ('m1:roles:manage', '管理 M1 角色和授权'),
  ('m1:checkin-code:read', '查看房间每日签到码');

CREATE TABLE m1_role (
  role_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  role_code VARCHAR(64) NOT NULL UNIQUE CHECK (length(btrim(role_code)) > 0),
  name VARCHAR(100) NOT NULL CHECK (length(btrim(name)) > 0),
  is_system BOOLEAN NOT NULL DEFAULT false,
  active BOOLEAN NOT NULL DEFAULT true,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
INSERT INTO m1_role(role_code, name, is_system) VALUES ('M1_ADMIN', 'M1 管理员', true);

CREATE TABLE m1_role_permission (
  role_id BIGINT NOT NULL REFERENCES m1_role(role_id) ON UPDATE RESTRICT ON DELETE RESTRICT,
  permission_code VARCHAR(80) NOT NULL REFERENCES m1_permission(permission_code) ON UPDATE RESTRICT ON DELETE RESTRICT,
  PRIMARY KEY (role_id, permission_code)
);
INSERT INTO m1_role_permission(role_id, permission_code)
SELECT role_id, permission_code FROM m1_role CROSS JOIN m1_permission WHERE role_code = 'M1_ADMIN';

CREATE TABLE m1_user_role (
  username_normalized VARCHAR(64) NOT NULL,
  user_id BIGINT NOT NULL,
  display_name VARCHAR(80) NOT NULL,
  role_id BIGINT NOT NULL REFERENCES m1_role(role_id) ON UPDATE RESTRICT ON DELETE RESTRICT,
  assigned_by_username VARCHAR(64),
  assigned_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (username_normalized, role_id),
  CHECK (username_normalized = lower(btrim(username_normalized)))
);
CREATE INDEX m1_user_role_user_id_idx ON m1_user_role(user_id, role_id);

CREATE TABLE m1_role_scope (
  role_id BIGINT NOT NULL REFERENCES m1_role(role_id) ON UPDATE RESTRICT ON DELETE RESTRICT,
  room_code VARCHAR(64) NOT NULL REFERENCES m1_room(room_code) ON UPDATE RESTRICT ON DELETE RESTRICT,
  PRIMARY KEY (role_id, room_code)
);

CREATE TABLE m1_bootstrap_state (
  singleton_id SMALLINT PRIMARY KEY CHECK (singleton_id = 1),
  consumed_at TIMESTAMPTZ,
  consumed_by_username VARCHAR(64),
  CHECK ((consumed_at IS NULL) = (consumed_by_username IS NULL))
);
INSERT INTO m1_bootstrap_state(singleton_id, consumed_at, consumed_by_username) VALUES (1, NULL, NULL);

CREATE TABLE m1_occupancy_block (
  occupancy_block_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  source VARCHAR(2) NOT NULL CHECK (source IN ('M2', 'M3')),
  source_id VARCHAR(128) NOT NULL CHECK (length(btrim(source_id)) > 0),
  source_version BIGINT NOT NULL CHECK (source_version > 0),
  room_code VARCHAR(64) NOT NULL REFERENCES m1_room(room_code) ON UPDATE RESTRICT ON DELETE RESTRICT,
  state VARCHAR(16) NOT NULL CHECK (state IN ('ACTIVE', 'RELEASED')),
  starts_at TIMESTAMPTZ NOT NULL,
  ends_at TIMESTAMPTZ,
  reason VARCHAR(500) NOT NULL CHECK (length(btrim(reason)) > 0),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CHECK (ends_at IS NULL OR ends_at > starts_at),
  UNIQUE (source, source_id)
);
CREATE INDEX m1_occupancy_room_window_idx ON m1_occupancy_block(room_code, starts_at, ends_at)
  WHERE state = 'ACTIVE';

CREATE TABLE m1_outbox (
  outbox_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  event_key VARCHAR(160) NOT NULL UNIQUE,
  notification_type VARCHAR(64) NOT NULL,
  user_id BIGINT NOT NULL,
  username VARCHAR(64) NOT NULL,
  recipient_email VARCHAR(320),
  payload JSONB NOT NULL,
  delivery_state VARCHAR(32) NOT NULL DEFAULT 'PENDING_CONFIGURATION'
    CHECK (delivery_state IN ('PENDING', 'PENDING_CONFIGURATION', 'SENT', 'FAILED')),
  attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0),
  available_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  last_error VARCHAR(500),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  sent_at TIMESTAMPTZ
);
CREATE INDEX m1_outbox_ready_idx ON m1_outbox(delivery_state, available_at, outbox_id);

CREATE TABLE m1_security_attempt (
  attempt_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  booking_id BIGINT REFERENCES m1_booking(booking_id) ON UPDATE RESTRICT ON DELETE RESTRICT,
  user_id BIGINT NOT NULL,
  username VARCHAR(64) NOT NULL,
  succeeded BOOLEAN NOT NULL,
  result_code VARCHAR(40) NOT NULL,
  attempted_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX m1_security_attempt_user_time_idx ON m1_security_attempt(user_id, attempted_at);
CREATE INDEX m1_security_attempt_booking_time_idx ON m1_security_attempt(booking_id, attempted_at);

REVOKE ALL ON TABLE
  m1_room, m1_opening_hour, m1_seat, m1_booking, m1_booking_event, m1_no_show,
  m1_settings, m1_permission, m1_role, m1_role_permission, m1_user_role,
  m1_role_scope, m1_bootstrap_state, m1_occupancy_block, m1_outbox, m1_security_attempt
FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO campus_m1;
GRANT SELECT, INSERT, UPDATE ON TABLE m1_room, m1_opening_hour, m1_seat, m1_booking,
  m1_role, m1_occupancy_block, m1_outbox TO campus_m1;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE
  m1_role_permission, m1_user_role, m1_role_scope TO campus_m1;
GRANT SELECT, UPDATE ON TABLE m1_settings, m1_bootstrap_state TO campus_m1;
GRANT SELECT ON TABLE m1_permission, m1_booking_event, m1_no_show, m1_security_attempt TO campus_m1;
GRANT INSERT ON TABLE m1_booking_event, m1_no_show, m1_security_attempt TO campus_m1;
GRANT USAGE, SELECT ON SEQUENCE
  m1_room_room_id_seq, m1_opening_hour_opening_hour_id_seq, m1_seat_seat_id_seq,
  m1_booking_booking_id_seq, m1_booking_event_event_id_seq, m1_no_show_no_show_id_seq,
  m1_role_role_id_seq, m1_occupancy_block_occupancy_block_id_seq, m1_outbox_outbox_id_seq,
  m1_security_attempt_attempt_id_seq TO campus_m1;
