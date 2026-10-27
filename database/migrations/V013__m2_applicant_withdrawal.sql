-- Approval extension only; the teammate's application/policy/event schema remains untouched.
ALTER TABLE m2_approval_case DROP CONSTRAINT m2_approval_case_status_check;
ALTER TABLE m2_approval_case ADD CONSTRAINT m2_approval_case_status_check CHECK(status IN
 ('PENDING_REVIEW','CONFIRMING','APPROVED','REJECTED','EXPIRED','RESOURCE_CONFLICT','CANCELLING','WITHDRAWN'));
ALTER TABLE m2_approval_case ADD COLUMN termination_kind varchar(12)
 CHECK(termination_kind IN ('WITHDRAWN','EXPIRED'));
ALTER TABLE m2_approval_record DROP CONSTRAINT m2_approval_record_action_check;
ALTER TABLE m2_approval_record ADD CONSTRAINT m2_approval_record_action_check CHECK(action IN
 ('SUBMITTED','APPROVED','REJECTED','EXPIRED','RESOURCE_CONFIRMED','RESOURCE_RELEASED','RESOURCE_CONFLICT','WITHDRAWN'));
CREATE INDEX m2_approval_case_owner_status ON m2_approval_case(applicant_id,status);
