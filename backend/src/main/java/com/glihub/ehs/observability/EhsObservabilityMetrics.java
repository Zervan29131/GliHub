package com.glihub.ehs.observability;

import java.io.File;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import com.glihub.common.config.GliHubConfig;
import com.glihub.ehs.resilience.AiCallResilienceGuard;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;

/**
 * P1-05 Low-Cardinality Business & Infrastructure Prometheus Gauges.
 * Registers operational metrics onto Micrometer `/actuator/prometheus` without dynamic high-cardinality labels.
 */
@Component
public class EhsObservabilityMetrics
{
    private final MeterRegistry meterRegistry;
    private final JdbcTemplate jdbcTemplate;
    private final AiCallResilienceGuard resilienceGuard;

    public EhsObservabilityMetrics(
            MeterRegistry meterRegistry,
            JdbcTemplate jdbcTemplate,
            AiCallResilienceGuard resilienceGuard)
    {
        this.meterRegistry = meterRegistry;
        this.jdbcTemplate = jdbcTemplate;
        this.resilienceGuard = resilienceGuard;
    }

    @PostConstruct
    public void registerGauges()
    {
        Gauge.builder("glihub_ai_breaker_state", this, m -> {
            return switch (m.resilienceGuard.getState())
            {
                case CLOSED -> 0.0;
                case HALF_OPEN -> 1.0;
                case OPEN -> 2.0;
            };
        }).description("AI circuit breaker state (0=CLOSED, 1=HALF_OPEN, 2=OPEN)").register(meterRegistry);

        Gauge.builder("glihub_ai_bulkhead_available_permits", resilienceGuard,
                g -> g.getInteractiveAvailablePermits()).tag("pool", "interactive").register(meterRegistry);
        Gauge.builder("glihub_ai_bulkhead_available_permits", resilienceGuard,
                g -> g.getBackgroundAvailablePermits()).tag("pool", "background").register(meterRegistry);
        Gauge.builder("glihub_ai_rejected_requests", resilienceGuard,
                AiCallResilienceGuard::getTotalRejectedRateLimit).tag("reason", "rate_limit").register(meterRegistry);
        Gauge.builder("glihub_ai_rejected_requests", resilienceGuard,
                AiCallResilienceGuard::getTotalRejectedCircuitOpen).tag("reason", "circuit_open").register(meterRegistry);
        Gauge.builder("glihub_ai_rejected_requests", resilienceGuard,
                AiCallResilienceGuard::getTotalRejectedBulkhead).tag("reason", "bulkhead").register(meterRegistry);

        Gauge.builder("glihub_async_tasks", this, m -> m.querySingleLong(
                "SELECT COUNT(*) FROM ehs_async_task WHERE status = 'PENDING'"))
                .tag("status", "pending").register(meterRegistry);
        Gauge.builder("glihub_async_tasks", this, m -> m.querySingleLong(
                "SELECT COUNT(*) FROM ehs_async_task WHERE status = 'RUNNING'"))
                .tag("status", "running").register(meterRegistry);
        Gauge.builder("glihub_async_tasks", this, m -> m.querySingleLong(
                "SELECT COUNT(*) FROM ehs_async_task WHERE status = 'DEAD_LETTER'"))
                .tag("status", "dead_letter").register(meterRegistry);

        Gauge.builder("glihub_edge_nodes", this, m -> m.querySingleLong(
                "SELECT COUNT(*) FROM ehs_edge_node WHERE online_status = 'ONLINE'"))
                .tag("status", "online").register(meterRegistry);
        Gauge.builder("glihub_edge_nodes", this, m -> m.querySingleLong(
                "SELECT COUNT(*) FROM ehs_edge_node WHERE online_status != 'ONLINE'"))
                .tag("status", "offline").register(meterRegistry);

        Gauge.builder("glihub_edge_dlq_pending", this, m -> m.querySingleLong(
                "SELECT COUNT(*) FROM ehs_edge_ingest_dlq WHERE dlq_status = 'PENDING_COMPENSATION'"))
                .register(meterRegistry);

        Gauge.builder("glihub_edge_ota_failures", this, m -> m.querySingleLong(
                "SELECT COUNT(*) FROM ehs_edge_ota_task WHERE ota_status IN ('FAILED', 'ROLLED_BACK')"))
                .register(meterRegistry);

        Gauge.builder("glihub_alerts_unacked_count", this, m -> m.querySingleLong(
                "SELECT COUNT(*) FROM ehs_vision_alert WHERE handle_status = 'PENDING'"))
                .register(meterRegistry);

        Gauge.builder("glihub_alerts_oldest_unacked_age_seconds", this, m -> m.querySingleDouble(
                "SELECT COALESCE(EXTRACT(EPOCH FROM (CURRENT_TIMESTAMP - MIN(create_time))), 0) FROM ehs_vision_alert WHERE handle_status = 'PENDING'"))
                .register(meterRegistry);

        Gauge.builder("glihub_data_disk_free_bytes", this, m -> {
            File f = new File(GliHubConfig.getModelsDir()).getParentFile();
            return f != null && f.exists() ? (double) f.getUsableSpace() : (double) new File(".").getUsableSpace();
        }).register(meterRegistry);
    }

    private double querySingleLong(String sql)
    {
        try
        {
            Long val = jdbcTemplate.queryForObject(sql, Long.class);
            return val != null ? val.doubleValue() : 0.0;
        }
        catch (Exception ex)
        {
            return 0.0;
        }
    }

    private double querySingleDouble(String sql)
    {
        try
        {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql);
            if (rows.isEmpty()) return 0.0;
            Object v = rows.get(0).values().iterator().next();
            return v instanceof Number n ? n.doubleValue() : 0.0;
        }
        catch (Exception ex)
        {
            return 0.0;
        }
    }
}
