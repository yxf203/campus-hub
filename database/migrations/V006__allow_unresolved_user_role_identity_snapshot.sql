-- Role assignment accepts a normalized username, not a caller-supplied identity id.
-- Fill these snapshots from the trusted identity response when the user next logs in.
ALTER TABLE m1_user_role ALTER COLUMN user_id DROP NOT NULL;
ALTER TABLE m1_user_role ALTER COLUMN display_name DROP NOT NULL;
