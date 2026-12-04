package org.rin.report.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 报表收藏列表/详情响应。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReportBookmarkView {

    private Long bookmarkId;

    private String title;

    private String templateName;

    /**
     * 收藏模板快照的下载地址，例如 /api/report/bookmarks/12/template。
     */
    private String templateDownloadUrl;

    /**
     * 实际执行的数据源 key。
     */
    private String database;

    /**
     * 数据源显示名称；数据源被删除或未授权时回退为 key。
     */
    private String databaseName;

    /**
     * 导出该报表所用的模型名称。
     */
    private String modelName;

    /**
     * 报表摘要（原收藏名称的内容）。
     */
    private String summary;

    /**
     * 去重后的参数定义（同名参数只展示一次），按 SQL 中首次出现顺序排列。
     */
    @Builder.Default
    private List<ReportPlan.SqlParam> params = new ArrayList<>();

    /**
     * 各条 SQL 的别名、SQL 文本（expose-sql 开启时）与参数；用于详情展示。
     */
    @Builder.Default
    private List<ReportSqlInfo> sqls = new ArrayList<>();

    private Integer runCount;

    private LocalDateTime lastGeneratedAt;

    private LocalDateTime createdAt;
}
