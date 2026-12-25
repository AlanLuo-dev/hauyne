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
 * 在 Spring 完成单例初始化后，按配置读取 JDBC 元数据，检查各归档表能否保存对应业务表的记录。
 */
public class ArchiveSchemaValidator implements SmartInitializingSingleton {

    private final DataSource dataSource;
    private final LogicDeleteProperties properties;

    /**
     * 创建使用业务数据源的归档表结构校验器。
     *
     * @param dataSource 业务表和归档表所在的数据源
     * @param properties 待校验的业务表名、归档前缀及审计列名
     */
    public ArchiveSchemaValidator(DataSource dataSource, LogicDeleteProperties properties) {
        this.dataSource = dataSource;
        this.properties = properties;
    }

    /**
     * 依次检查配置中的业务表及其归档表。校验列表为空时直接跳过，避免为此获取数据库连接。
     *
     * @throws IllegalArgumentException 归档配置中的标识符非法或审计列同名
     * @throws IllegalStateException 无法读取元数据或表结构不兼容
     */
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

    /**
     * 核对主键、审计列、业务列类型和可空性，并检查归档表额外的列能否省略赋值。
     *
     * @param connection 用于读取业务表和归档表元数据的连接
     * @param table      配置中的业务表名，归档表名由前缀推导
     * @throws SQLException JDBC 驱动读取表结构失败
     * @throws IllegalStateException 表、主键或列定义不满足归档要求
     */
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

    /**
     * 按数据库的标识符大小写规则读取表定义，并转义表名中的下划线以精确匹配 JDBC 查询模式。
     *
     * @param connection 提供当前目录、模式和元数据的连接
     * @param name       待读取的业务表名或归档表名
     * @return 表名、单列主键及按列名索引的列定义
     * @throws SQLException JDBC 驱动读取元数据失败
     * @throws IllegalStateException 找不到表、表缺少主键或使用复合主键
     */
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

    /**
     * 校验单张表所需的 JDBC 元数据。
     *
     * @param name    表名
     * @param key     唯一的主键列名
     * @param columns 按列名检索的列定义，忽略大小写
     */
    private record Table(String name, String key, Map<String, Column> columns) {
        /**
         * 查找归档流程依赖的列。
         *
         * @param columnName 待查找的列名
         * @return 对应的列定义
         * @throws IllegalStateException 表中缺少指定列
         */
        Column column(String columnName) {
            Column column = columns.get(columnName);
            Assert.state(column != null, name + " 缺少字段 " + columnName);
            return column;
        }
    }

    /**
     * 用于比较业务列与归档列存储能力的列定义。
     *
     * @param jdbcType   JDBC 类型代码
     * @param typeName   数据库报告的类型名称
     * @param size       列容量，数值类型表示总精度
     * @param scale      小数位数
     * @param nullable   是否允许写入 {@code NULL}
     * @param hasDefault 是否具有默认值、自增属性或生成列属性
     */
    private record Column(int jdbcType, String typeName, int size, int scale, boolean nullable, boolean hasDefault) {
        /**
         * 判断插入归档记录时能否省略该列。
         *
         * @return 列允许空值或数据库可自行提供列值时为 {@code true}
         */
        boolean optional() {
            return nullable || hasDefault;
        }

        /**
         * 比较类型名称和容量，分别核对小数位数与剩余有效位数。
         *
         * @param source 待归档的业务列定义
         * @return 类型名称相同且当前列的两部分容量均足够时为 {@code true}
         */
        boolean canStore(Column source) {
            return typeName.equalsIgnoreCase(source.typeName)
                    && scale >= source.scale && size - scale >= source.size - source.scale;
        }
    }
}
