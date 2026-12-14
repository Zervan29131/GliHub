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
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import com.glihub.common.utils.json.JsonList;
import com.glihub.common.utils.json.JsonMap;
import com.glihub.common.utils.json.JsonUtils;
import com.glihub.ehs.security.EdgeSecurityService;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
public class GliHubV2ClosedLoopE2ETest
{
    @Autowired
    private MockMvc mockMvc;

    @Test
    @WithMockUser(username = "admin", roles = { "admin" })
    public void testFullClosedLoopAndEdgeCloudPipeline() throws Exception
    {
        // 1. 中心 ONNX INT8 视觉检测 -> VLM 二次复核 -> RAG 法条匹配 -> 自动生成隐患工单
        String detectReq = JsonUtils.toJsonString(Map.of(
                "sampleRelPath", "zidane.jpg",
                "deptId", 103,
                "placeType", "production",
                "modelCode", "yolov5_helmet_local",
                "confThres", 0.35,
                "enableVlm", true
        ));
        MvcResult detectMvc = mockMvc.perform(post("/ehs/vision/detect/sample")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(detectReq))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();

        JsonMap data = JsonUtils.parseObject(detectMvc.getResponse().getContentAsString()).getJsonMap("data");
        assertNotNull(data);
        assertTrue(data.getJsonMap("vision").getJsonList("detections").size() > 0);
        assertTrue(data.getJsonMap("vlmReview").getBooleanValue("is_real_hazard"));
        assertFalse(data.getJsonList("citedLaws").isEmpty());

        JsonMap autoOrder = data.getJsonMap("autoCreatedOrder");
        assertNotNull(autoOrder);
        Long orderId = autoOrder.getLong("orderId");
        assertEquals("OPEN", autoOrder.getString("status"));

        // 2. 作业区动态风险联动与确定性安全评价参数辅助
        MvcResult dynMvc = mockMvc.perform(get("/ehs/evaluate/dynamic-status")
                        .param("deptId", "103")
                        .param("placeType", "production"))
                .andExpect(status().isOk())
                .andReturn();
        JsonMap dynData = JsonUtils.parseObject(dynMvc.getResponse().getContentAsString()).getJsonMap("data");
        assertTrue(dynData.getBooleanValue("reEvalTriggered"));

        String assistReq = JsonUtils.toJsonString(Map.of(
                "evalMethod", "LEC",
                "placeType", "production",
                "deptId", 103,
                "areaName", "采油作业区"
        ));
        MvcResult assistMvc = mockMvc.perform(post("/ehs/evaluate/ai-assist")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(assistReq))
                .andExpect(status().isOk())
                .andReturn();
        JsonMap assistData = JsonUtils.parseObject(assistMvc.getResponse().getContentAsString()).getJsonMap("data");
        assertTrue(assistData.getBooleanValue("requires_human_confirm"));

        // 3. 四大确定性安全评价结果 (Dow F&EI / LEC / TNT / SCL) 生成注册安全工程师报告
        String reportReq = JsonUtils.toJsonString(Map.of(
                "placeType", "production",
                "deptId", 103,
                "areaName", "采油作业区",
                "evaluator", "JDK25-E2E验收",
                "evalSummary", Map.of(
                        "dow", Map.of("unitName", "合成气装置", "f3", "3.80", "fei", "60.80", "compensatedFei", "43.78", "radius", "15.56", "area", "761.08", "level", "较轻", "compLevel", "最轻"),
                        "lec", Map.of("jobName", "动火巡检", "d", "252.00", "grade", "2级风险", "levelText", "需立即整改"),
                        "tnt", Map.of("wtnt", "881.86", "r1", "13.00", "r2", "32.58", "r3", "60.37", "r4", "29.15"),
                        "scl", Map.of("total", 4, "pass", 4, "fail", 0, "rate", 100)
                )
        ));
        MvcResult repMvc = mockMvc.perform(post("/ehs/evaluate/ai-report")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reportReq))
                .andExpect(status().isOk())
                .andReturn();
        JsonMap repData = JsonUtils.parseObject(repMvc.getResponse().getContentAsString()).getJsonMap("data");
        assertNotNull(repData.getLong("savedEvalId"));
        assertTrue(repData.getString("report_markdown").contains("881.86"));

