package com.glihub.web.controller.ehs;

import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.glihub.common.core.controller.BaseController;
import com.glihub.common.core.domain.AjaxResult;
import com.glihub.common.utils.json.JsonMap;
import com.glihub.ehs.security.TenantAccessGuard;
import com.glihub.ehs.service.EhsAsyncTaskService;

/**
 * P1-03 Bounded Asynchronous Task Queue Controller.
 */
@RestController
@RequestMapping("/ehs/tasks")
public class EhsAsyncTaskController extends BaseController
{
    private final EhsAsyncTaskService asyncTaskService;
    private final TenantAccessGuard tenantAccessGuard;

    public EhsAsyncTaskController(EhsAsyncTaskService asyncTaskService, TenantAccessGuard tenantAccessGuard)
    {
        this.asyncTaskService = asyncTaskService;
        this.tenantAccessGuard = tenantAccessGuard;
    }

    @GetMapping
    public AjaxResult list(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "50") int limit)
    {
        String tenantId = tenantAccessGuard.currentTenantId();
        List<Map<String, Object>> tasks = asyncTaskService.listTasks(tenantId, status, limit);
        return success(Map.of("rows", tasks, "stats", asyncTaskService.getQueueStats()));
    }

    @PostMapping
    public AjaxResult submit(@RequestBody JsonMap body)
    {
        String taskType = body.getString("taskType");
        if (taskType == null || taskType.isBlank())
        {
            return error("taskType is required");
        }
        String taskKey = body.getString("taskKey");
        Map<String, Object> payload = body.getJsonMap("payload");
        Integer maxRetries = body.getInteger("maxRetries");
        Integer priority = body.getInteger("priority");
        return success(asyncTaskService.submitTask(tenantAccessGuard.currentTenantId(), taskType, taskKey, payload, maxRetries, priority));
    }

    @PostMapping("/{taskId}/retry")
    public AjaxResult retryDeadLetter(@PathVariable Long taskId)
    {
        boolean ok = asyncTaskService.retryDeadLetterTask(taskId, tenantAccessGuard.currentTenantId());
        return ok ? success("Task re-queued to PENDING") : error("Task not found or not in DEAD_LETTER/FAILED state for current tenant");
    }
}
