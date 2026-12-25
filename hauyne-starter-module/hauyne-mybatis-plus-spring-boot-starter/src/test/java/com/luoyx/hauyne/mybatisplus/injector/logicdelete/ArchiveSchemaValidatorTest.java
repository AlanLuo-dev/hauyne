package com.luoyx.hauyne.mybatisplus.injector.logicdelete;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.support.GenericApplicationContext;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 使用 H2 验证归档表的启动校验规则，包括列容量、主键和审计字段的兼容性。
 */
class ArchiveSchemaValidatorTest {

    private final JdbcDataSource dataSource = new JdbcDataSource();
    private final LogicDeleteProperties properties = new LogicDeleteProperties();
    private final ArchiveSchemaValidator validator = new ArchiveSchemaValidator(dataSource, properties);

    @Test
    void skipsTablesWithoutLocalArchive() throws SQLException {
        try (Connection connection = openDatabase(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE app_order (id bigint)");
            statement.execute("CREATE TABLE xdeletedXapp_order (id bigint)");
            statement.execute("CREATE SCHEMA other");
            statement.execute("CREATE TABLE other._deleted_app_order (id bigint)");
            validator.afterSingletonsInstantiated();
        }
    }

    @Test
    void rejectsArchiveWithoutBusinessTable() throws SQLException {
        try (Connection connection = openDatabase(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE _deleted_app_order (id bigint primary key)");
            var error = assertThrows(IllegalStateException.class, validator::afterSingletonsInstantiated);
            assertTrue(error.getMessage().contains("APP_ORDER"), error::getMessage);
        }
    }

    /**
     * 验证归档表可调整列顺序、增加列容量、定制审计列名并保留有默认值的额外列。
     *
     * @throws SQLException 创建测试表或连接 H2 失败
     */
    @Test
    void acceptsWiderColumnsCustomAuditNamesAndDifferentColumnOrder() throws SQLException {
        properties.setDeletedTableNamePrefix("archive_");
        properties.setDeletedByColumnName("operator_id");
        properties.setDeletedTimeColumnName("archived_at");
        validate("archive_test_item (label varchar(60), id bigint primary key, operator_id bigint, archived_at datetime,"
                + " legacy_marker int not null default 0)");
    }

    /**
     * 验证不兼容的归档表会阻止启动，且异常信息包含目标归档表名。
     *
     * @param ddl 模拟表名或列定义不符合要求的归档表建表片段
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "_deleted_test_item (id bigint primary key, deleted_by bigint, deleted_time datetime)",
            "_deleted_test_item (id bigint primary key, label varchar(30), deleted_by bigint, deleted_time datetime)",
            "_deleted_test_item (id bigint primary key, label varchar(50) not null, deleted_by bigint, deleted_time datetime)",
            "_deleted_test_item (id bigint primary key, label varchar(50), deleted_by varchar(50), deleted_time datetime)",
            "_deleted_test_item (id bigint primary key, label varchar(50), deleted_by bigint)",
            "_deleted_test_item (id bigint primary key, label varchar(50), deleted_by bigint, deleted_time datetime, extra int not null)",
            "_deleted_test_item (id bigint, label varchar(50) primary key, deleted_by bigint, deleted_time datetime)"
    })
    void rejectsIncompatibleSchema(String ddl) {
        IllegalStateException error = assertThrows(IllegalStateException.class, () -> validate(ddl));
        assertTrue(error.getMessage().toLowerCase(Locale.ROOT).contains("_deleted_test_item"), error::getMessage);
    }

    /**
     * 验证只在业务表新增可空列时，严格校验会在 Spring 容器启动期间失败。
     *
     * @throws SQLException 创建或修改测试表失败
     */
    @Test
    void strictValidationStopsSpringStartupWhenArchiveLacksNewColumn() throws SQLException {
        try (Connection connection = openDatabase(); Statement statement = connection.createStatement();
             GenericApplicationContext context = new GenericApplicationContext()) {
            prepareStrictSchema(statement);
            statement.execute("alter table test_item add column notes varchar(120)");
            context.registerBean(ArchiveSchemaValidator.class, () -> validator);

            IllegalStateException error = assertThrows(IllegalStateException.class, context::refresh);
            assertFalse(context.isActive());
            assertSchemaError(error, "notes");

            statement.execute("alter table archive_test_item add column notes varchar(120)");
            validator.afterSingletonsInstantiated();
        }
    }

    /**
     * 归档和恢复都会显式写入业务列，双方定义相同的计算生成列也不能直接写入。
     *
     * @throws SQLException 创建或修改测试表失败
     */
    @Test
    void strictValidationRejectsGeneratedColumnsOnBothTables() throws SQLException {
        try (Connection connection = openDatabase(); Statement statement = connection.createStatement()) {
            prepareStrictSchema(statement);
            statement.execute("alter table test_item add column derived int generated always as (status + 1)");
            statement.execute("alter table archive_test_item add column derived int generated always as (status + 1)");

            IllegalStateException error = assertThrows(IllegalStateException.class, validator::afterSingletonsInstantiated);
            assertTrue(error.getMessage().toLowerCase(Locale.ROOT).contains("derived"), error::getMessage);
            assertTrue(error.getMessage().contains("生成列"), error::getMessage);
        }
    }

    /**
     * 验证只修改业务表时能定位差异，即使原有归档表仍能接收新数据。
     *
     * @param column 预期出现在异常中的字段名
     * @param change 仅在业务表执行的字段变更
     * @throws SQLException 创建或修改测试表失败
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "label        | drop column label",
            "status       | drop column status",
            "display_name | rename column label to display_name",
            "label        | alter column label set data type int",
            "label        | alter column label set data type varchar(40)",
            "price        | alter column price set data type decimal(9,2)",
            "price        | alter column price set data type decimal(10,1)",
            "label        | alter column label set not null",
            "status       | alter column status set default 1"
    })
    void strictValidationDetectsBusinessColumnChanges(String column, String change) throws SQLException {
        try (Connection connection = openDatabase(); Statement statement = connection.createStatement()) {
            prepareStrictSchema(statement);
            statement.execute("alter table test_item " + change);

            IllegalStateException error = assertThrows(IllegalStateException.class, validator::afterSingletonsInstantiated);
            assertSchemaError(error, column);
        }
    }

    /**
     * 验证严格模式允许主键自增属性和字段顺序不同，并识别自定义归档前缀及审计字段。
     *
     * @param statement 用于创建测试表的语句
     * @throws SQLException 创建测试表失败
     */
    private void prepareStrictSchema(Statement statement) throws SQLException {
        properties.setStrictSchemaValidation(true);
        properties.setDeletedTableNamePrefix("archive_");
        properties.setDeletedByColumnName("operator_id");
        properties.setDeletedTimeColumnName("archived_at");
        statement.execute("create table test_item (id bigint auto_increment primary key, label varchar(50),"
                + " price decimal(10,2), status int not null default 0)");
        statement.execute("create table archive_test_item (label varchar(50), id bigint primary key,"
                + " status int not null default 0, price decimal(10,2), operator_id bigint, archived_at datetime)");
        validator.afterSingletonsInstantiated();
    }

    /**
     * 核对错误信息能定位到具体的归档表和字段。
     *
     * @param error  启动校验抛出的异常
     * @param column 发生变更的字段名
     */
    private void assertSchemaError(IllegalStateException error, String column) {
        String message = error.getMessage().toLowerCase(Locale.ROOT);
        assertTrue(message.contains("archive_test_item"), error::getMessage);
        assertTrue(message.contains(column), error::getMessage);
    }

    /**
     * 在独立的 H2 数据库中创建业务表和候选归档表，触发启动校验。
     *
     * @param archive 包含归档表名和列定义的建表片段
     * @throws SQLException 打开数据库连接或创建测试表失败
     */
    private void validate(String archive) throws SQLException {
        try (Connection connection = openDatabase(); Statement statement = connection.createStatement()) {
            statement.execute("create table test_item (id bigint primary key, label varchar(50))");
            statement.execute("create table unrelated (id bigint)");
            statement.execute("create table " + archive);
            validator.afterSingletonsInstantiated();
        }
    }

    /**
     * 为每个用例创建独立的 H2 内存库，保持连接直到校验结束。
     *
     * @return 用于准备测试数据的连接
     * @throws SQLException 打开数据库连接失败
     */
    private Connection openDatabase() throws SQLException {
        dataSource.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
        return dataSource.getConnection();
    }
}
