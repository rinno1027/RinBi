package org.rin.db;

import org.rin.config.AgentProperties;
import org.rin.exception.ChatCancelledException;
import org.rin.model.ModelContext;
import org.rin.task.ChatTask;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Recover;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Array;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientException;
import java.sql.SQLXML;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 只读 SQL 执行器：原始 JDBC + 只读连接 + 超时 + 最大行数 + 字符上限 + 瞬时异常重试。
 */
@Service
public class QueryExecutor {

    private static final Logger log = LoggerFactory.getLogger(QueryExecutor.class);
    private static final int MAX_CLOB_CHARS = 4000;

    @Autowired
    private DatabaseRegistry databaseRegistry;

    @Autowired
    private AgentProperties properties;

    @Autowired
    private SqlGuard sqlGuard;

    /**
     * 只对瞬时连接异常做重试：{@link #execute} 内部把 08/40/HYT00/57014 等瞬时 SQLState
     * 包装成 {@link RecoverableDataAccessException}；SQL 语法/字段错误等非瞬时异常直接抛出，
     * 不进入重试，也不会被恢复回调包装成 "Cannot locate recovery method"。
     */
    @Retryable(
            include = {RecoverableDataAccessException.class},
            maxAttemptsExpression = "${agent.sql.retry-max-attempts:3}",
            backoff = @Backoff(
                    delayExpression = "${agent.sql.retry-backoff-millis:500}",
                    multiplier = 2.0D
            )
    )
    public QueryResult execute(Long userId, String databaseKey, String rawSql) {
        return run(userId, databaseKey, rawSql, List.of());
    }

    /**
     * 使用 PreparedStatement 执行带 {@code ?} 占位符的只读 SQL。
     *
     * <p>报表的取数 SQL 会把用户参数从 SQL 中剥离为占位符，这里按顺序绑定参数；
     * 只读校验、超时、最大行数与瞬时异常重试与 {@link #execute} 完全一致。</p>
     *
     * @param parameters 按 SQL 中 {@code ?} 出现顺序排列的参数
     */
    @Retryable(
            include = {RecoverableDataAccessException.class},
            maxAttemptsExpression = "${agent.sql.retry-max-attempts:3}",
            backoff = @Backoff(
                    delayExpression = "${agent.sql.retry-backoff-millis:500}",
                    multiplier = 2.0D
            )
    )
    public QueryResult executePrepared(Long userId, String databaseKey, String rawSql,
                                       List<SqlParameter> parameters) {
        return run(userId, databaseKey, rawSql,
                parameters == null ? List.of() : parameters);
    }

