package org.rin.schedule;

import org.rin.config.AgentProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.ThreadPoolExecutor;

/**
 * 定时任务专用执行线程池。
 *
 * <p>Quartz 的 {@code SimpleThreadPool} 只负责触发 Job；报表取数、POI 回填
 * 等耗时操作统一提交到本线程池，避免长时间任务占满 Quartz 调度线程，
 * 从而提高多任务并发执行能力。</p>
 */
@Configuration
public class ScheduleExecutorConfig {

    public static final String EXECUTOR_BEAN_NAME = "reportScheduleExecutor";

    @Bean(name = EXECUTOR_BEAN_NAME)
    public ThreadPoolTaskExecutor reportScheduleExecutor(AgentProperties properties) {
        AgentProperties.ScheduleExecutor config = properties.getSchedule().getExecutor();
        int corePoolSize = positive(config.getCorePoolSize(), 8);
        int maxPoolSize = Math.max(corePoolSize, positive(config.getMaxPoolSize(), 16));
        int queueCapacity = positive(config.getQueueCapacity(), 100);

        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(corePoolSize);
        executor.setMaxPoolSize(maxPoolSize);
        executor.setQueueCapacity(queueCapacity);
        executor.setKeepAliveSeconds(positive(config.getKeepAliveSeconds(), 60));
        executor.setThreadNamePrefix(defaultValue(config.getThreadNamePrefix(),
                "report-schedule-"));
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(positive(config.getAwaitTerminationSeconds(), 60));
        return executor;
    }

    private static int positive(Integer value, int fallback) {
        return value == null || value <= 0 ? fallback : value;
    }

    private static String defaultValue(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
