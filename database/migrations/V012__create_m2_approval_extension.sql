-- Approval-owned extension only; V010 tables and existing application status are untouched.
CREATE TABLE m2_approval_policy (
 room_code varchar(64) PRIMARY KEY,
 initial_approver_id bigint NOT NULL REFERENCES iam_user(id),
 final_approver_id bigint NOT NULL REFERENCES iam_user(id),
 timeout_hours integer NOT NULL DEFAULT 24 CHECK(timeout_hours BETWEEN 1 AND 168),
 enabled boolean NOT NULL DEFAULT false,
 CHECK(initial_approver_id<>final_approver_id)
);
CREATE TABLE m2_approval_case (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 application_id uuid NOT NULL UNIQUE REFERENCES m2_application(id),
 applicant_id bigint NOT NULL REFERENCES iam_user(id),
 room_code varchar(64) NOT NULL,
 starts_at timestamptz NOT NULL, ends_at timestamptz NOT NULL CHECK(ends_at>starts_at),
 status varchar(24) NOT NULL DEFAULT 'PENDING_REVIEW' CHECK(status IN
 ('PENDING_REVIEW','CONFIRMING','APPROVED','REJECTED','EXPIRED','RESOURCE_CONFLICT','CANCELLING')),
 current_level smallint NOT NULL DEFAULT 1 CHECK(current_level IN (1,2)),
 deadline_at timestamptz NOT NULL,
 closed_at timestamptz, closure_reason varchar(1000),
 resource_state varchar(24) NOT NULL DEFAULT 'NOT_REQUESTED' CHECK(resource_state IN
 ('NOT_REQUESTED','PENDING','UNKNOWN','CONFIRMED','CONFLICT','RELEASE_PENDING','RELEASED')),
 resource_version bigint NOT NULL DEFAULT 0 CHECK(resource_version>=0),
 next_retry_at timestamptz, last_error varchar(500),
 version bigint NOT NULL DEFAULT 1,
 created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(id,applicant_id),
 CHECK(status<>'APPROVED' OR resource_state='CONFIRMED'),
 CONSTRAINT m2_approval_room_overlap EXCLUDE USING gist
 (room_code WITH =,tstzrange(starts_at,ends_at,'[)') WITH &&)
 WHERE(status IN ('CONFIRMING','APPROVED','CANCELLING'))
);
CREATE TABLE m2_approval_task (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 case_id uuid NOT NULL,
 applicant_id bigint NOT NULL,
 level smallint NOT NULL CHECK(level IN (1,2)),
 assignee_id bigint NOT NULL REFERENCES iam_user(id),
 status varchar(16) NOT NULL CHECK(status IN ('WAITING','PENDING','APPROVED','REJECTED','CANCELLED','EXPIRED')),
 deadline_at timestamptz NOT NULL,
 resolved_at timestamptz,
 FOREIGN KEY(case_id,applicant_id) REFERENCES m2_approval_case(id,applicant_id),
 CHECK(applicant_id<>assignee_id),
 CHECK((status IN ('APPROVED','REJECTED','CANCELLED','EXPIRED'))=(resolved_at IS NOT NULL)),
 UNIQUE(case_id,level), UNIQUE(case_id,assignee_id), UNIQUE(id,case_id)
);
CREATE UNIQUE INDEX m2_approval_single_pending ON m2_approval_task(case_id) WHERE status='PENDING';
CREATE INDEX m2_approval_inbox ON m2_approval_task(assignee_id,status,deadline_at);
CREATE INDEX m2_approval_retry ON m2_approval_case(next_retry_at) WHERE status IN ('CONFIRMING','CANCELLING');
CREATE TABLE m2_approval_record (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 case_id uuid NOT NULL REFERENCES m2_approval_case(id),
 task_id uuid,
 actor_id bigint REFERENCES iam_user(id),
 action varchar(32) NOT NULL CHECK(action IN ('SUBMITTED','APPROVED','REJECTED','EXPIRED','RESOURCE_CONFIRMED','RESOURCE_RELEASED','RESOURCE_CONFLICT')),
 comment varchar(1000) NOT NULL DEFAULT '',
 request_id uuid NOT NULL UNIQUE,
 created_at timestamptz NOT NULL DEFAULT now(),
 FOREIGN KEY(task_id,case_id) REFERENCES m2_approval_task(id,case_id),
 CHECK(action<>'REJECTED' OR length(btrim(comment))>0)
);
CREATE INDEX m2_approval_timeline ON m2_approval_record(case_id,created_at,id);
GRANT SELECT ON m2_approval_policy TO campus_identity;
GRANT SELECT,INSERT,UPDATE ON m2_approval_case,m2_approval_task TO campus_identity;
GRANT SELECT,INSERT ON m2_approval_record TO campus_identity;
INSERT INTO iam_permission(code,description) VALUES
 ('m2:approval:read','Read assigned approval tasks'),('m2:approval:decide','Decide current assigned approval tasks');
INSERT INTO iam_role(code,name) VALUES ('M2_APPROVER','教室申请审批人');
INSERT INTO iam_role_permission(role_code,permission_code) VALUES
 ('M2_APPROVER','workspace:read'),('M2_APPROVER','m2:approval:read'),('M2_APPROVER','m2:approval:decide');
