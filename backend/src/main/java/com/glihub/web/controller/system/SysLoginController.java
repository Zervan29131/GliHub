package com.glihub.web.controller.system;

import java.util.List;
import java.util.Set;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import com.glihub.common.constant.Constants;
import com.glihub.common.core.domain.AjaxResult;
import com.glihub.common.core.domain.entity.SysMenu;
import com.glihub.common.core.domain.entity.SysUser;
import com.glihub.common.core.domain.model.LoginBody;
import com.glihub.common.utils.SecurityUtils;
import com.glihub.framework.web.service.SysLoginService;
import com.glihub.framework.web.service.SysPermissionService;
import com.glihub.system.service.ISysMenuService;

/**
 * 登录验证
 * 
 * @author glihub
 */
@RestController
public class SysLoginController
{
    private final SysLoginService loginService;
    private final ISysMenuService menuService;
    private final SysPermissionService permissionService;

    public SysLoginController(
            SysLoginService loginService,
            ISysMenuService menuService,
            SysPermissionService permissionService)
    {
        this.loginService = loginService;
        this.menuService = menuService;
        this.permissionService = permissionService;
    }

    /**
     * 登录方法
     * 
     * @param loginBody 登录信息
     * @return 结果
     */
    @PostMapping("/login")
    public AjaxResult login(@RequestBody LoginBody loginBody)
    {
        AjaxResult ajax = AjaxResult.success();
        // 生成令牌
        String token = loginService.login(loginBody.getUsername(), loginBody.getPassword(), loginBody.getCode(),
                loginBody.getUuid());
        ajax.put(Constants.TOKEN, token);
        return ajax;
    }

    /**
     * 获取用户信息
     * 
     * @return 用户信息
     */
    @GetMapping("getInfo")
    public AjaxResult getInfo()
    {
        SysUser user = SecurityUtils.getLoginUser().getUser();
        // 角色集合
        Set<String> roles = permissionService.getRolePermission(user);
        // 权限集合
        Set<String> permissions = permissionService.getMenuPermission(user);
        AjaxResult ajax = AjaxResult.success();
        ajax.put("user", user);
        ajax.put("roles", roles);
        ajax.put("permissions", permissions);
        return ajax;
    }

    /**
     * 获取路由信息
     * 
     * @return 路由信息
     */
    @GetMapping("getRouters")
    public AjaxResult getRouters()
    {
        Long userId = SecurityUtils.getUserId();
        List<SysMenu> menus = menuService.selectMenuTreeByUserId(userId);
        return AjaxResult.success(menuService.buildMenus(menus));
    }
}
