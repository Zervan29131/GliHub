package com.glihub.framework.manager;

import java.util.concurrent.ScheduledExecutorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import com.glihub.common.utils.Threads;
import jakarta.annotation.PreDestroy;

/**
 * 确保应用退出时能关闭后台线程
 *
 * @author glihub
 */
@Component
public class ShutdownManager
{
    private static final Logger logger = LoggerFactory.getLogger("sys-user");

    private final ScheduledExecutorService scheduledExecutorService;

    public ShutdownManager(@Qualifier("scheduledExecutorService") ScheduledExecutorService scheduledExecutorService)
    {
        this.scheduledExecutorService = scheduledExecutorService;
    }

    @PreDestroy
    public void destroy()
    {
        shutdownAsyncManager();
    }

    /**
     * 停止异步执行任务
     */
    private void shutdownAsyncManager()
    {
        try
        {
            logger.info("====关闭后台任务任务线程池====");
            AsyncManager.me().shutdown();
            Threads.shutdownAndAwaitTermination(scheduledExecutorService);
        }
        catch (Exception e)
        {
            logger.error(e.getMessage(), e);
        }
    }
}