        // 4. 重大危险源 TNT 事故后果推演与《现场应急处置行动卡》
        String simReq = JsonUtils.toJsonString(Map.of(
                "hazardId", 2,
                "accidentType", "甲醇储罐蒸气云爆炸",
                "leakMassKg", 5000,
                "windDirection", "东南风",
                "windSpeedMs", 3.5
        ));
        MvcResult simMvc = mockMvc.perform(post("/ehs/emergency/simulate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(simReq))
                .andExpect(status().isOk())
                .andReturn();
        JsonMap simData = JsonUtils.parseObject(simMvc.getResponse().getContentAsString()).getJsonMap("data");
        assertTrue(simData.getString("actionCardMarkdown").contains("应急处置行动卡"));

        // 5. 合规复查照片 AI 核验自动销项闭环
        String rectifyReq = JsonUtils.toJsonString(Map.of(
                "sampleRelPath", "archive/images/BikesHelmets0.png",
                "rectifyNote", "违章人员已规范补戴安全帽并通过复检"
        ));
        MvcResult recMvc = mockMvc.perform(post("/ehs/order/" + orderId + "/rectify-sample")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rectifyReq))
                .andExpect(status().isOk())
                .andReturn();
        JsonMap recData = JsonUtils.parseObject(recMvc.getResponse().getContentAsString()).getJsonMap("data");
        assertEquals("CLOSED", recData.getJsonMap("order").getString("status"));

        // 6. GliHub 3.0 每设备 HMAC 认证边缘计算节点注册、断网续传幂等接收与 ROI 更新验证
        MvcResult provMvc = mockMvc.perform(post("/ehs/edge/nodes/edge-chem-zone-01/provision")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JsonUtils.toJsonString(Map.of("nodeName", "一车间危化品罐区边缘盒子 #01", "ttlDays", 30))))
                .andExpect(status().isOk())
                .andReturn();
        JsonMap cred = JsonUtils.parseObject(provMvc.getResponse().getContentAsString()).getJsonMap("data");
        String credId = cred.getString("credentialId");
        String secret = cred.getString("deviceSecret");

