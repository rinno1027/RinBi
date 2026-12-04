package org.rin.db;

/**
 * SQL 占位符工具：统计未被字符串、引号标识符或注释包裹的 {@code ?} 数量。
 *
 * <p>{@code SqlGuard} 允许 SQL 中出现 {@code ?} 占位符，但字符串字面量里的问号
 * （例如 {@code '?'}）或注释里的问号不应被视为绑定参数。报表执行前会用它核对
 * 占位符数量与模型返回的参数数量是否一致，避免 PreparedStatement 绑定错位。</p>
 */
public final class SqlPlaceholders {

    private SqlPlaceholders() {
    }

    public static int count(String sql) {
        if (sql == null || sql.isEmpty()) {
            return 0;
        }
        int count = 0;
        int i = 0;
        while (i < sql.length()) {
            char c = sql.charAt(i);
            if (c == '\'') {
                i = skipQuoted(sql, i, '\'');
                continue;
            }
            if (c == '"') {
                i = skipQuoted(sql, i, '"');
                continue;
            }
            if (c == '`') {
                i = skipQuoted(sql, i, '`');
                continue;
            }
            if (c == '[') {
                i++;
                while (i < sql.length() && sql.charAt(i) != ']') {
                    i++;
                }
                if (i < sql.length()) {
                    i++;
                }
                continue;
            }
            if (c == '-' && i + 1 < sql.length() && sql.charAt(i + 1) == '-') {
                i += 2;
                while (i < sql.length() && sql.charAt(i) != '\n' && sql.charAt(i) != '\r') {
                    i++;
                }
                continue;
            }
            if (c == '#') {
                i++;
                while (i < sql.length() && sql.charAt(i) != '\n' && sql.charAt(i) != '\r') {
                    i++;
                }
                continue;
            }
            if (c == '/' && i + 1 < sql.length() && sql.charAt(i + 1) == '*') {
                i += 2;
                while (i + 1 < sql.length()
                        && !(sql.charAt(i) == '*' && sql.charAt(i + 1) == '/')) {
                    i++;
                }
                i = Math.min(i + 2, sql.length());
                continue;
            }
            if (c == '?') {
                count++;
            }
            i++;
        }
        return count;
    }

    private static int skipQuoted(String sql, int start, char quote) {
        int i = start + 1;
        while (i < sql.length()) {
            char c = sql.charAt(i);
            if (c == '\\' && i + 1 < sql.length()) {
                i += 2;
                continue;
            }
            if (c == quote) {
                if (i + 1 < sql.length() && sql.charAt(i + 1) == quote) {
                    i += 2;
                    continue;
                }
                return i + 1;
            }
            i++;
        }
        return i;
    }
}
