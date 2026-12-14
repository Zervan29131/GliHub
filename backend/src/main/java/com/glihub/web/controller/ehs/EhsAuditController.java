package com.glihub.web.controller.ehs;

import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.glihub.common.core.controller.BaseController;
import com.glihub.common.core.domain.AjaxResult;
import com.glihub.ehs.security.TenantAccessGuard;
import com.glihub.ehs.service.EhsAuditService;

/**
 * P1-04 Append-Only Tamper-Evident Audit Log Query & Integrity Verification Controller.
 */
@RestController
@RequestMapping("/ehs/audit")
public class EhsAuditController extends BaseController
{
    private final EhsAuditService auditService;
    private final TenantAccessGuard tenantAccessGuard;

    public EhsAuditController(EhsAuditService auditService, TenantAccessGuard tenantAccessGuard)
    {
        this.auditService = auditService;
        this.tenantAccessGuard = tenantAccessGuard;
    }

    @GetMapping("/logs")
    public AjaxResult listLogs(@RequestParam(defaultValue = "50") int limit)
    {
        return success(auditService.listAuditLogs(tenantAccessGuard.currentTenantId(), limit));
    }

    @GetMapping("/verify-chain")
    public AjaxResult verifyChain(@RequestParam(required = false) String tenantId)
    {
        String target = (tenantId != null && !tenantId.isBlank()) ? tenantId : tenantAccessGuard.currentTenantId();
        tenantAccessGuard.requireTenantMatch(target, "audit_chain=" + target);
        Map<String, Object> res = auditService.verifyHashChain(target);
        return success(res);
    }
}
