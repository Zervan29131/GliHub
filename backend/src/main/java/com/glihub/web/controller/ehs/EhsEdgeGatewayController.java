package com.glihub.web.controller.ehs;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import com.glihub.common.config.GliHubConfig;
import com.glihub.common.core.controller.BaseController;
import com.glihub.common.core.domain.AjaxResult;
import com.glihub.common.utils.json.JsonMap;
import com.glihub.common.utils.json.JsonUtils;
import com.glihub.ehs.security.EdgeSecurityService;
import com.glihub.ehs.service.EhsEdgeService;

@RestController
@RequestMapping("/ehs/edge")
public class EhsEdgeGatewayController extends BaseController
{
    private final EhsEdgeService edgeService;
    private final EdgeSecurityService edgeSecurityService;

    public EhsEdgeGatewayController(EhsEdgeService edgeService, EdgeSecurityService edgeSecurityService)
    {
        this.edgeService = edgeService;
        this.edgeSecurityService = edgeSecurityService;
    }

    @PostMapping("/enroll")
    public AjaxResult enrollDevice(
            @RequestHeader(value = EdgeSecurityService.HDR_BOOTSTRAP, required = false) String bootstrapToken,
            @RequestBody Map<String, Object> body)
    {
        String nodeCode = String.valueOf(body.getOrDefault("nodeCode", ""));
        String token = (bootstrapToken != null && !bootstrapToken.isBlank())
                ? bootstrapToken
                : String.valueOf(body.getOrDefault("bootstrapToken", ""));
        try
        {
            return success(edgeSecurityService.enrollWithBootstrapToken(nodeCode, token));
        }
        catch (SecurityException ex)
        {
            return AjaxResult.error(HttpStatus.UNAUTHORIZED.value(), ex.getMessage());
        }
    }

    @PostMapping("/register")
    public ResponseEntity<AjaxResult> registerNode(
            @RequestBody(required = false) byte[] rawBody,
            HttpServletRequest request)
    {
        byte[] bytes = rawBody != null ? rawBody : new byte[0];
        JsonMap body = bytes.length > 0 ? JsonUtils.parseObject(bytes) : new JsonMap();
        String claimedNode = body != null ? body.getString("nodeCode") : null;
        EdgeSecurityService.EdgeAuthResult auth = edgeSecurityService.authenticateEdgeRequest(request, bytes, claimedNode);
        if (!auth.authenticated())
        {
            return ResponseEntity.status(auth.httpStatus()).body(AjaxResult.error(auth.httpStatus(), auth.message()));
        }
        return ResponseEntity.ok(success(edgeService.registerEdgeNode(body, request.getRemoteAddr())));
    }

    @PostMapping("/heartbeat")
    public ResponseEntity<AjaxResult> heartbeat(
            @RequestBody(required = false) byte[] rawBody,
            HttpServletRequest request)
    {
        byte[] bytes = rawBody != null ? rawBody : new byte[0];
        JsonMap body = bytes.length > 0 ? JsonUtils.parseObject(bytes) : new JsonMap();
        String claimedNode = body != null ? body.getString("nodeCode") : null;
        EdgeSecurityService.EdgeAuthResult auth = edgeSecurityService.authenticateEdgeRequest(request, bytes, claimedNode);
        if (!auth.authenticated())
        {
            return ResponseEntity.status(auth.httpStatus()).body(AjaxResult.error(auth.httpStatus(), auth.message()));
        }
        String base = request.getScheme() + "://" + request.getServerName() + ":" + request.getServerPort();
        return ResponseEntity.ok(success(edgeService.handleHeartbeat(body, base)));
    }

    @GetMapping("/config/{nodeCode}")
    public ResponseEntity<AjaxResult> getNodeConfig(
            @PathVariable String nodeCode,
            HttpServletRequest request)
    {
        EdgeSecurityService.EdgeAuthResult auth = edgeSecurityService.authenticateEdgeRequest(request, new byte[0], nodeCode);
        if (!auth.authenticated())
        {
            return ResponseEntity.status(auth.httpStatus()).body(AjaxResult.error(auth.httpStatus(), auth.message()));
        }
        return ResponseEntity.ok(success(edgeService.fetchNodeRemoteConfig(nodeCode)));
    }

    @PostMapping("/alerts/batch")
    public ResponseEntity<AjaxResult> receiveEdgeAlertsBatch(
            @RequestBody(required = false) byte[] rawBody,
            HttpServletRequest request)
    {
        byte[] bytes = rawBody != null ? rawBody : new byte[0];
        JsonMap body = bytes.length > 0 ? JsonUtils.parseObject(bytes) : new JsonMap();
        String claimedNode = body != null ? body.getString("nodeCode") : null;
        EdgeSecurityService.EdgeAuthResult auth = edgeSecurityService.authenticateEdgeRequest(request, bytes, claimedNode);
        if (!auth.authenticated())
        {
            return ResponseEntity.status(auth.httpStatus()).body(AjaxResult.error(auth.httpStatus(), auth.message()));
        }
        return ResponseEntity.ok(success(edgeService.ingestEdgeAlertsBatch(body)));
    }

