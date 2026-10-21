INSERT INTO iam_role VALUES ('MEMBER', '项目成员');
INSERT INTO iam_permission VALUES ('workspace:read', '访问统一工作区');
INSERT INTO iam_role_permission VALUES ('MEMBER', 'workspace:read');
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO campus_identity;
GRANT SELECT ON iam_user, iam_role, iam_permission, iam_user_role, iam_role_permission TO campus_identity;
GRANT SELECT, INSERT, DELETE ON iam_login_audit TO campus_identity;
GRANT USAGE ON SEQUENCE iam_login_audit_id_seq TO campus_identity;
GRANT SELECT, INSERT, UPDATE, DELETE ON spring_session, spring_session_attributes TO campus_identity;
