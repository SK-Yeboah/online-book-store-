package com.bookstore.config;

import java.util.concurrent.ThreadPoolExecutor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
@EnableAsync
@EnableScheduling
public class AsyncConfig {


    @Bean
    public ThreadPoolTaskExecutor notificationExecutor() {
    
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();

        //Number of core worker threads
        executor.setCorePoolSize(5);

        //Number of maximum worker threads
        executor.setMaxPoolSize(20);

        //Queue capacity
        executor.setQueueCapacity(100);

        //remove additional idle after 60 seconds
        executor.setKeepAliveSeconds(60);

        // execute the tasks on the calling thread when saturated
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());

        // allow queued tasks to be executed during graceful shutdown
        executor.setWaitForTasksToCompleteOnShutdown(true);

        // wait 30 seconds for task to complete gracefully
        executor.setAwaitTerminationSeconds(30);

        return executor;
    
    }
    
}
