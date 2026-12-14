package com.glihub.ehs.service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import com.glihub.common.utils.SecurityUtils;
import com.glihub.common.utils.json.JsonMap;
import com.glihub.common.utils.json.JsonUtils;
import com.glihub.ehs.client.AiServiceClient;

/**
 * P1-03 Persistent Bounded Asynchronous Task Service backed by PostgreSQL (`ehs_async_task`).
 * Protects core deterministic EHS endpoints from unbounded queues / OOM by:
 * - Enforcing `MAX_ACTIVE_QUEUE_DEPTH = 200` (returning HTTP 429 Too Many Requests when saturated)
 * - Idempotency key deduplication `(tenant_id, task_key)`
 * - Claiming pending tasks atomically via `FOR UPDATE SKIP LOCKED`
 * - Exponential backoff (`15s * 2^retry`) -> `DEAD_LETTER` after `max_retries`
 * - Recovering stale `RUNNING` locks (`locked_at < now - 5 min`) after service restart/crash
 */
@Service
public class EhsAsyncTaskService
{
    private static final Logger log = LoggerFactory.getLogger(EhsAsyncTaskService.class);
    public static final int MAX_ACTIVE_QUEUE_DEPTH = 200;

    private final JdbcTemplate jdbcTemplate;
    private final AiServiceClient aiServiceClient;
    private final String workerId = "worker-" + UUID.randomUUID().toString().substring(0, 8);

    public EhsAsyncTaskService(JdbcTemplate jdbcTemplate, AiServiceClient aiServiceClient)
    {
        this.jdbcTemplate = jdbcTemplate;
        this.aiServiceClient = aiServiceClient;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> submitTask(String tenantId, String taskType, String taskKey,
            Map<String, Object> payload, Integer maxRetries, Integer priority)
    {
        String safeTenant = (tenantId == null || tenantId.isBlank()) ? "default-enterprise" : tenantId.trim();
        String safeKey = (taskKey == null || taskKey.isBlank()) ? UUID.randomUUID().toString() : taskKey.trim();

        List<Map<String, Object>> existing = jdbcTemplate.queryForList(
                "SELECT task_id, task_key, tenant_id, task_type, status, retry_count, max_retries, result_json, last_error, created_at "
                        + "FROM ehs_async_task WHERE tenant_id = ? AND task_key = ?",
                safeTenant, safeKey);
        if (!existing.isEmpty())
        {
            Map<String, Object> row = new LinkedHashMap<>(existing.get(0));
            row.put("deduplicated", true);
            return row;
        }

        Integer activeDepth = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ehs_async_task WHERE status IN ('PENDING', 'RUNNING')", Integer.class);
        if (activeDepth != null && activeDepth >= MAX_ACTIVE_QUEUE_DEPTH)
        {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "AI async task queue at bounded capacity (" + MAX_ACTIVE_QUEUE_DEPTH + "); retry later");
        }

        String traceId = MDC.get("traceId");
        String actor = safeUsername();
        int retries = maxRetries != null ? Math.max(1, Math.min(10, maxRetries)) : 3;
        int prio = priority != null ? Math.max(1, Math.min(10, priority)) : 5;
        String payloadJson = JsonUtils.toJsonString(payload == null ? Map.of() : payload);

        Long taskId = jdbcTemplate.queryForObject(
                "INSERT INTO ehs_async_task (task_key, tenant_id, task_type, status, priority, payload_json, retry_count, max_retries, next_run_at, trace_id, created_by, updated_at) "
                        + "VALUES (?, ?, ?, 'PENDING', ?, ?::jsonb, 0, ?, CURRENT_TIMESTAMP, ?, ?, CURRENT_TIMESTAMP) RETURNING task_id",
                Long.class,
                safeKey, safeTenant, taskType, prio, payloadJson, retries, traceId, actor);

        Map<String, Object> created = new LinkedHashMap<>();
        created.put("task_id", taskId);
        created.put("task_key", safeKey);
        created.put("tenant_id", safeTenant);
        created.put("task_type", taskType);
        created.put("status", "PENDING");
        created.put("deduplicated", false);
        return created;
    }

