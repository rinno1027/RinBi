package org.rin.schedule;

import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Quartz 报表导出任务。
 *
 * <p>Quartz 的 SimpleThreadPool 只负责触发本 Job；{@link ReportScheduleRunner}
 * 会把实际执行提交到专用线程池 {@code reportScheduleExecutor}，避免取数、
 * POI 回填等耗时操作占满调度线程。</p>
 *
 * <p>Job 本身立即返回，因此同一任务的重叠触发由 Runner 在提交阶段按任务 ID
 * 拦截，而不再依赖 Quartz 的 {@code @DisallowConcurrentExecution}。</p>
 */
@DisallowConcurrentExecution
public class ReportScheduleJob implements Job {

    static final String SCHEDULE_ID_KEY = "scheduleId";

    @Autowired
    private ReportScheduleRunner runner;

    @Override
    public void execute(JobExecutionContext context) throws JobExecutionException {
        long scheduleId;
        try {
            scheduleId = context.getMergedJobDataMap().getLong(SCHEDULE_ID_KEY);
        } catch (RuntimeException e) {
            throw new JobExecutionException("定时任务缺少 scheduleId，无法执行");
        }
        // 只做提交，立即返回，不占用 Quartz 调度线程执行报表。
        runner.submitScheduled(scheduleId);
    }
}
