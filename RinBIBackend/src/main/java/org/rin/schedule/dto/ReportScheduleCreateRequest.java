package org.rin.schedule.dto;

import lombok.Data;

/**
 * 从一次报表生成结果创建定时任务的请求。
 */
@Data
public class ReportScheduleCreateRequest {

    /**
     * 报表文件 report_file.id，必填。
     */
    private Long fileId;

    /**
     * Quartz Cron 表达式（秒 分 时 日 月 周 [年]），必填。
     */
    private String cronExpression;

    /**
     * 可选时区，默认取 agent.schedule.zone。
     */
    private String zoneId;

    /**
     * 可选任务名称；留空时沿用报表收藏的命名规则。
     */
    private String title;
}
