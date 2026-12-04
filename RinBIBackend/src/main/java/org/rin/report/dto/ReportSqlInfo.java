package org.rin.report.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/**
 * 报表取数 SQL 的展示信息：别名、带占位符的 SQL 与实际入参。
 *
 * <p>响应中同时保留扁平的 {@code sql} 文本以兼容旧前端；需要修改入参或收藏报表时，
 * 使用本结构按 alias 定位每条 SQL 的参数顺序。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReportSqlInfo {

    private String alias;

    /**
     * 使用 {@code ?} 占位符的只读 SQL。
     */
    private String sql;

    @Builder.Default
    private List<ReportPlan.SqlParam> params = new ArrayList<>();
}
