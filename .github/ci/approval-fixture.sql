-- Only for the CI runner's fresh, migrated browser database.
BEGIN;
INSERT INTO m2_room_policy(room_code, enabled, max_attendees, verification_source, verified_by, verified_at)
VALUES (:'room', true, 30, 'Synthetic CI classroom', 'automated-test', now());
INSERT INTO m2_user_permission(user_id, permission_code, assigned_by)
SELECT id, code, 'isolated-ci' FROM iam_user CROSS JOIN
  (VALUES ('m2:classroom:read'), ('m2:application:create'), ('m2:application:self:read')) AS permissions(code)
WHERE username = 'member' ON CONFLICT DO NOTHING;
COMMIT;
\ir ../../database/seeds/demo/approval-demo.sql
