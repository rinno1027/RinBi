package org.rin.report.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 报表收藏，对应元数据库 rinbidb.report_bookmark。
 *
 * <p>收藏时保存模板快照、实际执行的数据库、带占位符的完整取数计划与入参默认值；
 * 之后用户可以只修改参数值并直接重新执行/导出，无需再次调用模型。模板是独立快照，
 * 删除原报表会话不会影响已收藏的报表。</p>
 */
@Data
@TableName("report_bookmark")
public class ReportBookmarkEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 所属用户 sys_user.id。
     */
    private Long userId;

    /**
     * 收藏名称，默认取报表摘要。
     */
    private String title;

    /**
     * 收藏时保存的模板文件名（展示与下载）。
     */
    private String templateName;

    /**
     * 收藏目录内的模板快照文件名。
     */
    private String templateStoredName;

    private String templateContentType;

    /**
     * 实际执行的数据源 key。
     */
    private String databaseKey;

    /**
     * 导出该报表所用的模型名称，收藏名称会使用它。
     */
    private String modelName;

    /**
     * 报表摘要（原收藏名称的展示内容，单独作为摘要列展示）。
     */
    private String summary;

    /**
     * 完整报表计划 JSON：sqls（含占位符与参数）、cells、tables、summary。
     */
    private String planJson;

    /**
     * 收藏来源的报表文件 report_file.id，可为空。
     */
    private Long sourceFileId;

    /**
     * 收藏来源的会话业务 ID，可为空。
     */
    private String sourceConversationId;

    /**
     * 通过收藏重新生成的次数。
     */
    private Integer runCount;

    private LocalDateTime lastGeneratedAt;

    private LocalDateTime createdAt;
}
