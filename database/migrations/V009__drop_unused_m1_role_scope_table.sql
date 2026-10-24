-- m1_role_scope was superseded by m1_user_room_scope (V005): room scopes belong to a
-- user assignment, not a shared role. The table has no production readers or writers.
DROP TABLE m1_role_scope;
