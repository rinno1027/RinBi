package org.rin.report.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 通过收藏重新生成报表：只需提交用户修改后的参数值。
 *
 * <p>后端不会调用模型，直接复用收藏的计划、模板快照与数据源；未提交的参数
 * 保持收藏时的默认值，未知参数名会被拒绝。</p>
 */
@Data
public class ReportBookmarkGenerateRequest {

    private List<ParamValue> params = new ArrayList<>();

    @Data
    public static class ParamValue {
        /**
         * 参数标识，与收藏计划中的 name 对应。
         */
        private String name;

        /**
         * 新的参数值。
         */
        private String value;
    }
}