    @GetMapping("/ota/download/{modelFile:.+}")
    public ResponseEntity<Resource> downloadOtaModel(
            @PathVariable String modelFile,
            HttpServletRequest request)
    {
        EdgeSecurityService.EdgeAuthResult auth = edgeSecurityService.authenticateEdgeRequest(request, new byte[0], null);
        if (!auth.authenticated())
        {
            return ResponseEntity.status(auth.httpStatus()).build();
        }
        if (modelFile == null || !modelFile.matches("^[a-zA-Z0-9._-]+\\.onnx$"))
        {
            return ResponseEntity.badRequest().build();
        }
        Path baseModels = Paths.get(GliHubConfig.getModelsDir()).toAbsolutePath().normalize();
        Path file = baseModels.resolve(modelFile).normalize();
        if (!file.startsWith(baseModels) || !Files.isRegularFile(file))
        {
            return ResponseEntity.notFound().build();
        }
        Resource res = new FileSystemResource(file.toFile());
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + file.getFileName() + "\"")
                .body(res);
    }

    // ==================== Web Console Management Endpoints (JWT Protected) ====================

    @GetMapping("/nodes")
    public AjaxResult listNodes()
    {
        return success(edgeService.listEdgeNodesWithDetails());
    }

    @PostMapping("/nodes/{nodeCode}/provision")
    public AjaxResult provisionNode(
            @PathVariable String nodeCode,
            @RequestBody(required = false) Map<String, Object> body)
    {
        String nodeName = body != null ? String.valueOf(body.getOrDefault("nodeName", nodeCode)) : nodeCode;
        int ttlDays = body != null && body.get("ttlDays") != null
                ? Integer.parseInt(String.valueOf(body.get("ttlDays"))) : 90;
        return success(edgeSecurityService.provisionNodeCredential(nodeCode, nodeName, ttlDays));
    }

    @PostMapping("/nodes/{nodeCode}/bootstrap")
    public AjaxResult issueBootstrap(
            @PathVariable String nodeCode,
            @RequestBody(required = false) Map<String, Object> body)
    {
        String nodeName = body != null ? String.valueOf(body.getOrDefault("nodeName", nodeCode)) : nodeCode;
        return success(edgeSecurityService.issueBootstrapToken(nodeCode, nodeName));
    }

    @PostMapping("/nodes/{nodeCode}/rotate-credential")
    public AjaxResult rotateCredential(
            @PathVariable String nodeCode,
            @RequestBody(required = false) Map<String, Object> body)
    {
        int ttlDays = body != null && body.get("ttlDays") != null
                ? Integer.parseInt(String.valueOf(body.get("ttlDays"))) : 90;
        return success(edgeSecurityService.rotateCredential(nodeCode, ttlDays));
    }

    @PutMapping("/nodes/{nodeCode}/status")
    public AjaxResult updateNodeStatus(
            @PathVariable String nodeCode,
            @RequestBody Map<String, Object> body)
    {
        String status = String.valueOf(body.getOrDefault("authStatus", "ACTIVE"));
        return success(edgeSecurityService.updateNodeAuthStatus(nodeCode, status));
    }

    @PutMapping("/channels/roi")
    public AjaxResult updateChannelRoi(@RequestBody Map<String, Object> body)
    {
        return success(edgeService.updateChannelRoi(body));
    }

    @GetMapping("/ota/models")
    public AjaxResult listOtaModels()
    {
        return success(edgeService.listAvailableOtaModels());
    }

    @PostMapping("/ota/push")
    public AjaxResult pushOtaModel(@RequestBody Map<String, Object> body)
    {
        String nodeCode = String.valueOf(body.getOrDefault("nodeCode", "edge-chem-zone-01"));
        String modelFile = String.valueOf(body.getOrDefault("targetModelFile", "yolo26n.int8.onnx"));
        String modelVersion = body.get("modelVersion") != null ? String.valueOf(body.get("modelVersion")) : "3.0.1";
        Integer versionSeq = body.get("versionSeq") != null ? Integer.valueOf(String.valueOf(body.get("versionSeq"))) : 2;
        String keyId = body.get("keyId") != null ? String.valueOf(body.get("keyId")) : "glihub-ota-k1";
        boolean allowRollback = Boolean.parseBoolean(String.valueOf(body.getOrDefault("allowRollback", "false")));
        String op = "admin";
        try { op = getUsername(); } catch (Exception ignored) {}
        return success(edgeService.createOtaTask(nodeCode, modelFile, op, modelVersion, versionSeq, keyId, allowRollback));
    }

    @GetMapping("/dlq")
    public AjaxResult listDlq()
    {
        return success(edgeService.listDlqEvents());
    }

    @PostMapping("/dlq/{dlqId}/replay")
    public AjaxResult replayDlq(@PathVariable Long dlqId)
    {
        String op = "admin";
        try { op = getUsername(); } catch (Exception ignored) {}
        return success(edgeService.replayDlqEvent(dlqId, op));
    }
}
