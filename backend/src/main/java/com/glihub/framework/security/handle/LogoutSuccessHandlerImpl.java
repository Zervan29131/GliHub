package com.glihub.framework.security.handle;

import java.io.IOException;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.logout.LogoutSuccessHandler;
import org.springframework.stereotype.Component;
import com.glihub.common.constant.Constants;
import com.glihub.common.utils.json.JsonUtils;
import com.glihub.common.core.domain.AjaxResult;
import com.glihub.common.core.domain.model.LoginUser;
import com.glihub.common.utils.MessageUtils;
import com.glihub.common.utils.ServletUtils;
import com.glihub.common.utils.StringUtils;
import com.glihub.framework.manager.AsyncManager;
import com.glihub.framework.manager.factory.AsyncFactory;
import com.glihub.framework.web.service.TokenService;

/**
 * 自定义退出处理类 返回成功
 * 
 * @author glihub
 */
@Component
public class LogoutSuccessHandlerImpl implements LogoutSuccessHandler
{
    private final TokenService tokenService;

    public LogoutSuccessHandlerImpl(TokenService tokenService)
    {
        this.tokenService = tokenService;
    }

    /**
     * 退出处理
     * 
     * @return
     */
    @Override
    public void onLogoutSuccess(HttpServletRequest request, HttpServletResponse response, Authentication authentication)
            throws IOException, ServletException
    {
        LoginUser loginUser = tokenService.getLoginUser(request);
        if (StringUtils.isNotNull(loginUser))
        {
            String userName = loginUser.getUsername();
            // 删除用户缓存记录
            tokenService.delLoginUser(loginUser.getToken());
            // 记录用户退出日志
            AsyncManager.me().execute(AsyncFactory.recordLogininfor(userName, Constants.LOGOUT, MessageUtils.message("user.logout.success")));
        }
        ServletUtils.renderString(response, JsonUtils.toJsonString(AjaxResult.success(MessageUtils.message("user.logout.success"))));
    }
}
