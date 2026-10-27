-- Run once as the table owner/migrator AFTER V010. No role creation, passwords or demo grants here.
-- A DB administrator must first provision the non-superuser LOGIN role campus_m3 and CONNECT access.
GRANT USAGE ON SCHEMA public TO campus_m3;
GRANT SELECT ON m3_staff_scope TO campus_m3;
GRANT SELECT, INSERT, UPDATE ON m3_work_order, m3_resource_task TO campus_m3;
GRANT SELECT, INSERT ON m3_work_order_event TO campus_m3;
GRANT USAGE, SELECT ON SEQUENCE m3_work_order_event_id_seq TO campus_m3;
GRANT SELECT (room_code, name, department_code, active) ON m1_room TO campus_m3;
