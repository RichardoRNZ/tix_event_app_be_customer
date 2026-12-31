-- IF [NOT] EXISTS karena Hibernate (ddl-auto=update) bisa sudah menambah event_id lebih dulu.
ALTER TABLE bookings ADD COLUMN IF NOT EXISTS event_id BIGINT NOT NULL;
CREATE INDEX IF NOT EXISTS idx_bookings_event_id ON bookings(event_id);
ALTER TABLE bookings DROP COLUMN IF EXISTS event_name;
