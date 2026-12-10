package org.rin.schedule.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 定时任务执行历史。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReportScheduleRecordView {

    private Long recordId;

    private Long scheduleId;

    private String triggerType;

    private String status;

    private String message;

    private Long fileId;

    private String fileName;

    /**
     * 生成文件的下载地址；仅成功记录有值。
     */
    private String fileDownloadUrl;

    private Integer rowCount;

    private Long elapsedMs;

    private LocalDateTime startedAt;

    private LocalDateTime finishedAt;

    private LocalDateTime createdAt;
}
