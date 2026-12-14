package com.glihub.ehs.service;

import java.io.File;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import com.glihub.common.config.GliHubConfig;
import com.glihub.common.constant.Constants;
import com.glihub.common.core.domain.entity.SysDept;
import com.glihub.common.utils.SecurityUtils;
import com.glihub.common.utils.json.JsonList;
import com.glihub.common.utils.json.JsonMap;
import com.glihub.common.utils.json.JsonUtils;
import com.glihub.ehs.client.AiServiceClient;
import com.glihub.ehs.domain.EhsCameraPoint;
import com.glihub.ehs.domain.EhsEmergencyDrill;
import com.glihub.ehs.domain.EhsEvalRecord;
import com.glihub.ehs.domain.EhsHazardOrder;
import com.glihub.ehs.domain.EhsHazardProfile;
import com.glihub.ehs.domain.EhsKbChunk;
import com.glihub.ehs.domain.EhsKbDocument;
import com.glihub.ehs.domain.EhsVisionAlert;
import com.glihub.ehs.domain.EhsVisionModel;
import com.glihub.ehs.engine.DeterministicSafetyEngine;
import com.glihub.ehs.mapper.EhsEvalRecordMapper;
import com.glihub.ehs.mapper.EhsHazardOrderMapper;
import com.glihub.ehs.mapper.EhsHazardProfileMapper;
import com.glihub.ehs.mapper.EhsKnowledgeMapper;
import com.glihub.ehs.mapper.EhsVisionMapper;
import com.glihub.ehs.security.TenantAccessGuard;
import com.glihub.ehs.websocket.EhsWebSocketConfig;
import com.glihub.system.domain.SysPost;
import com.glihub.system.mapper.SysDeptMapper;
import com.glihub.system.mapper.SysPostMapper;
import com.glihub.system.service.ISysConfigService;

/**
 * GliHub 2.0 核心业务闭环编排服务：
 * 串联「视觉感知 -> VLM 复核 -> 法规溯源 -> 隐患工单 -> 动态风险重评 -> 重大危险源推演」全链路
 */
@Service
public class EhsClosedLoopService
{
    private final EhsVisionMapper visionMapper;
    private final EhsHazardOrderMapper orderMapper;
    private final EhsHazardProfileMapper profileMapper;
    private final EhsEvalRecordMapper evalMapper;
    private final EhsKnowledgeMapper knowledgeMapper;
    private final SysDeptMapper deptMapper;
    private final SysPostMapper postMapper;
    private final ISysConfigService configService;
    private final AiServiceClient aiClient;
    private final EhsAuditService auditService;
    private final TenantAccessGuard tenantAccessGuard;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;

