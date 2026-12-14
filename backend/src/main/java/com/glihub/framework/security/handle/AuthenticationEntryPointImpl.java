package com.glihub.framework.security.handle;

import java.io.IOException;
import java.io.Serializable;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;
import com.glihub.common.constant.HttpStatus;
import com.glihub.common.core.domain.AjaxResult;
import com.glihub.common.utils.ServletUtils;
import com.glihub.common.utils.StringUtils;
import com.glihub.common.utils.json.JsonUtils;

/**
 * 认证失败处理类 返回未授权
 * 
 * @author glihub
 */
@Component
public class AuthenticationEntryPointImpl implements AuthenticationEntryPoint, Serializable
{
    private static final long serialVersionUID = -8970718410437077606L;

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException e)
            throws IOException
    {
        int code = HttpStatus.UNAUTHORIZED;
        String msg = StringUtils.format("请求访问：{}，认证失败，无法访问系统资源", request.getRequestURI());
        AjaxResult result = AjaxResult.error(code, msg);
        String traceId = MDC.get("traceId");
        if (traceId != null && !traceId.isBlank())
        {
            result.put("traceId", traceId);
        }
        ServletUtils.renderString(response, JsonUtils.toJsonString(result));
    }
}
