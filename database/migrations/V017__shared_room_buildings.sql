-- One campus. Keep the existing full identifier (e.g. JA101) and all foreign keys.
CREATE TABLE campus_building (
    building_code varchar(2) PRIMARY KEY CHECK (building_code ~ '^[A-Z]{2}$'),
    building_name varchar(80) NOT NULL UNIQUE CHECK (btrim(building_name) <> '')
);
INSERT INTO campus_building VALUES ('JA','A教学楼'), ('JB','智华楼');
REVOKE ALL ON campus_building FROM PUBLIC;
GRANT SELECT ON campus_building TO campus_m1, campus_identity;
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='campus_m3') THEN
        GRANT SELECT ON campus_building TO campus_m3;
    END IF;
END $$;

ALTER TABLE m1_room ADD COLUMN building_code varchar(2) REFERENCES campus_building(building_code);
UPDATE m1_room SET building_code=left(room_code,2) WHERE room_code ~ '^(JA|JB)[0-9]+$';

-- Transitional support for old M1 clients which only write the full code.
-- Never classify arbitrary historical codes or room names by prefix.
CREATE FUNCTION set_canonical_room_building() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.room_code ~ '^(JA|JB)[0-9]+$' THEN
        IF NEW.building_code IS NULL THEN
            NEW.building_code := left(NEW.room_code,2);
        ELSIF NEW.building_code <> left(NEW.room_code,2) THEN
            RAISE EXCEPTION 'Room code and building disagree' USING ERRCODE='23514';
        END IF;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER m1_room_building_compatibility
    BEFORE INSERT OR UPDATE OF room_code, building_code ON m1_room
    FOR EACH ROW EXECUTE FUNCTION set_canonical_room_building();
CREATE INDEX m1_room_by_building ON m1_room(building_code,room_code);

CREATE OR REPLACE VIEW v_m1_m2_room AS
SELECT r.room_code, r.name, r.department_code, r.active, r.building_code, b.building_name
FROM m1_room r LEFT JOIN campus_building b ON b.building_code=r.building_code;
REVOKE ALL ON v_m1_m2_room FROM PUBLIC;
GRANT SELECT ON v_m1_m2_room TO campus_identity;
