-- C/M3 member 5. New objects only; no IAM/M1 business rows are changed.
-- V010 must be checked for collisions again before the human submits the branch.
CREATE TABLE m3_staff_scope (
  username VARCHAR(64) NOT NULL CHECK (username = lower(btrim(username)) AND length(username) > 0),
  role VARCHAR(16) NOT NULL CHECK (role IN ('DISPATCHER', 'TECHNICIAN', 'MANAGER')),
  room_code VARCHAR(64) NOT NULL CHECK (length(btrim(room_code)) > 0),
  PRIMARY KEY (username, role, room_code)
);
COMMENT ON COLUMN m3_staff_scope.room_code IS 'Exact M1 room code; * means an explicitly granted global scope. No default staff grants.';

CREATE TABLE m3_work_order (
  id UUID PRIMARY KEY,
  reporter_id BIGINT NOT NULL CHECK (reporter_id > 0),
  reporter_username VARCHAR(64) NOT NULL,
  request_key VARCHAR(128) NOT NULL,
  room_code VARCHAR(64) NOT NULL,
  title VARCHAR(120) NOT NULL CHECK (length(btrim(title)) > 0),
  description VARCHAR(3000) NOT NULL CHECK (length(btrim(description)) > 0),
  priority VARCHAR(16) NOT NULL CHECK (priority IN ('NORMAL', 'URGENT')),
  status VARCHAR(32) NOT NULL CHECK (status IN ('REPORTED', 'ASSIGNED', 'STARTING_REPAIR', 'IN_REPAIR', 'WAITING_ACCEPTANCE', 'RESTORING', 'CLOSED', 'CANCELLED')),
  version BIGINT NOT NULL DEFAULT 1 CHECK (version > 0),
  assigned_username VARCHAR(64),
  assigned_at TIMESTAMPTZ,
  start_deadline TIMESTAMPTZ,
  repair_started_at TIMESTAMPTZ,
  repair_deadline TIMESTAMPTZ,
  repair_summary VARCHAR(3000),
  submitted_at TIMESTAMPTZ,
  acceptance_passed BOOLEAN NOT NULL DEFAULT false,
  accepted_at TIMESTAMPTZ,
  accepted_by BIGINT,
  rating SMALLINT CHECK (rating BETWEEN 1 AND 5),
  evaluation VARCHAR(1000),
  escalation_level INTEGER NOT NULL DEFAULT 0 CHECK (escalation_level >= 0),
  resource_version BIGINT NOT NULL DEFAULT 0 CHECK (resource_version >= 0),
  block_starts_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  UNIQUE (reporter_id, request_key),
  CHECK (NOT acceptance_passed OR (accepted_at IS NOT NULL AND accepted_by IS NOT NULL)),
  CHECK (status NOT IN ('RESTORING', 'CLOSED') OR acceptance_passed),
  CHECK (status NOT IN ('STARTING_REPAIR', 'IN_REPAIR', 'WAITING_ACCEPTANCE', 'RESTORING', 'CLOSED') OR (block_starts_at IS NOT NULL AND resource_version > 0))
);
CREATE INDEX m3_work_order_owner_idx ON m3_work_order(reporter_id, created_at DESC, id);
CREATE INDEX m3_work_order_room_idx ON m3_work_order(room_code, created_at DESC, id);
CREATE INDEX m3_work_order_deadline_idx ON m3_work_order(status, start_deadline, repair_deadline);

CREATE TABLE m3_work_order_event (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  work_order_id UUID NOT NULL REFERENCES m3_work_order(id),
  event_type VARCHAR(48) NOT NULL,
  actor_username VARCHAR(64) NOT NULL,
  detail VARCHAR(3000) NOT NULL,
  created_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX m3_work_order_event_order_idx ON m3_work_order_event(work_order_id, id);

CREATE TABLE m3_resource_task (
  id UUID PRIMARY KEY,
  work_order_id UUID NOT NULL REFERENCES m3_work_order(id),
  source_version BIGINT NOT NULL CHECK (source_version > 0),
  room_code VARCHAR(64) NOT NULL,
  desired_state VARCHAR(16) NOT NULL CHECK (desired_state IN ('ACTIVE', 'RELEASED')),
  starts_at TIMESTAMPTZ NOT NULL,
  reason VARCHAR(500) NOT NULL,
  state VARCHAR(16) NOT NULL CHECK (state IN ('PENDING', 'PROCESSING', 'RETRY', 'COMPLETED', 'MANUAL')),
  attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0),
  available_at TIMESTAMPTZ NOT NULL,
  lease_until TIMESTAMPTZ,
  claim_token UUID,
  last_code VARCHAR(80),
  created_at TIMESTAMPTZ NOT NULL,
  completed_at TIMESTAMPTZ,
  UNIQUE (work_order_id, source_version)
);
CREATE INDEX m3_resource_task_ready_idx ON m3_resource_task(state, available_at, lease_until);

REVOKE ALL ON m3_staff_scope, m3_work_order, m3_work_order_event, m3_resource_task FROM PUBLIC;
-- Original CI/bootstrap only creates identity/M1 roles. Keep that path compatible.
-- The M3 setup task grants the same privileges if campus_m3 is created after migration.
DO $$ BEGIN
  IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'campus_m3') THEN
    GRANT USAGE ON SCHEMA public TO campus_m3;
    GRANT SELECT ON m3_staff_scope TO campus_m3;
    GRANT SELECT, INSERT, UPDATE ON m3_work_order, m3_resource_task TO campus_m3;
    GRANT SELECT, INSERT ON m3_work_order_event TO campus_m3;
    GRANT USAGE, SELECT ON SEQUENCE m3_work_order_event_id_seq TO campus_m3;
    GRANT SELECT (room_code, name, department_code, active) ON m1_room TO campus_m3;
  END IF;
END $$;
