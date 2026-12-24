package com.luoyx.hauyne.mybatisplus.injector.logicdelete;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 使用 H2 验证归档表的启动校验规则，包括列容量、主键和审计字段的兼容性。
 */
class ArchiveSchemaValidatorTest {

    private final JdbcDataSource dataSource = new JdbcDataSource();
    private final LogicDeleteProperties properties = new LogicDeleteProperties();
    private final ArchiveSchemaValidator validator = new ArchiveSchemaValidator(dataSource, properties);

    /**
     * 验证未配置校验表时，即使数据源没有连接地址也能跳过检查。
     */
    @Test
    void emptyListSkipsDatabaseAccess() {
        // 此时尚未配置 JDBC URL。
        validator.afterSingletonsInstantiated();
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
            "_deleted_test_item (id bigint, label varchar(50) primary key, deleted_by bigint, deleted_time datetime)",
            "_deleted_testXitem (id bigint primary key, label varchar(50), deleted_by bigint, deleted_time datetime)"
    })
    void rejectsIncompatibleSchema(String ddl) {
        IllegalStateException error = assertThrows(IllegalStateException.class, () -> validate(ddl));
        assertTrue(error.getMessage().contains("_deleted_test_item"), error::getMessage);
    }

    /**
     * 在独立的 H2 数据库中创建业务表和候选归档表，触发启动校验。
     *
     * @param archive 包含归档表名和列定义的建表片段
     * @throws SQLException 打开数据库连接或创建测试表失败
     */
    private void validate(String archive) throws SQLException {
        properties.setValidateTables(List.of("test_item"));
        dataSource.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("create table test_item (id bigint primary key, label varchar(50))");
            statement.execute("create table unrelated (id bigint)");
            statement.execute("create table " + archive);
            validator.afterSingletonsInstantiated();
        }
    }
}
