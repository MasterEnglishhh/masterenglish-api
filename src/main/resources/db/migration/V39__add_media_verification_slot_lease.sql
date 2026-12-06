ALTER TABLE media_verification_slots
    ADD COLUMN IF NOT EXISTS lease_until TIMESTAMPTZ;

CREATE INDEX IF NOT EXISTS ix_media_verification_slots_lease
    ON media_verification_slots (lease_until)
    WHERE worker_token IS NOT NULL;

-- Slots claimed before leases existed have no expiry; free them so a crashed worker cannot hold one forever.
-- Workers that are still alive re-acquire a slot on their next verification.
UPDATE media_verification_slots
   SET worker_token = NULL
 WHERE worker_token IS NOT NULL
   AND lease_until IS NULL;
