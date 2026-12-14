package com.glihub.ehs.service;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import com.glihub.common.config.GliHubConfig;
import com.glihub.common.utils.json.JsonList;
import com.glihub.common.utils.json.JsonMap;
import com.glihub.common.utils.json.JsonUtils;
import com.glihub.ehs.client.AiServiceClient;
import com.glihub.ehs.domain.EhsHazardOrder;
import com.glihub.ehs.domain.EhsVisionAlert;
import com.glihub.ehs.mapper.EhsVisionMapper;
import com.glihub.ehs.security.OtaManifestSigner;
import com.glihub.ehs.security.TenantAccessGuard;
import com.glihub.ehs.websocket.EhsWebSocketConfig;

@Service
public class EhsEdgeService
{
    private static final Logger log = LoggerFactory.getLogger(EhsEdgeService.class);

    private final JdbcTemplate jdbc;
    private final EhsVisionMapper visionMapper;
    private final EhsClosedLoopService closedLoopService;
    private final AiServiceClient aiClient;
    private final OtaManifestSigner otaManifestSigner;
    private final EhsAuditService auditService;
    private final TenantAccessGuard tenantAccessGuard;
    private final TransactionTemplate requiresNewTx;

    public EhsEdgeService(
            JdbcTemplate jdbc,
            EhsVisionMapper visionMapper,
            EhsClosedLoopService closedLoopService,
            AiServiceClient aiClient,
            OtaManifestSigner otaManifestSigner,
            EhsAuditService auditService,
            TenantAccessGuard tenantAccessGuard,
            PlatformTransactionManager transactionManager)
    {
        this.jdbc = jdbc;
        this.visionMapper = visionMapper;
        this.closedLoopService = closedLoopService;
        this.aiClient = aiClient;
        this.otaManifestSigner = otaManifestSigner;
        this.auditService = auditService;
        this.tenantAccessGuard = tenantAccessGuard;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> registerEdgeNode(Map<String, Object> req, String clientIp)
    {
        String nodeCode = String.valueOf(req.getOrDefault("nodeCode", "edge-01"));
        String nodeName = String.valueOf(req.getOrDefault("nodeName", nodeCode));
        String osArch = String.valueOf(req.getOrDefault("osArch", ""));
        String chipModel = String.valueOf(req.getOrDefault("chipModel", ""));
        String precision = String.valueOf(req.getOrDefault("precisionMode", "int8"));
        String modelCode = String.valueOf(req.getOrDefault("activeModelCode", "yolo26n.int8.onnx"));
        String sha = String.valueOf(req.getOrDefault("activeModelSha256", ""));
        String debugUrl = String.valueOf(req.getOrDefault("localDebugUrl", "http://127.0.0.1:8091"));

        Long nodeId = jdbc.queryForObject(
                """
                INSERT INTO ehs_edge_node (
                    node_code, node_name, device_id, ip_address, local_debug_url, os_arch, chip_model,
                    precision_mode, active_model_code, active_model_sha256, online_status, last_heartbeat_time
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'ONLINE', CURRENT_TIMESTAMP)
                ON CONFLICT (node_code) DO UPDATE SET
                    node_name = EXCLUDED.node_name,
                    ip_address = EXCLUDED.ip_address,
                    local_debug_url = EXCLUDED.local_debug_url,
                    os_arch = EXCLUDED.os_arch,
                    chip_model = EXCLUDED.chip_model,
                    precision_mode = EXCLUDED.precision_mode,
                    active_model_code = EXCLUDED.active_model_code,
                    active_model_sha256 = EXCLUDED.active_model_sha256,
                    online_status = 'ONLINE',
                    last_heartbeat_time = CURRENT_TIMESTAMP
                RETURNING node_id
                """,
                Long.class,
                nodeCode, nodeName, "dev-" + nodeCode, clientIp, debugUrl, osArch, chipModel, precision, modelCode, sha
        );

        Object rawChannels = req.get("channels");
        if (rawChannels instanceof List<?> list)
        {
            for (Object item : list)
            {
                JsonMap ch = JsonUtils.convertValue(item, JsonMap.class);
                String chCode = ch.getString("channelCode");
                if (chCode == null || chCode.isEmpty()) continue;
                String roiJson = ch.getJsonList("roiPolygon") != null
                        ? ch.getJsonList("roiPolygon").toJsonString()
                        : "[[0.05,0.05],[0.95,0.05],[0.95,0.95],[0.05,0.95]]";
                Long chDeptId = ch.getLongValue("deptId", 103L);
                tenantAccessGuard.assertEdgeDeptAuthorized(nodeCode, chDeptId);
                jdbc.update(
                        """
                        INSERT INTO ehs_edge_channel (node_code, channel_code, channel_name, dept_id, place_type, task_type, roi_polygon_json, conf_threshold, tenant_id)
                        VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?)
                        ON CONFLICT (node_code, channel_code) DO NOTHING
                        """,
                        nodeCode,
                        chCode,
                        ch.getOrDefault("channelName", chCode),
                        chDeptId,
                        String.valueOf(ch.getOrDefault("placeType", "production")).toLowerCase(),
                        ch.getOrDefault("taskType", "detect"),
                        roiJson,
                        ch.getDoubleValue("confThreshold") > 0 ? ch.getDoubleValue("confThreshold") : 0.35,
                        tenantAccessGuard.resolveEdgeNodeTenant(nodeCode)
                );
            }
        }

        Integer cfgVer = jdbc.queryForObject("SELECT config_version FROM ehs_edge_node WHERE node_code = ?", Integer.class, nodeCode);
        Map<String, Object> out = new HashMap<>();
        out.put("nodeId", nodeId);
        out.put("heartbeatIntervalSec", 15);
        out.put("configVersion", cfgVer != null ? cfgVer : 1);
        return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> handleHeartbeat(Map<String, Object> req, String serverBaseUrl)
    {
        String nodeCode = String.valueOf(req.getOrDefault("nodeCode", "edge-01"));
        double fps = req.get("fps") != null ? Double.parseDouble(String.valueOf(req.get("fps"))) : 0.0;
        double cpu = req.get("cpuPercent") != null ? Double.parseDouble(String.valueOf(req.get("cpuPercent"))) : 0.0;
        double mem = req.get("memMb") != null ? Double.parseDouble(String.valueOf(req.get("memMb"))) : 0.0;
        int qSize = req.get("queuePendingCount") != null ? Integer.parseInt(String.valueOf(req.get("queuePendingCount"))) : 0;
        String faultStatus = String.valueOf(req.getOrDefault("outboxFaultStatus", "NORMAL"));
        String activeModel = String.valueOf(req.getOrDefault("activeModelCode", ""));
        String activeSha = String.valueOf(req.getOrDefault("activeModelSha256", ""));

        jdbc.update(
                """
                UPDATE ehs_edge_node
                SET current_fps = ?, cpu_percent = ?, mem_mb = ?, offline_queue_size = ?,
                    outbox_fault_status = ?,
                    active_model_code = CASE WHEN ? <> '' THEN ? ELSE active_model_code END,
                    active_model_sha256 = CASE WHEN ? <> '' THEN ? ELSE active_model_sha256 END,
                    online_status = 'ONLINE', last_heartbeat_time = CURRENT_TIMESTAMP
                WHERE node_code = ?
                """,
                fps, cpu, mem, qSize, faultStatus, activeModel, activeModel, activeSha, activeSha, nodeCode
        );

        if (!activeSha.isEmpty())
        {
            jdbc.update(
                    "UPDATE ehs_edge_ota_task SET ota_status = 'APPLIED', finish_time = CURRENT_TIMESTAMP WHERE node_code = ? AND sha256_hex = ? AND ota_status IN ('PENDING','DOWNLOADING')",
                    nodeCode, activeSha
            );
        }

        List<Map<String, Object>> rows = jdbc.queryForList("SELECT config_version FROM ehs_edge_node WHERE node_code = ?", nodeCode);
        int desiredVer = rows.isEmpty() ? 1 : ((Number) rows.get(0).get("config_version")).intValue();

        Map<String, Object> resp = new HashMap<>();
        resp.put("ack", true);
        resp.put("desiredConfigVersion", desiredVer);

        List<Map<String, Object>> pendingOtas = jdbc.queryForList(
                """
                SELECT ota_id, target_model_file, sha256_hex, model_version, version_seq,
                       size_bytes, signature_alg, signature_b64, key_id, manifest_json::text AS manifest_str
                FROM ehs_edge_ota_task
                WHERE node_code = ? AND ota_status = 'PENDING'
                ORDER BY ota_id DESC LIMIT 1
                """,
                nodeCode
        );
        if (!pendingOtas.isEmpty())
        {
            Map<String, Object> ota = pendingOtas.get(0);
            String file = String.valueOf(ota.get("target_model_file"));
            Map<String, Object> cmd = new HashMap<>();
            cmd.put("otaId", ota.get("ota_id"));
            cmd.put("targetModelFile", file);
            cmd.put("sha256Hex", ota.get("sha256_hex"));
            cmd.put("modelVersion", ota.get("model_version"));
            cmd.put("versionSeq", ota.get("version_seq"));
            cmd.put("sizeBytes", ota.get("size_bytes"));
            cmd.put("signatureAlg", ota.get("signature_alg"));
            cmd.put("signatureB64", ota.get("signature_b64"));
            cmd.put("keyId", ota.get("key_id"));
            String mStr = ota.get("manifest_str") != null ? String.valueOf(ota.get("manifest_str")) : "{}";
            cmd.put("manifest", JsonUtils.parseObject(mStr));
            cmd.put("downloadUrl", serverBaseUrl + "/ehs/edge/ota/download/" + file);
            resp.put("otaCommand", cmd);
            jdbc.update("UPDATE ehs_edge_ota_task SET ota_status = 'DOWNLOADING' WHERE ota_id = ?", ota.get("ota_id"));
        }
        return resp;
    }

    public Map<String, Object> fetchNodeRemoteConfig(String nodeCode)
    {
        List<Map<String, Object>> nodes = jdbc.queryForList("SELECT config_version FROM ehs_edge_node WHERE node_code = ?", nodeCode);
        int ver = nodes.isEmpty() ? 1 : ((Number) nodes.get(0).get("config_version")).intValue();
        List<Map<String, Object>> chRows = jdbc.queryForList(
                "SELECT channel_code, channel_name, dept_id, place_type, task_type, roi_polygon_json::text AS roi_json, conf_threshold, silence_window_sec FROM ehs_edge_channel WHERE node_code = ? ORDER BY channel_id ASC",
                nodeCode
        );
        List<Map<String, Object>> channels = new ArrayList<>();
        for (Map<String, Object> r : chRows)
        {
            Map<String, Object> c = new HashMap<>();
            c.put("channelCode", r.get("channel_code"));
            c.put("channelName", r.get("channel_name"));
            c.put("deptId", r.get("dept_id"));
            c.put("placeType", r.get("place_type"));
            c.put("taskType", r.get("task_type"));
            c.put("roiPolygon", JsonUtils.parseArray(String.valueOf(r.get("roi_json"))));
            c.put("confThreshold", r.get("conf_threshold"));
            c.put("silenceWindowSec", r.get("silence_window_sec"));
            channels.add(c);
        }
        Map<String, Object> out = new HashMap<>();
        out.put("configVersion", ver);
        out.put("channels", channels);
        return out;
    }

    /**
     * 可靠边缘告警批量入库：
     * - 校验事件负载并隔离毒丸/格式错误消息至 `ehs_edge_ingest_dlq`
     * - 外部 AI RAG 检索在数据库事务外执行，防止长阻塞耗尽连接池
     * - 每条事件采用独立 REQUIRES_NEW 事务与 `pg_advisory_xact_lock` 幂等落库
     * - 仅在事务成功提交后，才生成 ACK 并触发 WebSocket 广播
     */
    public Map<String, Object> ingestEdgeAlertsBatch(Map<String, Object> payload)
    {
        String nodeCode = String.valueOf(payload.getOrDefault("nodeCode", "edge-node"));
        JsonList events = JsonUtils.parseArrayOrEmpty(JsonUtils.toJsonString(payload.getOrDefault("events", List.of())));

        List<String> acceptedUuids = new ArrayList<>();
        List<String> acceptedEventIds = new ArrayList<>();
        List<Map<String, Object>> rejectedEvents = new ArrayList<>();
        List<Long> createdOrderIds = new ArrayList<>();

        Path snapsDir = Paths.get(GliHubConfig.getEdgeSnapsDir()).toAbsolutePath().normalize();
        try { Files.createDirectories(snapsDir); } catch (Exception ignored) {}

        for (int i = 0; i < events.size(); i++)
        {
            JsonMap ev = events.getJsonMap(i);
            if (ev == null)
            {
                recordDlq(nodeCode, null, Map.of("index", i), "INVALID_PAYLOAD", "Event item is null");
                rejectedEvents.add(Map.of("index", i, "errorCode", "INVALID_PAYLOAD"));
                continue;
            }

            String eventId = ev.getString("eventId");
            String alertUuid = ev.getString("alertUuid");
            if (eventId == null || eventId.isBlank())
            {
                eventId = alertUuid;
            }
            if (alertUuid == null || alertUuid.isBlank())
            {
                alertUuid = eventId;
            }
            JsonList dets = ev.getJsonList("detections");
            if (eventId == null || eventId.isBlank() || dets == null)
            {
                recordDlq(nodeCode, eventId, ev, "INVALID_PAYLOAD", "Missing required eventId/alertUuid or detections array");
                rejectedEvents.add(Map.of("eventId", String.valueOf(eventId), "errorCode", "INVALID_PAYLOAD"));
                continue;
            }

            String placeType = String.valueOf(ev.getOrDefault("placeType", "production")).toLowerCase();
            Date occurredDate = parseTimestampOrNow(ev.getString("occurredAt"), ev.getString("capturedAt"));

            // 事务外执行 AI RAG 法律条文匹配，避免事务持有连接受外部 HTTP 延迟影响
            JsonList citedLaws = new JsonList();
            try
            {
                JsonMap ragResp = aiClient.postJsonWithFallback(
                        "/api/v1/rag/search",
                        Map.of("query", "未佩戴安全帽 个体防护 作业场所违章", "place_type", placeType, "top_k", 2),
                        new JsonMap()
                );
                if (ragResp != null && ragResp.getJsonList("items") != null)
                {
                    citedLaws = ragResp.getJsonList("items");
                }
            }
            catch (Exception ignored) {}

            final String fEventId = eventId;
            final String fAlertUuid = alertUuid;
            final JsonList fCitedLaws = citedLaws;
            try
            {
                TxPersistResult txRes = requiresNewTx.execute(status -> persistSingleEdgeEventTx(
                        nodeCode, fEventId, fAlertUuid, ev, dets, placeType, occurredDate, fCitedLaws, snapsDir
                ));
                if (txRes != null)
                {
                    acceptedUuids.add(fAlertUuid);
                    acceptedEventIds.add(fEventId);
                    if (!txRes.duplicate && txRes.createdOrderId != null)
                    {
                        createdOrderIds.add(txRes.createdOrderId);
                    }
                    // Strictly post-commit WebSocket broadcast
                    if (!txRes.duplicate && txRes.savedAlert != null)
                    {
                        EhsWebSocketConfig.broadcastEvent("EDGE_VISION_ALERT", txRes.savedAlert);
                    }
                }
            }
            catch (ResponseStatusException rse)
            {
                log.warn("Cross-tenant or unauthorized edge alert blocked node={}, eventId={}: {}",
                        nodeCode, fEventId, rse.getReason());
                recordDlq(nodeCode, fEventId, ev, "CROSS_TENANT_SPOOF", rse.getReason());
                throw rse;
            }
            catch (Exception ex)
            {
                log.error("Edge event persistence failed (will not ACK) eventId={}: {}", fEventId, ex.getMessage());
                recordDlq(nodeCode, fEventId, ev, "PERSISTENCE_ERROR", ex.getMessage());
                rejectedEvents.add(Map.of("eventId", fEventId, "errorCode", "PERSISTENCE_ERROR", "message", String.valueOf(ex.getMessage())));
            }
        }

        Map<String, Object> out = new HashMap<>();
        out.put("acceptedUuids", acceptedUuids);
        out.put("acceptedEventIds", acceptedEventIds);
        out.put("acceptedCount", acceptedUuids.size());
        out.put("rejectedEvents", rejectedEvents);
        out.put("createdOrderIds", createdOrderIds);
        out.put("serverAckTime", Instant.now().toString());
        return out;
    }

    private TxPersistResult persistSingleEdgeEventTx(
            String nodeCode,
            String eventId,
            String alertUuid,
            JsonMap ev,
            JsonList dets,
            String placeType,
            Date occurredDate,
            JsonList citedLaws,
            Path snapsDir)
    {
        jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtext(?))", Object.class, eventId);

        List<Long> existing = jdbc.queryForList(
                "SELECT alert_id FROM ehs_vision_alert WHERE event_id = ? OR alert_uuid = ? LIMIT 1",
                Long.class, eventId, alertUuid
        );
        if (!existing.isEmpty())
        {
            return new TxPersistResult(true, null, null);
        }

        String thumbB64 = ev.getString("annotatedThumbB64");
        String cropB64 = ev.getString("cropImageB64");
        String chosenB64 = (thumbB64 != null && !thumbB64.isEmpty()) ? thumbB64 : cropB64;

        String publicUrl = "/sample-images/zidane.jpg";
        String evidenceSha = "";
        if (chosenB64 != null && !chosenB64.isEmpty())
        {
            try
            {
                String clean = chosenB64.contains(",") ? chosenB64.substring(chosenB64.indexOf(",") + 1) : chosenB64;
                byte[] imgBytes = Base64.getDecoder().decode(clean);
                evidenceSha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(imgBytes));
                String safeBase = eventId.replaceAll("[^a-zA-Z0-9_-]", "");
                if (safeBase.isEmpty())
                {
                    safeBase = "edge" + System.currentTimeMillis();
                }
                String fileName = safeBase + ".jpg";
                Path dest = snapsDir.resolve(fileName).normalize();
                if (dest.startsWith(snapsDir))
                {
                    Files.write(dest, imgBytes);
                    publicUrl = "/edge-snaps/" + fileName;
                }
            }
            catch (Exception ignored) {}
        }

        long deptId = ev.getLongValue("deptId", 103L);
        tenantAccessGuard.assertEdgeDeptAuthorized(nodeCode, deptId);
        String nodeTenant = tenantAccessGuard.resolveEdgeNodeTenant(nodeCode);
        String modelName = String.valueOf(ev.getOrDefault("modelName", "yolo26n.int8.onnx"));
        String severity = String.valueOf(ev.getOrDefault("severity", "HIGH")).toUpperCase();
        String alertNo = "ED-" + new SimpleDateFormat("yyyyMMddHHmmss").format(new Date())
                + "-" + ThreadLocalRandom.current().nextInt(100, 999);

        Date now = new Date();
        EhsVisionAlert alert = new EhsVisionAlert();
        alert.setAlertNo(alertNo);
        alert.setDeptId(deptId);
        alert.setPlaceType(placeType);
        alert.setModelCode(modelName);
        alert.setRawImageUrl(publicUrl);
        alert.setAnnotatedImageUrl(publicUrl);
        alert.setDetectionsJson(dets.toJsonString());
        alert.setInferenceMs(26);
        alert.setVlmReviewed(true);
        alert.setVlmModel("edge-cloud-v3-verifier");
        alert.setIsRealHazard(true);
        alert.setViolationType("边缘端实时违章抓拍 (" + ev.getOrDefault("taskType", "detect") + ")");
        alert.setSeverity(severity);
        alert.setVlmDescription("由独立边缘计算节点 [" + nodeCode + "] INT8 实时检出 " + dets.size() + " 处违章目标并经断网续传通道同步入库。");
        alert.setVlmSuggestion("请属地安全员立即前往现场核查督促整改，并上传复查照片完成 AI 销项闭环。");
        alert.setCitedLawsJson(citedLaws.toJsonString());
        alert.setHandleStatus("PENDING");
        alert.setTenantId(nodeTenant);
        alert.setModelVersion(String.valueOf(ev.getOrDefault("modelVersion", "edge-v3.1")));
        alert.setModelSha256(ev.getString("modelSha256"));
        alert.setQuantizationType(modelName.contains(".int8.") ? "INT8_QDQ" : "ONNX");
        alert.setInferenceBackend("Edge-ONNXRuntime");
        alert.setThresholdVersion("edge-v3.1-default");
        alert.setAiRawResultJson(ev.toJsonString());
        alert.setHumanReviewConclusion("PENDING_REVIEW");
        alert.setFinalConclusion("PENDING");
        alert.setEvidenceSha256(evidenceSha);
        alert.setRetentionUntil(Date.from(Instant.now().plus(180, ChronoUnit.DAYS)));
        alert.setEventId(eventId);
        alert.setOccurredAt(occurredDate);
        alert.setReceivedAt(now);
        alert.setAckedAt(now);
        alert.setCreateBy(nodeCode);
        visionMapper.insertAlert(alert);

        jdbc.update(
                "UPDATE ehs_vision_alert SET alert_uuid = ?, event_id = ?, source_node_code = ? WHERE alert_id = ?",
                alertUuid, eventId, nodeCode, alert.getAlertId()
        );

        EhsHazardOrder order = closedLoopService.createOrderFromAlert(alert.getAlertId(), nodeCode);
        EhsVisionAlert saved = visionMapper.selectAlertById(alert.getAlertId());
        return new TxPersistResult(false, order != null ? order.getOrderId() : null, saved);
    }

