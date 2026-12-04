package org.rin.db;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * PreparedStatement 绑定参数：值与类型（STRING / NUMBER / DATE / BOOLEAN）。
 *
 * <p>类型由模型在报表计划中给出，后端按类型做最小必要的转换；无法识别的类型
 * 回退为字符串绑定，交由数据库完成隐式转换。</p>
 */
@Data
@AllArgsConstructor
public class SqlParameter {

    public static final String TYPE_STRING = "STRING";
    public static final String TYPE_NUMBER = "NUMBER";
    public static final String TYPE_DATE = "DATE";
    public static final String TYPE_BOOLEAN = "BOOLEAN";

    private final String value;
    private final String type;

    public static SqlParameter of(String value, String type) {
        return new SqlParameter(value, type);
    }

    /**
     * 规范化参数类型；未知类型统一回退为 STRING。
     */
    public String normalizedType() {
        if (type == null) {
            return TYPE_STRING;
        }
        String normalized = type.trim().toUpperCase(java.util.Locale.ROOT);
        return switch (normalized) {
            case TYPE_NUMBER, TYPE_DATE, TYPE_BOOLEAN -> normalized;
            default -> TYPE_STRING;
        };
    }
}