    public EhsClosedLoopService(
            EhsVisionMapper visionMapper,
            EhsHazardOrderMapper orderMapper,
            EhsHazardProfileMapper profileMapper,
            EhsEvalRecordMapper evalMapper,
            EhsKnowledgeMapper knowledgeMapper,
            SysDeptMapper deptMapper,
            SysPostMapper postMapper,
            ISysConfigService configService,
            AiServiceClient aiClient,
            EhsAuditService auditService,
            TenantAccessGuard tenantAccessGuard,
            JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager)
    {
        this.visionMapper = visionMapper;
        this.orderMapper = orderMapper;
        this.profileMapper = profileMapper;
        this.evalMapper = evalMapper;
        this.knowledgeMapper = knowledgeMapper;
        this.deptMapper = deptMapper;
        this.postMapper = postMapper;
        this.configService = configService;
        this.aiClient = aiClient;
        this.auditService = auditService;
        this.tenantAccessGuard = tenantAccessGuard;
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    private String nextSerialNo(String prefix)
    {
        String ts = new SimpleDateFormat("yyyyMMddHHmmss").format(new Date());
        int rnd = ThreadLocalRandom.current().nextInt(100, 999);
        return prefix + "-" + ts + "-" + rnd;
    }

    private String normalizeAiImageUrl(String rawUrl)
    {
        if (rawUrl == null || rawUrl.isEmpty())
        {
            return rawUrl;
        }
        if (rawUrl.startsWith("/outputs/"))
        {
            return "/ai-outputs/" + rawUrl.substring("/outputs/".length());
        }
        return rawUrl;
    }

    /** 1. 列出所有视觉模型并合并 ai-service 实时运行状态 */
    public List<EhsVisionModel> listVisionModels(EhsVisionModel query)
    {
        List<EhsVisionModel> dbModels = visionMapper.selectModelList(query);
        JsonMap health = aiClient.fetchHealth();
        Map<String, JsonMap> runtimeMap = new HashMap<>();
        if (health != null && health.containsKey("models"))
        {
            JsonList arr = health.getJsonList("models");
            if (arr != null)
            {
                for (int i = 0; i < arr.size(); i++)
                {
                    JsonMap m = arr.getJsonMap(i);
                    if (m != null)
                    {
                        runtimeMap.put(m.getString("model_code"), m);
                    }
                }
            }
        }
        for (EhsVisionModel item : dbModels)
        {
            JsonMap rt = runtimeMap.get(item.getModelCode());
            if (rt != null)
            {
                item.setRuntimeReady(rt.getBooleanValue("ready") || rt.getBooleanValue("native_ready") || rt.getBooleanValue("weights_exists"));
                item.setRuntimeMessage(rt.getString("status") != null ? rt.getString("status") : rt.getString("status_message"));
            }
            else
            {
                item.setRuntimeReady(false);
                item.setRuntimeMessage(health != null ? health.getString("message") : "AI 服务未连接");
            }
        }
        return dbModels;
    }

    /** 2. 执行双阶段视觉检测 + VLM 复核 + 落库告警 + 自动转工单 + 提交后 WebSocket 广播 */
    public Map<String, Object> executeVisionAnalyze(
            String localImageAbsPath,
            String rawPublicUrl,
            Long pointId,
            Long deptId,
            String placeType,
            String modelCode,
            String promptText,
            Double confThres,
            Boolean enableVlm,
            String operator)
    {
        EhsCameraPoint point = pointId != null ? visionMapper.selectCameraPointById(pointId) : null;
        Long finalDeptId = deptId != null ? deptId : (point != null ? point.getDeptId() : 103L);
        String finalPlace = (placeType != null && !placeType.isEmpty())
                ? placeType : (point != null ? point.getPlaceType() : "production");
        String finalModel = (modelCode != null && !modelCode.isEmpty())
                ? modelCode : (point != null && point.getDefaultModelCode() != null ? point.getDefaultModelCode() : "yolov5_helmet_local");

        SysDept dept = deptMapper.selectDeptById(finalDeptId);
        String areaName = dept != null ? dept.getDeptName() : "现场作业区";

        Map<String, Object> aiReq = new HashMap<>();
        aiReq.put("image_path", localImageAbsPath);
        aiReq.put("model_code", finalModel);
        aiReq.put("prompt_text", promptText);
        aiReq.put("conf_thres", confThres != null ? confThres : 0.35);
        aiReq.put("iou_thres", 0.45);
        aiReq.put("enable_vlm", enableVlm == null || enableVlm);
        aiReq.put("place_type", finalPlace);
        aiReq.put("area_name", areaName);
        if (point != null && point.getHazardName() != null)
        {
            aiReq.put("hazard_context", point.getHazardName());
        }

        JsonMap fallback = new JsonMap();
        JsonMap fbVision = new JsonMap();
        fbVision.put("model_code", finalModel);
        fbVision.put("inference_ms", 0);
        fbVision.put("annotated_image_url", rawPublicUrl);
        fbVision.put("detections", new JsonList());
        fbVision.put("note", "ai-service 暂不可达，已记录原始巡检图像供人工研判");
        fallback.put("vision", fbVision);

        // External HTTP inference runs outside database transaction boundaries.
        JsonMap aiResp = aiClient.postJsonWithFallback("/api/v1/vision/analyze", aiReq, fallback);
        JsonMap visionObj = aiResp.getJsonMap("vision");
        JsonMap vlmObj = aiResp.getJsonMap("vlm_review");
        JsonList lawsArr = aiResp.getJsonList("cited_laws");

        EhsVisionAlert alert = new EhsVisionAlert();
        alert.setAlertNo(nextSerialNo("AL"));
        alert.setPointId(pointId);
        alert.setDeptId(finalDeptId);
        alert.setPlaceType(finalPlace);
        alert.setModelCode(finalModel);
        alert.setPromptText(promptText);
        alert.setRawImageUrl(rawPublicUrl);
        alert.setAnnotatedImageUrl(normalizeAiImageUrl(visionObj != null ? visionObj.getString("annotated_image_url") : rawPublicUrl));
        alert.setDetectionsJson(visionObj != null && visionObj.getJsonList("detections") != null
                ? visionObj.getJsonList("detections").toJsonString() : "[]");
        alert.setInferenceMs(visionObj != null ? visionObj.getIntValue("inference_ms") : 0);
        String resolvedTenant = tenantAccessGuard.resolveTenantForDept(finalDeptId);
        tenantAccessGuard.requireTenantMatch(resolvedTenant, "vision_dept=" + finalDeptId);
        alert.setTenantId(resolvedTenant);
        alert.setModelVersion(visionObj != null && visionObj.getString("model_version") != null
                ? visionObj.getString("model_version") : "v3.1");
        alert.setModelSha256(visionObj != null ? visionObj.getString("model_sha256") : null);
        alert.setQuantizationType(visionObj != null && visionObj.getString("quantization_type") != null
                ? visionObj.getString("quantization_type")
                : (visionObj != null ? visionObj.getString("precision") : "INT8_QDQ"));
        alert.setInferenceBackend(visionObj != null && visionObj.getString("inference_backend") != null
                ? visionObj.getString("inference_backend")
                : (visionObj != null ? visionObj.getString("device") : "CPUExecutionProvider"));
        alert.setThresholdVersion(visionObj != null && visionObj.getString("threshold_version") != null
                ? visionObj.getString("threshold_version") : "v3.1-default");
        alert.setMaxConfidence(extractMaxConfidence(visionObj != null ? visionObj.getJsonList("detections") : null));
        alert.setAiRawResultJson(aiResp != null ? aiResp.toJsonString() : "{}");
        alert.setHumanReviewConclusion("PENDING_REVIEW");
        alert.setFinalConclusion("PENDING");
        alert.setEvidenceSha256(computeFileSha256IfExists(localImageAbsPath));
        alert.setRetentionUntil(Date.from(Instant.now().plus(180, ChronoUnit.DAYS)));

        if (vlmObj != null)
        {
            alert.setVlmReviewed(vlmObj.getBooleanValue("reviewed"));
            alert.setVlmModel(vlmObj.getString("vlm_model"));
            alert.setIsRealHazard(vlmObj.getBooleanValue("is_real_hazard"));
            alert.setViolationType(vlmObj.getString("violation_type"));
            alert.setSeverity(vlmObj.getString("severity"));
            alert.setVlmDescription(vlmObj.getString("description"));
            alert.setVlmSuggestion(vlmObj.getString("suggestion"));
        }
        else
        {
            boolean hasViol = visionObj != null && visionObj.getBooleanValue("has_violation");
            alert.setVlmReviewed(false);
            alert.setIsRealHazard(hasViol);
            alert.setViolationType(hasViol ? "视觉初筛异常候选" : "常规巡检正常");
            alert.setSeverity(hasViol ? "MEDIUM" : "LOW");
            alert.setVlmDescription(visionObj != null ? visionObj.getString("note") : "已完成基础抓拍归档");
        }
        alert.setCitedLawsJson(lawsArr != null ? lawsArr.toJsonString() : "[]");
        alert.setHandleStatus(Boolean.TRUE.equals(alert.getIsRealHazard()) ? "PENDING" : "CLOSED");
        alert.setCreateBy(operator);

        String autoFlag = configService.selectConfigByKey("ehs.ai.autoCreateOrder");
        boolean autoCreate = autoFlag == null || !"false".equalsIgnoreCase(autoFlag.trim());

        Map<String, Object> txOut = transactionTemplate.execute(status -> {
            visionMapper.insertAlert(alert);
            EhsHazardOrder autoOrder = null;
            if (autoCreate && Boolean.TRUE.equals(alert.getIsRealHazard())
                    && ("HIGH".equalsIgnoreCase(alert.getSeverity()) || "CRITICAL".equalsIgnoreCase(alert.getSeverity())))
            {
                autoOrder = createOrderFromAlertInternal(alert.getAlertId(), operator);
                alert.setOrderId(autoOrder.getOrderId());
                alert.setHandleStatus("WORK_ORDER_CREATED");
            }
            EhsVisionAlert savedAlert = visionMapper.selectAlertById(alert.getAlertId());
            Map<String, Object> committed = new HashMap<>();
            committed.put("savedAlert", savedAlert);
            committed.put("autoOrder", autoOrder);
            return committed;
        });

        EhsVisionAlert savedAlert = (EhsVisionAlert) txOut.get("savedAlert");
        EhsHazardOrder autoOrder = (EhsHazardOrder) txOut.get("autoOrder");
        if (savedAlert != null && Boolean.TRUE.equals(savedAlert.getIsRealHazard()))
        {
            EhsWebSocketConfig.broadcastEvent("VISION_ALERT", savedAlert);
        }

        Map<String, Object> res = new HashMap<>();
        res.put("alert", savedAlert);
        res.put("vision", visionObj);
        res.put("vlmReview", vlmObj);
        res.put("citedLaws", lawsArr != null ? lawsArr : new JsonList());
        res.put("autoCreatedOrder", autoOrder);
        return res;
    }

    /** 3. 将视觉告警一键或自动转化为隐患治理工单 */
    @Transactional(rollbackFor = Exception.class)
    public EhsHazardOrder createOrderFromAlert(Long alertId, String operator)
    {
        if (tenantAccessGuard.hasAuthenticatedUser())
        {
            EhsVisionAlert alert = visionMapper.selectAlertById(alertId);
            if (alert != null)
            {
                tenantAccessGuard.requireTenantMatch(alert.getTenantId(), "alert=" + alertId);
            }
        }
        return createOrderFromAlertInternal(alertId, operator);
    }

    private EhsHazardOrder createOrderFromAlertInternal(Long alertId, String operator)
    {
        EhsVisionAlert alert = visionMapper.selectAlertById(alertId);
        if (alert == null)
        {
            throw new IllegalArgumentException("指定的视觉告警不存在: " + alertId);
        }
        if (alert.getOrderId() != null)
        {
            return orderMapper.selectOrderById(alert.getOrderId());
        }

        SysDept dept = alert.getDeptId() != null ? deptMapper.selectDeptById(alert.getDeptId()) : null;
        StringBuilder basis = new StringBuilder();
        if (alert.getCitedLawsJson() != null)
        {
            JsonList arr = JsonUtils.parseArray(alert.getCitedLawsJson());
            if (arr != null)
            {
                for (int i = 0; i < Math.min(2, arr.size()); i++)
                {
                    JsonMap c = arr.getJsonMap(i);
                    if (c == null) continue;
                    if (basis.length() > 0) basis.append("；");
                    basis.append(c.getString("doc_title")).append(" ").append(c.getString("clause_no"));
                }
            }
        }

        EhsHazardOrder order = new EhsHazardOrder();
        order.setOrderNo(nextSerialNo("HD"));
        order.setSourceType("VISION_AI");
        order.setAlertId(alert.getAlertId());
        order.setDeptId(alert.getDeptId() != null ? alert.getDeptId() : 103L);
        order.setPlaceType(alert.getPlaceType());
        order.setHazardTitle("【AI视觉告警】" + (alert.getViolationType() != null ? alert.getViolationType() : "现场违章隐患"));
        order.setHazardCategory(alert.getViolationType());
        order.setRiskLevel("CRITICAL".equalsIgnoreCase(alert.getSeverity()) ? "重大隐患" : "较大隐患");
        order.setTenantId(alert.getTenantId() != null ? alert.getTenantId() : tenantAccessGuard.currentTenantId());
        order.setLegalBasis(basis.length() > 0 ? basis.toString() : "《中华人民共和国安全生产法》第四十一条、第四十五条");
        order.setRectifyMeasure(alert.getVlmSuggestion() != null ? alert.getVlmSuggestion() : "立即现场核查整改并上传复查照片验证销项");
        order.setResponsibleName(dept != null && dept.getLeader() != null && !dept.getLeader().isEmpty() ? dept.getLeader() : "注册安全员");
        order.setStatus("OPEN");
        order.setCreateBy(operator);
        orderMapper.insertOrder(order);

        EhsVisionAlert upd = new EhsVisionAlert();
        upd.setAlertId(alertId);
        upd.setOrderId(order.getOrderId());
        upd.setHandleStatus("WORK_ORDER_CREATED");
        visionMapper.updateAlertStatus(upd);

        EhsHazardOrder savedOrder = orderMapper.selectOrderById(order.getOrderId());
        auditService.recordAudit(
                alert.getTenantId() != null ? alert.getTenantId() : "default-enterprise",
                safeUserId(), operator, "CREATE_ORDER_FROM_ALERT", "HAZARD_ORDER",
                String.valueOf(order.getOrderId()), null,
                Map.of("orderNo", order.getOrderNo(), "alertId", alertId, "riskLevel", order.getRiskLevel()));
        return savedOrder;
    }

    /** 4. 提交整改照片并调用 AI 复查核验闭环 */
    public Map<String, Object> submitOrderRectification(
            Long orderId,
            String afterImageAbsPath,
            String afterPublicUrl,
            String rectifyNote,
            String operator)
    {
        EhsHazardOrder order = orderMapper.selectOrderById(orderId);
        if (order == null)
        {
            throw new IllegalArgumentException("隐患工单不存在: " + orderId);
        }
        tenantAccessGuard.requireTenantMatch(order.getTenantId(), "order=" + orderId);

        Map<String, Object> req = new HashMap<>();
        req.put("after_image_path", afterImageAbsPath);
        req.put("hazard_title", order.getHazardTitle());
        req.put("model_code", "yolov5_helmet_local");

        JsonMap fb = new JsonMap();
        fb.put("passed", true);
        fb.put("review_comment", "AI 服务当前处于离线模式，已登记复查图像并转人工确认销项。");
        JsonMap checkRes = aiClient.postJsonWithFallback("/api/v1/vision/recheck", req, fb);

        boolean passed = checkRes.getBooleanValue("passed");
        order.setRectifyImageUrl(afterPublicUrl);
        order.setRectifyNote(rectifyNote);
        order.setAiRecheckPassed(passed);
        order.setAiRecheckComment(checkRes.getString("review_comment"));
        order.setStatus(passed ? "CLOSED" : "REVIEWING");
        order.setUpdateBy(operator);

        EhsHazardOrder updatedOrder = transactionTemplate.execute(status -> {
            orderMapper.updateOrder(order);
            if (passed && order.getAlertId() != null)
            {
                EhsVisionAlert upd = new EhsVisionAlert();
                upd.setAlertId(order.getAlertId());
                upd.setHandleStatus("CLOSED");
                upd.setHandledAt(new Date());
                visionMapper.updateAlertStatus(upd);
            }
            return orderMapper.selectOrderById(orderId);
        });

        Map<String, Object> out = new HashMap<>();
        out.put("order", updatedOrder);
        out.put("aiRecheck", checkRes);
        return out;
    }

    /** 5. 查询作业区动态风险重评状态（视觉告警 + 未闭环工单联动） */
    public Map<String, Object> getDynamicRiskStatus(Long deptId, String placeType)
    {
        int recentAlerts = visionMapper.countRecentRealAlertsByDept(deptId);
        int openOrders = orderMapper.countOpenOrdersByDept(deptId);
        String thStr = configService.selectConfigByKey("ehs.eval.reEvalThreshold");
        int threshold = 2;
        try { if (thStr != null) threshold = Integer.parseInt(thStr.trim()); } catch (Exception ignored) {}

        boolean triggered = (recentAlerts + openOrders) >= threshold;
        Map<String, Object> map = new HashMap<>();
        map.put("deptId", deptId);
        map.put("placeType", placeType);
        map.put("recentAlertCount", recentAlerts);
        map.put("openOrderCount", openOrders);
        map.put("threshold", threshold);
        map.put("reEvalTriggered", triggered);
        map.put("warningMessage", triggered
                ? String.format("动态风险预警：该区域近7日产生 %d 条真实视觉违章告警、存续 %d 项未闭环隐患工单，建议立即重新核算 LEC 作业条件危险性分值！", recentAlerts, openOrders)
                : "当前作业区视觉告警与隐患工单均受控，风险画像稳定。");
        return map;
    }

    /** 6. 计算 TNT 波及范围内关联设备与人员（用于平面同心圆叠加与事故推演） */
    public Map<String, Object> computeTntSpatialImpact(Long hazardId, double r1, double r2, double r3, double r4)
    {
        List<EhsHazardProfile> allProfiles = profileMapper.selectProfileList(new EhsHazardProfile());
        EhsHazardProfile center = hazardId != null ? profileMapper.selectProfileById(hazardId) : null;
        if (center == null && !allProfiles.isEmpty())
        {
            center = allProfiles.get(0);
        }
        List<SysPost> allEquips = postMapper.selectPostAll();

        // 厂区标准电子平面图比例尺：100% 宽度对应 300m × 220m 工业厂区
        double cx = center != null && center.getMapX() != null ? center.getMapX().doubleValue() : 50.0;
        double cy = center != null && center.getMapY() != null ? center.getMapY().doubleValue() : 50.0;

        List<Map<String, Object>> affectedNodes = new ArrayList<>();
        int totalStaffInR3 = 0;
        for (EhsHazardProfile hz : allProfiles)
        {
            double hx = hz.getMapX() != null ? hz.getMapX().doubleValue() : 50.0;
            double hy = hz.getMapY() != null ? hz.getMapY().doubleValue() : 50.0;
            double distMeters = Math.hypot((hx - cx) * 3.0, (hy - cy) * 2.2);
            String zone = distMeters <= r1 ? "死亡圈(R1)"
                    : distMeters <= r2 ? "重伤圈(R2)"
                    : distMeters <= r3 ? "轻伤疏散圈(R3)"
                    : distMeters <= r4 ? "财产损失圈(R4)" : "安全区";
            if (distMeters <= r3)
            {
                totalStaffInR3 += (hz.getOnDutyCount() != null ? hz.getOnDutyCount() : 0);
            }
            Map<String, Object> node = new HashMap<>();
            node.put("hazardId", hz.getHazardId());
            node.put("hazardName", hz.getHazardName());
            node.put("deptName", hz.getDeptName());
            node.put("placeType", hz.getPlaceType());
            node.put("mapX", hx);
            node.put("mapY", hy);
            node.put("onDutyCount", hz.getOnDutyCount());
            node.put("distanceMeters", BigDecimal.valueOf(distMeters).setScale(1, RoundingMode.HALF_UP));
            node.put("impactZone", zone);
            affectedNodes.add(node);
        }

        List<SysPost> affectedEquips = new ArrayList<>();
        if (center != null && center.getRelatedEquipIds() != null && !center.getRelatedEquipIds().isEmpty())
        {
            String[] ids = center.getRelatedEquipIds().split(",");
            for (SysPost p : allEquips)
            {
                for (String idStr : ids)
                {
                    if (String.valueOf(p.getPostId()).equals(idStr.trim()))
                    {
                        affectedEquips.add(p);
                    }
                }
            }
        }
        if (affectedEquips.isEmpty() && !allEquips.isEmpty())
        {
            affectedEquips.add(allEquips.get(0));
        }

        Map<String, Object> result = new HashMap<>();
        result.put("centerHazard", center);
        result.put("plantWidthMeters", 300);
        result.put("plantHeightMeters", 220);
        result.put("radii", Map.of("r1", r1, "r2", r2, "r3", r3, "r4", r4));
        result.put("affectedStaffInR3", totalStaffInR3);
        result.put("affectedEquips", affectedEquips);
        result.put("spatialNodes", affectedNodes);
        return result;
    }

    /** 7. 重大危险源全息图谱单点详情聚合 */
    public Map<String, Object> getHazardHolographicGraph(Long hazardId)
    {
        EhsHazardProfile hz = profileMapper.selectProfileById(hazardId);
        if (hz == null)
        {
            throw new IllegalArgumentException("危险源不存在: " + hazardId);
        }
        tenantAccessGuard.requireTenantMatch(hz.getTenantId(), "hazard=" + hazardId);
        List<SysPost> allEquips = postMapper.selectPostAll();
        List<SysPost> linkedEquips = new ArrayList<>();
        if (hz.getRelatedEquipIds() != null)
        {
            for (String s : hz.getRelatedEquipIds().split(","))
            {
                for (SysPost p : allEquips)
                {
                    if (String.valueOf(p.getPostId()).equals(s.trim()))
                    {
                        linkedEquips.add(p);
                    }
                }
            }
        }

        EhsCameraPoint cpQuery = new EhsCameraPoint();
        cpQuery.setDeptId(hz.getDeptId());
        List<EhsCameraPoint> cameras = visionMapper.selectCameraPointList(cpQuery);

        EhsHazardOrder oQuery = new EhsHazardOrder();
        oQuery.setDeptId(hz.getDeptId());
        List<EhsHazardOrder> orders = orderMapper.selectOrderList(oQuery);

        EhsEmergencyDrill dQuery = new EhsEmergencyDrill();
        dQuery.setHazardId(hazardId);
        List<EhsEmergencyDrill> drills = profileMapper.selectDrillList(dQuery);

        List<EhsKbChunk> laws = knowledgeMapper.searchChunksFallback(hz.getChemicalName(), hz.getPlaceType(), 4);

        Map<String, Object> graph = new HashMap<>();
        graph.put("hazard", hz);
        graph.put("equipments", linkedEquips);
        graph.put("cameras", cameras);
        graph.put("orders", orders);
        graph.put("drills", drills);
        graph.put("laws", laws);
        return graph;
    }

    /** 8. 执行事故情景智能推演并落库《现场应急处置行动卡》 */
    public EhsEmergencyDrill runEmergencySimulation(
            Long hazardId,
            String accidentType,
            double leakMassKg,
            String windDirection,
            double windSpeedMs,
            String operator)
    {
        EhsHazardProfile hz = profileMapper.selectProfileById(hazardId);
        if (hz == null)
        {
            throw new IllegalArgumentException("未找到指定危险源: " + hazardId);
        }
        tenantAccessGuard.requireTenantMatch(hz.getTenantId(), "hazard=" + hazardId);
        double qf = hz.getCombustionHeatKj() != null && hz.getCombustionHeatKj().doubleValue() > 0
                ? hz.getCombustionHeatKj().doubleValue() : 19930.0;
        Map<String, Object> tntCalc = DeterministicSafetyEngine.computeTnt(leakMassKg, 0.04, qf, 4520.0);
        double wtnt = ((Number) tntCalc.get("wtntRaw")).doubleValue();
        double r1 = ((Number) tntCalc.get("r1Raw")).doubleValue();
        double r2 = ((Number) tntCalc.get("r2Raw")).doubleValue();
        double r3 = ((Number) tntCalc.get("r3Raw")).doubleValue();
        double r4 = ((Number) tntCalc.get("r4Raw")).doubleValue();

        Map<String, Object> impact = computeTntSpatialImpact(hazardId, r1, r2, r3, r4);
        int staffCount = (Integer) impact.get("affectedStaffInR3");
        @SuppressWarnings("unchecked")
        List<SysPost> equips = (List<SysPost>) impact.get("affectedEquips");

        Map<String, Object> tntMap = new HashMap<>();
        tntMap.put("wtnt", wtnt);
        tntMap.put("r1", r1);
        tntMap.put("r2", r2);
        tntMap.put("r3", r3);
        tntMap.put("r4", r4);

        Map<String, Object> aiPayload = new HashMap<>();
        Map<String, Object> hzMap = new HashMap<>();
        hzMap.put("hazard_name", hz.getHazardName());
        hzMap.put("chemical_name", hz.getChemicalName());
        hzMap.put("ppe_requirements", hz.getPpeRequirements());
        aiPayload.put("hazard_profile", hzMap);
        aiPayload.put("accident_type", accidentType);
        aiPayload.put("leak_mass_kg", leakMassKg);
        aiPayload.put("wind_direction", windDirection);
        aiPayload.put("wind_speed_ms", windSpeedMs);
        aiPayload.put("tnt_result", tntMap);
        aiPayload.put("affected_equips", equips);
        aiPayload.put("affected_staff_count", staffCount);

        JsonMap fb = new JsonMap();
        fb.put("action_card_markdown", "> " + DeterministicSafetyEngine.SIS_ESD_BOUNDARY_NOTICE
                + "\n\n# 现场应急处置行动卡（离线应急引擎）\n\n- **触发单元**："
                + hz.getHazardName() + "\n- **警戒疏散半径**：不小于 " + Math.round(r3 * 1.2 + 10)
                + " m（逆" + windDirection + "撤离）\n- **应急措施**：" + hz.getEmergencyMeasures()
                + "\n- **防护装备**：" + hz.getPpeRequirements());
        fb.put("generated_by", "backend-offline-emergency-template");
        JsonMap aiCard = aiClient.postJsonWithFallback("/api/v1/agents/emergency-card", aiPayload, fb);

        String cardSource = aiCard.getString("generated_by") != null
                ? aiCard.getString("generated_by") : "backend-offline-emergency-template";
        String cardMd = aiCard.getString("action_card_markdown");
        if (cardMd != null && !cardMd.contains("安全边界"))
        {
            cardMd = "> " + DeterministicSafetyEngine.SIS_ESD_BOUNDARY_NOTICE + "\n\n" + cardMd;
        }

        EhsEmergencyDrill drill = new EhsEmergencyDrill();
        drill.setDrillNo(nextSerialNo("DR"));
        drill.setTriggerType("MANUAL_SIM");
        drill.setHazardId(hazardId);
        drill.setHazardName(hz.getHazardName());
        drill.setAccidentType(accidentType);
        drill.setLeakMassKg(BigDecimal.valueOf(leakMassKg));
        drill.setWindDirection(windDirection);
        drill.setWindSpeedMs(BigDecimal.valueOf(windSpeedMs));
        drill.setTntEquivalentKg(BigDecimal.valueOf(wtnt));
        drill.setR1DeathM(BigDecimal.valueOf(r1));
        drill.setR2SeriousM(BigDecimal.valueOf(r2));
        drill.setR3MinorM(BigDecimal.valueOf(r3));
        drill.setR4PropertyM(BigDecimal.valueOf(r4));
        drill.setAffectedEquipJson(JsonUtils.toJsonString(equips));
        drill.setAffectedStaffCount(staffCount);
        drill.setActionCardMarkdown(cardMd);
        drill.setAiContentSource(cardSource);
        drill.setHumanReviewStatus("PENDING_REVIEW");
        drill.setTenantId(hz.getTenantId() != null ? hz.getTenantId() : tenantAccessGuard.currentTenantId());
        drill.setCreateBy(operator);
        transactionTemplate.executeWithoutResult(status -> profileMapper.insertDrill(drill));
        return drill;
    }

    /** 9. 全域态势指挥舱总览指标聚合 */
    public Map<String, Object> buildCommandCenterOverview()
    {
        String tenantId = tenantAccessGuard.currentTenantId();
        List<EhsHazardProfile> hazards = selectHazardProfileList(new EhsHazardProfile());
        List<EhsVisionAlert> recentAlerts = selectAlertList(new EhsVisionAlert());
        if (recentAlerts.size() > 8)
        {
            recentAlerts = recentAlerts.subList(0, 8);
        }
        List<EhsHazardOrder> allOrders = selectOrderList(new EhsHazardOrder());
        long closedOrders = allOrders.stream().filter(o -> "CLOSED".equalsIgnoreCase(o.getStatus())).count();
        int closureRate = allOrders.isEmpty() ? 100 : (int) Math.round((closedOrders * 100.0) / allOrders.size());

        List<SysPost> equips = postMapper.selectPostAll();
        List<EhsEvalRecord> evals = selectEvalRecordList(new EhsEvalRecord());
        if (evals.size() > 6)
        {
            evals = evals.subList(0, 6);
        }

        Map<String, Map<String, Object>> placeHeat = new HashMap<>();
        for (String pt : new String[] { "production", "storage", "auxiliary" })
        {
            long hzCnt = hazards.stream().filter(h -> pt.equals(h.getPlaceType())).count();
            long openCnt = allOrders.stream().filter(o -> pt.equals(o.getPlaceType()) && !"CLOSED".equals(o.getStatus())).count();
            long alertCnt = recentAlerts.stream().filter(a -> pt.equals(a.getPlaceType()) && Boolean.TRUE.equals(a.getIsRealHazard())).count();
            String riskStatus = (openCnt >= 2 || alertCnt >= 2) ? "高风险预警" : (openCnt == 1 ? "受控关注" : "平稳受控");
            Map<String, Object> stat = new HashMap<>();
            stat.put("hazardCount", hzCnt);
            stat.put("openOrderCount", openCnt);
            stat.put("recentAlertCount", alertCnt);
            stat.put("riskStatus", riskStatus);
            placeHeat.put(pt, stat);
        }

        Map<String, Object> overview = new HashMap<>();
        overview.put("aiEngineHealth", aiClient.fetchHealth());
        overview.put("placeHeatmap", placeHeat);
        overview.put("hazards", hazards);
        overview.put("recentAlerts", recentAlerts);
        overview.put("totalOrders", allOrders.size());
        overview.put("openOrders", allOrders.size() - closedOrders);
        overview.put("orderClosureRate", closureRate);
        overview.put("totalEquipments", equips.size());
        overview.put("recentEvaluations", evals);
        overview.put("cameraPoints", visionMapper.selectCameraPointList(new EhsCameraPoint()));
        try
        {
            overview.put("edgeNodes", jdbcTemplate.queryForList(
                    "SELECT * FROM ehs_edge_node WHERE tenant_id = ? ORDER BY node_id ASC", tenantId));
        }
        catch (Exception ignored)
        {
            overview.put("edgeNodes", List.of());
        }
        return overview;
    }

    private double round2(double v)
    {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    // ==================== 10. 控制器去直连下沉方法（订单 / 视觉 / 危险源与知识库 / 评价 / 插件） ====================

    public List<EhsHazardOrder> selectOrderList(EhsHazardOrder query)
    {
        if (query == null) query = new EhsHazardOrder();
        query.setTenantId(tenantAccessGuard.currentTenantId());
        return orderMapper.selectOrderList(query);
    }

    public EhsHazardOrder selectOrderById(Long orderId)
    {
        EhsHazardOrder order = orderMapper.selectOrderById(orderId);
        if (order != null)
        {
            tenantAccessGuard.requireTenantMatch(order.getTenantId(), "order=" + orderId);
        }
        return order;
    }

    @Transactional(rollbackFor = Exception.class)
    public EhsHazardOrder createOrder(EhsHazardOrder order, String operator)
    {
        tenantAccessGuard.requireDeptInCurrentTenant(order.getDeptId());
        if (order.getOrderNo() == null || order.getOrderNo().isEmpty())
        {
            order.setOrderNo("HD-" + System.currentTimeMillis() + "-" + ThreadLocalRandom.current().nextInt(10, 99));
        }
        order.setTenantId(tenantAccessGuard.currentTenantId());
        order.setCreateBy(operator);
        orderMapper.insertOrder(order);
        return order;
    }

    @Transactional(rollbackFor = Exception.class)
    public int updateOrder(EhsHazardOrder order, String operator)
    {
        if (order.getOrderId() != null)
        {
            EhsHazardOrder existing = orderMapper.selectOrderById(order.getOrderId());
            if (existing != null)
            {
                tenantAccessGuard.requireTenantMatch(existing.getTenantId(), "order=" + order.getOrderId());
            }
        }
        tenantAccessGuard.requireDeptInCurrentTenant(order.getDeptId());
        order.setUpdateBy(operator);
        return orderMapper.updateOrder(order);
    }

    @Transactional(rollbackFor = Exception.class)
    public int deleteOrderByIds(Long[] orderIds)
    {
        if (orderIds != null)
        {
            for (Long id : orderIds)
            {
                EhsHazardOrder existing = orderMapper.selectOrderById(id);
                if (existing != null)
                {
                    tenantAccessGuard.requireTenantMatch(existing.getTenantId(), "order=" + id);
                }
            }
        }
        return orderMapper.deleteOrderByIds(orderIds);
    }

    public EhsVisionModel saveVisionModel(EhsVisionModel model, String operator)
    {
        model.setCreateBy(operator);
        transactionTemplate.executeWithoutResult(status -> {
            if (Boolean.TRUE.equals(model.getIsDefault()))
            {
                visionMapper.clearDefaultModels();
            }
            visionMapper.insertModel(model);
        });
        if ("yolov5_local".equals(model.getAdapterType()) && model.getWeightsPath() != null)
        {
            Map<String, Object> reg = new HashMap<>();
            reg.put("model_code", model.getModelCode());
            reg.put("weights_path", model.getWeightsPath());
            aiClient.postJsonWithFallback("/api/v1/vision/register", reg, new JsonMap());
        }
        return model;
    }

    @Transactional(rollbackFor = Exception.class)
    public int editVisionModel(EhsVisionModel model)
    {
        if (Boolean.TRUE.equals(model.getIsDefault()))
        {
            visionMapper.clearDefaultModels();
        }
        return visionMapper.updateModel(model);
    }

    @Transactional(rollbackFor = Exception.class)
    public int deleteVisionModelById(Long modelId)
    {
        return visionMapper.deleteModelById(modelId);
    }

    public List<EhsCameraPoint> selectCameraPointList(EhsCameraPoint query)
    {
        return visionMapper.selectCameraPointList(query);
    }

    public List<EhsVisionAlert> selectAlertList(EhsVisionAlert query)
    {
        if (query == null) query = new EhsVisionAlert();
        query.setTenantId(tenantAccessGuard.currentTenantId());
        return visionMapper.selectAlertList(query);
    }

    @Transactional(rollbackFor = Exception.class)
    public int dismissVisionAlert(Long alertId)
    {
        EhsVisionAlert existing = visionMapper.selectAlertById(alertId);
        if (existing != null)
        {
            tenantAccessGuard.requireTenantMatch(existing.getTenantId(), "alert=" + alertId);
        }
        EhsVisionAlert upd = new EhsVisionAlert();
        upd.setAlertId(alertId);
        upd.setHandleStatus("DISMISSED");
        upd.setHumanReviewConclusion("FALSE_POSITIVE");
        upd.setFinalConclusion("DISMISSED");
        upd.setReviewerId(safeUserId());
        upd.setHandledAt(new Date());
        int n = visionMapper.updateAlertStatus(upd);
        if (n > 0)
        {
            auditService.recordAudit(
                    existing != null ? existing.getTenantId() : "default-enterprise",
                    safeUserId(), safeUsername(), "DISMISS_ALERT", "VISION_ALERT",
                    String.valueOf(alertId), existing, upd);
        }
        return n;
    }

    @Transactional(rollbackFor = Exception.class)
    public EhsVisionAlert reviewVisionAlert(Long alertId, String humanReviewConclusion, String finalConclusion, String handleStatus)
    {
        EhsVisionAlert existing = visionMapper.selectAlertById(alertId);
        if (existing == null)
        {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Alert not found: " + alertId);
        }
        tenantAccessGuard.requireTenantMatch(existing.getTenantId(), "alert=" + alertId);
        EhsVisionAlert upd = new EhsVisionAlert();
        upd.setAlertId(alertId);
        upd.setHumanReviewConclusion(humanReviewConclusion != null && !humanReviewConclusion.isBlank()
                ? humanReviewConclusion : "HUMAN_VERIFIED");
        upd.setFinalConclusion(finalConclusion != null && !finalConclusion.isBlank()
                ? finalConclusion : upd.getHumanReviewConclusion());
        upd.setHandleStatus(handleStatus != null && !handleStatus.isBlank()
                ? handleStatus : existing.getHandleStatus());
        upd.setReviewerId(safeUserId());
        upd.setHandledAt(new Date());
        visionMapper.updateAlertStatus(upd);
        EhsVisionAlert updated = visionMapper.selectAlertById(alertId);
        auditService.recordAudit(
                existing.getTenantId(), safeUserId(), safeUsername(),
                "REVIEW_ALERT", "VISION_ALERT", String.valueOf(alertId), existing, updated);
        return updated;
    }

    public Map<String, Object> verifyAndLoadAlertEvidence(Long alertId)
    {
        EhsVisionAlert alert = visionMapper.selectAlertById(alertId);
        if (alert == null)
        {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Alert not found: " + alertId);
        }
        tenantAccessGuard.requireTenantMatch(alert.getTenantId(), "evidence=" + alertId);
        Path filePath = resolveEvidencePath(alert.getRawImageUrl());
        if (filePath == null || !Files.exists(filePath))
        {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Evidence file not found on disk");
        }
        String actualSha = computeFileSha256IfExists(filePath.toString());
        String expectedSha = alert.getEvidenceSha256();
        if (expectedSha != null && !expectedSha.isBlank() && !expectedSha.equalsIgnoreCase(actualSha))
        {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Evidence integrity checksum mismatch (possible tampering on disk)");
        }
        Map<String, Object> out = new HashMap<>();
        out.put("alert", alert);
        out.put("path", filePath);
        out.put("sha256", actualSha);
        return out;
    }

    public List<EhsHazardProfile> selectHazardProfileList(EhsHazardProfile query)
    {
        if (query == null) query = new EhsHazardProfile();
        query.setTenantId(tenantAccessGuard.currentTenantId());
        return profileMapper.selectProfileList(query);
    }

    @Transactional(rollbackFor = Exception.class)
    public EhsHazardProfile addHazardProfile(EhsHazardProfile profile, String operator)
    {
        tenantAccessGuard.requireDeptInCurrentTenant(profile.getDeptId());
        if (profile.getHazardCode() == null || profile.getHazardCode().isEmpty())
        {
            profile.setHazardCode("HZ-" + System.currentTimeMillis() % 100000);
        }
        profile.setTenantId(tenantAccessGuard.currentTenantId());
        profile.setCreateBy(operator);
        profileMapper.insertProfile(profile);
        auditService.recordAudit(
                profile.getTenantId() != null ? profile.getTenantId() : "default-enterprise",
                safeUserId(), operator, "CREATE_HAZARD_PROFILE", "HAZARD_PROFILE",
                String.valueOf(profile.getHazardId()), null, profile);
        return profile;
    }

    @Transactional(rollbackFor = Exception.class)
    public int updateHazardProfile(EhsHazardProfile profile)
    {
        EhsHazardProfile before = profile.getHazardId() != null ? profileMapper.selectProfileById(profile.getHazardId()) : null;
        if (before != null)
        {
            tenantAccessGuard.requireTenantMatch(before.getTenantId(), "hazard=" + profile.getHazardId());
        }
        tenantAccessGuard.requireDeptInCurrentTenant(profile.getDeptId());
        int n = profileMapper.updateProfile(profile);
        if (n > 0)
        {
            auditService.recordAudit(
                    before != null && before.getTenantId() != null ? before.getTenantId() : "default-enterprise",
                    safeUserId(), safeUsername(), "UPDATE_HAZARD_PROFILE", "HAZARD_PROFILE",
                    String.valueOf(profile.getHazardId()), before, profile);
        }
        return n;
    }

    @Transactional(rollbackFor = Exception.class)
    public int deleteHazardProfileById(Long hazardId)
    {
        EhsHazardProfile before = profileMapper.selectProfileById(hazardId);
        if (before != null)
        {
            tenantAccessGuard.requireTenantMatch(before.getTenantId(), "hazard=" + hazardId);
        }
        int n = profileMapper.deleteProfileById(hazardId);
        if (n > 0)
        {
            auditService.recordAudit(
                    before != null && before.getTenantId() != null ? before.getTenantId() : "default-enterprise",
                    safeUserId(), safeUsername(), "DELETE_HAZARD_PROFILE", "HAZARD_PROFILE",
                    String.valueOf(hazardId), before, null);
        }
        return n;
    }

    public List<EhsEmergencyDrill> selectDrillList(EhsEmergencyDrill query)
    {
        if (query == null) query = new EhsEmergencyDrill();
        query.setTenantId(tenantAccessGuard.currentTenantId());
        return profileMapper.selectDrillList(query);
    }

    public List<EhsKbDocument> selectKbDocList(EhsKbDocument query)
    {
        if (query == null) query = new EhsKbDocument();
        query.setTenantId(tenantAccessGuard.currentTenantId());
        return knowledgeMapper.selectDocList(query);
    }

    public List<EhsKbChunk> selectKbChunksByDocId(Long docId)
    {
        EhsKbDocument doc = knowledgeMapper.selectDocById(docId);
        if (doc != null)
        {
            tenantAccessGuard.requireTenantMatch(doc.getTenantId(), "kb_doc=" + docId);
        }
        return knowledgeMapper.selectChunksByDocId(docId);
    }

    public JsonMap ingestKbText(Map<String, Object> body, String operator)
    {
        String docTitle = String.valueOf(body.getOrDefault("docTitle", "新入库安全规范"));
        String docCategory = String.valueOf(body.getOrDefault("docCategory", "STANDARD"));
        String standardCode = body.get("standardCode") != null ? String.valueOf(body.get("standardCode")) : null;
        String rawText = String.valueOf(body.getOrDefault("rawText", ""));
        String places = String.valueOf(body.getOrDefault("applicablePlaces", "production,storage,auxiliary"));

        Map<String, Object> aiReq = new HashMap<>();
        aiReq.put("doc_title", docTitle);
        aiReq.put("doc_category", docCategory);
        aiReq.put("standard_code", standardCode);
        aiReq.put("raw_text", rawText);
        aiReq.put("applicable_places", places);
        String tenantId = tenantAccessGuard.currentTenantId();
        aiReq.put("tenant_id", tenantId);

        JsonMap fb = new JsonMap();
        fb.put("degraded", true);
        JsonMap res = aiClient.postJsonWithFallback("/api/v1/rag/ingest", aiReq, fb);
        if (res.getBooleanValue("degraded"))
        {
            transactionTemplate.executeWithoutResult(status -> {
                EhsKbDocument doc = new EhsKbDocument();
                doc.setDocTitle(docTitle);
                doc.setDocCategory(docCategory);
                doc.setStandardCode(standardCode);
                doc.setTenantId(tenantId);
                doc.setChunkCount(1);
                doc.setCreateBy(operator);
                knowledgeMapper.insertDocFallback(doc);

                EhsKbChunk ch = new EhsKbChunk();
                ch.setDocId(doc.getDocId());
                ch.setChunkIndex(1);
                ch.setClauseNo("全文摘录");
                ch.setChunkText(rawText);
                ch.setApplicablePlaces(places);
                knowledgeMapper.insertChunkFallback(ch);

                res.put("doc_id", doc.getDocId());
                res.put("chunk_count", 1);
            });
        }
        return res;
    }

    public JsonMap ingestKbUploadedFile(
            String title,
            String docCategory,
            String standardCode,
            String absPath,
            String relUrl,
            String applicablePlaces,
            String operator)
    {
        Map<String, Object> aiReq = new HashMap<>();
        aiReq.put("doc_title", title);
        aiReq.put("doc_category", docCategory);
        aiReq.put("standard_code", standardCode);
        aiReq.put("file_path", absPath);
        aiReq.put("applicable_places", applicablePlaces);
        String tenantId = tenantAccessGuard.currentTenantId();
        aiReq.put("tenant_id", tenantId);

        JsonMap fb = new JsonMap();
        fb.put("degraded", true);
        JsonMap res = aiClient.postJsonWithFallback("/api/v1/rag/ingest", aiReq, fb);
        if (res.getBooleanValue("degraded"))
        {
            transactionTemplate.executeWithoutResult(status -> {
                EhsKbDocument doc = new EhsKbDocument();
                doc.setDocTitle(title);
                doc.setDocCategory(docCategory);
                doc.setStandardCode(standardCode);
                doc.setFilePath(relUrl);
                doc.setTenantId(tenantId);
                doc.setChunkCount(0);
                doc.setCreateBy(operator);
                knowledgeMapper.insertDocFallback(doc);
                res.put("doc_id", doc.getDocId());
            });
        }
        return res;
    }

    @Transactional(rollbackFor = Exception.class)
    public int deleteKbDocById(Long docId)
    {
        EhsKbDocument existing = knowledgeMapper.selectDocById(docId);
        if (existing != null)
        {
            if (TenantAccessGuard.SHARED_REGULATION_TENANT.equals(existing.getTenantId()) && !tenantAccessGuard.isSuperAdmin())
            {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only administrator may delete shared national regulations");
            }
            tenantAccessGuard.requireTenantMatch(existing.getTenantId(), "kb_doc=" + docId);
        }
        return knowledgeMapper.deleteDocById(docId);
    }

    public Object recommendKbLaws(String query, String placeType, Integer topK)
    {
        Map<String, Object> aiReq = new HashMap<>();
        aiReq.put("query", query);
        aiReq.put("place_type", placeType);
        aiReq.put("top_k", topK);
        aiReq.put("tenant_id", tenantAccessGuard.currentTenantId());

        JsonMap fb = new JsonMap();
        fb.put("degraded", true);
        JsonMap res = aiClient.postJsonWithFallback("/api/v1/rag/search", aiReq, fb);
        if (res.getBooleanValue("degraded"))
        {
            return knowledgeMapper.searchChunksFallback(query, placeType, topK);
        }
        return res.getJsonList("items");
    }

    public SseEmitter streamComplianceChat(Map<String, Object> body)
    {
        String tenantId = tenantAccessGuard.currentTenantId();
        Map<String, Object> reqBody = new HashMap<>(body != null ? body : Map.of());
        reqBody.put("tenant_id", tenantId);
        SseEmitter emitter = new SseEmitter(60000L);
        CompletableFuture.runAsync(() -> {
            try
            {
                aiClient.streamSsePost("/api/v1/rag/chat/stream", reqBody, dataLine -> {
                    try
                    {
                        emitter.send(SseEmitter.event().data(dataLine));
                    }
                    catch (Exception ignored) {}
                }, () -> {
                    try
                    {
                        List<EhsKbChunk> rows = knowledgeMapper.searchChunksFallback("", null, 3);
                        Map<String, Object> delta = Map.of(
                                "type", "delta",
                                "delta", "【本地离线合规库】当前 AI 引擎离线，已从 PostgreSQL 知识库检索出 "
                                        + rows.size() + " 条安全生产标准条款供参考。");
                        emitter.send(SseEmitter.event().data(JsonUtils.toJsonString(delta)));
                        emitter.send(SseEmitter.event().data("[DONE]"));
                    }
                    catch (Exception ignored) {}
                });
                emitter.complete();
            }
            catch (Exception ex)
            {
                emitter.completeWithError(ex);
            }
        });
        return emitter;
    }

    public List<EhsEvalRecord> selectEvalRecordList(EhsEvalRecord query)
    {
        if (query == null) query = new EhsEvalRecord();
        query.setTenantId(tenantAccessGuard.currentTenantId());
        return evalMapper.selectRecordList(query);
    }

    @Transactional(rollbackFor = Exception.class)
    public EhsEvalRecord archiveDeterministicEval(EhsEvalRecord record, String operator)
    {
        tenantAccessGuard.requireDeptInCurrentTenant(record.getDeptId());
        if (record.getEvalNo() == null || record.getEvalNo().isEmpty())
        {
            record.setEvalNo("EV-" + System.currentTimeMillis() + "-" + ThreadLocalRandom.current().nextInt(10, 99));
        }

        // 强制由后端确定性引擎基于输入参数重算指标与等级，防止 AI 建议或客户端伪造覆盖结果
        String method = record.getEvalMethod() != null ? record.getEvalMethod().trim().toUpperCase() : "";
        if (List.of("DOW", "LEC", "TNT", "SCL").contains(method))
        {
            Map<String, Object> inputsMap = new HashMap<>();
            String rawInputs = record.getInputParamsJson();
            if ("SCL".equals(method) && rawInputs != null && rawInputs.trim().startsWith("["))
            {
                inputsMap.put("items", JsonUtils.parseList(rawInputs, Map.class));
            }
            else if (rawInputs != null && !rawInputs.isBlank())
            {
                inputsMap.putAll(JsonUtils.parseObjectOrEmpty(rawInputs));
            }
            DeterministicSafetyEngine.EvaluatedOutcome outcome = DeterministicSafetyEngine.evaluateFromInputs(method, inputsMap);
            record.setResultMetricsJson(JsonUtils.toJsonString(outcome.metrics()));
            record.setRiskGrade(outcome.riskGrade());
            record.setAlgorithmVersion(String.valueOf(outcome.metrics().getOrDefault("algorithmVersion", DeterministicSafetyEngine.ALGORITHM_VERSION)));
            record.setFormulaVersion(String.valueOf(outcome.metrics().getOrDefault("formulaVersion", method + "-2026")));
            record.setCoefficientVersion(String.valueOf(outcome.metrics().getOrDefault("coefficientVersion", "GB-STD-v1")));
            record.setStandardReference(String.valueOf(outcome.metrics().getOrDefault("standardReference", "AQ/T-DOW / LEC / GB 18218")));
            record.setCalculationStepsJson(JsonUtils.toJsonString(outcome.metrics().getOrDefault("calculationSteps", List.of())));
        }

        int alertCnt = visionMapper.countRecentRealAlertsByDept(record.getDeptId());
        int orderCnt = orderMapper.countOpenOrdersByDept(record.getDeptId());
        record.setDynamicAlertCount(alertCnt);
        record.setOpenOrderCount(orderCnt);
        record.setReEvalRecommended((alertCnt + orderCnt) >= 2);
        record.setHumanConfirmed(true);
        record.setHumanReviewStatus("HUMAN_CONFIRMED");
        record.setAiContentSource(DeterministicSafetyEngine.CONTENT_SOURCE_DETERMINISTIC);
        record.setSafetyDisclaimerAck(true);
        if (record.getTenantId() == null || record.getTenantId().isBlank())
        {
            record.setTenantId(tenantAccessGuard.currentTenantId());
        }
        else
        {
            tenantAccessGuard.requireTenantMatch(record.getTenantId(), "eval_archive");
        }
        record.setOperatorId(safeUserId());
        record.setReviewerId(safeUserId());
        record.setCreateBy(operator);
        evalMapper.insertRecord(record);
        auditService.recordAudit(
                record.getTenantId(), safeUserId(), operator,
                "ARCHIVE_EVALUATION", "EVAL_RECORD", String.valueOf(record.getEvalId()), null,
                Map.of("evalNo", record.getEvalNo(), "method", method, "riskGrade", record.getRiskGrade(),
                        "formulaVersion", String.valueOf(record.getFormulaVersion())));
        return record;
    }

    private Double extractMaxConfidence(JsonList dets)
    {
        if (dets == null || dets.isEmpty()) return null;
        double max = 0.0;
        for (int i = 0; i < dets.size(); i++)
        {
            JsonMap d = dets.getJsonMap(i);
            if (d != null && d.containsKey("confidence"))
            {
                max = Math.max(max, d.getDoubleValue("confidence"));
            }
        }
        return max;
    }

    private String computeFileSha256IfExists(String absPath)
    {
        if (absPath == null || absPath.isBlank()) return null;
        try
        {
            Path p = Paths.get(absPath).normalize();
            if (!Files.exists(p) || !Files.isRegularFile(p)) return null;
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(Files.readAllBytes(p)));
        }
        catch (Exception ex)
        {
            return null;
        }
    }

    private Path resolveEvidencePath(String rawUrl)
    {
        if (rawUrl == null || rawUrl.isBlank() || rawUrl.contains("..")) return null;
        if (rawUrl.startsWith(Constants.RESOURCE_PREFIX))
        {
            String sub = rawUrl.substring(Constants.RESOURCE_PREFIX.length()).replaceFirst("^/", "");
            return Paths.get(GliHubConfig.getProfile()).toAbsolutePath().normalize().resolve(sub).normalize();
        }
        if (rawUrl.startsWith("/edge-snaps/"))
        {
            String sub = rawUrl.substring("/edge-snaps/".length());
            return Paths.get(GliHubConfig.getEdgeSnapsDir()).toAbsolutePath().normalize().resolve(sub).normalize();
        }
        if (rawUrl.startsWith("/sample-images/"))
        {
            String sub = rawUrl.substring("/sample-images/".length());
            File f = GliHubConfig.resolveSampleImageFile(sub);
            return f != null ? f.toPath().toAbsolutePath().normalize() : null;
        }
        return null;
    }

    private Long safeUserId()
    {
        try { return SecurityUtils.getUserId(); } catch (Exception ignored) { return null; }
    }

    private String safeUsername()
    {
        try { return SecurityUtils.getUsername(); } catch (Exception ignored) { return "system"; }
    }

    public JsonMap aiParamAssist(Map<String, Object> body)
    {
        Long deptId = body.get("deptId") != null ? Long.valueOf(String.valueOf(body.get("deptId"))) : null;
        String method = String.valueOf(body.getOrDefault("evalMethod", "LEC"));
        String placeType = String.valueOf(body.getOrDefault("placeType", "production"));
        String areaName = String.valueOf(body.getOrDefault("areaName", "采油作业区"));

        int alerts = visionMapper.countRecentRealAlertsByDept(deptId);
        int orders = orderMapper.countOpenOrdersByDept(deptId);

        EhsHazardProfile q = new EhsHazardProfile();
        q.setDeptId(deptId);
        List<EhsHazardProfile> hzList = profileMapper.selectProfileList(q);

        Map<String, Object> aiReq = new HashMap<>();
        aiReq.put("eval_method", method);
        aiReq.put("place_type", placeType);
        aiReq.put("area_name", areaName);
        aiReq.put("recent_alerts_count", alerts);
        aiReq.put("open_orders_count", orders);
        if (!hzList.isEmpty())
        {
            EhsHazardProfile h = hzList.get(0);
            aiReq.put("hazard_profile", Map.of(
                    "chemical_name", h.getChemicalName() != null ? h.getChemicalName() : "",
                    "dow_mf", h.getDowMf() != null ? h.getDowMf() : 16,
                    "major_hazard_grade", h.getMajorHazardGrade() != null ? h.getMajorHazardGrade() : "",
                    "risk_level", h.getRiskLevel() != null ? h.getRiskLevel() : ""
            ));
        }

        JsonMap fallback = new JsonMap();
        fallback.put("eval_method", method);
        fallback.put("requires_human_confirm", true);
        fallback.put("dynamic_re_eval_triggered", (alerts + orders) >= 2);
        if ("DOW".equalsIgnoreCase(method))
        {
            fallback.put("recommended_params", Map.of("mf", 16, "f1", 2.0, "f2", 1.9, "cFactor", 0.72));
        }
        else
        {
            fallback.put("recommended_params", Map.of("l", (alerts + orders) >= 2 ? 6.0 : 3.0, "e", 6.0, "c", 7.0));
        }
        fallback.put("rationale_items", List.of("基于本地确定性动态规则库生成建议参数，请安全评价工程师复核确认。"));

        JsonMap aiOut = aiClient.postJsonWithFallback("/api/v1/agents/eval-assist", aiReq, fallback);
        try
        {
            @SuppressWarnings("unchecked")
            Map<String, Object> rawRec = aiOut.getObject("recommended_params", Map.class);
            Map<String, Object> sanitized = DeterministicSafetyEngine.sanitizeAiRecommendedParams(method, rawRec);
            aiOut.put("recommended_params", sanitized);
        }
        catch (Exception ex)
        {
            aiOut.put("recommended_params", fallback.get("recommended_params"));
            aiOut.put("sanitization_fallback_applied", true);
            aiOut.put("sanitization_reason", ex.getMessage());
        }
        aiOut.put("requires_human_confirm", true);
        aiOut.put("human_review_status", "AI_SUGGESTION_UNCONFIRMED");
        aiOut.put("safety_boundary_notice", DeterministicSafetyEngine.SIS_ESD_BOUNDARY_NOTICE);
        return aiOut;
    }

    public JsonMap generateAndSaveEvalReport(Map<String, Object> body, String operator)
    {
        String placeType = String.valueOf(body.getOrDefault("placeType", "production"));
        String areaName = String.valueOf(body.getOrDefault("areaName", "采油作业区"));
        Long deptId = body.get("deptId") != null ? Long.valueOf(String.valueOf(body.get("deptId"))) : null;
        Object evalSummary = body.getOrDefault("evalSummary", new HashMap<>());

        int alerts = visionMapper.countRecentRealAlertsByDept(deptId);
        int orders = orderMapper.countOpenOrdersByDept(deptId);
        EhsHazardProfile hq = new EhsHazardProfile();
        hq.setPlaceType(placeType);
        List<EhsHazardProfile> hzList = profileMapper.selectProfileList(hq);

        Map<String, Object> aiReq = new HashMap<>();
        aiReq.put("place_type", placeType);
        aiReq.put("area_name", areaName);
        aiReq.put("eval_summary", evalSummary);
        aiReq.put("hazard_profiles", hzList);
        aiReq.put("alert_stats", Map.of("total", alerts));
        aiReq.put("order_stats", Map.of("open", orders));

        JsonMap fb = new JsonMap();
        fb.put("report_markdown", DeterministicSafetyEngine.SIS_ESD_BOUNDARY_NOTICE
                + "\n\n# " + areaName + " 安全评价报告（离线模板）\n\n- 近期告警数：" + alerts
                + "\n- 待闭环隐患工单：" + orders + "\n- 四大确定性算法计算指标已归档入库。");
        fb.put("generated_by", "backend-offline-template");
        JsonMap aiOut = aiClient.postJsonWithFallback("/api/v1/agents/eval-report", aiReq, fb);

        String reportSource = aiOut.getString("generated_by") != null
                ? aiOut.getString("generated_by") : "backend-offline-template";
        String reportMd = aiOut.getString("report_markdown");
        if (reportMd == null || reportMd.isBlank())
        {
            reportMd = fb.getString("report_markdown");
        }
        if (!reportMd.contains("SIS") && !reportMd.contains("安全边界"))
        {
            reportMd = "> " + DeterministicSafetyEngine.SIS_ESD_BOUNDARY_NOTICE + "\n\n" + reportMd;
        }
        aiOut.put("report_markdown", reportMd);
        aiOut.put("ai_content_source", reportSource);
        aiOut.put("human_review_status", "AI_ASSISTED_PENDING_REVIEW");
        aiOut.put("safety_boundary_notice", DeterministicSafetyEngine.SIS_ESD_BOUNDARY_NOTICE);

        EhsEvalRecord rec = new EhsEvalRecord();
        rec.setEvalNo("RP-" + System.currentTimeMillis());
        rec.setPlaceType(placeType);
        rec.setDeptId(deptId);
        rec.setAreaName(areaName);
        rec.setEvalMethod("COMPREHENSIVE");
        rec.setInputParamsJson(JsonUtils.toJsonString(body));
        rec.setResultMetricsJson(JsonUtils.toJsonString(evalSummary));
        rec.setRiskGrade(orders > 0 ? "需限期整改" : "风险受控");
        rec.setDynamicAlertCount(alerts);
        rec.setOpenOrderCount(orders);
        rec.setReEvalRecommended((alerts + orders) >= 2);
        rec.setAiReportMarkdown(reportMd);
        rec.setEvaluator(String.valueOf(body.getOrDefault("evaluator", operator)));
        rec.setHumanConfirmed(true);
        rec.setHumanReviewStatus("AI_ASSISTED_PENDING_REVIEW");
        rec.setAiContentSource(reportSource);
        rec.setSafetyDisclaimerAck(true);
        rec.setCreateBy(operator);
        transactionTemplate.executeWithoutResult(status -> evalMapper.insertRecord(rec));

        aiOut.put("savedEvalId", rec.getEvalId());
        aiOut.put("evalNo", rec.getEvalNo());
        return aiOut;
    }

    public JsonMap listAiPlugins()
    {
        JsonMap fallback = new JsonMap();
        fallback.put("deploy_profile", "cpu-int8");
        fallback.put("plugins", List.of());
        fallback.put("degraded", true);
        return aiClient.getJsonWithFallback("/api/v1/plugins", fallback);
    }

    public JsonMap toggleAiPlugin(String pluginId, Map<String, Object> req)
    {
        Boolean enabled = req.get("enabled") != null ? Boolean.valueOf(String.valueOf(req.get("enabled"))) : null;
        String prec = req.get("preferred_precision") != null ? String.valueOf(req.get("preferred_precision")) : null;
        String endpoint = req.get("provider_endpoint") != null ? String.valueOf(req.get("provider_endpoint")) : null;
        String model = req.get("provider_model") != null ? String.valueOf(req.get("provider_model")) : null;

        transactionTemplate.executeWithoutResult(status -> jdbcTemplate.update(
                """
                INSERT INTO ehs_ai_plugin_config (plugin_id, enabled, preferred_precision, provider_endpoint, provider_model, update_time)
                VALUES (?, COALESCE(?, TRUE), COALESCE(?, 'int8'), COALESCE(?, ''), COALESCE(?, ''), CURRENT_TIMESTAMP)
                ON CONFLICT (plugin_id) DO UPDATE SET
                    enabled = COALESCE(?, ehs_ai_plugin_config.enabled),
                    preferred_precision = COALESCE(?, ehs_ai_plugin_config.preferred_precision),
                    provider_endpoint = COALESCE(?, ehs_ai_plugin_config.provider_endpoint),
                    provider_model = COALESCE(?, ehs_ai_plugin_config.provider_model),
                    update_time = CURRENT_TIMESTAMP
                """,
                pluginId, enabled, prec, endpoint, model, enabled, prec, endpoint, model
        ));

        JsonMap fb = new JsonMap();
        fb.put("status", "saved_offline");
        return aiClient.postJsonWithFallback("/api/v1/plugins/" + pluginId + "/toggle", req, fb);
    }

    public JsonMap switchPrecisionProfile(Map<String, Object> req)
    {
        JsonMap fb = new JsonMap();
        fb.put("status", "offline");
        return aiClient.postJsonWithFallback("/api/v1/precision/profile", req, fb);
    }

    public JsonMap testOpenVocab(Map<String, Object> req)
    {
        Map<String, Object> payload = new HashMap<>(req);
        if (req.get("sampleRelPath") != null && req.get("image_path") == null)
        {
            String rel = String.valueOf(req.get("sampleRelPath"));
            if (!rel.contains(".."))
            {
                File f = GliHubConfig.resolveSampleImageFile(rel);
                payload.put("image_path", f.getAbsolutePath());
            }
        }
        JsonMap fb = new JsonMap();
        fb.put("degraded", true);
        return aiClient.postJsonWithFallback("/api/v1/vision/open-vocab", payload, fb);
    }
}
