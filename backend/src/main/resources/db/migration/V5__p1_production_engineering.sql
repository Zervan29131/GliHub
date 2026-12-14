-- ============================================================================
-- GliHub 3.0 Flyway Migration V5: P1 Production Engineering
--   - P1-03: Bounded PostgreSQL Transactional Async Task Queue (`ehs_async_task`)
--   - P1-04: Algorithm/Model/Legal Traceability & Append-Only Audit Log (`ehs_audit_log`)
--   - P1-06: Progressive Multi-Tenant Attribution (`tenant_id`, never silently reassigning unattributable legacy rows)
-- ============================================================================

SET client_encoding = 'UTF8';

-- ----------------------------------------------------------------------------
-- 1. P1-06: Progressive Multi-Tenant Columns & Honest Legacy Attribution
-- ----------------------------------------------------------------------------
ALTER TABLE sys_dept
    ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(64) DEFAULT NULL;

UPDATE sys_dept
SET tenant_id = 'default-enterprise'
WHERE tenant_id IS NULL
  AND dept_id IN (100, 101, 102, 103, 105, 107, 108, 109, 110, 111, 112, 200);

UPDATE sys_dept
SET tenant_id = 'UNASSIGNED_LEGACY'
WHERE tenant_id IS NULL;

ALTER TABLE sys_user
    ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(64) DEFAULT NULL;

UPDATE sys_user u
SET tenant_id = COALESCE((SELECT d.tenant_id FROM sys_dept d WHERE d.dept_id = u.dept_id), 'UNASSIGNED_LEGACY')
WHERE u.tenant_id IS NULL;

ALTER TABLE ehs_hazard_profile
    ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(64) DEFAULT NULL;

UPDATE ehs_hazard_profile h
SET tenant_id = COALESCE((SELECT d.tenant_id FROM sys_dept d WHERE d.dept_id = h.dept_id), 'UNASSIGNED_LEGACY')
WHERE h.tenant_id IS NULL;

ALTER TABLE ehs_camera_point
    ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(64) DEFAULT NULL;

UPDATE ehs_camera_point c
SET tenant_id = COALESCE((SELECT d.tenant_id FROM sys_dept d WHERE d.dept_id = c.dept_id), 'UNASSIGNED_LEGACY')
WHERE c.tenant_id IS NULL;

ALTER TABLE ehs_hazard_order
    ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(64) DEFAULT NULL;

UPDATE ehs_hazard_order o
SET tenant_id = COALESCE((SELECT d.tenant_id FROM sys_dept d WHERE d.dept_id = o.dept_id), 'UNASSIGNED_LEGACY')
WHERE o.tenant_id IS NULL;

ALTER TABLE ehs_emergency_drill
    ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(64) DEFAULT NULL;

UPDATE ehs_emergency_drill ed
SET tenant_id = COALESCE(
    (SELECT hp.tenant_id FROM ehs_hazard_profile hp WHERE hp.hazard_id = ed.hazard_id),
    'UNASSIGNED_LEGACY'
)
WHERE ed.tenant_id IS NULL;

ALTER TABLE ehs_edge_node
    ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(64) DEFAULT NULL,
    ADD COLUMN IF NOT EXISTS bound_dept_id BIGINT DEFAULT NULL;

UPDATE ehs_edge_node
SET bound_dept_id = 103,
    tenant_id = COALESCE((SELECT d.tenant_id FROM sys_dept d WHERE d.dept_id = 103), 'default-enterprise')
WHERE node_code = 'edge-chem-zone-01'
  AND bound_dept_id IS NULL;

UPDATE ehs_edge_node n
SET tenant_id = COALESCE(
    (SELECT d.tenant_id FROM sys_dept d WHERE d.dept_id = n.bound_dept_id),
    'UNASSIGNED_LEGACY'
)
WHERE n.tenant_id IS NULL;

ALTER TABLE ehs_edge_channel
    ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(64) DEFAULT NULL;

UPDATE ehs_edge_channel ch
SET tenant_id = COALESCE((SELECT d.tenant_id FROM sys_dept d WHERE d.dept_id = ch.dept_id), 'UNASSIGNED_LEGACY')
WHERE ch.tenant_id IS NULL;

CREATE INDEX IF NOT EXISTS idx_ehs_hazard_tenant ON ehs_hazard_profile(tenant_id, dept_id);
CREATE INDEX IF NOT EXISTS idx_ehs_order_tenant ON ehs_hazard_order(tenant_id, dept_id, status);
CREATE INDEX IF NOT EXISTS idx_ehs_edge_node_tenant ON ehs_edge_node(tenant_id, bound_dept_id);

