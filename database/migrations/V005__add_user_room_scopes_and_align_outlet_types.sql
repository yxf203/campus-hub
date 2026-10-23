-- Room scopes belong to a user assignment, not to a shared role.
CREATE TABLE m1_user_room_scope (
  username_normalized VARCHAR(64) NOT NULL
    CHECK (username_normalized = lower(btrim(username_normalized))),
  room_code VARCHAR(64) NOT NULL REFERENCES m1_room(room_code) ON UPDATE RESTRICT ON DELETE RESTRICT,
  assigned_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (username_normalized, room_code)
);
CREATE INDEX m1_user_room_scope_room_idx ON m1_user_room_scope(room_code, username_normalized);

-- Opening hours are replaceable configuration; room/seat/history rows remain append-only.
GRANT DELETE ON TABLE m1_opening_hour TO campus_m1;
GRANT SELECT, INSERT, DELETE ON TABLE m1_user_room_scope TO campus_m1;

-- Keep the database catalog aligned with contracts/modules/m1-reservation.openapi.yaml.
ALTER TABLE m1_seat DROP CONSTRAINT m1_seat_outlet_type_check;
ALTER TABLE m1_seat ADD CONSTRAINT m1_seat_outlet_type_check
  CHECK (outlet_type IN ('NONE', 'FIXED', 'MOVABLE_RAIL'));
