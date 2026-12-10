package org.rin.schedule.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 报表定时任务，对应元数据库 rinbidb.report_schedule。
 *
 * <p>创建任务时会像收藏一样保存模板快照、实际数据源与完整取数计划；Quartz 按
 * {@code cron_expression} 触发，执行时直接复用计划导出 Excel，不调用模型。</p>
 */
@Data
@TableName("report_schedule")
public class ReportScheduleEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 所属用户 sys_user.id。
     */
    private Long userId;

    private String title;

    /**
     * Quartz Cron 表达式（秒 分 时 日 月 周 [年]）。
     */
    private String cronExpression;

    /**
     * 表达式时区，默认 Asia/Shanghai。
     */
    private String zoneId;

    /**
     * ACTIVE / PAUSED。
     */
    private String status;

    private String templateName;

    private String templateStoredName;

    private String templateContentType;

    private String databaseKey;

    private String modelName;

    private String summary;

    /**
     * 完整报表计划 JSON；创建任务时要求 params 为空。
     */
    private String planJson;

    private Long sourceFileId;

    private Integer runCount;

    private LocalDateTime lastRunAt;

    /**
     * SUCCESS / FAILED。
     */
    private String lastStatus;

    private String lastError;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    /**
     * 列表展示用：所属用户名，来自 sys_user 关联，不落库。
     */
    @TableField(exist = false)
    private String ownerUsername;

    /**
     * 列表展示用：所属用户显示名称，不落库。
     */
    @TableField(exist = false)
    private String ownerDisplayName;
}
