-- Add nullable delivery address and contact snapshot columns to `orders`.
-- Safe for existing rows (orders placed before this migration remain valid with NULL values).
-- For production: back up PostgreSQL first, then execute manually.

ALTER TABLE orders
    ADD COLUMN IF NOT EXISTS recipient_name VARCHAR(120),
    ADD COLUMN IF NOT EXISTS contact_number VARCHAR(20),
    ADD COLUMN IF NOT EXISTS address_line1 VARCHAR(200),
    ADD COLUMN IF NOT EXISTS address_line2 VARCHAR(200),
    ADD COLUMN IF NOT EXISTS city VARCHAR(100),
    ADD COLUMN IF NOT EXISTS state VARCHAR(100),
    ADD COLUMN IF NOT EXISTS postal_code VARCHAR(12);
