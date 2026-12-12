-- ResolveX V5 Bootstrap Locking Migration
-- Provides a singleton lock row so concurrent backend instances serialize initial admin
-- provisioning at the database level using SELECT ... FOR UPDATE (PESSIMISTIC_WRITE).

CREATE TABLE IF NOT EXISTS bootstrap_locks (
    lock_key VARCHAR(64) PRIMARY KEY,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

INSERT INTO bootstrap_locks (lock_key)
VALUES ('INITIAL_ADMIN_PROVISION')
ON CONFLICT (lock_key) DO NOTHING;
