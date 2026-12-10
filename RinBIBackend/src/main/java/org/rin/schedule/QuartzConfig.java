package org.rin.schedule;

import org.quartz.spi.TriggerFiredBundle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.boot.autoconfigure.quartz.SchedulerFactoryBeanCustomizer;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.scheduling.quartz.SpringBeanJobFactory;

import javax.sql.DataSource;

/**
 * Quartz 集成配置。
 *
 * <p>Quartz 的 Job 由 Quartz 自行实例化，默认不会注入 Spring Bean；这里使用
 * 自定义 JobFactory 在实例化后执行 Spring 自动装配，让 {@link ReportScheduleJob}
 * 可以注入 {@link ReportScheduleRunner}。</p>
 *
 * <p>PostgreSQL 的 Quartz 表结构同样放在元数据库中，这里在调度器创建前
 * 执行一次幂等 DDL，确保表一定存在；application-dev.yml 中的
 * {@code spring.sql.init} 也会执行同一份脚本，重复执行是安全的。</p>
 */
@Configuration
public class QuartzConfig {

    private static final Logger log = LoggerFactory.getLogger(QuartzConfig.class);

    @Bean
    public SchedulerFactoryBeanCustomizer rinbiQuartzCustomizer(
            ApplicationContext applicationContext, ObjectProvider<DataSource> dataSourceProvider) {
        return schedulerFactoryBean -> {
            schedulerFactoryBean.setJobFactory(new AutowireCapableJobFactory(
                    applicationContext.getAutowireCapableBeanFactory()));
            DataSource dataSource = dataSourceProvider.getIfAvailable();
            if (dataSource != null) {
                try {
                    ResourceDatabasePopulator populator = new ResourceDatabasePopulator(
                            new ClassPathResource("db/quartz-schema.sql"));
                    populator.execute(dataSource);
                } catch (RuntimeException e) {
                    log.error("初始化 Quartz 表结构失败", e);
                    throw e;
                }
            }
        };
    }

    /**
     * Quartz 默认的 SpringBeanJobFactory 不会注入字段；这里在实例化后执行
     * Spring 自动装配，让 ReportScheduleJob 能拿到 ReportScheduleRunner。
     */
    private static final class AutowireCapableJobFactory extends SpringBeanJobFactory {

        private final AutowireCapableBeanFactory beanFactory;

        private AutowireCapableJobFactory(AutowireCapableBeanFactory beanFactory) {
            this.beanFactory = beanFactory;
        }

        @Override
        protected Object createJobInstance(TriggerFiredBundle bundle) throws Exception {
            Object job = super.createJobInstance(bundle);
            beanFactory.autowireBean(job);
            return job;
        }
    }
}
