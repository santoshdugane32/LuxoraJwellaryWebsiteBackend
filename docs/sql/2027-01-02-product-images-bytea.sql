-- ============================================================================
-- LUXORA — PostgreSQL Binary Product Image Storage Migration
-- File: backend/docs/sql/2027-01-02-product-images-bytea.sql
-- Status: FOR MANUAL REVIEW AND LOCAL/STAGING TESTING ONLY.
--         DO NOT auto-execute against production without explicit approval
--         and a verified PostgreSQL backup.
--
-- Purpose:
--   Add the `product_images` table storing actual image file bytes (`BYTEA`)
--   and optional resized thumbnail bytes (`BYTEA`) linked strictly to `product(id)`.
--
-- Compatibility:
--   - Preserves `product.image_url` and `product_gallery_images` untouched.
--   - Hibernate `ddl-auto=update` creates the table/columns and checksum unique
--     constraint/order index cleanly without dropping the PostgreSQL partial
--     unique index `ux_product_images_primary_per_product`.
--   - Does NOT store OID large objects (uses true PostgreSQL BYTEA with TOAST).
-- ============================================================================

-- ============================================================================
-- STEP 1: READ-ONLY PRE-AUDIT (run FIRST, separately)
-- Verify the `product` table exists and check current image state.
-- ============================================================================
BEGIN;
SET TRANSACTION READ ONLY;

SELECT COUNT(*) AS product_count FROM product;

SELECT COUNT(*) AS legacy_gallery_url_rows
FROM product_gallery_images;

SELECT to_regclass(current_schema() || '.product_images') AS existing_product_images_table;

ROLLBACK;

-- ============================================================================
-- STEP 2: SCHEMA CREATION (run only after backup and pre-audit review)
-- ============================================================================
CREATE TABLE IF NOT EXISTS product_images (
    id                      BIGSERIAL PRIMARY KEY,
    product_id              BIGINT NOT NULL REFERENCES product(id) ON DELETE CASCADE,
    image_data              BYTEA NOT NULL,
    thumbnail_data          BYTEA,
    content_type            VARCHAR(64) NOT NULL
        CHECK (content_type IN ('image/jpeg', 'image/png', 'image/webp', 'image/avif')),
    thumbnail_content_type  VARCHAR(64),
    file_name               VARCHAR(255) NOT NULL,
    alt_text                VARCHAR(255),
    display_order           INTEGER NOT NULL DEFAULT 0 CHECK (display_order >= 0),
    is_primary              BOOLEAN NOT NULL DEFAULT FALSE,
    file_size               BIGINT NOT NULL CHECK (file_size > 0),
    checksum                VARCHAR(64) NOT NULL,
    created_at              TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ux_product_images_product_checksum UNIQUE (product_id, checksum)
);

-- Fast deterministic gallery metadata ordering (never reads image_data TOAST pages)
CREATE INDEX IF NOT EXISTS idx_product_images_product_order
    ON product_images (product_id, display_order, id);

-- Enforce at most ONE primary image per product while allowing 0 temporarily
-- (e.g., before the first image is uploaded or during swap/deletion).
CREATE UNIQUE INDEX IF NOT EXISTS ux_product_images_primary_per_product
    ON product_images (product_id)
    WHERE is_primary = TRUE;

-- ============================================================================
-- STEP 3: POST-MIGRATION VERIFICATION
-- ============================================================================
SELECT
    column_name,
    data_type,
    is_nullable
FROM information_schema.columns
WHERE table_schema = current_schema()
  AND table_name = 'product_images'
ORDER BY ordinal_position;

SELECT
    c.relname AS index_name,
    i.indisunique,
    i.indisvalid,
    pg_get_indexdef(i.indexrelid) AS indexdef
FROM pg_index i
JOIN pg_class c ON c.oid = i.indexrelid
JOIN pg_class t ON t.oid = i.indrelid
JOIN pg_namespace n ON n.oid = t.relnamespace
WHERE n.nspname = current_schema()
  AND t.relname = 'product_images';

-- Storage / coverage audit query (safe read-only; run after bulk import):
SELECT
    COUNT(*) AS total_image_rows,
    COUNT(*) FILTER (WHERE octet_length(image_data) = file_size) AS integrity_verified_rows,
    COALESCE(SUM(file_size), 0) AS total_raw_image_bytes,
    COALESCE(SUM(octet_length(thumbnail_data)), 0) AS total_thumbnail_bytes,
    pg_size_pretty(pg_total_relation_size('product_images')) AS relation_disk_size
FROM product_images;

-- Products missing images or missing a primary image:
SELECT
    p.id,
    p.name,
    p.category,
    COUNT(pi.id) AS image_count,
    BOOL_OR(pi.is_primary) AS has_primary
FROM product p
LEFT JOIN product_images pi ON pi.product_id = p.id
GROUP BY p.id, p.name, p.category
HAVING COUNT(pi.id) = 0 OR NOT COALESCE(BOOL_OR(pi.is_primary), FALSE)
ORDER BY p.id;

-- ============================================================================
-- ROLLBACK (DESTRUCTIVE — drops stored binary images; export backup first!)
-- Only execute during an approved rollback; existing product.image_url and
-- product_gallery_images rows remain completely intact.
-- ============================================================================
-- DROP INDEX IF EXISTS ux_product_images_primary_per_product;
-- DROP INDEX IF EXISTS idx_product_images_product_order;
-- DROP TABLE IF EXISTS product_images;
