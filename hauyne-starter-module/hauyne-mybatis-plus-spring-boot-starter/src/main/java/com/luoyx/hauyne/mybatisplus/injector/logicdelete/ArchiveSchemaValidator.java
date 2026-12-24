package com.luoyx.hauyne.mybatisplus.injector.logicdelete;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.util.Assert;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 按配置检查当前数据库的归档表。只读取 JDBC 元数据，不创建或修改表。
 */
public class ArchiveSchemaValidator implements SmartInitializingSingleton {

    private final DataSource dataSource;
    private final LogicDeleteProperties properties;

    public ArchiveSchemaValidator(DataSource dataSource, LogicDeleteProperties properties) {
        this.dataSource = dataSource;
        this.properties = properties;
    }

    @Override
    public void afterSingletonsInstantiated() {
        if (properties.getValidateTables().isEmpty()) {
            return;
        }
        properties.validate();
        try (Connection connection = dataSource.getConnection()) {
            for (String table : properties.getValidateTables()) {
                validate(connection, table);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("无法读取逻辑删除表结构", e);
        }
    }

    private void validate(Connection connection, String table) throws SQLException {
        String archive = properties.getDeletedTableNamePrefix() + table;
        String deletedBy = properties.getDeletedByColumnName();
        String deletedTime = properties.getDeletedTimeColumnName();
        Table source = describe(connection, table);
        Table target = describe(connection, archive);
        Assert.state(source.key().equalsIgnoreCase(target.key()), archive + " 主键与 " + table + " 不一致");
        Assert.state(!source.columns().containsKey(deletedBy) && !source.columns().containsKey(deletedTime),
                table + " 业务字段与删除审计字段重名");
        Assert.state(target.column(deletedBy).jdbcType() == Types.BIGINT, archive + "." + deletedBy + " 应为 BIGINT");
        Assert.state(target.column(deletedTime).jdbcType() == Types.TIMESTAMP,
                archive + "." + deletedTime + " 应为 DATETIME 或 TIMESTAMP");
        source.columns().forEach((name, column) -> {
            Column archived = target.column(name);
            Assert.state(archived.canStore(column), archive + "." + name + " 类型或容量与 " + table + " 不兼容");
            Assert.state(!column.nullable() || archived.nullable(), archive + "." + name + " 必须允许 NULL");
        });
        target.columns().forEach((name, column) -> {
            if (!source.columns().containsKey(name) && !name.equalsIgnoreCase(deletedBy) && !name.equalsIgnoreCase(deletedTime)) {
                Assert.state(column.optional(), archive + "." + name + " 归档时未赋值且缺少默认值");
            }
        });
    }

    private Table describe(Connection connection, String name) throws SQLException {
        LogicDeleteProperties.checkIdentifier(name);
        DatabaseMetaData metadata = connection.getMetaData();
        String table = name;
        if (metadata.storesUpperCaseIdentifiers()) {
            table = name.toUpperCase(Locale.ROOT);
        } else if (metadata.storesLowerCaseIdentifiers()) {
            table = name.toLowerCase(Locale.ROOT);
        }
        String catalog = connection.getCatalog();
        String schema = connection.getSchema();
        Map<String, Column> columns = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        // getColumns 的表名是匹配模式，下划线在 JDBC 中是单字符通配符。
        String pattern = table.replace("_", metadata.getSearchStringEscape() + "_");
        try (ResultSet rs = metadata.getColumns(catalog, schema, pattern, null)) {
            while (rs.next()) {
                columns.put(rs.getString("COLUMN_NAME"), new Column(rs.getInt("DATA_TYPE"),
                        rs.getString("TYPE_NAME"), rs.getInt("COLUMN_SIZE"), rs.getInt("DECIMAL_DIGITS"),
                        rs.getInt("NULLABLE") == DatabaseMetaData.columnNullable,
                        rs.getString("COLUMN_DEF") != null || "YES".equals(rs.getString("IS_AUTOINCREMENT"))
                                || "YES".equals(rs.getString("IS_GENERATEDCOLUMN"))));
            }
        }
        Assert.state(!columns.isEmpty(), "找不到逻辑删除表或无权读取 " + name);
        try (ResultSet rs = metadata.getPrimaryKeys(catalog, schema, table)) {
            Assert.state(rs.next(), name + " 缺少主键");
            String key = rs.getString("COLUMN_NAME");
            Assert.state(!rs.next(), name + " 不支持复合主键");
            return new Table(name, key, columns);
        }
    }

    private record Table(String name, String key, Map<String, Column> columns) {
        Column column(String columnName) {
            Column column = columns.get(columnName);
            Assert.state(column != null, name + " 缺少字段 " + columnName);
            return column;
        }
    }

    private record Column(int jdbcType, String typeName, int size, int scale, boolean nullable, boolean hasDefault) {
        boolean optional() {
            return nullable || hasDefault;
        }

        boolean canStore(Column source) {
            return typeName.equalsIgnoreCase(source.typeName)
                    && scale >= source.scale && size - scale >= source.size - source.scale;
        }
    }
}
