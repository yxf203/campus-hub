-- Keep the numeric primary key private while the public API uses non-sequential UUIDs.
ALTER TABLE m1_booking
  ADD COLUMN public_id UUID NOT NULL DEFAULT gen_random_uuid();

ALTER TABLE m1_booking
  ADD CONSTRAINT m1_booking_public_id_key UNIQUE (public_id);
