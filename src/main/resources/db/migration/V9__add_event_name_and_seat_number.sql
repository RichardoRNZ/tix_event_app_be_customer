ALTER TABLE bookings ADD COLUMN IF NOT EXISTS event_name VARCHAR(255) DEFAULT 'Symphony of The Night';
ALTER TABLE booking_details ADD COLUMN IF NOT EXISTS seat_number VARCHAR(100);
