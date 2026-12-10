package org.rin.schedule;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 应用启动完成后把数据库中的定时任务同步到 Quartz。
 */
@Component
public class ScheduleBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ScheduleBootstrap.class);

    @Autowired
    private ReportScheduleService scheduleService;

    @Override
    public void run(ApplicationArguments args) {
        scheduleService.restoreAll();
    }
}
