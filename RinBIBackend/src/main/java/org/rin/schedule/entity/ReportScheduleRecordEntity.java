package org.rin.schedule.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 报表定时任务执行记录，对应元数据库 rinbidb.report_schedule_record。
 */
@Data
@TableName("report_schedule_record")
public class ReportScheduleRecordEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long scheduleId;

    private Long userId;

    /**
     * SCHEDULED（Quartz 触发） / MANUAL（用户手动生成）。
     */
    private String triggerType;

    /**
     * SUCCESS / FAILED。
     */
    private String status;

    private String message;

    /**
     * 生成成功时的 report_file.id。
     */
    private Long fileId;

    private String fileName;

    private Integer rowCount;

    private Long elapsedMs;

    private LocalDateTime startedAt;

    private LocalDateTime finishedAt;

    private LocalDateTime createdAt;
}
