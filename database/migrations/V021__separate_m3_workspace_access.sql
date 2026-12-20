-- Preserve access for all existing workspace roles. New restricted roles must opt in.
INSERT INTO iam_permission(code, description) VALUES ('m3:access', '访问物业报修');
INSERT INTO iam_role_permission(role_code, permission_code)
SELECT role_code, 'm3:access' FROM iam_role_permission WHERE permission_code = 'workspace:read';

-- M1 operations and room scopes are managed separately via the M1 admin API.
INSERT INTO iam_role(code, name) VALUES ('ROOM_OPERATOR', '房间维护与预约统计');
INSERT INTO iam_role_permission(role_code, permission_code) VALUES ('ROOM_OPERATOR', 'workspace:read');
