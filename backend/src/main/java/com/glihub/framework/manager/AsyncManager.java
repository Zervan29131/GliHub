package com.glihub.framework.manager;

import java.util.TimerTask;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import com.glihub.common.utils.Threads;
import com.glihub.common.utils.spring.SpringUtils;

/**
 * 异步任务管理器
 * 
 * @author glihub
 */
public class AsyncManager
{
    /**
     * 操作延迟10毫秒
     */
    private final int OPERATE_DELAY_TIME = 10;

    /**
     * 异步操作任务调度线程池（延迟解析，避免类加载静态初始化期拉取 Spring Bean）
     */
    private volatile ScheduledExecutorService executor;

    /**
     * 单例模式
     */
    private AsyncManager(){}

    private static final AsyncManager me = new AsyncManager();

    public static AsyncManager me()
    {
        return me;
    }

    private ScheduledExecutorService getExecutor()
    {
        ScheduledExecutorService exec = this.executor;
        if (exec == null)
        {
            synchronized (this)
            {
                exec = this.executor;
                if (exec == null)
                {
                    exec = SpringUtils.getBean("scheduledExecutorService");
                    this.executor = exec;
                }
            }
        }
        return exec;
    }

    /**
     * 执行任务
     * 
     * @param task 任务
     */
    public void execute(TimerTask task)
    {
        getExecutor().schedule(task, OPERATE_DELAY_TIME, TimeUnit.MILLISECONDS);
    }

    /**
     * 停止任务线程池
     */
    public void shutdown()
    {
        ScheduledExecutorService exec = this.executor;
        if (exec != null)
        {
            Threads.shutdownAndAwaitTermination(exec);
        }
    }
}
