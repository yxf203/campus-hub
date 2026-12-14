-- Run once as the table owner/migrator AFTER V019 (M3 acceptance/notifications/bell outbox; formerly V015, and member 6's V017 was renumbered to V019). No role creation, passwords or demo grants here.
-- A DB administrator must first provision the non-superuser LOGIN role campus_m3 and CONNECT access.
GRANT USAGE ON SCHEMA public TO campus_m3;
GRANT SELECT ON m3_staff_scope TO campus_m3;
GRANT SELECT, INSERT, UPDATE ON m3_work_order, m3_resource_task TO campus_m3;
GRANT SELECT, INSERT ON m3_work_order_event TO campus_m3;
GRANT USAGE, SELECT ON SEQUENCE m3_work_order_event_id_seq TO campus_m3;
GRANT SELECT (room_code, name, department_code, active) ON m1_room TO campus_m3;
-- Member 6 notification/escalation objects. Recipient addresses are read-only to the application;
-- a trusted administrator writes m3_notification_contact with a separate migration/ops account.
GRANT SELECT ON m3_notification_contact TO campus_m3;
GRANT SELECT, INSERT, UPDATE ON m3_notification TO campus_m3;
GRANT SELECT, INSERT, UPDATE ON m3_escalation TO campus_m3;
GRANT USAGE, SELECT ON SEQUENCE m3_escalation_id_seq TO campus_m3;
GRANT SELECT, INSERT ON m3_fault_report_event TO campus_m3;
GRANT USAGE ON SEQUENCE m3_fault_report_event_id_seq TO campus_m3;
-- 2026-12-08 member 6 increment: the bell outbox is written with the business transaction and the
-- username -> identity id mapping is written from verified sessions (or by a trusted administrator).
GRANT SELECT, INSERT, UPDATE ON m3_bell_notification TO campus_m3;
GRANT SELECT, INSERT, UPDATE ON m3_identity_link TO campus_m3;
