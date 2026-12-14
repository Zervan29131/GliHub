package com.glihub.web.controller.ehs;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
import com.glihub.common.core.controller.BaseController;
import com.glihub.common.core.domain.AjaxResult;
import com.glihub.common.core.page.TableDataInfo;
import com.glihub.ehs.domain.EhsEvalRecord;
import com.glihub.ehs.engine.DeterministicSafetyEngine;
import com.glihub.ehs.service.EhsClosedLoopService;

@RestController
@RequestMapping("/ehs/evaluate")
public class EhsEvaluateController extends BaseController
{
    private final EhsClosedLoopService closedLoopService;

    public EhsEvaluateController(EhsClosedLoopService closedLoopService)
    {
        this.closedLoopService = closedLoopService;
    }

    @GetMapping("/dynamic-status")
    public AjaxResult dynamicStatus(
            @RequestParam(value = "deptId", required = false) Long deptId,
            @RequestParam(value = "placeType", defaultValue = "production") String placeType)
    {
        return success(closedLoopService.getDynamicRiskStatus(deptId, placeType));
    }

    @GetMapping("/records")
    public TableDataInfo listRecords(EhsEvalRecord query)
    {
        startPage();
        List<EhsEvalRecord> rows = closedLoopService.selectEvalRecordList(query);
        return getDataTable(rows);
    }

    @PostMapping("/compute")
    public AjaxResult computeDeterministic(@RequestBody Map<String, Object> body)
    {
        String method = String.valueOf(body.getOrDefault("evalMethod", "")).trim();
        @SuppressWarnings("unchecked")
        Map<String, Object> inputs = body.get("inputs") instanceof Map<?, ?> mp
                ? (Map<String, Object>) mp
                : body;
        try
        {
            DeterministicSafetyEngine.EvaluatedOutcome outcome = DeterministicSafetyEngine.evaluateFromInputs(method, inputs);
            Map<String, Object> resp = new HashMap<>(outcome.metrics());
            resp.put("riskGrade", outcome.riskGrade());
            resp.put("safetyBoundaryNotice", DeterministicSafetyEngine.SIS_ESD_BOUNDARY_NOTICE);
            return success(resp);
        }
        catch (IllegalArgumentException ex)
        {
            return AjaxResult.error(400, ex.getMessage());
        }
    }

    @PostMapping("/calc-and-save")
    public AjaxResult archiveCalc(@RequestBody EhsEvalRecord record)
    {
        if (Boolean.FALSE.equals(record.getHumanConfirmed()))
        {
            return AjaxResult.error(400, "未经人工复核确认的 AI 建议参数不得直接覆盖或归档为正式安全评价结果");
        }
        try
        {
            return success(closedLoopService.archiveDeterministicEval(record, currentUser()));
        }
        catch (Exception ex)
        {
            return AjaxResult.error(400, "确定性安全评价参数校验失败: " + ex.getMessage());
        }
    }

    @PostMapping("/ai-assist")
    public AjaxResult aiParamAssist(@RequestBody Map<String, Object> body)
    {
        return success(closedLoopService.aiParamAssist(body));
    }

    @PostMapping("/ai-report")
    public AjaxResult generateAndSaveReport(@RequestBody Map<String, Object> body)
    {
        return success(closedLoopService.generateAndSaveEvalReport(body, currentUser()));
    }

    @PostMapping("/tnt-impact")
    public AjaxResult tntImpact(@RequestBody Map<String, Object> body)
    {
        Long hazardId = body.get("hazardId") != null ? Long.valueOf(String.valueOf(body.get("hazardId"))) : null;
        double r1 = Double.parseDouble(String.valueOf(body.getOrDefault("r1", 15)));
        double r2 = Double.parseDouble(String.valueOf(body.getOrDefault("r2", 35)));
        double r3 = Double.parseDouble(String.valueOf(body.getOrDefault("r3", 65)));
        double r4 = Double.parseDouble(String.valueOf(body.getOrDefault("r4", 40)));
        return success(closedLoopService.computeTntSpatialImpact(hazardId, r1, r2, r3, r4));
    }

    private String currentUser()
    {
        try { return getUsername(); } catch (Exception e) { return "admin"; }
    }
}
