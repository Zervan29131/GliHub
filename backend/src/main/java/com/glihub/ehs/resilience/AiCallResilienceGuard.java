package com.glihub.ehs.resilience;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Lightweight P1-03 Fault Tolerance & Bulkhead Guard for remote `ai-service` calls:
 * - Bulkhead concurrency isolation (`aiBulkhead` + separate `asyncAiBulkhead`) so slow AI tasks cannot exhaust core EHS/DB threads under virtual threads
 * - Fixed-window rate limiter
 * - Rolling-failure circuit breaker (`CLOSED -> OPEN -> HALF_OPEN -> CLOSED`)
 * - Controlled retry helper strictly for idempotent GET reads (never blind retry on mutating POSTs)
 */
@Component
public class AiCallResilienceGuard
{
    public enum BreakerState
    {
        CLOSED, OPEN, HALF_OPEN
    }

    private final Semaphore interactiveBulkhead;
    private final Semaphore backgroundBulkhead;

    public AiCallResilienceGuard(
            @Value("${ehs.ai.bulkhead-interactive:8}") int interactivePermits,
            @Value("${ehs.ai.bulkhead-background:4}") int backgroundPermits)
    {
        this.interactiveBulkhead = new Semaphore(Math.max(1, interactivePermits), true);
        this.backgroundBulkhead = new Semaphore(Math.max(1, backgroundPermits), true);
    }

    private final int maxRequestsPerWindow = 60;
    private final long windowMs = 10_000L;
    private final AtomicLong windowStartMs = new AtomicLong(System.currentTimeMillis());
    private final AtomicInteger windowCounter = new AtomicInteger(0);

    private final int failureThreshold = 5;
    private final long openCooldownMs = 15_000L;
    private volatile BreakerState state = BreakerState.CLOSED;
    private final AtomicInteger consecutiveFailures = new AtomicInteger(0);
    private final AtomicLong openedAtMs = new AtomicLong(0L);
    private final AtomicInteger halfOpenProbes = new AtomicInteger(0);

    private final AtomicLong totalRejectedRateLimit = new AtomicLong(0);
    private final AtomicLong totalRejectedCircuitOpen = new AtomicLong(0);
    private final AtomicLong totalRejectedBulkhead = new AtomicLong(0);

    public <T> T executeIdempotentGet(Supplier<T> call, Supplier<T> fallback)
    {
        if (!allowRequest())
        {
            return fallback.get();
        }
        boolean acquired = false;
        try
        {
            acquired = interactiveBulkhead.tryAcquire(500, TimeUnit.MILLISECONDS);
            if (!acquired)
            {
                totalRejectedBulkhead.incrementAndGet();
                return fallback.get();
            }
            Exception lastEx = null;
            for (int attempt = 1; attempt <= 2; attempt++)
            {
                try
                {
                    T res = call.get();
                    onSuccess();
                    return res;
                }
                catch (Exception ex)
                {
                    lastEx = ex;
                    if (attempt == 1)
                    {
                        try
                        {
                            Thread.sleep(60L);
                        }
                        catch (InterruptedException ie)
                        {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                }
            }
            onFailure(lastEx);
            return fallback.get();
        }
        catch (InterruptedException ex)
        {
            Thread.currentThread().interrupt();
            return fallback.get();
        }
        finally
        {
            if (acquired)
            {
                interactiveBulkhead.release();
            }
        }
    }

    public <T> T executePost(boolean backgroundTask, Supplier<T> call, Supplier<T> fallback)
    {
        if (!allowRequest())
        {
            return fallback.get();
        }
        Semaphore bulkhead = backgroundTask ? backgroundBulkhead : interactiveBulkhead;
        boolean acquired = false;
        try
        {
            acquired = bulkhead.tryAcquire(backgroundTask ? 1000 : 500, TimeUnit.MILLISECONDS);
            if (!acquired)
            {
                totalRejectedBulkhead.incrementAndGet();
                return fallback.get();
            }
            T res = call.get();
            onSuccess();
            return res;
        }
        catch (Exception ex)
        {
            onFailure(ex);
            return fallback.get();
        }
        finally
        {
            if (acquired)
            {
                bulkhead.release();
            }
        }
    }

    public boolean allowRequest()
    {
        long now = System.currentTimeMillis();
        long start = windowStartMs.get();
        if (now - start >= windowMs)
        {
            if (windowStartMs.compareAndSet(start, now))
            {
                windowCounter.set(0);
            }
        }
        if (windowCounter.incrementAndGet() > maxRequestsPerWindow)
        {
            totalRejectedRateLimit.incrementAndGet();
            return false;
        }

        if (state == BreakerState.OPEN)
        {
            if ((now - openedAtMs.get()) >= openCooldownMs)
            {
                state = BreakerState.HALF_OPEN;
                halfOpenProbes.set(0);
            }
            else
            {
                totalRejectedCircuitOpen.incrementAndGet();
                return false;
            }
        }
        if (state == BreakerState.HALF_OPEN && halfOpenProbes.incrementAndGet() > 2)
        {
            totalRejectedCircuitOpen.incrementAndGet();
            return false;
        }
        return true;
    }

    public void onSuccess()
    {
        consecutiveFailures.set(0);
        if (state != BreakerState.CLOSED)
        {
            state = BreakerState.CLOSED;
        }
    }

    public void onFailure(Exception ex)
    {
        int fails = consecutiveFailures.incrementAndGet();
        if (state == BreakerState.HALF_OPEN || fails >= failureThreshold)
        {
            state = BreakerState.OPEN;
            openedAtMs.set(System.currentTimeMillis());
        }
    }

    public BreakerState getState()
    {
        return state;
    }

    public int getConsecutiveFailures()
    {
        return consecutiveFailures.get();
    }

    public int getInteractiveAvailablePermits()
    {
        return interactiveBulkhead.availablePermits();
    }

    public int getBackgroundAvailablePermits()
    {
        return backgroundBulkhead.availablePermits();
    }

    public long getTotalRejectedRateLimit()
    {
        return totalRejectedRateLimit.get();
    }

    public long getTotalRejectedCircuitOpen()
    {
        return totalRejectedCircuitOpen.get();
    }

    public long getTotalRejectedBulkhead()
    {
        return totalRejectedBulkhead.get();
    }

    /** Test/admin recovery helper to close circuit immediately when AI service recovers. */
    public void resetBreaker()
    {
        consecutiveFailures.set(0);
        state = BreakerState.CLOSED;
        openedAtMs.set(0L);
        halfOpenProbes.set(0);
        windowCounter.set(0);
    }
}
