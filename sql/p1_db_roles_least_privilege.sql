-- ============================================================================
-- GliHub 3.0 P1-06: Least-Privilege PostgreSQL Roles & Permission Boundaries
--
-- Usage (PostgreSQL superuser executes once during cluster provisioning):
--   psql -h 127.0.0.1 -U postgres -d glihub -f sql/p1_db_roles_least_privilege.sql
--   Replace CHANGE_ME_* passwords via environment secrets / vault before production use.
--
-- Note: Schema isolation / role grants provide logical least-privilege boundaries
-- inside the same PostgreSQL cluster, NOT physical resource isolation.
-- ============================================================================

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'glihub_migrator') THEN
        CREATE ROLE glihub_migrator LOGIN PASSWORD 'CHANGE_ME_MIGRATOR' NOSUPERUSER NOCREATEDB NOCREATEROLE;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'glihub_app') THEN
        CREATE ROLE glihub_app LOGIN PASSWORD 'CHANGE_ME_APP' NOSUPERUSER NOCREATEDB NOCREATEROLE;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'glihub_ai') THEN
        CREATE ROLE glihub_ai LOGIN PASSWORD 'CHANGE_ME_AI' NOSUPERUSER NOCREATEDB NOCREATEROLE;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'glihub_ops_ro') THEN
        CREATE ROLE glihub_ops_ro LOGIN PASSWORD 'CHANGE_ME_OPS' NOSUPERUSER NOCREATEDB NOCREATEROLE;
    END IF;
END
$$;

-- 1. Migrator role: Flyway DDL owner (never used at runtime by Web API or AI service)
GRANT USAGE, CREATE ON SCHEMA public TO glihub_migrator;
GRANT ALL PRIVILEGES ON ALL TABLES IN SCHEMA public TO glihub_migrator;
GRANT ALL PRIVILEGES ON ALL SEQUENCES IN SCHEMA public TO glihub_migrator;

-- 2. Spring Boot backend runtime role: CRUD on business/system tables, APPEND-ONLY on ehs_audit_log
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO glihub_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO glihub_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO glihub_app;
REVOKE UPDATE, DELETE ON TABLE ehs_audit_log FROM glihub_app;

-- 3. Python AI service runtime role: READ-ONLY access to RAG knowledge tables ONLY
--    Prohibited from directly modifying ehs_eval_record, ehs_hazard_order, ehs_audit_log, sys_user, or edge credentials!
GRANT USAGE ON SCHEMA public TO glihub_ai;
REVOKE ALL PRIVILEGES ON ALL TABLES IN SCHEMA public FROM glihub_ai;
GRANT SELECT ON TABLE ehs_kb_document, ehs_kb_chunk TO glihub_ai;
-- Optional query guard: limit runaway vector/FTS queries from AI connections
ALTER ROLE glihub_ai SET statement_timeout = '8s';

-- 4. Operations / Prometheus read-only telemetry role
GRANT USAGE ON SCHEMA public TO glihub_ops_ro;
GRANT SELECT ON TABLE ehs_async_task, ehs_edge_node, ehs_edge_ingest_dlq, ehs_vision_alert TO glihub_ops_ro;
ALTER ROLE glihub_ops_ro SET statement_timeout = '5s';
