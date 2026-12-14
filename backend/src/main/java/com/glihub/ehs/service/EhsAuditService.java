package com.glihub.ehs.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.glihub.common.utils.json.JsonUtils;

/**
 * P1-04 Append-Only Tamper-Evident Audit Service (`ehs_audit_log`).
 * Enforces SHA-256 hash chaining (`entry_hash = SHA256(prev_hash|...)`) backed by
 * PostgreSQL `BEFORE UPDATE OR DELETE` immutability trigger.
 */
@Service
public class EhsAuditService
{
    private final JdbcTemplate jdbcTemplate;

    public EhsAuditService(JdbcTemplate jdbcTemplate)
    {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(rollbackFor = Exception.class)
    public Long recordAudit(
            String tenantId,
            Long actorId,
            String actorName,
            String action,
            String resourceType,
            String resourceId,
            Object beforeObj,
            Object afterObj)
    {
        String safeTenant = (tenantId == null || tenantId.isBlank()) ? "default-enterprise" : tenantId.trim();
        String safeActor = (actorName == null || actorName.isBlank()) ? "system" : actorName.trim();
        String traceId = MDC.get("traceId");
        if (traceId == null)
        {
            traceId = "";
        }
        String beforeJson = beforeObj != null ? JsonUtils.toJsonString(beforeObj) : null;
        String afterJson = afterObj != null ? JsonUtils.toJsonString(afterObj) : null;

        // Serialize chain tip lookup per tenant via transaction advisory lock
        jdbcTemplate.queryForObject("SELECT pg_advisory_xact_lock(hashtext(?))", Object.class, "audit:" + safeTenant);

        List<String> prevList = jdbcTemplate.queryForList(
                "SELECT entry_hash FROM ehs_audit_log WHERE tenant_id = ? ORDER BY audit_id DESC LIMIT 1",
                String.class, safeTenant);
        String prevHash = prevList.isEmpty() ? "GENESIS" : prevList.get(0);
        String entryHash = computeEntryHash(prevHash, safeTenant, traceId, safeActor, action,
                resourceType, resourceId != null ? resourceId : "", afterJson != null ? afterJson : "");

        return jdbcTemplate.queryForObject(
                "INSERT INTO ehs_audit_log (tenant_id, trace_id, actor_id, actor_name, action, resource_type, resource_id, "
                        + "before_json, after_json, prev_hash, entry_hash, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), ?, ?, CURRENT_TIMESTAMP) RETURNING audit_id",
                Long.class,
                safeTenant, traceId, actorId, safeActor, action, resourceType,
                resourceId != null ? resourceId : "", beforeJson, afterJson, prevHash, entryHash);
    }

    public List<Map<String, Object>> listAuditLogs(String tenantFilter, int limit)
    {
        int capped = Math.max(1, Math.min(200, limit));
        if (tenantFilter != null && !tenantFilter.isBlank())
        {
            return jdbcTemplate.queryForList(
                    "SELECT audit_id, tenant_id, trace_id, actor_id, actor_name, action, resource_type, resource_id, "
                            + "before_json::text AS before_json, after_json::text AS after_json, prev_hash, entry_hash, created_at "
                            + "FROM ehs_audit_log WHERE tenant_id = ? ORDER BY audit_id DESC LIMIT ?",
                    tenantFilter, capped);
        }
        return jdbcTemplate.queryForList(
                "SELECT audit_id, tenant_id, trace_id, actor_id, actor_name, action, resource_type, resource_id, "
                        + "before_json::text AS before_json, after_json::text AS after_json, prev_hash, entry_hash, created_at "
                        + "FROM ehs_audit_log ORDER BY audit_id DESC LIMIT ?",
                capped);
    }

    public Map<String, Object> verifyHashChain(String tenantId)
    {
        String safeTenant = (tenantId == null || tenantId.isBlank()) ? "default-enterprise" : tenantId.trim();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT audit_id, tenant_id, trace_id, actor_name, action, resource_type, resource_id, "
                        + "after_json::text AS after_text, prev_hash, entry_hash "
                        + "FROM ehs_audit_log WHERE tenant_id = ? ORDER BY audit_id ASC",
                safeTenant);

        String expectedPrev = "GENESIS";
        for (Map<String, Object> r : rows)
        {
            long id = ((Number) r.get("audit_id")).longValue();
            String prev = String.valueOf(r.get("prev_hash"));
            String entry = String.valueOf(r.get("entry_hash"));
            if (!expectedPrev.equals(prev))
            {
                return Map.of("valid", false, "brokenAtAuditId", id, "reason", "prev_hash chain link mismatch");
            }
            String recomputed = computeEntryHash(
                    prev,
                    safeTenant,
                    r.get("trace_id") != null ? String.valueOf(r.get("trace_id")) : "",
                    String.valueOf(r.get("actor_name")),
                    String.valueOf(r.get("action")),
                    String.valueOf(r.get("resource_type")),
                    r.get("resource_id") != null ? String.valueOf(r.get("resource_id")) : "",
                    r.get("after_text") != null ? String.valueOf(r.get("after_text")) : "");
            if (!recomputed.equals(entry))
            {
                return Map.of("valid", false, "brokenAtAuditId", id, "reason", "entry_hash SHA-256 mismatch (tampered payload)");
            }
            expectedPrev = entry;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("valid", true);
        out.put("tenantId", safeTenant);
        out.put("checkedEntries", rows.size());
        out.put("headHash", expectedPrev);
        return out;
    }

    public static String computeEntryHash(String prevHash, String tenantId, String traceId, String actorName,
            String action, String resourceType, String resourceId, String afterJson)
    {
        try
        {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            String normalizedAfter = afterJson != null && !afterJson.isBlank()
                    ? JsonUtils.normalizeCanonicalJson(afterJson)
                    : "";
            String raw = String.join("|", prevHash, tenantId, traceId, actorName, action, resourceType, resourceId, normalizedAfter);
            return HexFormat.of().formatHex(md.digest(raw.getBytes(StandardCharsets.UTF_8)));
        }
        catch (Exception ex)
        {
            throw new IllegalStateException("SHA-256 audit computation error", ex);
        }
    }
}
