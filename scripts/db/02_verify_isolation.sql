-- ============================================================================
-- SettleSure — Task 1.1: Verify Security Boundary Between Bank & SimRail
-- Run via psql to confirm settlesure_app cannot read simrail hidden truth.
-- ============================================================================

-- Step 1: As simrail_app, create a temporary test table in simrail schema
-- psql -U simrail_app -d settlesure_dev
--   CREATE TABLE simrail._isolation_probe (secret text);
--   INSERT INTO simrail._isolation_probe VALUES ('HIDDEN_TRUTH');

-- Step 2: As settlesure_app, attempt to read it (MUST FAIL with permission denied)
-- psql -U settlesure_app -d settlesure_dev
--   SELECT * FROM simrail._isolation_probe;
-- Expected: ERROR:  permission denied for schema simrail

-- Step 3: As oracle_ro, verify read-only access works (MUST SUCCEED)
-- psql -U oracle_ro -d settlesure_dev
--   SELECT * FROM simrail._isolation_probe;
-- Expected: 'HIDDEN_TRUTH'

-- Step 4: Cleanup as simrail_app
--   DROP TABLE simrail._isolation_probe;
