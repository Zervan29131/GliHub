package com.glihub.ehs;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import com.glihub.common.utils.json.JsonMap;
import com.glihub.common.utils.json.JsonUtils;
import com.glihub.ehs.security.EdgeSecurityService;

/**
 * P0-03 / P0-05 / P0-06 综合安全与可靠性集成测试：
 * - 验证关闭/不可达 AI 服务模式下四大确定性评价与业务闭环 100% 独立运行；
 * - 验证每设备独立 HMAC 认证、时间戳窗、Nonce 防重放、凭据轮换/禁用/吊销、防跨设备伪造；
 * - 验证事务提交后 ACK、重复 eventId 幂等、异常事件进入 DLQ 与补偿重放；
 * - 验证 SSE 与 OpenAPI 回归。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
public class EdgeSecurityAndReliabilityTest
{
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private EdgeSecurityService edgeSecurityService;

    @Autowired
    private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void forceAiOfflineProps(DynamicPropertyRegistry registry)
    {
        // Force unreachable AI service URL to verify deterministic EHS 0-AI resilience
        registry.add("glihub.aiServiceUrl", () -> "http://127.0.0.1:19999");
        registry.add("glihub.aiTimeoutMs", () -> "500");
    }

    @Test
    @WithMockUser(username = "admin", roles = { "admin" })
    public void testDeterministicEhsRunsWithAiServiceDisabled() throws Exception
    {
        // 1. Server deterministic compute endpoint for DOW / LEC / TNT / SCL
        mockMvc.perform(post("/ehs/evaluate/compute")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JsonUtils.toJsonString(Map.of(
                                "evalMethod", "DOW",
                                "inputs", Map.of("mf", 16, "f1", 2.0, "f2", 1.9, "cFactor", 0.72)
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fei").value("60.80"))
                .andExpect(jsonPath("$.data.compensatedFei").value("43.78"));

        // 2. Unconfirmed AI result MUST be rejected before formal archive
        mockMvc.perform(post("/ehs/evaluate/calc-and-save")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JsonUtils.toJsonString(Map.of(
                                "placeType", "production",
                                "deptId", 103,
                                "areaName", "采油作业区",
                                "evalMethod", "LEC",
                                "inputParamsJson", "{\"l\":3,\"e\":6,\"c\":7}",
                                "humanConfirmed", false
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        // 3. Confirmed save MUST deterministically recompute server-side (ignoring client tampered resultMetricsJson)
        MvcResult saved = mockMvc.perform(post("/ehs/evaluate/calc-and-save")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JsonUtils.toJsonString(Map.of(
                                "placeType", "production",
                                "deptId", 103,
                                "areaName", "采油作业区",
                                "evalMethod", "LEC",
                                "inputParamsJson", "{\"l\":6,\"e\":6,\"c\":7}",
                                "resultMetricsJson", "{\"d\":\"0.00\",\"grade\":\"5级\"}",
                                "riskGrade", "假冒低风险",
                                "humanConfirmed", true
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        JsonMap rec = JsonUtils.parseObject(saved.getResponse().getContentAsString()).getJsonMap("data");
        assertTrue(rec.getString("resultMetricsJson").contains("252.00"));
        assertEquals("2级风险（高度危险）", rec.getString("riskGrade"));
        assertEquals("DETERMINISTIC_ENGINE", rec.getString("aiContentSource"));

        // 4. AI-assist degrades cleanly with deterministic bounded params & human-confirm notice
        mockMvc.perform(post("/ehs/evaluate/ai-assist")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JsonUtils.toJsonString(Map.of("evalMethod", "LEC", "deptId", 103))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requires_human_confirm").value(true))
                .andExpect(jsonPath("$.data.human_review_status").value("AI_SUGGESTION_UNCONFIRMED"));

        // 5. SSE knowledge stream & OpenAPI regression
        mockMvc.perform(post("/ehs/kb/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JsonUtils.toJsonString(Map.of("question", "动火作业安全要求"))))
                .andExpect(status().isOk());

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.version").value("3.0.0"));
    }

    @Test
    @WithMockUser(username = "admin", roles = { "admin" })
    public void testPerDeviceHmacAuthReplayRotationRevocationAndReliableDlq() throws Exception
    {
        String nodeA = "edge-p0-node-a";
        String nodeB = "edge-p0-node-b";

        // 1. Provision via admin REST API
        MvcResult provA = mockMvc.perform(post("/ehs/edge/nodes/" + nodeA + "/provision")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JsonUtils.toJsonString(Map.of("nodeName", "测试节点A", "ttlDays", 30))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.credentialId").isNotEmpty())
                .andReturn();
        JsonMap credA = JsonUtils.parseObject(provA.getResponse().getContentAsString()).getJsonMap("data");
        String credIdA = credA.getString("credentialId");
        String secretA = credA.getString("deviceSecret");

        // Provision Node B via one-time bootstrap token enroll flow
        MvcResult bootB = mockMvc.perform(post("/ehs/edge/nodes/" + nodeB + "/bootstrap")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JsonUtils.toJsonString(Map.of("nodeName", "测试节点B"))))
                .andExpect(status().isOk())
                .andReturn();
        String bootTokB = JsonUtils.parseObject(bootB.getResponse().getContentAsString())
                .getJsonMap("data").getString("bootstrapToken");

        MvcResult enrollB = mockMvc.perform(post("/ehs/edge/enroll")
                        .header("X-Edge-Bootstrap-Token", bootTokB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JsonUtils.toJsonString(Map.of("nodeCode", nodeB))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deviceSecret").isNotEmpty())
                .andReturn();
        JsonMap credB = JsonUtils.parseObject(enrollB.getResponse().getContentAsString()).getJsonMap("data");
        // Reusing bootstrap token MUST fail
        mockMvc.perform(post("/ehs/edge/enroll")
                        .header("X-Edge-Bootstrap-Token", bootTokB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JsonUtils.toJsonString(Map.of("nodeCode", nodeB))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));

        // 2. Reject missing/forged signature, expired timestamp, and cross-node spoofing
        String regBody = JsonUtils.toJsonString(Map.of("nodeCode", nodeA, "nodeName", "测试节点A", "precisionMode", "int8"));
        mockMvc.perform(post("/ehs/edge/register").contentType(MediaType.APPLICATION_JSON).content(regBody))
                .andExpect(status().isUnauthorized());

        String badSigTs = String.valueOf(Instant.now().getEpochSecond());
        mockMvc.perform(post("/ehs/edge/register")
                        .header(EdgeSecurityService.HDR_NODE, nodeA)
                        .header(EdgeSecurityService.HDR_CRED_ID, credIdA)
                        .header(EdgeSecurityService.HDR_TS, badSigTs)
                        .header(EdgeSecurityService.HDR_NONCE, "badnonce1234")
                        .header(EdgeSecurityService.HDR_SIG, "0000deadbeef")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(regBody))
                .andExpect(status().isUnauthorized());

        String oldTs = String.valueOf(Instant.now().getEpochSecond() - 900);
        String oldNonce = "expirednonce123";
        String oldSig = sign(nodeA, credIdA, secretA, oldTs, oldNonce, "POST", "/ehs/edge/register", regBody);
        mockMvc.perform(post("/ehs/edge/register")
                        .header(EdgeSecurityService.HDR_NODE, nodeA)
                        .header(EdgeSecurityService.HDR_CRED_ID, credIdA)
                        .header(EdgeSecurityService.HDR_TS, oldTs)
                        .header(EdgeSecurityService.HDR_NONCE, oldNonce)
                        .header(EdgeSecurityService.HDR_SIG, oldSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(regBody))
                .andExpect(status().isUnauthorized());

        // Cross-node impersonation: Node B signing payload claiming nodeCode = nodeA -> 403
        String spoofTs = String.valueOf(Instant.now().getEpochSecond());
        String spoofNonce = "spoofnonce1234";
        String spoofSig = sign(nodeB, credB.getString("credentialId"), credB.getString("deviceSecret"),
                spoofTs, spoofNonce, "POST", "/ehs/edge/register", regBody);
        mockMvc.perform(post("/ehs/edge/register")
                        .header(EdgeSecurityService.HDR_NODE, nodeB)
                        .header(EdgeSecurityService.HDR_CRED_ID, credB.getString("credentialId"))
                        .header(EdgeSecurityService.HDR_TS, spoofTs)
                        .header(EdgeSecurityService.HDR_NONCE, spoofNonce)
                        .header(EdgeSecurityService.HDR_SIG, spoofSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(regBody))
                .andExpect(status().isForbidden());

        // 3. Valid request succeeds, AND immediate exact replay (same nonce) is rejected (409)
        String okTs = String.valueOf(Instant.now().getEpochSecond());
        String okNonce = "validnonce-" + UUID.randomUUID().toString().substring(0, 8);
        String okSig = sign(nodeA, credIdA, secretA, okTs, okNonce, "POST", "/ehs/edge/register", regBody);
        mockMvc.perform(post("/ehs/edge/register")
                        .header(EdgeSecurityService.HDR_NODE, nodeA)
                        .header(EdgeSecurityService.HDR_CRED_ID, credIdA)
                        .header(EdgeSecurityService.HDR_TS, okTs)
                        .header(EdgeSecurityService.HDR_NONCE, okNonce)
                        .header(EdgeSecurityService.HDR_SIG, okSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(regBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nodeId").isNotEmpty());

        mockMvc.perform(post("/ehs/edge/register")
                        .header(EdgeSecurityService.HDR_NODE, nodeA)
                        .header(EdgeSecurityService.HDR_CRED_ID, credIdA)
                        .header(EdgeSecurityService.HDR_TS, okTs)
                        .header(EdgeSecurityService.HDR_NONCE, okNonce)
                        .header(EdgeSecurityService.HDR_SIG, okSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(regBody))
                .andExpect(status().isConflict());

        // 4. Reliable event ingestion (valid eventId + malformed poison event to DLQ + duplicate eventId idempotency)
        String eid = "evt-p0-" + UUID.randomUUID().toString().substring(0, 12);
        String batchBody = JsonUtils.toJsonString(Map.of(
                "nodeCode", nodeA,
                "events", List.of(
                        Map.of(
                                "eventId", eid,
                                "alertUuid", eid,
                                "channelCode", "cam-p0-01",
                                "deptId", 103,
                                "placeType", "production",
                                "taskType", "detect",
                                "occurredAt", Instant.now().toString(),
                                "modelName", "yolo26n.int8.onnx",
                                "detections", List.of(Map.of("class_name", "no_helmet", "confidence", 0.92, "bbox", List.of(10, 10, 90, 90)))
                        ),
                        Map.of("bad", "missing detections and eventId")
                )
        ));
        String bTs = String.valueOf(Instant.now().getEpochSecond());
        String bNonce = "batch-" + UUID.randomUUID().toString().substring(0, 8);
        String bSig = sign(nodeA, credIdA, secretA, bTs, bNonce, "POST", "/ehs/edge/alerts/batch", batchBody);
        MvcResult bRes1 = mockMvc.perform(post("/ehs/edge/alerts/batch")
                        .header(EdgeSecurityService.HDR_NODE, nodeA)
                        .header(EdgeSecurityService.HDR_CRED_ID, credIdA)
                        .header(EdgeSecurityService.HDR_TS, bTs)
                        .header(EdgeSecurityService.HDR_NONCE, bNonce)
                        .header(EdgeSecurityService.HDR_SIG, bSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(batchBody))
                .andExpect(status().isOk())
                .andReturn();
        JsonMap bd1 = JsonUtils.parseObject(bRes1.getResponse().getContentAsString()).getJsonMap("data");
        assertEquals(1, bd1.getIntValue("acceptedCount"));
        assertEquals(1, bd1.getJsonList("rejectedEvents").size());
        assertEquals(1, bd1.getJsonList("createdOrderIds").size());

        // Verify DLQ table recorded the malformed event
        Integer dlqCnt = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ehs_edge_ingest_dlq WHERE node_code = ? AND error_code = 'INVALID_PAYLOAD'",
                Integer.class, nodeA);
        assertTrue(dlqCnt != null && dlqCnt >= 1);

        // Replay valid event with new nonce -> idempotent ACK, 0 duplicate orders
        String bNonce2 = "batch2-" + UUID.randomUUID().toString().substring(0, 8);
        String bSig2 = sign(nodeA, credIdA, secretA, bTs, bNonce2, "POST", "/ehs/edge/alerts/batch", batchBody);
        mockMvc.perform(post("/ehs/edge/alerts/batch")
                        .header(EdgeSecurityService.HDR_NODE, nodeA)
                        .header(EdgeSecurityService.HDR_CRED_ID, credIdA)
                        .header(EdgeSecurityService.HDR_TS, bTs)
                        .header(EdgeSecurityService.HDR_NONCE, bNonce2)
                        .header(EdgeSecurityService.HDR_SIG, bSig2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(batchBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.acceptedCount").value(1))
                .andExpect(jsonPath("$.data.createdOrderIds.length()").value(0));

        // 5. Credential rotation invalidates old credential & device disable blocks node (403)
        MvcResult rotRes = mockMvc.perform(post("/ehs/edge/nodes/" + nodeA + "/rotate-credential")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonMap newCred = JsonUtils.parseObject(rotRes.getResponse().getContentAsString()).getJsonMap("data");

        String rNonce1 = "oldcred-" + UUID.randomUUID().toString().substring(0, 8);
        String rSigOld = sign(nodeA, credIdA, secretA, bTs, rNonce1, "GET", "/ehs/edge/config/" + nodeA, "");
        mockMvc.perform(get("/ehs/edge/config/" + nodeA)
                        .header(EdgeSecurityService.HDR_NODE, nodeA)
                        .header(EdgeSecurityService.HDR_CRED_ID, credIdA)
                        .header(EdgeSecurityService.HDR_TS, bTs)
                        .header(EdgeSecurityService.HDR_NONCE, rNonce1)
                        .header(EdgeSecurityService.HDR_SIG, rSigOld))
                .andExpect(status().isUnauthorized());

        String rNonce2 = "newcred-" + UUID.randomUUID().toString().substring(0, 8);
        String rSigNew = sign(nodeA, newCred.getString("credentialId"), newCred.getString("deviceSecret"),
                bTs, rNonce2, "GET", "/ehs/edge/config/" + nodeA, "");
        mockMvc.perform(get("/ehs/edge/config/" + nodeA)
                        .header(EdgeSecurityService.HDR_NODE, nodeA)
                        .header(EdgeSecurityService.HDR_CRED_ID, newCred.getString("credentialId"))
                        .header(EdgeSecurityService.HDR_TS, bTs)
                        .header(EdgeSecurityService.HDR_NONCE, rNonce2)
                        .header(EdgeSecurityService.HDR_SIG, rSigNew))
                .andExpect(status().isOk());

        mockMvc.perform(put("/ehs/edge/nodes/" + nodeA + "/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JsonUtils.toJsonString(Map.of("authStatus", "DISABLED"))))
                .andExpect(status().isOk());

        String rNonce3 = "discred-" + UUID.randomUUID().toString().substring(0, 8);
        String rSigDis = sign(nodeA, newCred.getString("credentialId"), newCred.getString("deviceSecret"),
                bTs, rNonce3, "GET", "/ehs/edge/config/" + nodeA, "");
        mockMvc.perform(get("/ehs/edge/config/" + nodeA)
                        .header(EdgeSecurityService.HDR_NODE, nodeA)
                        .header(EdgeSecurityService.HDR_CRED_ID, newCred.getString("credentialId"))
                        .header(EdgeSecurityService.HDR_TS, bTs)
                        .header(EdgeSecurityService.HDR_NONCE, rNonce3)
                        .header(EdgeSecurityService.HDR_SIG, rSigDis))
                .andExpect(status().isForbidden());
    }

    private static String sign(
            String nodeCode, String credId, String secret, String ts, String nonce, String method, String uri, String body)
    {
        String bodySha = EdgeSecurityService.sha256Hex(body.getBytes(StandardCharsets.UTF_8));
        String canonical = EdgeSecurityService.buildCanonicalString(nodeCode, credId, ts, nonce, method, uri, bodySha);
        return EdgeSecurityService.hmacSha256Hex(secret, canonical);
    }
}
