package com.glihub.web.controller.ehs;

import java.util.Map;
import org.springframework.web.bind.annotation.*;
import com.glihub.common.core.controller.BaseController;
import com.glihub.common.core.domain.AjaxResult;
import com.glihub.ehs.service.EhsClosedLoopService;

@RestController
@RequestMapping("/ehs/plugins")
public class EhsAiPluginController extends BaseController
{
    private final EhsClosedLoopService closedLoopService;

    public EhsAiPluginController(EhsClosedLoopService closedLoopService)
    {
        this.closedLoopService = closedLoopService;
    }

    @GetMapping
    public AjaxResult listPlugins()
    {
        return success(closedLoopService.listAiPlugins());
    }

    @PostMapping("/{pluginId}/toggle")
    public AjaxResult togglePlugin(@PathVariable String pluginId, @RequestBody Map<String, Object> req)
    {
        return success(closedLoopService.toggleAiPlugin(pluginId, req));
    }

    @PostMapping("/profile")
    public AjaxResult switchPrecisionProfile(@RequestBody Map<String, Object> req)
    {
        return success(closedLoopService.switchPrecisionProfile(req));
    }

    @PostMapping("/open-vocab")
    public AjaxResult testOpenVocab(@RequestBody Map<String, Object> req)
    {
        return success(closedLoopService.testOpenVocab(req));
    }
}
