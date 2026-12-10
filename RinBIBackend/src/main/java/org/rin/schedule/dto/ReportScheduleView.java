package org.rin.schedule.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 定时任务列表/详情响应。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReportScheduleView {

    private Long scheduleId;

    private String title;

    private String cronExpression;

    private String zoneId;

    /**
     * ACTIVE / PAUSED。
     */
    private String status;

    private String templateName;

    /**
     * 模板快照下载地址。
     */
    private String templateDownloadUrl;

    private String database;

    private String databaseName;

    private String modelName;

    private String summary;

    private Integer runCount;

    private LocalDateTime lastRunAt;

    private String lastStatus;

    private String lastError;

    /**
     * 下一次触发时间；Quartz 中找不到触发器时为空。
     */
    private LocalDateTime nextRunAt;

    private LocalDateTime createdAt;

    private Long userId;

    private String ownerUsername;

    private String ownerDisplayName;
}