    private QueryResult run(Long userId, String databaseKey, String rawSql,
                            List<SqlParameter> parameters) {
        // 二次校验，确保任何调用方都无法绕过只读限制。
        String sql = sqlGuard.validate(rawSql);
        ChatTask task = ChatTask.currentOrNull();
        if (task != null) {
            // 已经取消的请求不再占用数据库连接。
            task.throwIfCancelled();
        }
        AgentProperties.Sql config = properties.getSql();
        int maxRows = Math.max(1, config.getMaxRows());
        int maxChars = Math.max(1, config.getMaxResultChars());
        int queryTimeout = Math.max(1, config.getQueryTimeoutSeconds());
        long start = System.currentTimeMillis();

        DataSourceDefinition definition = databaseRegistry.requireOwned(userId, databaseKey);
        String resolvedKey = definition.getKey();
        DataSource dataSource = databaseRegistry.getDataSource(definition);
        // 打印模型生成并即将执行的 SQL，带上用户与模型信息，便于按用户/模型追踪。
        log.info("模型执行 SQL: userId={}, model={}, database={}, params={}, sql={}",
                userId, ModelContext.describeCurrent(), resolvedKey, parameters.size(), sql);
        try (Connection connection = dataSource.getConnection()) {
            setReadOnly(connection);
            if (parameters.isEmpty()) {
                try (Statement statement = connection.createStatement()) {
                    // 登记取消动作：用户点击停止或 SSE 断开时直接取消语句，尽快归还数据库连接。
                    registerCancellation(statement);
                    configureStatement(statement, maxRows, queryTimeout);
                    try (ResultSet resultSet = statement.executeQuery(sql)) {
                        return readResult(resolvedKey, sql, resultSet, maxRows, maxChars, start);
                    }
                }
            }
            int placeholders = SqlPlaceholders.count(sql);
            if (placeholders != parameters.size()) {
                throw new SqlExecutionException("SQL 占位符数量（" + placeholders
                        + "）与参数数量（" + parameters.size() + "）不一致");
            }
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                registerCancellation(statement);
                configureStatement(statement, maxRows, queryTimeout);
                bindParameters(statement, parameters);
                try (ResultSet resultSet = statement.executeQuery()) {
                    return readResult(resolvedKey, sql, resultSet, maxRows, maxChars, start);
                }
            }
        } catch (SQLException e) {
            if (task != null && task.isCancelled()) {
                // 取消会让语句被中断（如 PostgreSQL 的 SQLState 57014），按“已停止”处理，
                // 既不重试也不当作查询失败上报。
                throw new ChatCancelledException();
            }
            if (isRecoverable(e)) {
                log.warn("数据库查询出现瞬时异常，将按配置重试: userId={}, model={}, "
                                + "database={}, sqlState={}, error={}",
                        userId, ModelContext.describeCurrent(), resolvedKey, e.getSQLState(), safeMessage(e));
                throw new RecoverableDataAccessException("数据库连接/查询瞬时失败: " + safeMessage(e), e);
            }
            log.error("模型生成的 SQL 执行失败(非瞬时异常): userId={}, model={}, database={}, sql={}",
                    userId, ModelContext.describeCurrent(), resolvedKey, sql, e);
            throw new SqlExecutionException(
                    "模型生成的 SQL 执行失败（可能是模型规划错误，如表/字段不存在或语法不正确）", e);
        }
    }

    /**
     * 统一设置超时、最大行数与 fetchSize；部分驱动不支持 fetchSize 时忽略。
     */
    private void configureStatement(Statement statement, int maxRows, int queryTimeout)
            throws SQLException {
        statement.setMaxRows(maxRows + 1);
        statement.setQueryTimeout(queryTimeout);
        try {
            statement.setFetchSize(100);
        } catch (SQLException e) {
            // 部分驱动不支持 fetchSize，不影响查询。
            log.debug("设置 fetchSize 失败（驱动不支持时忽略）: {}", safeMessage(e));
        }
    }

    /**
     * 按模型声明的类型绑定参数；无法转换时回退为字符串，交由数据库做隐式转换。
     */
    private void bindParameters(PreparedStatement statement, List<SqlParameter> parameters)
            throws SQLException {
        for (int i = 0; i < parameters.size(); i++) {
            SqlParameter parameter = parameters.get(i);
            int index = i + 1;
            String value = parameter == null ? null : parameter.getValue();
            if (value == null) {
                // 使用无类型 NULL，避免 PostgreSQL 等数据库把参数推断为 VARCHAR
                // 后与数值/日期列比较时报类型不匹配。
                statement.setObject(index, null);
                continue;
            }
            String type = parameter.normalizedType();
            switch (type) {
                case SqlParameter.TYPE_NUMBER -> {
                    try {
                        statement.setBigDecimal(index, new java.math.BigDecimal(value.trim()));
                    } catch (NumberFormatException e) {
                        statement.setString(index, value);
                    }
                }
                case SqlParameter.TYPE_DATE -> {
                    if (!bindDate(statement, index, value)) {
                        statement.setString(index, value);
                    }
                }
                case SqlParameter.TYPE_BOOLEAN -> statement.setBoolean(index, parseBoolean(value));
                default -> statement.setString(index, value);
            }
        }
    }

    private boolean bindDate(PreparedStatement statement, int index, String value)
            throws SQLException {
        String normalized = value.trim().replace('T', ' ');
        try {
            if (normalized.contains(":")) {
                statement.setTimestamp(index, Timestamp.valueOf(normalized));
            } else {
                statement.setDate(index, Date.valueOf(normalized));
            }
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private boolean parseBoolean(String value) {
        String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        return "1".equals(normalized) || "true".equals(normalized)
                || "yes".equals(normalized) || "y".equals(normalized);
    }

    /**
     * 把语句登记到当前任务的取消动作里。
     *
     * <p>任务（{@link ChatTask#currentOrNull()}）被取消时执行 {@link Statement#cancel()}，
     * 让长时间运行的查询立即结束并释放连接；语句已关闭时的失败直接忽略。</p>
     */
    private void registerCancellation(Statement statement) {
        ChatTask task = ChatTask.currentOrNull();
        if (task == null) {
            return;
        }
        task.onCancel(() -> {
            try {
                statement.cancel();
            } catch (SQLException e) {
                log.debug("取消数据库语句失败（语句可能已关闭）: {}", safeMessage(e));
            }
        });
    }

    private QueryResult readResult(String databaseKey, String sql, ResultSet resultSet,
                                   int maxRows, int maxChars, long start) throws SQLException {
        ResultSetMetaData metaData = resultSet.getMetaData();
        int columnCount = metaData.getColumnCount();
        List<String> columns = new ArrayList<>(columnCount);
        List<ColumnRef> columnRefs = new ArrayList<>(columnCount);
        Set<String> usedLabels = new HashSet<>();
        for (int i = 1; i <= columnCount; i++) {
            String label = metaData.getColumnLabel(i);
            if (label == null || label.trim().isEmpty()) {
                label = metaData.getColumnName(i);
            }
            String uniqueLabel = uniqueLabel(label, usedLabels);
            columns.add(uniqueLabel);
            columnRefs.add(new ColumnRef(uniqueLabel,
                    trimToNull(metaData.getColumnName(i)),
                    trimToNull(metaData.getTableName(i))));
        }

        long charCount = columns.size() * 2L;
        int rowCount = 0;
        boolean truncated = false;
        List<List<String>> rows = new ArrayList<>();

        while (resultSet.next()) {
            if (rowCount >= maxRows) {
                truncated = true;
                break;
            }
            List<String> row = new ArrayList<>(columnCount);
            for (int i = 1; i <= columnCount; i++) {
                String value = formatValue(readValue(resultSet, i));
                row.add(value);
                charCount += value.length() + 1L;
            }
            charCount += columnCount + 2L;
            if (charCount > maxChars) {
                return QueryResult.builder()
                        .database(databaseKey)
                        .sql(sql)
                        .columns(columns)
                        .columnRefs(columnRefs)
                        .rowCount(rowCount + 1)
                        .truncated(true)
                        .tooLarge(true)
                        .charCount((int) Math.min(charCount, Integer.MAX_VALUE))
                        .elapsedMs(System.currentTimeMillis() - start)
                        .message("查询结果超过 " + maxChars + " 字符上限")
                        .build();
            }
            rows.add(row);
            rowCount++;
        }

        long elapsed = System.currentTimeMillis() - start;
        log.info("只读查询完成: database={}, rows={}, chars={}, truncated={}, elapsedMs={}",
                databaseKey, rowCount, charCount, truncated, elapsed);
        return QueryResult.builder()
                .database(databaseKey)
                .sql(sql)
                .columns(columns)
                .columnRefs(columnRefs)
                .rows(rows)
                .rowCount(rowCount)
                .truncated(truncated)
                .tooLarge(false)
                .charCount((int) Math.min(charCount, Integer.MAX_VALUE))
                .elapsedMs(elapsed)
                .message(truncated ? "结果已按最大行数限制截断" : null)
                .build();
    }

    private void setReadOnly(Connection connection) {
        try {
            connection.setReadOnly(true);
        } catch (SQLException e) {
            log.warn("当前驱动不支持设置只读连接，将继续依赖 SqlGuard 进行安全校验: {}", safeMessage(e));
        }
    }

    private Object readValue(ResultSet resultSet, int index) throws SQLException {
        try {
            return resultSet.getObject(index);
        } catch (SQLException e) {
            log.debug("按对象读取第 {} 列失败，回退为字符串读取: {}", index, safeMessage(e));
            return resultSet.getString(index);
        }
    }

    private String formatValue(Object value) throws SQLException {
        if (value == null) {
            return "";
        }
        if (value instanceof byte[]) {
            return "[binary " + ((byte[]) value).length + " bytes]";
        }
        if (value instanceof Blob) {
            return "[blob " + ((Blob) value).length() + " bytes]";
        }
        if (value instanceof Clob) {
            Clob clob = (Clob) value;
            long length = clob.length();
            int read = (int) Math.min(length, MAX_CLOB_CHARS);
            String content = clob.getSubString(1, read);
            return length > read ? content + "...(truncated)" : content;
        }
        if (value instanceof SQLXML) {
            return ((SQLXML) value).getString();
        }
        if (value instanceof Array) {
            Object array = ((Array) value).getArray();
            if (array instanceof Object[]) {
                return java.util.Arrays.deepToString((Object[]) array);
            }
            return String.valueOf(array);
        }
        if (value instanceof BigDecimal) {
            return ((BigDecimal) value).toPlainString();
        }
        return String.valueOf(value);
    }

    private String trimToNull(String value) {
        return value == null || value.trim().isEmpty() ? null : value.trim();
    }

    private String uniqueLabel(String label, Set<String> usedLabels) {
        String safeLabel = label == null ? "column" : label.trim();
        if (safeLabel.isEmpty()) {
            safeLabel = "column";
        }
        String candidate = safeLabel;
        int suffix = 2;
        while (!usedLabels.add(candidate)) {
            candidate = safeLabel + "_" + suffix;
            suffix++;
        }
        return candidate;
    }

    private boolean isRecoverable(SQLException e) {
        String state = e.getSQLState();
        if (state != null) {
            // 08: 连接异常；40: 事务回滚/死锁；HYT00/HYT01: 超时；57014: PostgreSQL 取消查询
            if (state.startsWith("08") || state.startsWith("40")
                    || "HYT00".equals(state) || "HYT01".equals(state)
                    || "57014".equals(state)) {
                return true;
            }
        }
        Throwable current = e;
        while (current != null) {
            if (current instanceof SQLTransientException || current instanceof SQLRecoverableException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    /**
     * 重试耗尽后的兜底方法。
     *
     * <p>签名必须与 {@link #execute} 完全对应：异常参数 + 原方法的全部参数。
     * 缺少任何一个参数，Spring Retry 都匹配不到恢复方法，只会抛出
     * {@code ExhaustedRetryException("Cannot locate recovery method")}，
     * 真正导致查询失败的数据库异常会被完全掩盖。</p>
     */
    @Recover
    public QueryResult recover(Exception e, Long userId, String databaseKey, String rawSql) {
        // Spring Retry 在「异常不可重试」时也会进入恢复回调。
        // 非瞬时异常（SQL 语法/字段错误、安全校验失败等）必须原样抛出，
        // 否则会被包装成 ExhaustedRetryException("Cannot locate recovery method")，掩盖真实错误。
        if (!(e instanceof RecoverableDataAccessException)) {
            if (e instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new SqlExecutionException("模型生成的 SQL 执行失败: " + safeMessage(e), e);
        }
        log.error("数据库查询重试后仍然失败(疑似瞬时连接异常): userId={}, model={}, "
                        + "database={}, sql={}",
                userId, ModelContext.describeCurrent(), databaseKey, rawSql, e);
        throw new SqlExecutionException(
                "数据库查询在重试后仍然失败（疑似数据库连接异常），请稍后重试", e);
    }

    /**
     * {@link #executePrepared} 的恢复方法；参数必须与原方法完全一致。
     */
    @Recover
    public QueryResult recoverPrepared(Exception e, Long userId, String databaseKey, String rawSql,
                                       List<SqlParameter> parameters) {
        return recover(e, userId, databaseKey, rawSql);
    }

    private String safeMessage(Throwable throwable) {
        String message = throwable == null ? null : throwable.getMessage();
        if (message == null || message.trim().isEmpty()) {
            return throwable == null ? "未知错误" : throwable.getClass().getSimpleName();
        }
        return message.length() > 500 ? message.substring(0, 500) + "..." : message;
    }
}
