\getenv hash_b APPROVAL_HASH_B
\getenv hash_c APPROVAL_HASH_C
\getenv room APPROVAL_DEMO_ROOM
BEGIN;
SELECT pg_advisory_xact_lock(20261026,12);
CREATE TEMP TABLE approval_seed_room AS SELECT :'room'::varchar room_code;
DO $$ BEGIN
 IF NOT EXISTS(SELECT FROM v_m1_m2_room r JOIN approval_seed_room s USING(room_code) WHERE r.active) THEN
  RAISE EXCEPTION 'Choose an existing active synthetic room; this script never creates M1 resources';
 END IF;
END $$;
INSERT INTO iam_user(username,password_hash,display_name,department_code) VALUES
 ('m2_reviewer_b',:'hash_b','审批人 B（初审）','DEMO'),
 ('m2_reviewer_c',:'hash_c','审批人 C（终审）','DEMO')
ON CONFLICT(username) DO NOTHING;
INSERT INTO iam_user_role(user_id,role_code)
SELECT id,'M2_APPROVER' FROM iam_user WHERE username IN ('m2_reviewer_b','m2_reviewer_c') ON CONFLICT DO NOTHING;
INSERT INTO m2_approval_policy(room_code,initial_approver_id,final_approver_id,enabled)
SELECT :'room',b.id,c.id,true FROM iam_user b,iam_user c,v_m1_m2_room r
WHERE b.username='m2_reviewer_b' AND c.username='m2_reviewer_c' AND r.room_code=:'room'
ON CONFLICT(room_code) DO NOTHING;
COMMIT;
