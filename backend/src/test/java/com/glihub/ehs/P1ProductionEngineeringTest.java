package com.glihub.ehs;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.sql.Savepoint;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.glihub.common.config.GliHubConfig;
import com.glihub.common.core.domain.entity.SysUser;
import com.glihub.common.core.domain.model.LoginUser;
import com.glihub.common.utils.json.JsonUtils;
import com.glihub.ehs.resilience.AiCallResilienceGuard;
import com.glihub.ehs.security.EdgeSecurityService;
import com.glihub.ehs.security.TenantAccessGuard;
import com.glihub.ehs.service.EhsAsyncTaskService;
import com.glihub.ehs.service.EhsAuditService;
import com.glihub.ehs.websocket.EhsWebSocketConfig;
import com.glihub.framework.web.service.TokenService;

/**
 * GliHub 3.0 P1 Production Engineering Verification Suite:
 * Covers P1-03 (Resilience & Bounded Async Queue), P1-04 (Traceability & Append-Only Audit),
 * P1-05 (Trace ID, Metrics, Actuator Security) & P1-06 (DB Least Privilege, Multi-Tenant, Edge & WS Isolation).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
public class P1ProductionEngineeringTest
{
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private AiCallResilienceGuard resilienceGuard;

    @Autowired
    private EhsAsyncTaskService asyncTaskService;

    @Autowired
    private EhsAuditService auditService;

    @Autowired
    private EdgeSecurityService edgeSecurityService;

    @Autowired
    private TenantAccessGuard tenantAccessGuard;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @DynamicPropertySource
    static void offlineAiProps(DynamicPropertyRegistry registry)
    {
        registry.add("glihub.aiServiceUrl", () -> "http://127.0.0.1:19999");
        registry.add("glihub.aiTimeoutMs", () -> "400");
    }

    @Test
    public void testFlywayV5AndLegacyNonSilentAttribution() throws Exception
    {
        Integer v5Count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '5' AND success = true", Integer.class);
        assertEquals(1, v5Count);

        String legacyNo = "LEG-" + UUID.randomUUID().toString().substring(0, 8);
        Long hid = null;
        try
        {
            jdbc.update(
                    "INSERT INTO sys_dept (dept_id, parent_id, ancestors, dept_name, tenant_id) VALUES (9199, 0, '0', 'TempBetaDept', 'tenant-beta') ON CONFLICT (dept_id) DO NOTHING");
            jdbc.update(
                    "INSERT INTO sys_user (user_id, dept_id, user_name, nick_name, tenant_id) VALUES (9199, 9199, 'p1_beta_u', 'BetaUser', 'tenant-beta') ON CONFLICT (user_id) DO NOTHING");

            hid = jdbc.queryForObject(
                    "INSERT INTO ehs_hazard_profile (hazard_code, hazard_name, dept_id, tenant_id) VALUES (?, 'UnassignedLegacyHazard', NULL, 'UNASSIGNED_LEGACY') RETURNING hazard_id",
                    Long.class, legacyNo);

            // Non-admin user MUST NOT access UNASSIGNED_LEGACY record (403), whereas admin CAN
            mockMvc.perform(get("/ehs/hazard/" + hid + "/graph").with(user("p1_beta_u").roles("common")))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/ehs/hazard/" + hid + "/graph").with(user("admin").roles("admin")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.hazard.tenantId").value("UNASSIGNED_LEGACY"));
        }
        finally
        {
            if (hid != null) jdbc.update("DELETE FROM ehs_hazard_profile WHERE hazard_id = ?", hid);
            jdbc.update("DELETE FROM sys_user WHERE user_id = 9199");
            jdbc.update("DELETE FROM sys_dept WHERE dept_id = 9199");
        }
    }

    @Test
    public void testCoreNoAiDeterministicTraceabilityAndAuditHashChain() throws Exception
    {
        String evalNo = "EV-P1-" + UUID.randomUUID().toString().substring(0, 8);
        MvcResult saveRes = mockMvc.perform(post("/ehs/evaluate/calc-and-save")
                        .with(user("admin").roles("admin"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JsonUtils.toJsonString(Map.of(
                                "evalNo", evalNo,
                                "placeType", "production",
                                "deptId", 103,
                                "areaName", "采油作业区",
                                "evalMethod", "DOW",
                                "inputParamsJson", "{\"mf\":16,\"f1\":2.0,\"f2\":1.9,\"cFactor\":0.72}",
                                "humanConfirmed", true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.algorithmVersion").value("3.0.1"))
                .andExpect(jsonPath("$.data.formulaVersion").value("DOW-FEI-7TH-2026"))
                .andExpect(jsonPath("$.data.coefficientVersion").value("DOW-MF-F3-CAP8"))
                .andExpect(jsonPath("$.data.calculationStepsJson").isNotEmpty())
                .andReturn();

        Long evalId = JsonUtils.parseObject(saveRes.getResponse().getContentAsString()).getJsonMap("data").getLong("evalId");
        assertNotNull(evalId);

        mockMvc.perform(get("/ehs/audit/verify-chain?tenantId=default-enterprise").with(user("admin").roles("admin")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.valid").value(true));

        // Append-only trigger MUST block UPDATE and DELETE on ehs_audit_log
        Long latestAuditId = jdbc.queryForObject(
                "SELECT MAX(audit_id) FROM ehs_audit_log WHERE tenant_id = 'default-enterprise'", Long.class);
        assertNotNull(latestAuditId);
        Exception updEx = assertThrows(Exception.class, () -> jdbc.update(
                "UPDATE ehs_audit_log SET action = 'TAMPERED' WHERE audit_id = ?", latestAuditId));
        String updMsg = updEx.getMessage() + (updEx.getCause() != null ? " " + updEx.getCause().getMessage() : "");
        assertTrue(updMsg.contains("append-only") || updMsg.contains("prohibited") || updMsg.contains("42501"),
                "Unexpected UPDATE exception: " + updMsg);

        Exception delEx = assertThrows(Exception.class, () -> jdbc.update(
                "DELETE FROM ehs_audit_log WHERE audit_id = ?", latestAuditId));
        String delMsg = delEx.getMessage() + (delEx.getCause() != null ? " " + delEx.getCause().getMessage() : "");
        assertTrue(delMsg.contains("append-only") || delMsg.contains("prohibited") || delMsg.contains("42501"),
                "Unexpected DELETE exception: " + delMsg);

        jdbc.update("DELETE FROM ehs_eval_record WHERE eval_id = ?", evalId);
    }

    @Test
    public void testLeastPrivilegeDatabaseRoles() throws Exception
    {
        Path roleSql = Paths.get("../sql/p1_db_roles_least_privilege.sql").normalize();
        if (!Files.exists(roleSql))
        {
            roleSql = Paths.get("sql/p1_db_roles_least_privilege.sql").toAbsolutePath().normalize();
        }
        assertTrue(Files.exists(roleSql), "Missing sql/p1_db_roles_least_privilege.sql");
        jdbc.execute(Files.readString(roleSql, StandardCharsets.UTF_8));

        TransactionTemplate tt = new TransactionTemplate(transactionManager);
        tt.executeWithoutResult(status -> jdbc.execute((ConnectionCallback<Void>) conn -> {
            try (var st = conn.createStatement())
            {
                st.execute("SET LOCAL ROLE glihub_ai");
                try (var rs = st.executeQuery("SELECT COUNT(*) FROM ehs_kb_document"))
                {
                    assertTrue(rs.next());
                    assertTrue(rs.getInt(1) >= 4);
                }

                Savepoint sp1 = conn.setSavepoint("sp_eval_write");
                try
                {
                    st.executeUpdate(
                            "INSERT INTO ehs_eval_record (eval_no, area_name, eval_method, risk_grade) VALUES ('BAD', 'X', 'LEC', 'LOW')");
                    fail("glihub_ai MUST be denied INSERT on ehs_eval_record");
                }
                catch (Exception expected)
                {
                    conn.rollback(sp1);
                }

                Savepoint sp2 = conn.setSavepoint("sp_audit_write");
                try
                {
                    st.executeUpdate("UPDATE ehs_audit_log SET action = 'BAD'");
                    fail("glihub_ai MUST be denied UPDATE on ehs_audit_log");
                }
                catch (Exception expected)
                {
                    conn.rollback(sp2);
                }
            }
            return null;
        }));
    }

    @Test
    public void testResilienceCircuitBreakerAndBoundedAsyncTaskQueue() throws Exception
    {
        resilienceGuard.resetBreaker();
        try
        {
            for (int i = 0; i < 5; i++)
            {
                resilienceGuard.onFailure(new RuntimeException("simulated-timeout"));
            }
            assertEquals(AiCallResilienceGuard.BreakerState.OPEN, resilienceGuard.getState());
            assertFalse(resilienceGuard.allowRequest());
            assertTrue(resilienceGuard.getTotalRejectedCircuitOpen() >= 1);
        }
        finally
        {
            resilienceGuard.resetBreaker();
        }

        String uniq = UUID.randomUUID().toString().substring(0, 10);
        try
        {
            // 1. Idempotency deduplication by (tenant_id, task_key)
            Map<String, Object> first = asyncTaskService.submitTask("default-enterprise", "DETERMINISTIC_NOP", "key-" + uniq, Map.of("x", 1), 2, 5);
            Map<String, Object> second = asyncTaskService.submitTask("default-enterprise", "DETERMINISTIC_NOP", "key-" + uniq, Map.of("x", 1), 2, 5);
            assertEquals(false, first.get("deduplicated"));
            assertEquals(true, second.get("deduplicated"));
            assertEquals(first.get("task_id"), second.get("task_id"));

            // 2. Crash recovery of stale RUNNING lock
            Long tId = ((Number) first.get("task_id")).longValue();
            jdbc.update(
                    "UPDATE ehs_async_task SET status = 'RUNNING', locked_by = 'dead-worker', locked_at = CURRENT_TIMESTAMP - INTERVAL '10 minutes' WHERE task_id = ?",
                    tId);
            int recovered = asyncTaskService.recoverStaleRunningTasks(300);
            assertTrue(recovered >= 1);
            String stAfterRec = jdbc.queryForObject("SELECT status FROM ehs_async_task WHERE task_id = ?", String.class, tId);
            assertEquals("PENDING", stAfterRec);

            // 3. Failing AI_REPORT task transitions through backoff -> DEAD_LETTER -> manual retry
            Map<String, Object> failTask = asyncTaskService.submitTask("default-enterprise", "AI_REPORT", "fail-" + uniq, Map.of(), 1, 1);
            Long failId = ((Number) failTask.get("task_id")).longValue();
            jdbc.update("UPDATE ehs_async_task SET status = 'SUCCEEDED' WHERE task_id = ?", tId);
            asyncTaskService.processNextReadyTask();
            String dlqStatus = jdbc.queryForObject("SELECT status FROM ehs_async_task WHERE task_id = ?", String.class, failId);
            assertEquals("DEAD_LETTER", dlqStatus);

            mockMvc.perform(post("/ehs/tasks/" + failId + "/retry").with(user("admin").roles("admin")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM ehs_async_task WHERE task_id = ?", String.class, failId));

            // 4. Bounded depth enforcement returns HTTP 429 when saturated
            for (int i = 0; i < EhsAsyncTaskService.MAX_ACTIVE_QUEUE_DEPTH; i++)
            {
                jdbc.update(
                        "INSERT INTO ehs_async_task (task_key, tenant_id, task_type, status) VALUES (?, 'tenant-cap-test', 'NOP', 'PENDING')",
                        "cap-" + uniq + "-" + i);
            }
            mockMvc.perform(post("/ehs/tasks")
                            .with(user("admin").roles("admin"))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(JsonUtils.toJsonString(Map.of("taskType", "AI_REPORT", "taskKey", "overflow-" + uniq))))
                    .andExpect(status().isTooManyRequests());
        }
        finally
        {
            jdbc.update("DELETE FROM ehs_async_task WHERE task_key LIKE ?", "%" + uniq + "%");
        }
    }

    @Test
    public void testMultiTenantIdorEvidenceIntegrityAndEdgeSpoofingIsolation() throws Exception
    {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        Path evFile = Paths.get(GliHubConfig.getProfile()).toAbsolutePath().normalize().resolve("p1_ev_" + tag + ".jpg");
        Files.createDirectories(evFile.getParent());
        byte[] origBytes = ("valid-jpeg-evidence-" + tag).getBytes(StandardCharsets.UTF_8);
        Files.write(evFile, origBytes);
        String evSha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(origBytes));

        Long hzAlpha = null;
        Long alertAlpha = null;
        String spoofNode = "edge-p1-spoof-" + tag;
        try
        {
            jdbc.update("INSERT INTO sys_dept (dept_id, parent_id, ancestors, dept_name, tenant_id) VALUES (9101, 0, '0', 'AlphaDept', 'tenant-alpha') ON CONFLICT (dept_id) DO NOTHING");
            jdbc.update("INSERT INTO sys_dept (dept_id, parent_id, ancestors, dept_name, tenant_id) VALUES (9201, 0, '0', 'BetaDept', 'tenant-beta') ON CONFLICT (dept_id) DO NOTHING");
            jdbc.update("INSERT INTO sys_user (user_id, dept_id, user_name, nick_name, tenant_id) VALUES (9101, 9101, 'user_alpha', 'Alpha', 'tenant-alpha') ON CONFLICT (user_id) DO NOTHING");
            jdbc.update("INSERT INTO sys_user (user_id, dept_id, user_name, nick_name, tenant_id) VALUES (9201, 9201, 'user_beta', 'Beta', 'tenant-beta') ON CONFLICT (user_id) DO NOTHING");

            hzAlpha = jdbc.queryForObject(
                    "INSERT INTO ehs_hazard_profile (hazard_code, hazard_name, dept_id, tenant_id) VALUES (?, 'AlphaTank', 9101, 'tenant-alpha') RETURNING hazard_id",
                    Long.class, "HZ-A-" + tag);

            alertAlpha = jdbc.queryForObject(
                    "INSERT INTO ehs_vision_alert (alert_no, dept_id, tenant_id, model_code, raw_image_url, evidence_sha256, severity, handle_status) "
                            + "VALUES (?, 9101, 'tenant-alpha', 'yolo26n', ?, ?, 'HIGH', 'PENDING') RETURNING alert_id",
                    Long.class, "AL-A-" + tag, "/profile/p1_ev_" + tag + ".jpg", evSha);

            auditService.recordAudit("tenant-alpha", 9101L, "user_alpha", "TEST_ALPHA", "HAZARD", String.valueOf(hzAlpha), null, Map.of("k", "v"));

            // Beta user cannot see Alpha hazard, cannot review/download Alpha evidence, cannot verify Alpha audit chain
            mockMvc.perform(get("/ehs/hazard/profiles").with(user("user_beta").roles("common")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[?(@.hazardCode=='HZ-A-" + tag + "')]").isEmpty());

            mockMvc.perform(get("/ehs/hazard/" + hzAlpha + "/graph").with(user("user_beta").roles("common")))
                    .andExpect(status().isForbidden());

            mockMvc.perform(put("/ehs/vision/alerts/" + alertAlpha + "/review")
                            .with(user("user_beta").roles("common"))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"humanReviewConclusion\":\"FALSE_POSITIVE\"}"))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/ehs/vision/alerts/" + alertAlpha + "/evidence").with(user("user_beta").roles("common")))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/ehs/audit/verify-chain?tenantId=tenant-alpha").with(user("user_beta").roles("common")))
                    .andExpect(status().isForbidden());

            // Alpha user downloads intact evidence -> 200; tampering on disk -> 409 Conflict!
            mockMvc.perform(get("/ehs/vision/alerts/" + alertAlpha + "/evidence").with(user("user_alpha").roles("common")))
                    .andExpect(status().isOk())
                    .andExpect(header().string("X-Evidence-Sha256", evSha));

            Files.write(evFile, "TAMPERED-BYTES".getBytes(StandardCharsets.UTF_8));
            mockMvc.perform(get("/ehs/vision/alerts/" + alertAlpha + "/evidence").with(user("user_alpha").roles("common")))
                    .andExpect(status().isConflict());

            // Edge node bound to default-enterprise spoofing deptId=9201 (tenant-beta) -> 403 & recorded in DLQ
            Map<String, Object> cred = edgeSecurityService.provisionNodeCredential(spoofNode, "EdgeDefaultNode", 30);
            String credId = String.valueOf(cred.get("credentialId"));
            String secret = String.valueOf(cred.get("deviceSecret"));
            String batchBody = JsonUtils.toJsonString(Map.of(
                    "nodeCode", spoofNode,
                    "events", List.of(Map.of(
                            "eventId", "spoof-evt-" + tag,
                            "deptId", 9201,
                            "detections", List.of(Map.of("class_name", "no_helmet", "confidence", 0.91))
                    ))));
            String ts = String.valueOf(Instant.now().getEpochSecond());
            String nonce = "spoof-n-" + tag;
            String bodySha = EdgeSecurityService.sha256Hex(batchBody.getBytes(StandardCharsets.UTF_8));
            String sig = EdgeSecurityService.hmacSha256Hex(
                    secret,
                    EdgeSecurityService.buildCanonicalString(spoofNode, credId, ts, nonce, "POST", "/ehs/edge/alerts/batch", bodySha));

            mockMvc.perform(post("/ehs/edge/alerts/batch")
                            .header(EdgeSecurityService.HDR_NODE, spoofNode)
                            .header(EdgeSecurityService.HDR_CRED_ID, credId)
                            .header(EdgeSecurityService.HDR_TS, ts)
                            .header(EdgeSecurityService.HDR_NONCE, nonce)
                            .header(EdgeSecurityService.HDR_SIG, sig)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(batchBody))
                    .andExpect(status().isForbidden());

            Integer dlqCnt = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ehs_edge_ingest_dlq WHERE node_code = ? AND error_code = 'CROSS_TENANT_SPOOF'",
                    Integer.class, spoofNode);
            assertEquals(1, dlqCnt);

            // WebSocket Handshake Interceptor rejects missing/bad token (401) and authenticates valid JWT + binds tenantId
            var interceptor = new EhsWebSocketConfig.TenantWebSocketHandshakeInterceptor(tokenService, tenantAccessGuard);
            MockHttpServletResponse badResp = new MockHttpServletResponse();
            boolean rejected = interceptor.beforeHandshake(
                    new ServletServerHttpRequest(new MockHttpServletRequest("GET", "/ws/alerts")),
                    new ServletServerHttpResponse(badResp), null, new HashMap<>());
            assertFalse(rejected);
            assertEquals(401, badResp.getStatus());

            SysUser betaUser = new SysUser();
            betaUser.setUserId(9201L);
            betaUser.setDeptId(9201L);
            betaUser.setUserName("user_beta");
            LoginUser lu = new LoginUser(9201L, 9201L, betaUser, Set.of());
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
            String jwt;
            try
            {
                jwt = tokenService.createToken(lu);
            }
            finally
            {
                RequestContextHolder.resetRequestAttributes();
            }

            MockHttpServletRequest okReq = new MockHttpServletRequest("GET", "/ws/alerts");
            okReq.setQueryString("token=" + jwt);
            okReq.setParameter("token", jwt);
            MockHttpServletResponse okResp = new MockHttpServletResponse();
            Map<String, Object> attrs = new HashMap<>();
            boolean accepted = interceptor.beforeHandshake(
                    new ServletServerHttpRequest(okReq), new ServletServerHttpResponse(okResp), null, attrs);
            assertTrue(accepted);
            assertEquals("tenant-beta", attrs.get("tenantId"));
            tokenService.delLoginUser(lu.getToken());
        }
        finally
        {
            Files.deleteIfExists(evFile);
            if (alertAlpha != null) jdbc.update("DELETE FROM ehs_vision_alert WHERE alert_id = ?", alertAlpha);
            if (hzAlpha != null) jdbc.update("DELETE FROM ehs_hazard_profile WHERE hazard_id = ?", hzAlpha);
            jdbc.update("DELETE FROM ehs_edge_ingest_dlq WHERE node_code = ?", spoofNode);
            jdbc.update("DELETE FROM ehs_edge_node WHERE node_code = ?", spoofNode);
            jdbc.update("DELETE FROM sys_user WHERE user_id IN (9101, 9201)");
            jdbc.update("DELETE FROM sys_dept WHERE dept_id IN (9101, 9201)");
        }
    }

    @Test
    public void testObservabilityTraceIdAndActuatorSecurity() throws Exception
    {
        mockMvc.perform(get("/actuator/health").header("X-Request-Id", "trace-p1-health-01"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Request-Id", "trace-p1-health-01"))
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk());

        // Prometheus scrape endpoint denied to anonymous (RuoYi 401 JSON or HTTP 401/403) and non-admin (403)
        MvcResult anonProm = mockMvc.perform(get("/actuator/prometheus")).andReturn();
        int anonStatus = anonProm.getResponse().getStatus();
        String anonBody = anonProm.getResponse().getContentAsString();
        assertFalse(anonBody.contains("glihub_ai_breaker_state"), "Anonymous must never receive Prometheus metrics");
        assertTrue(anonStatus == 401 || anonStatus == 403 || (anonStatus == 200 && anonBody.contains("401")),
                "Expected anonymous rejection, got status=" + anonStatus + " body=" + anonBody);
        mockMvc.perform(get("/actuator/prometheus").with(user("operator").roles("common")))
                .andExpect(status().isForbidden());

        MvcResult promRes = mockMvc.perform(get("/actuator/prometheus").with(user("admin").roles("admin")))
                .andExpect(status().isOk())
                .andReturn();
        String body = promRes.getResponse().getContentAsString();
        assertTrue(body.contains("glihub_ai_breaker_state"));
        assertTrue(body.contains("glihub_async_tasks"));
    }
}
