-- ============================================================================
-- SettleSure — Task 1.1: Native PostgreSQL 16 Databases, Schemas & Roles
-- Run as PostgreSQL superuser (e.g., postgres) via psql:
--   psql -U postgres -f scripts/db/01_init_databases_and_roles.sql
-- ============================================================================

-- 1. Create isolated login roles (local dev/test passwords only)
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'settlesure_app') THEN
        CREATE ROLE settlesure_app LOGIN PASSWORD 'settlesure_dev_pw';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'simrail_app') THEN
        CREATE ROLE simrail_app LOGIN PASSWORD 'simrail_dev_pw';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'oracle_ro') THEN
        CREATE ROLE oracle_ro LOGIN PASSWORD 'oracle_dev_pw';
    END IF;
END
$$;

-- 2. Create separate databases for development and automated tests
-- (Run outside a transaction block in psql)
SELECT 'CREATE DATABASE settlesure_dev'
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'settlesure_dev')\gexec

SELECT 'CREATE DATABASE settlesure_test'
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'settlesure_test')\gexec

-- 3. Configure schemas & strict isolation in settlesure_dev
\connect settlesure_dev

REVOKE CREATE ON SCHEMA public FROM PUBLIC;
REVOKE ALL ON DATABASE settlesure_dev FROM PUBLIC;
GRANT CONNECT ON DATABASE settlesure_dev TO settlesure_app, simrail_app, oracle_ro;

CREATE SCHEMA IF NOT EXISTS settlesure AUTHORIZATION settlesure_app;
CREATE SCHEMA IF NOT EXISTS simrail AUTHORIZATION simrail_app;

REVOKE ALL ON SCHEMA settlesure FROM PUBLIC, simrail_app;
REVOKE ALL ON SCHEMA simrail FROM PUBLIC, settlesure_app;

GRANT USAGE ON SCHEMA settlesure TO oracle_ro;
GRANT USAGE ON SCHEMA simrail TO oracle_ro;

ALTER DEFAULT PRIVILEGES FOR ROLE settlesure_app IN SCHEMA settlesure
    GRANT SELECT ON TABLES TO oracle_ro;
ALTER DEFAULT PRIVILEGES FOR ROLE simrail_app IN SCHEMA simrail
    GRANT SELECT ON TABLES TO oracle_ro;

-- 4. Configure schemas & strict isolation in settlesure_test
\connect settlesure_test

REVOKE CREATE ON SCHEMA public FROM PUBLIC;
REVOKE ALL ON DATABASE settlesure_test FROM PUBLIC;
GRANT CONNECT ON DATABASE settlesure_test TO settlesure_app, simrail_app, oracle_ro;

CREATE SCHEMA IF NOT EXISTS settlesure AUTHORIZATION settlesure_app;
CREATE SCHEMA IF NOT EXISTS simrail AUTHORIZATION simrail_app;

REVOKE ALL ON SCHEMA settlesure FROM PUBLIC, simrail_app;
REVOKE ALL ON SCHEMA simrail FROM PUBLIC, settlesure_app;

GRANT USAGE ON SCHEMA settlesure TO oracle_ro;
GRANT USAGE ON SCHEMA simrail TO oracle_ro;

ALTER DEFAULT PRIVILEGES FOR ROLE settlesure_app IN SCHEMA settlesure
    GRANT SELECT ON TABLES TO oracle_ro;
ALTER DEFAULT PRIVILEGES FOR ROLE simrail_app IN SCHEMA simrail
    GRANT SELECT ON TABLES TO oracle_ro;
