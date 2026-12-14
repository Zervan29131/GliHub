package com.glihub.web.controller.ehs;

import java.io.File;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import com.glihub.common.config.GliHubConfig;
import com.glihub.common.constant.Constants;
import com.glihub.common.core.controller.BaseController;
import com.glihub.common.core.domain.AjaxResult;
import com.glihub.common.core.page.TableDataInfo;
import com.glihub.common.utils.file.FileUploadUtils;
import com.glihub.ehs.domain.EhsEmergencyDrill;
import com.glihub.ehs.domain.EhsHazardProfile;
import com.glihub.ehs.domain.EhsKbDocument;
import com.glihub.ehs.service.EhsClosedLoopService;

@RestController
@RequestMapping("/ehs")
public class EhsHazardAndKbController extends BaseController
{
    private final EhsClosedLoopService closedLoopService;

    public EhsHazardAndKbController(EhsClosedLoopService closedLoopService)
    {
        this.closedLoopService = closedLoopService;
    }

    // ==================== 重大危险源全息图谱与事故推演 ====================

    @GetMapping("/hazard/profiles")
    public AjaxResult listHazardProfiles(EhsHazardProfile query)
    {
        return success(closedLoopService.selectHazardProfileList(query));
    }

    @GetMapping("/hazard/{hazardId}/graph")
    public AjaxResult hazardGraph(@PathVariable Long hazardId)
    {
        return success(closedLoopService.getHazardHolographicGraph(hazardId));
    }

    @PostMapping("/hazard")
    public AjaxResult addHazard(@RequestBody EhsHazardProfile profile)
    {
        return success(closedLoopService.addHazardProfile(profile, resolveOperator()));
    }

    @PutMapping("/hazard")
    public AjaxResult editHazard(@RequestBody EhsHazardProfile profile)
    {
        return toAjax(closedLoopService.updateHazardProfile(profile));
    }

    @DeleteMapping("/hazard/{hazardId}")
    public AjaxResult deleteHazard(@PathVariable Long hazardId)
    {
        return toAjax(closedLoopService.deleteHazardProfileById(hazardId));
    }

    @PostMapping("/emergency/simulate")
    public AjaxResult simulateEmergency(@RequestBody Map<String, Object> body)
    {
        Long hazardId = Long.valueOf(String.valueOf(body.getOrDefault("hazardId", 1)));
        String accidentType = String.valueOf(body.getOrDefault("accidentType", "可燃介质泄漏与蒸气云爆炸"));
        double leakMassKg = Double.parseDouble(String.valueOf(body.getOrDefault("leakMassKg", 3000)));
        String windDir = String.valueOf(body.getOrDefault("windDirection", "东南风"));
        double windSpeed = Double.parseDouble(String.valueOf(body.getOrDefault("windSpeedMs", 3.2)));

        EhsEmergencyDrill drill = closedLoopService.runEmergencySimulation(
                hazardId, accidentType, leakMassKg, windDir, windSpeed, resolveOperator());
        return success(drill);
    }

    @GetMapping("/emergency/drills")
    public TableDataInfo listDrills(EhsEmergencyDrill query)
    {
        startPage();
        List<EhsEmergencyDrill> rows = closedLoopService.selectDrillList(query);
        return getDataTable(rows);
    }

    // ==================== EHS 法规标准向量知识库与 SSE 合规助手 ====================

    @GetMapping("/kb/docs")
    public AjaxResult listDocs(EhsKbDocument query)
    {
        return success(closedLoopService.selectKbDocList(query));
    }

    @GetMapping("/kb/docs/{docId}/chunks")
    public AjaxResult listDocChunks(@PathVariable Long docId)
    {
        return success(closedLoopService.selectKbChunksByDocId(docId));
    }

    @PostMapping("/kb/ingest")
    public AjaxResult ingestText(@RequestBody Map<String, Object> body)
    {
        return success(closedLoopService.ingestKbText(body, resolveOperator()));
    }

    @PostMapping("/kb/upload")
    public AjaxResult uploadAndIngestDoc(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "docTitle", required = false) String docTitle,
            @RequestParam(value = "docCategory", defaultValue = "STANDARD") String docCategory,
            @RequestParam(value = "standardCode", required = false) String standardCode,
            @RequestParam(value = "applicablePlaces", defaultValue = "production,storage,auxiliary") String applicablePlaces) throws Exception
    {
        String relUrl = FileUploadUtils.upload(GliHubConfig.getUploadPath(), file);
        String subPath = relUrl.replaceFirst("^" + Constants.RESOURCE_PREFIX, "");
        File localFile = new File(GliHubConfig.getProfile(), subPath).getAbsoluteFile();
        String title = (docTitle != null && !docTitle.isEmpty()) ? docTitle : file.getOriginalFilename();
        return success(closedLoopService.ingestKbUploadedFile(
                title, docCategory, standardCode, localFile.getAbsolutePath(), relUrl, applicablePlaces, resolveOperator()));
    }

    @DeleteMapping("/kb/docs/{docId}")
    public AjaxResult deleteDoc(@PathVariable Long docId)
    {
        return toAjax(closedLoopService.deleteKbDocById(docId));
    }

    @GetMapping("/kb/recommend")
    public AjaxResult recommendLaws(
            @RequestParam("query") String query,
            @RequestParam(value = "placeType", required = false) String placeType,
            @RequestParam(value = "topK", defaultValue = "4") Integer topK)
    {
        return success(closedLoopService.recommendKbLaws(query, placeType, topK));
    }

    @PostMapping(value = "/kb/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamComplianceChat(@RequestBody Map<String, Object> body)
    {
        return closedLoopService.streamComplianceChat(body);
    }

    private String resolveOperator()
    {
        try { return getUsername(); } catch (Exception e) { return "admin"; }
    }
}