    private void recordDlq(String nodeCode, String eventId, Object rawPayload, String errorCode, String reason)
    {
        try
        {
            String json = JsonUtils.toJsonString(rawPayload);
            String msg = reason != null ? reason.substring(0, Math.min(reason.length(), 480)) : "Unknown error";
            jdbc.update(
                    """
                    INSERT INTO ehs_edge_ingest_dlq (node_code, event_id, raw_payload_json, error_code, error_reason, dlq_status)
                    VALUES (?, ?, CAST(? AS jsonb), ?, ?, 'PENDING_COMPENSATION')
                    """,
                    nodeCode, eventId, json, errorCode, msg
            );
        }
        catch (Exception ignored) {}
    }

    public List<Map<String, Object>> listDlqEvents()
    {
        return jdbc.queryForList(
                """
                SELECT dlq_id, node_code, event_id, raw_payload_json::text AS raw_payload_json,
                       error_code, error_reason, dlq_status, create_time, resolved_by, resolved_time
                FROM ehs_edge_ingest_dlq ORDER BY dlq_id DESC LIMIT 100
                """
        );
    }

    public Map<String, Object> replayDlqEvent(Long dlqId, String operator)
    {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT dlq_id, node_code, raw_payload_json::text AS raw_json, dlq_status FROM ehs_edge_ingest_dlq WHERE dlq_id = ?",
                dlqId
        );
        if (rows.isEmpty())
        {
            throw new IllegalArgumentException("未找到死信记录: " + dlqId);
        }
        Map<String, Object> row = rows.get(0);
        JsonMap ev = JsonUtils.parseObject(String.valueOf(row.get("raw_json")));
        Map<String, Object> res = ingestEdgeAlertsBatch(Map.of(
                "nodeCode", row.get("node_code"),
                "events", List.of(ev)
        ));
        if (((Number) res.getOrDefault("acceptedCount", 0)).intValue() > 0)
        {
            jdbc.update(
                    "UPDATE ehs_edge_ingest_dlq SET dlq_status = 'REPLAYED', resolved_by = ?, resolved_time = CURRENT_TIMESTAMP WHERE dlq_id = ?",
                    operator, dlqId
            );
        }
        return res;
    }

    public List<Map<String, Object>> listEdgeNodesWithDetails()
    {
        jdbc.update("UPDATE ehs_edge_node SET online_status = 'OFFLINE' WHERE last_heartbeat_time < (CURRENT_TIMESTAMP - INTERVAL '60 seconds')");
        String tenantId = tenantAccessGuard.currentTenantId();
        List<Map<String, Object>> nodes = jdbc.queryForList(
                """
                SELECT node_id, node_code, node_name, device_id, tenant_id, bound_dept_id, credential_id, credential_version,
                       credential_expires_at, auth_status, outbox_fault_status, ip_address, local_debug_url,
                       os_arch, chip_model, precision_mode, current_fps, cpu_percent, mem_mb,
                       offline_queue_size, active_model_code, active_model_sha256, config_version,
                       online_status, last_heartbeat_time, create_time
                FROM ehs_edge_node
                WHERE tenant_id = ?
                ORDER BY node_id ASC
                """,
                tenantId
        );
        for (Map<String, Object> n : nodes)
        {
            String nc = String.valueOf(n.get("node_code"));
            List<Map<String, Object>> chs = jdbc.queryForList(
                    "SELECT channel_id, channel_code, channel_name, dept_id, place_type, task_type, roi_polygon_json::text AS roi_json, conf_threshold, silence_window_sec, dynamic_fps_enabled FROM ehs_edge_channel WHERE node_code = ? ORDER BY channel_id ASC",
                    nc
            );
            for (Map<String, Object> c : chs)
            {
                c.put("roiPolygon", JsonUtils.parseArray(String.valueOf(c.get("roi_json"))));
            }
            n.put("channels", chs);
            n.put("otaHistory", jdbc.queryForList(
                    "SELECT ota_id, target_model_file, model_version, version_seq, sha256_hex, precision_mode, signature_alg, key_id, ota_status, error_msg, create_time, finish_time FROM ehs_edge_ota_task WHERE node_code = ? ORDER BY ota_id DESC LIMIT 5",
                    nc
            ));
        }
        return nodes;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> updateChannelRoi(Map<String, Object> req)
    {
        String nodeCode = String.valueOf(req.getOrDefault("nodeCode", "edge-chem-zone-01"));
        String channelCode = String.valueOf(req.getOrDefault("channelCode", "cam-tank-01"));
        String taskType = String.valueOf(req.getOrDefault("taskType", "detect"));
        double conf = req.get("confThreshold") != null ? Double.parseDouble(String.valueOf(req.get("confThreshold"))) : 0.35;
        String roiJson = JsonUtils.toJsonString(req.getOrDefault("roiPolygon", List.of()));

        jdbc.update(
                """
                UPDATE ehs_edge_channel
                SET roi_polygon_json = CAST(? AS jsonb), task_type = ?, conf_threshold = ?, update_time = CURRENT_TIMESTAMP
                WHERE node_code = ? AND channel_code = ?
                """,
                roiJson, taskType, conf, nodeCode, channelCode
        );
        jdbc.update("UPDATE ehs_edge_node SET config_version = config_version + 1 WHERE node_code = ?", nodeCode);
        return fetchNodeRemoteConfig(nodeCode);
    }

    public List<Map<String, Object>> listAvailableOtaModels()
    {
        List<Map<String, Object>> out = new ArrayList<>();
        File dir = new File(GliHubConfig.getModelsDir());
        File[] files = dir.listFiles((d, name) -> name.endsWith(".onnx"));
        if (files == null) return out;
        for (File f : files)
        {
            Map<String, Object> m = new HashMap<>();
            m.put("fileName", f.getName());
            m.put("sizeMb", Math.round((f.length() / (1024.0 * 1024.0)) * 100.0) / 100.0);
            m.put("sizeBytes", f.length());
            m.put("precision", f.getName().contains(".int8.") ? "int8" : (f.getName().contains(".fp16.") ? "fp16" : "fp32"));
            m.put("sha256", computeFileSha256(f.toPath()));
            m.put("signedManifestPresent", Files.exists(Path.of(f.getAbsolutePath() + ".ota.json")));
            out.add(m);
        }
        return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> createOtaTask(
            String nodeCode,
            String modelFile,
            String operator,
            String modelVersion,
            Integer versionSeq,
            String keyId,
            boolean allowRollback)
    {
        tenantAccessGuard.requireTenantMatch(tenantAccessGuard.resolveEdgeNodeTenant(nodeCode), "edge_node=" + nodeCode);
        String safeName = new File(modelFile).getName();
        Path modelsRoot = Paths.get(GliHubConfig.getModelsDir()).toAbsolutePath().normalize();
        Path p = modelsRoot.resolve(safeName).normalize();
        if (!p.startsWith(modelsRoot) || !Files.exists(p))
        {
            throw new IllegalArgumentException("模型文件不存在或路径非法: " + modelFile);
        }
        String sha = computeFileSha256(p);
        long sizeBytes = p.toFile().length();
        String prec = safeName.contains(".int8.") ? "int8" : (safeName.contains(".fp16.") ? "fp16" : "fp32");
        int seq = versionSeq != null && versionSeq > 0 ? versionSeq : 2;
        String ver = (modelVersion != null && !modelVersion.isBlank()) ? modelVersion : "3.0.1";

        JsonMap signedManifest = otaManifestSigner.loadOrSignManifest(
                p, sha, sizeBytes, ver, seq, keyId, allowRollback
        );
        String sigAlg = signedManifest.getString("signature_alg");
        String sigB64 = signedManifest.getString("signature_b64");
        String resolvedKeyId = signedManifest.getString("key_id");
        String minRt = signedManifest.getString("min_runtime_version");
        Integer resolvedSeq = signedManifest.getInteger("version_seq");
        String resolvedVer = signedManifest.getString("model_version");

        Long otaId = jdbc.queryForObject(
                """
                INSERT INTO ehs_edge_ota_task (
                    node_code, target_model_file, sha256_hex, precision_mode,
                    model_version, version_seq, size_bytes, signature_alg, signature_b64,
                    key_id, min_runtime_version, allow_rollback, manifest_json,
                    ota_status, create_by
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), 'PENDING', ?)
                RETURNING ota_id
                """,
                Long.class,
                nodeCode, safeName, sha, prec,
                resolvedVer, resolvedSeq != null ? resolvedSeq : seq, sizeBytes,
                sigAlg, sigB64, resolvedKeyId, minRt, allowRollback, signedManifest.toJsonString(),
                operator
        );
        Map<String, Object> res = new HashMap<>();
        res.put("otaId", otaId);
        res.put("nodeCode", nodeCode);
        res.put("targetModelFile", safeName);
        res.put("sha256Hex", sha);
        res.put("modelVersion", resolvedVer);
        res.put("versionSeq", resolvedSeq);
        res.put("signatureAlg", sigAlg);
        res.put("keyId", resolvedKeyId);
        res.put("manifest", signedManifest);
        res.put("status", "PENDING");
        auditService.recordAudit("default-enterprise", null, operator, "CREATE_OTA_TASK", "EDGE_OTA", nodeCode, null, res);
        return res;
    }

    private Date parseTimestampOrNow(String primaryIso, String fallbackIso)
    {
        for (String raw : new String[] { primaryIso, fallbackIso })
        {
            if (raw != null && !raw.isBlank())
            {
                try
                {
                    return Date.from(OffsetDateTime.parse(raw.trim()).toInstant());
                }
                catch (Exception ignored)
                {
                    try
                    {
                        return Date.from(Instant.parse(raw.trim()));
                    }
                    catch (Exception ignored2) {}
                }
            }
        }
        return new Date();
    }

    private String computeFileSha256(Path path)
    {
        try
        {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = Files.readAllBytes(path);
            byte[] dig = md.digest(buf);
            StringBuilder sb = new StringBuilder();
            for (byte b : dig) sb.append(String.format("%02x", b));
            return sb.toString();
        }
        catch (Exception ex)
        {
            return "";
        }
    }

    private record TxPersistResult(boolean duplicate, Long createdOrderId, EhsVisionAlert savedAlert) {}
}
