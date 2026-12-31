-- LUXORA — Manual Review SQL Migration (NOT auto-executed by Hibernate/Flyway)
-- Purpose: Enforce single payment row per business order_id (matches PaymentService data model).
-- Prerequisite: Take a verified PostgreSQL backup FIRST.
-- IMPORTANT: Do NOT execute this entire file via `psql -f` in one shot!
--            Run Step 1 separately and inspect all results before running Step 2.
-- Note on Hibernate ddl-auto=update:
--   Payment.orderId intentionally omits @Column(unique = true) / @Column(nullable = false)
--   so Hibernate will NOT drop ux_payments_order_id and will NOT crash on unmigrated rows.
--   Fresh ddl-auto=create/update DBs will NOT automatically have this index; do NOT add
--   @Column(unique = true) later without replacing this index cleanly (or Hibernate would
--   create a second blocking UNIQUE constraint under a generated name).

-- ============================================================================
-- STEP 1: READ-ONLY PRE-AUDIT (execute FIRST, separately)
-- Stop immediately if Query 1 returns ANY rows OR Query 2/3 return count > 0.
-- Note: PostgreSQL GROUP BY order_id groups all NULLs into one bucket, so 2+
-- NULLs appear in both Query 1 and Query 2.
-- ============================================================================
BEGIN;
SET TRANSACTION READ ONLY;

SELECT order_id, COUNT(*) AS row_count
FROM payments
GROUP BY order_id
HAVING COUNT(*) > 1
ORDER BY row_count DESC;

SELECT COUNT(*) AS null_order_id_count
FROM payments
WHERE order_id IS NULL;

SELECT COUNT(*) AS orphan_payment_count
FROM payments p
LEFT JOIN orders o ON o.id = p.order_id
WHERE p.order_id IS NOT NULL
  AND o.id IS NULL;

ROLLBACK;

-- ============================================================================
-- STEP 2: NON-BLOCKING UNIQUE INDEX (run outside any transaction block; autocommit = on)
-- ============================================================================
-- Intentionally omits IF NOT EXISTS so an existing INVALID or misdefined index
-- with the same name fails loudly instead of being silently skipped.
-- Intended model: one Payment row per business order_id (PaymentService reuses/updates
-- FAILED rows in place). If FAILED attempt history must be retained later, use a partial
-- unique index instead (also without IF NOT EXISTS):
--   CREATE UNIQUE INDEX CONCURRENTLY ux_payments_active_order_id
--   ON payments (order_id)
--   WHERE status IN ('CREATED', 'SUCCESS', 'REFUNDED');
-- Note: standard UNIQUE allows multiple NULL order_id values. To forbid NULLs with minimal
-- locking on PostgreSQL 12+, add a validated CHECK constraint after Step 1 confirms 0 NULLs:
--   ALTER TABLE payments ADD CONSTRAINT chk_payments_order_id_not_null CHECK (order_id IS NOT NULL) NOT VALID;
--   ALTER TABLE payments VALIDATE CONSTRAINT chk_payments_order_id_not_null;
CREATE UNIQUE INDEX CONCURRENTLY ux_payments_order_id
ON payments (order_id);

-- Optional FK (ONLY after confirming zero orphan_payment_count and null_order_id_count):
-- ALTER TABLE payments
--   ADD CONSTRAINT fk_payments_order
--   FOREIGN KEY (order_id) REFERENCES orders(id)
--   NOT VALID;
-- ALTER TABLE payments VALIDATE CONSTRAINT fk_payments_order;

-- ============================================================================
-- STEP 3: POST-MIGRATION VALIDITY & DEFINITION CHECK
-- Expect: indisunique = true, indisvalid = true, indisready = true,
-- and exact indexdef on <current_schema>.payments USING btree (order_id).
-- ============================================================================
SELECT
  n.nspname AS schema_name,
  c.relname AS index_name,
  i.indisunique,
  i.indisvalid,
  i.indisready,
  pg_get_indexdef(i.indexrelid) AS indexdef
FROM pg_index i
JOIN pg_class c ON c.oid = i.indexrelid
JOIN pg_class t ON t.oid = i.indrelid
JOIN pg_namespace n ON n.oid = t.relnamespace
WHERE n.nspname = current_schema()
  AND t.relname = 'payments';

-- ============================================================================
-- RECOVERY IF STEP 2 FAILS (leaves an INVALID index that does NOT enforce uniqueness)
-- Run outside any transaction block (autocommit = on):
-- ============================================================================
-- DROP INDEX CONCURRENTLY ux_payments_order_id;
-- Resolve the root cause (e.g., duplicate order_id rows or cancelled build),
-- then re-run Step 2 and re-verify indisvalid = true in Step 3.

-- ============================================================================
-- ROLLBACK (non-blocking, run outside any transaction block; no data deleted)
-- ============================================================================
-- DROP INDEX CONCURRENTLY IF EXISTS ux_payments_order_id;
-- If the optional FK or CHECK constraint was also applied:
-- ALTER TABLE payments DROP CONSTRAINT IF EXISTS fk_payments_order;
-- ALTER TABLE payments DROP CONSTRAINT IF EXISTS chk_payments_order_id_not_null;
