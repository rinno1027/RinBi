package org.rin.db;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.rin.config.AgentProperties;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.retry.annotation.Recover;
import org.springframework.retry.annotation.Retryable;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sql.DataSource;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class QueryExecutorTest {

    private QueryExecutor queryExecutor;
    private AgentProperties properties;

    @BeforeEach
    void setUp() throws Exception {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:query-" + UUID.randomUUID()
                + ";DB_CLOSE_DELAY=-1;MODE=MySQL;DATABASE_TO_LOWER=TRUE");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE demo_customer(id INT PRIMARY KEY, name VARCHAR(100), amount DECIMAL(10,2))");
            statement.execute("INSERT INTO demo_customer VALUES (1, 'Alice', 12.50)");
            statement.execute("INSERT INTO demo_customer VALUES (2, 'Bob', 20.00)");
            statement.execute("INSERT INTO demo_customer VALUES (3, NULL, 30.00)");
        }

        DataSourceDefinition definition = DataSourceDefinition.builder()
                .id(1L)
                .userId(1L)
                .key("demo")
                .build();
        DatabaseRegistry registry = mock(DatabaseRegistry.class);
        when(registry.requireOwned(1L, "demo")).thenReturn(definition);
        when(registry.getDataSource(definition)).thenReturn((DataSource) dataSource);
        properties = new AgentProperties();
        // 单元测试直接 new 配置对象，不会经过 Spring 绑定，需要显式给出 SQL 限制默认值。
        properties.getSql().setMaxRows(500);
        properties.getSql().setMaxResultChars(30000);
        properties.getSql().setQueryTimeoutSeconds(30);
        properties.getSql().setMaxSqlLength(20000);
        queryExecutor = new QueryExecutor();
        SqlGuard sqlGuard = new SqlGuard();
        ReflectionTestUtils.setField(sqlGuard, "properties", properties);
        ReflectionTestUtils.setField(queryExecutor, "databaseRegistry", registry);
        ReflectionTestUtils.setField(queryExecutor, "properties", properties);
        ReflectionTestUtils.setField(queryExecutor, "sqlGuard", sqlGuard);
    }

    @Test
    void executesSelectAndFormatsValues() {
        QueryResult result = queryExecutor.execute(1L, "demo",
                "SELECT id, name, amount FROM demo_customer ORDER BY id");

        assertFalse(result.isTooLarge());
        assertFalse(result.isTruncated());
        assertEquals(3, result.getRowCount());
        assertEquals(3, result.getColumns().size());
        assertEquals("1", result.getRows().get(0).get(0));
        assertEquals("Alice", result.getRows().get(0).get(1));
        assertEquals("12.50", result.getRows().get(0).get(2));
        assertEquals("", result.getRows().get(2).get(1));
    }

    @Test
    void truncatesWhenRowLimitIsReached() {
        properties.getSql().setMaxRows(2);

        QueryResult result = queryExecutor.execute(1L, "demo",
                "SELECT id FROM demo_customer ORDER BY id");

        assertEquals(2, result.getRowCount());
        assertTrue(result.isTruncated());
        assertTrue(result.getMessage().contains("截断"));
    }

    @Test
    void rejectsWhenCharacterLimitIsExceeded() {
        properties.getSql().setMaxResultChars(10);

        QueryResult result = queryExecutor.execute(1L, "demo",
                "SELECT name FROM demo_customer ORDER BY id");

        assertTrue(result.isTooLarge());
        assertEquals(0, result.getRows().size());
        assertEquals(1, result.getRowCount());
        assertTrue(result.getMessage().contains("字符上限"));
    }

    @Test
    void makesDuplicateLabelsUnique() {
        QueryResult result = queryExecutor.execute(1L, "demo",
                "SELECT id, id FROM demo_customer WHERE id = 1");

        assertEquals(2, result.getColumns().size());
        assertTrue(result.getColumns().get(0).equalsIgnoreCase("id"));
        assertTrue(result.getColumns().get(1).toLowerCase().startsWith("id_"));
    }

    @Test
    void executesPreparedStatementWithBoundParameters() {
        QueryResult numberParam = queryExecutor.executePrepared(1L, "demo",
                "SELECT id, name FROM demo_customer WHERE amount > ? ORDER BY id",
                List.of(SqlParameter.of("15", SqlParameter.TYPE_NUMBER)));
        assertEquals(2, numberParam.getRowCount());
        assertEquals("2", numberParam.getRows().get(0).get(0));

        QueryResult stringParam = queryExecutor.executePrepared(1L, "demo",
                "SELECT id FROM demo_customer WHERE name = ?",
                List.of(SqlParameter.of("Alice", SqlParameter.TYPE_STRING)));
        assertEquals(1, stringParam.getRowCount());
        assertEquals("1", stringParam.getRows().get(0).get(0));
    }

    @Test
    void rejectsPreparedPlaceholderCountMismatch() {
        assertThrows(SqlExecutionException.class, () -> queryExecutor.executePrepared(1L, "demo",
                "SELECT id FROM demo_customer WHERE amount > ? AND id < ?",
                List.of(SqlParameter.of("10", SqlParameter.TYPE_NUMBER))));
    }

    @Test
    void rejectsUnsafeSql() {
        assertThrows(UnsafeSqlException.class, () -> queryExecutor.execute(1L, "demo",
                "UPDATE demo_customer SET name = 'x'"));
    }

    @Test
    void wrapsSqlErrors() {
        assertThrows(SqlExecutionException.class, () -> queryExecutor.execute(1L, "demo",
                "SELECT * FROM table_that_does_not_exist"));
    }

    /**
     * 回归保护：Spring Retry 只有在 @Recover 方法参数为「异常 + 原方法全部参数」时才能匹配到恢复方法，
     * 否则重试耗尽后会抛 ExhaustedRetryException("Cannot locate recovery method")，掩盖真实数据库异常。
     */
    @Test
    void recoverMethodSignatureMatchesRetryableMethod() throws Exception {
        Method execute = QueryExecutor.class.getMethod("execute", Long.class, String.class, String.class);
        Retryable retryable = execute.getAnnotation(Retryable.class);
        assertNotNull(retryable, "execute 必须标注 @Retryable");

        Method recover = Arrays.stream(QueryExecutor.class.getDeclaredMethods())
                .filter(method -> method.getName().equals("recover")
                        && method.isAnnotationPresent(Recover.class))
                .findFirst()
                .orElseThrow(() -> new AssertionError("缺少 @Recover 恢复方法"));

        Class<?>[] recoverParameters = recover.getParameterTypes();
        assertEquals(1 + execute.getParameterCount(), recoverParameters.length,
                "@Recover 参数个数必须是 1(异常) + 原方法参数个数");
        assertTrue(recoverParameters[0].isAssignableFrom(RecoverableDataAccessException.class),
                "@Recover 第一个参数必须能接收 @Retryable.include 中的异常类型");
        assertTrue(recoverParameters[0].isAssignableFrom(SqlExecutionException.class),
                "@Recover 必须同时接收非瞬时异常，避免被包装成 "
                        + "ExhaustedRetryException(Cannot locate recovery method)");
        assertEquals(Arrays.asList(execute.getParameterTypes()),
                Arrays.asList(Arrays.copyOfRange(recoverParameters, 1, recoverParameters.length)),
                "@Recover 其余参数必须与原方法参数类型、顺序完全一致");
    }

    @Test
    void preparedRecoverMethodSignatureMatchesRetryableMethod() throws Exception {
        Method prepared = QueryExecutor.class.getMethod("executePrepared",
                Long.class, String.class, String.class, List.class);
        assertNotNull(prepared.getAnnotation(Retryable.class), "executePrepared 必须标注 @Retryable");
        Method recover = Arrays.stream(QueryExecutor.class.getDeclaredMethods())
                .filter(method -> method.getName().equals("recoverPrepared")
                        && method.isAnnotationPresent(Recover.class))
                .findFirst()
                .orElseThrow(() -> new AssertionError("缺少 recoverPrepared 恢复方法"));
        assertEquals(Arrays.asList(prepared.getParameterTypes()),
                Arrays.asList(Arrays.copyOfRange(recover.getParameterTypes(), 1,
                        recover.getParameterCount())),
                "recoverPrepared 其余参数必须与 executePrepared 一致");
    }

    @Test
    void recoverWrapsRetryExhaustionAndKeepsCause() {
        SQLException databaseError = new SQLException("connection reset", "08S01");
        RecoverableDataAccessException failure =
                new RecoverableDataAccessException("数据库连接/查询瞬时失败: connection reset", databaseError);

        SqlExecutionException thrown = assertThrows(SqlExecutionException.class,
                () -> queryExecutor.recover(failure, 1L, "demo", "SELECT 1"));

        assertSame(failure, thrown.getCause());
        assertTrue(thrown.getMessage().contains("重试后仍然失败"));
    }

    /**
     * 非瞬时异常（如模型生成的 SQL 字段不存在）不重试，必须原样抛出，
     * 不能被 Spring Retry 的恢复回调包装成 "Cannot locate recovery method"。
     */
    @Test
    void recoverRethrowsNonTransientSqlError() {
        SqlExecutionException failure = new SqlExecutionException(
                "模型生成的 SQL 执行失败（可能是模型规划错误）: Column not found",
                new SQLException("Column not found", "42122"));

        SqlExecutionException thrown = assertThrows(SqlExecutionException.class,
                () -> queryExecutor.recover(failure, 1L, "demo", "SELECT bad_column FROM demo_customer"));

        assertSame(failure, thrown);
    }
}

