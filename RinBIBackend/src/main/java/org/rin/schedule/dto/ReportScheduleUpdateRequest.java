package org.rin.schedule.dto;

import lombok.Data;

/**
 * 修改定时任务执行时间（Cron 表达式）的请求。
 */
@Data
public class ReportScheduleUpdateRequest {

    private String cronExpression;

    /**
     * 可选时区；留空表示保留当前时区。
     */
    private String zoneId;
}
