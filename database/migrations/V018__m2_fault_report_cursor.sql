-- One progress marker for the M3 report feed. Never advance before D accepts the page.
CREATE TABLE m2_fault_report_cursor (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    last_cursor bigint NOT NULL DEFAULT 0 CHECK (last_cursor >= 0)
);
INSERT INTO m2_fault_report_cursor DEFAULT VALUES;
GRANT SELECT, UPDATE(last_cursor) ON m2_fault_report_cursor TO campus_identity;
CREATE INDEX m2_confirmed_room_end ON m2_approval_case(room_code,ends_at)
    WHERE status='APPROVED' AND resource_state='CONFIRMED';
