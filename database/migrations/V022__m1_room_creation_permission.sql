-- Creation does not imply access to existing rooms, including those just created.
-- Keep all existing role bindings and the original global administrator path unchanged.
INSERT INTO m1_permission(permission_code, description)
VALUES ('m1:rooms:create', '新建房间及其初始座位和开放时段');

INSERT INTO m1_role(role_code, name, is_system)
VALUES ('M1_ROOM_CREATOR', '房间创建员', true);

INSERT INTO m1_role_permission(role_id, permission_code)
SELECT role_id, 'm1:rooms:create' FROM m1_role WHERE role_code = 'M1_ROOM_CREATOR';
