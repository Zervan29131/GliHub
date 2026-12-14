package com.glihub.ehs.client;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import com.glihub.common.config.GliHubConfig;
import com.glihub.common.utils.json.JsonMap;
import com.glihub.common.utils.json.JsonUtils;
import com.glihub.ehs.resilience.AiCallResilienceGuard;
import com.glihub.system.service.ISysConfigService;

/**
 * FastAPI ai-service 编排网关客户端（Spring RestClient + 复用 JDK HttpClient + 限流/熔断/舱壁隔离/链路追踪透传）
 */
@Component
public class AiServiceClient
{
    private static final Logger log = LoggerFactory.getLogger(AiServiceClient.class);

    private final ISysConfigService sysConfigService;
    private final AiCallResilienceGuard resilienceGuard;
    private final HttpClient httpClient;
    private final RestClient healthRestClient;
    private final RestClient shortGetRestClient;
    private final RestClient postRestClient;

    public AiServiceClient(ISysConfigService sysConfigService, GliHubConfig gliHubConfig,
            AiCallResilienceGuard resilienceGuard)
    {
        this.sysConfigService = sysConfigService;
        this.resilienceGuard = resilienceGuard;
        Objects.requireNonNull(gliHubConfig, "gliHubConfig");
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(2500))
                .build();
        this.healthRestClient = createRestClient(3000);
        this.shortGetRestClient = createRestClient(5000);
        this.postRestClient = createRestClient(Math.max(1000, GliHubConfig.getAiTimeoutMs()));
    }

    private RestClient createRestClient(int readTimeoutMs)
    {
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        return RestClient.builder()
                .requestFactory(requestFactory)
                .build();
    }

    private String currentTraceId()
    {
        String tid = MDC.get("traceId");
        return tid != null && !tid.isBlank() ? tid : "";
    }

    public AiCallResilienceGuard getResilienceGuard()
    {
        return resilienceGuard;
    }

    public boolean isAiEnabled()
    {
        String flag = sysConfigService.selectConfigByKey("ehs.ai.enabled");
        return flag == null || !"false".equalsIgnoreCase(flag.trim());
    }

    public JsonMap fetchHealth()
    {
        if (!isAiEnabled())
        {
            JsonMap disabled = new JsonMap();
            disabled.put("status", "disabled");
            disabled.put("message", "已通过系统参数 ehs.ai.enabled=false 关闭协同服务");
            return disabled;
        }
        return resilienceGuard.executeIdempotentGet(() -> {
            String url = GliHubConfig.getAiServiceUrl() + "/api/v1/health";
            String body = healthRestClient.get()
                    .uri(url)
                    .header("X-Request-Id", currentTraceId())
                    .retrieve()
                    .body(String.class);
            JsonMap obj = JsonUtils.parseObject(body);
            if (obj == null)
            {
                throw new IllegalStateException("Empty AI health response");
            }
            return obj;
        }, () -> {
            JsonMap down = new JsonMap();
            down.put("status", "degraded");
            down.put("breakerState", resilienceGuard.getState().name());
            down.put("message", "AI 微服务离线或处于熔断保护，已自动切换至本地确定性规则模式");
            return down;
        });
    }

    public JsonMap getJsonWithFallback(String apiPath, JsonMap fallback)
    {
        if (!isAiEnabled())
        {
            return fallback;
        }
        return resilienceGuard.executeIdempotentGet(() -> {
            String url = GliHubConfig.getAiServiceUrl() + apiPath;
            String body = shortGetRestClient.get()
                    .uri(url)
                    .header("X-Request-Id", currentTraceId())
                    .retrieve()
                    .body(String.class);
            if (body == null)
            {
                throw new IllegalStateException("Null response from AI service");
            }
            return JsonUtils.parseObjectOrEmpty(body);
        }, () -> {
            log.warn("GET ai-service [{}] 触发熔断/限流/离线降级 (breaker={})", apiPath, resilienceGuard.getState());
            return fallback;
        });
    }

    public JsonMap postJsonWithFallback(String apiPath, Map<String, Object> payload, JsonMap fallback)
    {
        return postJsonWithFallback(apiPath, payload, fallback, false);
    }

    public JsonMap postJsonWithFallback(String apiPath, Map<String, Object> payload, JsonMap fallback,
            boolean backgroundTask)
    {
        if (!isAiEnabled())
        {
            return fallback;
        }
        return resilienceGuard.executePost(backgroundTask, () -> {
            String url = GliHubConfig.getAiServiceUrl() + apiPath;
            String body = postRestClient.post()
                    .uri(url)
                    .header("X-Request-Id", currentTraceId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(JsonUtils.toJsonString(payload))
                    .retrieve()
                    .body(String.class);
            if (body == null)
            {
                throw new IllegalStateException("Null response from AI service POST");
            }
            return JsonUtils.parseObjectOrEmpty(body);
        }, () -> {
            log.warn("调用 ai-service [{}] 触发舱壁/熔断降级 (breaker={})", apiPath, resilienceGuard.getState());
            return fallback;
        });
    }

    public JsonMap postJsonStrictly(String apiPath, Map<String, Object> payload, boolean backgroundTask)
    {
        if (!isAiEnabled())
        {
            throw new IllegalStateException("AI service disabled via ehs.ai.enabled=false");
        }
        if (!resilienceGuard.allowRequest())
        {
            throw new IllegalStateException("AI resilience guard open/rate-limited: " + resilienceGuard.getState());
        }
        String url = GliHubConfig.getAiServiceUrl() + apiPath;
        String body = postRestClient.post()
                .uri(url)
                .header("X-Request-Id", currentTraceId())
                .contentType(MediaType.APPLICATION_JSON)
                .body(JsonUtils.toJsonString(payload))
                .retrieve()
                .body(String.class);
        if (body == null)
        {
            resilienceGuard.onFailure(new IllegalStateException("Empty body"));
            throw new IllegalStateException("Empty AI response for " + apiPath);
        }
        resilienceGuard.onSuccess();
        return JsonUtils.parseObjectOrEmpty(body);
    }

    public void streamSsePost(String apiPath, Map<String, Object> payload, Consumer<String> onDataLine, Runnable onFallback)
    {
        if (!isAiEnabled() || !resilienceGuard.allowRequest())
        {
            onFallback.run();
            return;
        }
        try
        {
            HttpRequest request = HttpRequest.newBuilder(URI.create(GliHubConfig.getAiServiceUrl() + apiPath))
                    .timeout(Duration.ofMillis(Math.max(1000, GliHubConfig.getAiTimeoutMs())))
                    .header("Content-Type", "application/json;charset=UTF-8")
                    .header("Accept", "text/event-stream")
                    .header("X-Request-Id", currentTraceId())
                    .POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJsonString(payload), StandardCharsets.UTF_8))
                    .build();

            HttpResponse<Stream<String>> response = httpClient.send(request, HttpResponse.BodyHandlers.ofLines());
            if (response.statusCode() != 200)
            {
                resilienceGuard.onFailure(new IllegalStateException("SSE HTTP " + response.statusCode()));
                onFallback.run();
                return;
            }
            resilienceGuard.onSuccess();
            try (Stream<String> lines = response.body())
            {
                lines.forEach(line -> {
                    if (line.startsWith("data:"))
                    {
                        onDataLine.accept(line.substring(5).trim());
                    }
                });
            }
        }
        catch (Exception ex)
        {
            resilienceGuard.onFailure(ex);
            log.warn("SSE 流式请求 [{}] 离线降级: {}", apiPath, ex.getMessage());
            onFallback.run();
        }
    }

    public JsonMap emptyListFallback(String key)
    {
        JsonMap obj = new JsonMap();
        obj.put(key, Collections.emptyList());
        obj.put("degraded", true);
        return obj;
    }
}
