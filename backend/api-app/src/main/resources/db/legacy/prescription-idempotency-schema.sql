-- LEGACY / MANUAL RECOVERY ONLY for an existing pre-Flyway database.
-- New databases receive these columns, constraints, and index from V1__initial_public_schema.sql.
-- Do not apply to a database already at V1 without a reviewed recovery plan.
-- Durable idempotency metadata for POST /api/prescriptions.
--
-- Apply manually before deploying an api-app version that contains the
-- corresponding entity fields. The raw key is never stored.

ALTER TABLE prescriptions
    ADD COLUMN IF NOT EXISTS idempotency_key_hash VARCHAR(64),
    ADD COLUMN IF NOT EXISTS request_fingerprint VARCHAR(64);

CREATE UNIQUE INDEX IF NOT EXISTS uq_prescriptions_user_idempotency
    ON prescriptions (user_id, idempotency_key_hash)
    WHERE idempotency_key_hash IS NOT NULL;

ALTER TABLE prescriptions
    DROP CONSTRAINT IF EXISTS ck_prescriptions_idempotency_pair;

ALTER TABLE prescriptions
    ADD CONSTRAINT ck_prescriptions_idempotency_pair CHECK (
        (idempotency_key_hash IS NULL AND request_fingerprint IS NULL)
        OR
        (idempotency_key_hash ~ '^[0-9a-f]{64}$' AND request_fingerprint ~ '^[0-9a-f]{64}$')
    );
