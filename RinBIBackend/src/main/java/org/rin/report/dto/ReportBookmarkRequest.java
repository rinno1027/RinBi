package org.rin.report.dto;

import lombok.Data;

/**
 * 收藏报表请求：以报表文件为入口，后端从文件记录中读取本轮实际执行的计划。
 */
@Data
public class ReportBookmarkRequest {

    /**
     * 要收藏的报表文件 report_file.id，必填。
     */
    private Long fileId;

    /**
     * 收藏名称；留空时按“模板名称_模型名称报表导出”自动生成。
     * 同一用户下的收藏名称必须唯一。
     */
    private String title;
}