-- ----------------------------------------------------------------------------
-- 2. P1-04: Deterministic Evaluation Versioned Traceability (`ehs_eval_record`)
-- ----------------------------------------------------------------------------
ALTER TABLE ehs_eval_record
    ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(64) DEFAULT NULL,
    ADD COLUMN IF NOT EXISTS algorithm_version VARCHAR(32) DEFAULT '1.0.0',
    ADD COLUMN IF NOT EXISTS formula_version VARCHAR(32) DEFAULT '2026-v3',
    ADD COLUMN IF NOT EXISTS coefficient_version VARCHAR(32) DEFAULT 'GB-STD-v1',
    ADD COLUMN IF NOT EXISTS standard_reference VARCHAR(255) DEFAULT 'AQ/T-DOW / LEC / GB 18218',
    ADD COLUMN IF NOT EXISTS calculation_steps_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    ADD COLUMN IF NOT EXISTS operator_id BIGINT DEFAULT NULL,
    ADD COLUMN IF NOT EXISTS reviewer_id BIGINT DEFAULT NULL;

UPDATE ehs_eval_record r
SET tenant_id = COALESCE((SELECT d.tenant_id FROM sys_dept d WHERE d.dept_id = r.dept_id), 'UNASSIGNED_LEGACY')
WHERE r.tenant_id IS NULL;

CREATE INDEX IF NOT EXISTS idx_ehs_eval_tenant ON ehs_eval_record(tenant_id, dept_id, create_time DESC);

-- ----------------------------------------------------------------------------
-- 3. P1-04: AI Vision Inference & Evidence Traceability (`ehs_vision_alert`)
-- ----------------------------------------------------------------------------
ALTER TABLE ehs_vision_alert
    ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(64) DEFAULT NULL,
    ADD COLUMN IF NOT EXISTS model_version VARCHAR(64) DEFAULT NULL,
    ADD COLUMN IF NOT EXISTS model_sha256 VARCHAR(64) DEFAULT NULL,
    ADD COLUMN IF NOT EXISTS quantization_type VARCHAR(24) DEFAULT 'INT8_QDQ',
    ADD COLUMN IF NOT EXISTS inference_backend VARCHAR(64) DEFAULT 'CPUExecutionProvider',
    ADD COLUMN IF NOT EXISTS max_confidence NUMERIC(5,4) DEFAULT NULL,
    ADD COLUMN IF NOT EXISTS threshold_version VARCHAR(32) DEFAULT 'v3.1-default',
    ADD COLUMN IF NOT EXISTS ai_raw_result_json JSONB DEFAULT NULL,
    ADD COLUMN IF NOT EXISTS human_review_conclusion VARCHAR(32) DEFAULT 'PENDING_REVIEW',
    ADD COLUMN IF NOT EXISTS final_conclusion VARCHAR(32) DEFAULT 'PENDING',
    ADD COLUMN IF NOT EXISTS reviewer_id BIGINT DEFAULT NULL,
    ADD COLUMN IF NOT EXISTS evidence_sha256 VARCHAR(64) DEFAULT NULL,
    ADD COLUMN IF NOT EXISTS retention_until TIMESTAMP DEFAULT NULL;

UPDATE ehs_vision_alert a
SET tenant_id = COALESCE((SELECT d.tenant_id FROM sys_dept d WHERE d.dept_id = a.dept_id), 'UNASSIGNED_LEGACY')
WHERE a.tenant_id IS NULL;

CREATE INDEX IF NOT EXISTS idx_ehs_alert_tenant ON ehs_vision_alert(tenant_id, dept_id, handle_status);

-- ----------------------------------------------------------------------------
-- 4. P1-04: Legal Knowledge Base Governance & PG Full-Text Search Index
-- ----------------------------------------------------------------------------
ALTER TABLE ehs_kb_document
    ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(64) DEFAULT 'SHARED_REGULATION',
    ADD COLUMN IF NOT EXISTS source_authority VARCHAR(120) DEFAULT '国家法律法规/国标规范',
    ADD COLUMN IF NOT EXISTS applicable_region VARCHAR(64) DEFAULT 'CN',
    ADD COLUMN IF NOT EXISTS applicable_industry VARCHAR(120) DEFAULT 'petrochemical,hazmat,manufacturing',
    ADD COLUMN IF NOT EXISTS effective_date DATE DEFAULT NULL,
    ADD COLUMN IF NOT EXISTS repeal_date DATE DEFAULT NULL,
    ADD COLUMN IF NOT EXISTS doc_version VARCHAR(32) DEFAULT 'v1',
    ADD COLUMN IF NOT EXISTS validity_status VARCHAR(24) NOT NULL DEFAULT 'EFFECTIVE';

