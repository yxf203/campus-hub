-- Keep V010 and V015 intact for databases that already applied them.
ALTER TABLE m3_work_order
  ADD COLUMN dispatcher_id BIGINT,
  ADD COLUMN dispatcher_username VARCHAR(64),
  ADD COLUMN priority_decided_at TIMESTAMPTZ,
  ADD COLUMN assignment_type VARCHAR(16),
  ADD COLUMN external_provider VARCHAR(200),
  ADD COLUMN public_fault_summary VARCHAR(120),
  ALTER COLUMN priority DROP NOT NULL;

-- PostgreSQL generated the V010 name for this multi-column check.
-- Locate it by its referenced columns, independent of generated numbering.
DO $$
DECLARE existing_check text;
BEGIN
  SELECT conname INTO STRICT existing_check
  FROM pg_constraint
  WHERE conrelid = 'm3_work_order'::regclass AND contype = 'c'
    AND pg_get_constraintdef(oid) LIKE '%block_starts_at IS NOT NULL%'
    AND pg_get_constraintdef(oid) LIKE '%resource_version > 0%';
  EXECUTE format('ALTER TABLE m3_work_order DROP CONSTRAINT %I', existing_check);
END $$;

ALTER TABLE m3_work_order
  ADD CONSTRAINT m3_work_order_resource_mode_check CHECK (
    (resource_version = 0 AND block_starts_at IS NULL AND status NOT IN ('STARTING_REPAIR', 'RESTORING'))
    OR (resource_version > 0 AND block_starts_at IS NOT NULL)
  ),
  ADD CONSTRAINT m3_work_order_dispatch_decision_check CHECK (
    (dispatcher_id IS NULL AND dispatcher_username IS NULL AND priority_decided_at IS NULL
     AND assignment_type IS NULL AND external_provider IS NULL)
    OR (dispatcher_id IS NOT NULL AND dispatcher_id > 0 AND dispatcher_username IS NOT NULL
        AND priority_decided_at IS NOT NULL AND priority IS NOT NULL AND assigned_username IS NOT NULL
        AND assignment_type IS NOT NULL
        AND ((assignment_type = 'INTERNAL' AND external_provider IS NULL)
             OR (assignment_type = 'EXTERNAL' AND external_provider IS NOT NULL
                 AND length(btrim(external_provider)) > 0)))
  );

ALTER TABLE m3_work_order_event
  ADD COLUMN metadata JSONB NOT NULL DEFAULT '{}'::jsonb;

CREATE INDEX m3_work_order_dispatcher_waiting_idx ON m3_work_order(dispatcher_id, created_at DESC, id)
  WHERE status = 'WAITING_ACCEPTANCE';

-- Read-only replay source for M1 and M2. Consumers persist independent cursors.
CREATE TABLE m3_fault_report_event (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  work_order_id UUID NOT NULL UNIQUE REFERENCES m3_work_order(id) ON DELETE CASCADE,
  room_code VARCHAR(64) NOT NULL,
  fault_summary VARCHAR(120) NOT NULL,
  occurred_at TIMESTAMPTZ NOT NULL
);
REVOKE ALL ON m3_fault_report_event FROM PUBLIC;
DO $$ BEGIN
  IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'campus_m3') THEN
    GRANT SELECT, INSERT ON m3_fault_report_event TO campus_m3;
    GRANT USAGE ON SEQUENCE m3_fault_report_event_id_seq TO campus_m3;
  END IF;
END $$;