    /**
     * Recover tasks abandoned in RUNNING state (e.g. abrupt process crash or restart) and dispatch ready tasks.
     */
    @Scheduled(fixedDelay = 15000L, initialDelay = 12000L)
    public void scheduledPollAndRecover()
    {
        recoverStaleRunningTasks(300);
        for (int i = 0; i < 4; i++)
        {
            if (!processNextReadyTask())
            {
                break;
            }
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public int recoverStaleRunningTasks(int staleAfterSeconds)
    {
        return jdbcTemplate.update(
                "UPDATE ehs_async_task SET status = 'PENDING', locked_by = NULL, locked_at = NULL, "
                        + "next_run_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP, "
                        + "last_error = COALESCE(last_error, 'Recovered stale lock after worker crash/restart') "
                        + "WHERE status = 'RUNNING' AND locked_at < CURRENT_TIMESTAMP - (? * INTERVAL '1 second')",
                Math.max(1, staleAfterSeconds));
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> claimNextReadyTask()
    {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT task_id, task_key, tenant_id, task_type, payload_json::text AS payload_text, retry_count, max_retries, trace_id "
                        + "FROM ehs_async_task "
                        + "WHERE status = 'PENDING' AND next_run_at <= CURRENT_TIMESTAMP "
                        + "ORDER BY priority ASC, task_id ASC LIMIT 1 FOR UPDATE SKIP LOCKED");
        if (rows.isEmpty())
        {
            return null;
        }
        Map<String, Object> row = rows.get(0);
        Long taskId = ((Number) row.get("task_id")).longValue();
        jdbcTemplate.update(
                "UPDATE ehs_async_task SET status = 'RUNNING', locked_by = ?, locked_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP WHERE task_id = ?",
                workerId, taskId);
        return row;
    }

    public boolean processNextReadyTask()
    {
        Map<String, Object> claimed = claimNextReadyTask();
        if (claimed == null)
        {
            return false;
        }
        long taskId = ((Number) claimed.get("task_id")).longValue();
        String taskType = String.valueOf(claimed.get("task_type"));
        int retryCount = ((Number) claimed.get("retry_count")).intValue();
        int maxRetries = ((Number) claimed.get("max_retries")).intValue();
        String payloadText = String.valueOf(claimed.get("payload_text"));
        JsonMap payload = JsonUtils.parseObjectOrEmpty(payloadText != null ? payloadText : "{}");

        try
        {
            JsonMap result = executeTaskPayload(taskType, payload);
            jdbcTemplate.update(
                    "UPDATE ehs_async_task SET status = 'SUCCEEDED', result_json = ?::jsonb, locked_by = NULL, locked_at = NULL, "
                            + "completed_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP, last_error = NULL WHERE task_id = ?",
                    result.toJsonString(), taskId);
        }
        catch (Exception ex)
        {
            int nextRetry = retryCount + 1;
            String errMsg = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
            if (errMsg.length() > 950)
            {
                errMsg = errMsg.substring(0, 950);
            }
            if (nextRetry >= maxRetries)
            {
                jdbcTemplate.update(
                        "UPDATE ehs_async_task SET status = 'DEAD_LETTER', retry_count = ?, locked_by = NULL, locked_at = NULL, "
                                + "last_error = ?, updated_at = CURRENT_TIMESTAMP WHERE task_id = ?",
                        nextRetry, errMsg, taskId);
            }
            else
            {
                long backoffSec = (long) Math.min(300, 15 * Math.pow(2, retryCount));
                Timestamp nextRun = Timestamp.from(Instant.now().plusSeconds(backoffSec));
                jdbcTemplate.update(
                        "UPDATE ehs_async_task SET status = 'PENDING', retry_count = ?, next_run_at = ?, locked_by = NULL, locked_at = NULL, "
                                + "last_error = ?, updated_at = CURRENT_TIMESTAMP WHERE task_id = ?",
                        nextRetry, nextRun, errMsg, taskId);
            }
        }
        return true;
    }

    protected JsonMap executeTaskPayload(String taskType, JsonMap payload)
    {
        if ("AI_REPORT".equalsIgnoreCase(taskType))
        {
            return aiServiceClient.postJsonStrictly("/api/v1/agent/eval-report", payload, true);
        }
        if ("KB_INDEX".equalsIgnoreCase(taskType))
        {
            return aiServiceClient.postJsonStrictly("/api/v1/kb/ingest", payload, true);
        }
        if ("VISION_RECHECK".equalsIgnoreCase(taskType))
        {
            return aiServiceClient.postJsonStrictly("/api/v1/vision/recheck", payload, true);
        }
        JsonMap ack = new JsonMap();
        ack.put("status", "COMPLETED_DETERMINISTIC");
        ack.put("taskType", taskType);
        return ack;
    }

    @Transactional(rollbackFor = Exception.class)
    public boolean retryDeadLetterTask(long taskId, String tenantFilter)
    {
        int updated;
        if (tenantFilter != null && !tenantFilter.isBlank())
        {
            updated = jdbcTemplate.update(
                    "UPDATE ehs_async_task SET status = 'PENDING', retry_count = 0, next_run_at = CURRENT_TIMESTAMP, "
                            + "locked_by = NULL, locked_at = NULL, last_error = NULL, updated_at = CURRENT_TIMESTAMP "
                            + "WHERE task_id = ? AND tenant_id = ? AND status IN ('DEAD_LETTER', 'FAILED')",
                    taskId, tenantFilter);
        }
        else
        {
            updated = jdbcTemplate.update(
                    "UPDATE ehs_async_task SET status = 'PENDING', retry_count = 0, next_run_at = CURRENT_TIMESTAMP, "
                            + "locked_by = NULL, locked_at = NULL, last_error = NULL, updated_at = CURRENT_TIMESTAMP "
                            + "WHERE task_id = ? AND status IN ('DEAD_LETTER', 'FAILED')",
                    taskId);
        }
        return updated > 0;
    }

    public List<Map<String, Object>> listTasks(String tenantFilter, String statusFilter, int limit)
    {
        int capped = Math.max(1, Math.min(200, limit));
        if (tenantFilter != null && !tenantFilter.isBlank() && statusFilter != null && !statusFilter.isBlank())
        {
            return jdbcTemplate.queryForList(
                    "SELECT task_id, task_key, tenant_id, task_type, status, priority, retry_count, max_retries, trace_id, last_error, created_by, created_at, completed_at "
                            + "FROM ehs_async_task WHERE tenant_id = ? AND status = ? ORDER BY task_id DESC LIMIT ?",
                    tenantFilter, statusFilter, capped);
        }
        if (tenantFilter != null && !tenantFilter.isBlank())
        {
            return jdbcTemplate.queryForList(
                    "SELECT task_id, task_key, tenant_id, task_type, status, priority, retry_count, max_retries, trace_id, last_error, created_by, created_at, completed_at "
                            + "FROM ehs_async_task WHERE tenant_id = ? ORDER BY task_id DESC LIMIT ?",
                    tenantFilter, capped);
        }
        if (statusFilter != null && !statusFilter.isBlank())
        {
            return jdbcTemplate.queryForList(
                    "SELECT task_id, task_key, tenant_id, task_type, status, priority, retry_count, max_retries, trace_id, last_error, created_by, created_at, completed_at "
                            + "FROM ehs_async_task WHERE status = ? ORDER BY task_id DESC LIMIT ?",
                    statusFilter, capped);
        }
        return jdbcTemplate.queryForList(
                "SELECT task_id, task_key, tenant_id, task_type, status, priority, retry_count, max_retries, trace_id, last_error, created_by, created_at, completed_at "
                        + "FROM ehs_async_task ORDER BY task_id DESC LIMIT ?",
                capped);
    }

    public Map<String, Object> getQueueStats()
    {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT status, COUNT(*) AS cnt FROM ehs_async_task GROUP BY status");
        Map<String, Long> byStatus = new LinkedHashMap<>();
        long pending = 0, running = 0, deadLetter = 0;
        for (Map<String, Object> r : rows)
        {
            String st = String.valueOf(r.get("status"));
            long cnt = ((Number) r.get("cnt")).longValue();
            byStatus.put(st, cnt);
            if ("PENDING".equals(st)) pending = cnt;
            else if ("RUNNING".equals(st)) running = cnt;
            else if ("DEAD_LETTER".equals(st)) deadLetter = cnt;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("maxDepth", MAX_ACTIVE_QUEUE_DEPTH);
        out.put("pendingCount", pending);
        out.put("runningCount", running);
        out.put("deadLetterCount", deadLetter);
        out.put("byStatus", byStatus);
        return out;
    }

    private String safeUsername()
    {
        try
        {
            return SecurityUtils.getUsername();
        }
        catch (Exception ex)
        {
            return "system";
        }
    }
}