ALTER TABLE ehs_kb_chunk
    ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(64) DEFAULT 'SHARED_REGULATION',
    ADD COLUMN IF NOT EXISTS validity_status VARCHAR(24) NOT NULL DEFAULT 'EFFECTIVE';

UPDATE ehs_kb_document
SET source_authority = COALESCE(standard_code, '国家安全生产标准'),
    effective_date = COALESCE(effective_date, DATE '2021-09-01'),
    validity_status = COALESCE(validity_status, 'EFFECTIVE')
WHERE doc_id IN (1, 2, 3, 4);

CREATE INDEX IF NOT EXISTS idx_ehs_kb_chunk_fts
    ON ehs_kb_chunk
    USING gin (to_tsvector('simple', coalesce(clause_no, '') || ' ' || chunk_text || ' ' || coalesce(hazard_tags, '')));

CREATE INDEX IF NOT EXISTS idx_ehs_kb_doc_validity
    ON ehs_kb_document (tenant_id, validity_status, applicable_region);

-- ----------------------------------------------------------------------------
-- 5. P1-03: Bounded PostgreSQL Transactional Async Task Queue (`ehs_async_task`)
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS ehs_async_task (
    task_id        BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    task_key       VARCHAR(128) NOT NULL,
    tenant_id      VARCHAR(64)  NOT NULL DEFAULT 'default-enterprise',
    task_type      VARCHAR(48)  NOT NULL,
    status         VARCHAR(24)  NOT NULL DEFAULT 'PENDING',
    priority       INTEGER      NOT NULL DEFAULT 5,
    payload_json   JSONB        NOT NULL DEFAULT '{}'::jsonb,
    result_json    JSONB        DEFAULT NULL,
    retry_count    INTEGER      NOT NULL DEFAULT 0,
    max_retries    INTEGER      NOT NULL DEFAULT 3,
    next_run_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    locked_by      VARCHAR(64)  DEFAULT NULL,
    locked_at      TIMESTAMP    DEFAULT NULL,
    trace_id       VARCHAR(64)  DEFAULT NULL,
    last_error     VARCHAR(1000) DEFAULT NULL,
    created_by     VARCHAR(64)  DEFAULT 'system',
    created_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     TIMESTAMP    DEFAULT NULL,
    completed_at   TIMESTAMP    DEFAULT NULL
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ehs_async_task_key ON ehs_async_task (tenant_id, task_key);
CREATE INDEX IF NOT EXISTS idx_ehs_async_task_claim ON ehs_async_task (status, next_run_at, priority, task_id);

-- ----------------------------------------------------------------------------
-- 6. P1-04: Append-Only Tamper-Evident Business Audit Log (`ehs_audit_log`)
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS ehs_audit_log (
    audit_id       BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    tenant_id      VARCHAR(64)  NOT NULL DEFAULT 'default-enterprise',
    trace_id       VARCHAR(64)  NOT NULL DEFAULT '',
    actor_id       BIGINT       DEFAULT NULL,
    actor_name     VARCHAR(64)  NOT NULL DEFAULT 'system',
    action         VARCHAR(64)  NOT NULL,
    resource_type  VARCHAR(64)  NOT NULL,
    resource_id    VARCHAR(128) DEFAULT '',
    before_json    JSONB        DEFAULT NULL,
    after_json     JSONB        DEFAULT NULL,
    prev_hash      VARCHAR(64)  NOT NULL,
    entry_hash     VARCHAR(64)  NOT NULL,
    created_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_ehs_audit_tenant_time ON ehs_audit_log (tenant_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_ehs_audit_trace ON ehs_audit_log (trace_id);

CREATE OR REPLACE FUNCTION ehs_prevent_audit_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'ehs_audit_log is append-only; UPDATE and DELETE are prohibited'
        USING ERRCODE = '42501';
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_ehs_audit_log_immutable ON ehs_audit_log;
CREATE TRIGGER trg_ehs_audit_log_immutable
    BEFORE UPDATE OR DELETE ON ehs_audit_log
    FOR EACH ROW EXECUTE FUNCTION ehs_prevent_audit_mutation();
