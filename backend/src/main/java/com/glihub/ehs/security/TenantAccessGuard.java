package com.glihub.ehs.security;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import com.glihub.common.core.domain.model.LoginUser;
import com.glihub.common.utils.SecurityUtils;

/**
 * P1-06 Progressive Multi-Tenant & Department Boundary Enforcement Guard.
 * Preserves single-enterprise default (`default-enterprise`) compatibility while preventing
 * IDOR, cross-tenant data leakage, legacy record misattribution, and edge dept spoofing.
 */
@Component
public class TenantAccessGuard
{
    public static final String DEFAULT_TENANT = "default-enterprise";
    public static final String SHARED_REGULATION_TENANT = "SHARED_REGULATION";
    public static final String UNASSIGNED_LEGACY_TENANT = "UNASSIGNED_LEGACY";

    private final JdbcTemplate jdbcTemplate;

    public TenantAccessGuard(JdbcTemplate jdbcTemplate)
    {
        this.jdbcTemplate = jdbcTemplate;
    }

    public boolean hasAuthenticatedUser()
    {
        try
        {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            return auth != null && auth.isAuthenticated()
                    && auth.getName() != null && !"anonymousUser".equals(auth.getName());
        }
        catch (Exception ex)
        {
            return false;
        }
    }

    public String currentTenantId()
    {
        try
        {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getName()))
            {
                return DEFAULT_TENANT;
            }
            if (auth.getPrincipal() instanceof LoginUser lu)
            {
                return resolveTenantForUser(lu.getUserId(), lu.getDeptId());
            }
            String username = auth.getName();
            if (username != null && !username.isBlank())
            {
                List<String> rows = jdbcTemplate.queryForList(
                        "SELECT tenant_id FROM sys_user WHERE user_name = ? LIMIT 1", String.class, username);
                if (!rows.isEmpty() && rows.get(0) != null && !rows.get(0).isBlank()
                        && !UNASSIGNED_LEGACY_TENANT.equals(rows.get(0)))
                {
                    return rows.get(0);
                }
            }
            return DEFAULT_TENANT;
        }
        catch (Exception ex)
        {
            return DEFAULT_TENANT;
        }
    }

    public boolean isSuperAdmin()
    {
        try
        {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth == null || !auth.isAuthenticated())
            {
                return false;
            }
            if (auth.getPrincipal() instanceof LoginUser lu && SecurityUtils.isAdmin(lu.getUserId()))
            {
                return true;
            }
            return auth.getAuthorities().stream().anyMatch(a ->
                    "ROLE_ADMIN".equalsIgnoreCase(a.getAuthority()) || "admin".equalsIgnoreCase(a.getAuthority()));
        }
        catch (Exception ex)
        {
            return false;
        }
    }

    public String resolveTenantForUser(Long userId, Long deptId)
    {
        if (userId != null)
        {
            List<String> rows = jdbcTemplate.queryForList(
                    "SELECT tenant_id FROM sys_user WHERE user_id = ? LIMIT 1", String.class, userId);
            if (!rows.isEmpty() && rows.get(0) != null && !rows.get(0).isBlank()
                    && !UNASSIGNED_LEGACY_TENANT.equals(rows.get(0)))
            {
                return rows.get(0);
            }
        }
        if (deptId != null)
        {
            List<String> rows = jdbcTemplate.queryForList(
                    "SELECT tenant_id FROM sys_dept WHERE dept_id = ? LIMIT 1", String.class, deptId);
            if (!rows.isEmpty() && rows.get(0) != null && !rows.get(0).isBlank()
                    && !UNASSIGNED_LEGACY_TENANT.equals(rows.get(0)))
            {
                return rows.get(0);
            }
        }
        return DEFAULT_TENANT;
    }

    public String resolveTenantForDept(Long deptId)
    {
        if (deptId == null)
        {
            return currentTenantId();
        }
        List<String> rows = jdbcTemplate.queryForList(
                "SELECT tenant_id FROM sys_dept WHERE dept_id = ? LIMIT 1", String.class, deptId);
        if (rows.isEmpty() || rows.get(0) == null || rows.get(0).isBlank())
        {
            return currentTenantId();
        }
        return rows.get(0);
    }

    public void requireTenantMatch(String resourceTenantId, String resourceDesc)
    {
        if (SHARED_REGULATION_TENANT.equalsIgnoreCase(resourceTenantId))
        {
            return;
        }
        String current = currentTenantId();
        if (resourceTenantId == null || resourceTenantId.isBlank() || UNASSIGNED_LEGACY_TENANT.equals(resourceTenantId))
        {
            if (isSuperAdmin())
            {
                return;
            }
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Legacy unassigned resource [" + resourceDesc + "] requires administrator attribution");
        }
        if (!current.equals(resourceTenantId))
        {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Cross-tenant access denied for [" + resourceDesc + "]");
        }
    }

    public void requireDeptInCurrentTenant(Long deptId)
    {
        if (deptId == null)
        {
            return;
        }
        String deptTenant = resolveTenantForDept(deptId);
        requireTenantMatch(deptTenant, "dept=" + deptId);
    }

    public String resolveEdgeNodeTenant(String nodeCode)
    {
        if (nodeCode == null || nodeCode.isBlank())
        {
            return UNASSIGNED_LEGACY_TENANT;
        }
        List<String> rows = jdbcTemplate.queryForList(
                "SELECT tenant_id FROM ehs_edge_node WHERE node_code = ? LIMIT 1", String.class, nodeCode);
        if (rows.isEmpty() || rows.get(0) == null || rows.get(0).isBlank())
        {
            return DEFAULT_TENANT;
        }
        return rows.get(0);
    }

    public void assertEdgeDeptAuthorized(String nodeCode, Long targetDeptId)
    {
        if (targetDeptId == null)
        {
            return;
        }
        String nodeTenant = resolveEdgeNodeTenant(nodeCode);
        List<String> deptRows = jdbcTemplate.queryForList(
                "SELECT tenant_id FROM sys_dept WHERE dept_id = ? LIMIT 1", String.class, targetDeptId);
        if (deptRows.isEmpty())
        {
            return;
        }
        String deptTenant = deptRows.get(0);
        if (deptTenant != null && !UNASSIGNED_LEGACY_TENANT.equals(nodeTenant) && !nodeTenant.equals(deptTenant))
        {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Cross-tenant department spoofing blocked for edge node " + nodeCode + " -> dept " + targetDeptId);
        }
    }
}
