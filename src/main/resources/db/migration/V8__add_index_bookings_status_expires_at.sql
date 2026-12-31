-- Partial index for high-speed expiration lookup
CREATE INDEX IF NOT EXISTS idx_bookings_status_expires_at ON bookings (expires_at) WHERE status = 'PENDING';
