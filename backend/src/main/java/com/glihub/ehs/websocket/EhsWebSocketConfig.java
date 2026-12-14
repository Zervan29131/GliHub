package com.glihub.ehs.websocket;

import java.net.URI;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.util.MultiValueMap;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;
import com.glihub.common.core.domain.model.LoginUser;
import com.glihub.common.utils.json.JsonMap;
import com.glihub.common.utils.json.JsonUtils;
import com.glihub.ehs.security.TenantAccessGuard;
import com.glihub.framework.web.service.TokenService;

/**
 * EHS 实时视觉告警与工单状态广播通道 (/ws/alerts) - P1-06 Authenticated & Tenant-Isolated
 */
@Configuration
@EnableWebSocket
public class EhsWebSocketConfig implements WebSocketConfigurer
{
    private static final Logger log = LoggerFactory.getLogger(EhsWebSocketConfig.class);
    private static final Set<WebSocketSession> SESSIONS = new CopyOnWriteArraySet<>();

    private final TokenService tokenService;
    private final TenantAccessGuard tenantAccessGuard;

    public EhsWebSocketConfig(TokenService tokenService, TenantAccessGuard tenantAccessGuard)
    {
        this.tokenService = tokenService;
        this.tenantAccessGuard = tenantAccessGuard;
    }

    @Bean
    public AlertSocketHandler alertSocketHandler()
    {
        return new AlertSocketHandler();
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry)
    {
        registry.addHandler(alertSocketHandler(), "/ws/alerts")
                .addInterceptors(new TenantWebSocketHandshakeInterceptor(tokenService, tenantAccessGuard))
                .setAllowedOriginPatterns("*");
    }

    public static void broadcastEvent(String eventType, Object data)
    {
        String tenantId = TenantAccessGuard.DEFAULT_TENANT;
        if (data != null)
        {
            try
            {
                JsonMap parsed = JsonUtils.convertValue(data, JsonMap.class);
                Object tid = parsed != null ? parsed.get("tenantId") : null;
                if (tid != null && !String.valueOf(tid).isBlank())
                {
                    tenantId = String.valueOf(tid);
                }
            }
            catch (Exception ignored) {}
        }
        broadcastTenantEvent(tenantId, eventType, data);
    }

    public static void broadcastTenantEvent(String tenantId, String eventType, Object data)
    {
        if (SESSIONS.isEmpty())
        {
            return;
        }
        String targetTenant = (tenantId == null || tenantId.isBlank()) ? TenantAccessGuard.DEFAULT_TENANT : tenantId;
        java.util.Map<String, Object> msg = new java.util.HashMap<>();
        msg.put("event", eventType);
        msg.put("tenantId", targetTenant);
        msg.put("timestamp", System.currentTimeMillis());
        msg.put("data", data);
        TextMessage payload = new TextMessage(JsonUtils.toJsonString(msg));
        for (WebSocketSession session : SESSIONS)
        {
            if (session.isOpen())
            {
                Object sessTenant = session.getAttributes().get("tenantId");
                if (sessTenant == null || !targetTenant.equals(String.valueOf(sessTenant)))
                {
                    continue;
                }
                try
                {
                    session.sendMessage(payload);
                }
                catch (Exception ex)
                {
                    log.debug("跳过失效告警会话: {}", ex.getMessage());
                }
            }
        }
    }

    public static class TenantWebSocketHandshakeInterceptor implements HandshakeInterceptor
    {
        private final TokenService tokenService;
        private final TenantAccessGuard tenantAccessGuard;

        public TenantWebSocketHandshakeInterceptor(TokenService tokenService, TenantAccessGuard tenantAccessGuard)
        {
            this.tokenService = tokenService;
            this.tenantAccessGuard = tenantAccessGuard;
        }

        @Override
        public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                WebSocketHandler wsHandler, Map<String, Object> attributes)
        {
            URI uri = request.getURI();
            MultiValueMap<String, String> params = UriComponentsBuilder.fromUri(uri).build().getQueryParams();
            String token = params.getFirst("token");
            if (token == null || token.isBlank())
            {
                token = request.getHeaders().getFirst("Authorization");
            }
            LoginUser lu = tokenService.getLoginUserFromToken(token);
            if (lu == null)
            {
                response.setStatusCode(HttpStatus.UNAUTHORIZED);
                return false;
            }
            String tenantId = tenantAccessGuard.resolveTenantForUser(lu.getUserId(), lu.getDeptId());
            attributes.put("tenantId", tenantId);
            attributes.put("userId", lu.getUserId());
            return true;
        }

        @Override
        public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                WebSocketHandler wsHandler, Exception exception)
        {
        }
    }

    public static class AlertSocketHandler extends TextWebSocketHandler
    {
        @Override
        public void afterConnectionEstablished(WebSocketSession session)
        {
            SESSIONS.add(session);
        }

        @Override
        public void afterConnectionClosed(WebSocketSession session, CloseStatus status)
        {
            SESSIONS.remove(session);
        }
    }
}
