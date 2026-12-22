package com.bookstore.metrics;

import java.util.concurrent.ThreadPoolExecutor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
public class NotificationExecutorMonitor {

    private final ThreadPoolTaskExecutor taskExecutor;

    public NotificationExecutorMonitor(@Qualifier("notificationExecutor") ThreadPoolTaskExecutor taskExecutor) {
        this.taskExecutor = taskExecutor;
    }

    // schedule executor statistics every 5 seconds
    @Scheduled(fixedDelay = 5000)
    public void monitorExecutorStatistics() {
        ThreadPoolExecutor pool =
                taskExecutor.getThreadPoolExecutor();

                log.info("""
                
                ===== Notification Executor Statistics =====
                Core Pool Size      : {}
                Maximum Pool Size   : {}
                Current Pool Size   : {}
                Active Threads      : {}
                Queued Tasks        : {}
                Remaining Capacity  : {}
                Completed Tasks     : {}
                Largest Pool Size   : {}
                ============================================
                """,
                pool.getCorePoolSize(),
                pool.getMaximumPoolSize(),
                pool.getPoolSize(),
                pool.getActiveCount(),
                pool.getQueue().size(),
                pool.getQueue().remainingCapacity(),
                pool.getCompletedTaskCount(),
                pool.getLargestPoolSize()
        );


    }
}