        String ts = String.valueOf(Instant.now().getEpochSecond());
        String regPayload = JsonUtils.toJsonString(Map.of(
                "nodeCode", "edge-chem-zone-01",
                "nodeName", "一车间危化品罐区边缘盒子 #01",
                "osArch", "darwin-arm64",
                "chipModel", "Apple M1 Pro",
                "precisionMode", "int8",
                "activeModelCode", "yolo26n.int8.onnx"
        ));
        String regNonce = "e2ereg-" + UUID.randomUUID().toString().substring(0, 8);
        String regSig = EdgeSecurityService.hmacSha256Hex(
                secret,
                EdgeSecurityService.buildCanonicalString(
                        "edge-chem-zone-01", credId, ts, regNonce, "POST", "/ehs/edge/register",
                        EdgeSecurityService.sha256Hex(regPayload.getBytes(StandardCharsets.UTF_8))));
        mockMvc.perform(post("/ehs/edge/register")
                        .header(EdgeSecurityService.HDR_NODE, "edge-chem-zone-01")
                        .header(EdgeSecurityService.HDR_CRED_ID, credId)
                        .header(EdgeSecurityService.HDR_TS, ts)
                        .header(EdgeSecurityService.HDR_NONCE, regNonce)
                        .header(EdgeSecurityService.HDR_SIG, regSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(regPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        String uniqueAlertUuid = "edge-e2e-" + UUID.randomUUID().toString().substring(0, 12);
        String edgeBatchPayload = JsonUtils.toJsonString(Map.of(
                "nodeCode", "edge-chem-zone-01",
                "events", List.of(Map.of(
                        "eventId", uniqueAlertUuid,
                        "alertUuid", uniqueAlertUuid,
                        "channelCode", "cam-tank-01",
                        "deptId", 103,
                        "placeType", "production",
                        "taskType", "detect",
                        "modelName", "yolo26n.int8.onnx",
                        "detections", List.of(Map.of("class_name", "no_helmet", "confidence", 0.91, "bbox", List.of(100, 120, 240, 420)))
                ))
        ));
        String batchNonce1 = "e2eb1-" + UUID.randomUUID().toString().substring(0, 8);
        String batchSig1 = EdgeSecurityService.hmacSha256Hex(
                secret,
                EdgeSecurityService.buildCanonicalString(
                        "edge-chem-zone-01", credId, ts, batchNonce1, "POST", "/ehs/edge/alerts/batch",
                        EdgeSecurityService.sha256Hex(edgeBatchPayload.getBytes(StandardCharsets.UTF_8))));

        MvcResult batch1 = mockMvc.perform(post("/ehs/edge/alerts/batch")
                        .header(EdgeSecurityService.HDR_NODE, "edge-chem-zone-01")
                        .header(EdgeSecurityService.HDR_CRED_ID, credId)
                        .header(EdgeSecurityService.HDR_TS, ts)
                        .header(EdgeSecurityService.HDR_NONCE, batchNonce1)
                        .header(EdgeSecurityService.HDR_SIG, batchSig1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(edgeBatchPayload))
                .andExpect(status().isOk())
                .andReturn();
        JsonMap b1Data = JsonUtils.parseObject(batch1.getResponse().getContentAsString()).getJsonMap("data");
        assertEquals(1, b1Data.getJsonList("createdOrderIds").size(), "首次上报应创建 1 张工单");

        // 重放同一批 eventId/alertUuid 验证断网续传严格幂等去重
        String batchNonce2 = "e2eb2-" + UUID.randomUUID().toString().substring(0, 8);
        String batchSig2 = EdgeSecurityService.hmacSha256Hex(
                secret,
                EdgeSecurityService.buildCanonicalString(
                        "edge-chem-zone-01", credId, ts, batchNonce2, "POST", "/ehs/edge/alerts/batch",
                        EdgeSecurityService.sha256Hex(edgeBatchPayload.getBytes(StandardCharsets.UTF_8))));
        MvcResult batch2 = mockMvc.perform(post("/ehs/edge/alerts/batch")
                        .header(EdgeSecurityService.HDR_NODE, "edge-chem-zone-01")
                        .header(EdgeSecurityService.HDR_CRED_ID, credId)
                        .header(EdgeSecurityService.HDR_TS, ts)
                        .header(EdgeSecurityService.HDR_NONCE, batchNonce2)
                        .header(EdgeSecurityService.HDR_SIG, batchSig2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(edgeBatchPayload))
                .andExpect(status().isOk())
                .andReturn();
        JsonMap b2Data = JsonUtils.parseObject(batch2.getResponse().getContentAsString()).getJsonMap("data");
        assertEquals(0, b2Data.getJsonList("createdOrderIds").size(), "断网重传相同 alertUuid 必须幂等去重不重复建单");

        // 7. GliHub 3.0 七大插件中心与 OpenAPI 3.1 契约校验
        MvcResult pluginsMvc = mockMvc.perform(get("/ehs/plugins"))
                .andExpect(status().isOk())
                .andReturn();
        JsonList plugins = JsonUtils.parseObject(pluginsMvc.getResponse().getContentAsString())
                .getJsonMap("data").getJsonList("plugins");
        assertEquals(7, plugins.size(), "模型选装中心应返回完整 7 层插件状态");

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.version").value("3.0.0"));

        System.out.println("=== GLIHUB_3_0_SPRING_BOOT_4_2_JDK_25_E2E_PASSED ===");
    }
}
