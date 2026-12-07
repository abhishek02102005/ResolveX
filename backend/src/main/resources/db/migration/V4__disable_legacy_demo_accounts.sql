-- ResolveX V4 Production Hardening Migration
-- Forward migration for existing databases where legacy V2 demo data may have been previously applied.
-- Safely deactivates legacy demo accounts that still carry publicly documented demo password hashes,
-- without deleting any user rows or affecting accounts with custom/rotated passwords.

UPDATE users
SET active = FALSE,
    updated_at = CURRENT_TIMESTAMP
WHERE username IN (
    'admin', 'manager.it', 'manager.ops',
    'tech.john', 'tech.sarah', 'tech.alex', 'tech.emma', 'tech.michael',
    'customer.alice', 'customer.bob', 'customer.charlie'
)
AND password_hash IN (
    '$2a$10$BeWETVXnL2Qe8D.OvnHl2eAJ0wVMsDAe/bBaKIBpWcYnitg9C9WeO',
    '$2a$10$K8e7YfR4yKjPvZqW8qY8U.3K6YkK6E5H6L7M8N9O0P1Q2R3S4T5U6'
);
