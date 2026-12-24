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

class ArchiveSchemaValidatorTest {

    private final JdbcDataSource dataSource = new JdbcDataSource();
    private final LogicDeleteProperties properties = new LogicDeleteProperties();
    private final ArchiveSchemaValidator validator = new ArchiveSchemaValidator(dataSource, properties);

    @Test
    void emptyListSkipsDatabaseAccess() {
        // 此时尚未配置 JDBC URL。
        validator.afterSingletonsInstantiated();
    }

    @Test
    void acceptsWiderColumnsCustomAuditNamesAndDifferentColumnOrder() throws SQLException {
        properties.setDeletedTableNamePrefix("archive_");
        properties.setDeletedByColumnName("operator_id");
        properties.setDeletedTimeColumnName("archived_at");
        validate("archive_test_item (label varchar(60), id bigint primary key, operator_id bigint, archived_at datetime,"
                + " legacy_marker int not null default 0)");
    }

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
