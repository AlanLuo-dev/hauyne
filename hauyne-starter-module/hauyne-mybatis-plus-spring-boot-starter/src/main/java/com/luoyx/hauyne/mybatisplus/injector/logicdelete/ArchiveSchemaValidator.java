package com.luoyx.hauyne.mybatisplus.injector.logicdelete;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.util.Assert;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 在 Spring 完成单例初始化后只读检查归档表。默认核对归档写入兼容性，严格模式还会反向检查字段。
 */
public class ArchiveSchemaValidator implements SmartInitializingSingleton {

    private final DataSource dataSource;
    private final LogicDeleteProperties properties;

    /**
     * 创建使用业务数据源的归档表结构校验器。
     *
     * @param dataSource 业务表和归档表所在的数据源
     * @param properties 归档前缀、审计列名及校验模式
     */
    public ArchiveSchemaValidator(DataSource dataSource, LogicDeleteProperties properties) {
        this.dataSource = dataSource;
        this.properties = properties;
    }

    /**
     * 扫描当前库的归档表，逐一校验对应的业务表。没有归档表的业务表跳过检查。
     *
     * @throws IllegalArgumentException 归档配置中的标识符非法或审计列同名
     * @throws IllegalStateException 无法读取元数据或表结构不兼容
     */
    @Override
    public void afterSingletonsInstantiated() {
        properties.validate();
        try (Connection connection = dataSource.getConnection()) {
            for (String table : discoverBusinessTables(connection)) {
                validate(connection, table);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("无法读取逻辑删除表结构", e);
        }
    }

    /**
     * 从当前库的物理表中按归档前缀推导业务表名。按字面匹配，避免下划线被当作通配符。
     *
     * @param connection 业务库连接
     * @return 有对应归档表的业务表名列表
     * @throws SQLException 读取表清单失败
     */
    private List<String> discoverBusinessTables(Connection connection) throws SQLException {
        DatabaseMetaData metadata = connection.getMetaData();
        String prefix = properties.getDeletedTableNamePrefix();
        boolean ignoreCase = metadata.storesUpperCaseIdentifiers() || metadata.storesLowerCaseIdentifiers();
        List<String> tables = new ArrayList<>();
        try (ResultSet rows = metadata.getTables(connection.getCatalog(), connection.getSchema(),
                "%", new String[]{"TABLE"})) {
            while (rows.next()) {
                String name = rows.getString("TABLE_NAME");
                if (name.regionMatches(ignoreCase, 0, prefix, 0, prefix.length())) {
                    tables.add(name.substring(prefix.length()));
                }
            }
        }
        return tables;
    }

    /**
     * 先核对主键和删除审计列，再按配置检查业务字段。严格模式一次列出这对表的全部业务字段差异。
     *
     * @param connection 用于读取业务表和归档表元数据的连接
     * @param table      从归档表名去掉前缀后得到的业务表名
     * @throws SQLException          JDBC 驱动读取表结构失败
     * @throws IllegalStateException 表、主键或列定义不满足归档要求
     */
    private void validate(Connection connection, String table) throws SQLException {
        String archive = properties.getDeletedTableNamePrefix() + table;
        String deletedBy = properties.getDeletedByColumnName();
        String deletedTime = properties.getDeletedTimeColumnName();
        Table source = describe(connection, table);
        Table target = describe(connection, archive);
        String sourceKey = source.key();
        String targetKey = target.key();
        Map<String, Column> sourceColumns = source.columns();
        Assert.state(sourceKey.equalsIgnoreCase(targetKey),
                archive + " 主键 " + targetKey + " 与 " + table + " 主键 " + sourceKey + " 不一致");
        Assert.state(!sourceColumns.containsKey(deletedBy) && !sourceColumns.containsKey(deletedTime),
                table + " 业务字段与删除审计字段重名");
        Assert.state(target.column(deletedBy).jdbcType() == Types.BIGINT, archive + "." + deletedBy + " 应为 BIGINT");
        Assert.state(target.column(deletedTime).jdbcType() == Types.TIMESTAMP,
                archive + "." + deletedTime + " 应为 DATETIME 或 TIMESTAMP");
        if (properties.isStrictSchemaValidation()) {
            validateStrictly(connection, source, target);
            return;
        }
        sourceColumns.forEach((name, column) -> {
            Column archived = target.column(name);
            Assert.state(archived.canStore(column), archive + "." + name + " 类型或容量与 " + table + " 不兼容");
            Assert.state(!column.nullable() || archived.nullable(), archive + "." + name + " 必须允许 NULL");
        });
        target.columns().forEach((name, column) -> {
            if (!sourceColumns.containsKey(name) && !name.equalsIgnoreCase(deletedBy) && !name.equalsIgnoreCase(deletedTime)) {
                Assert.state(column.optional(), archive + "." + name + " 归档时未赋值且缺少默认值");
            }
        });
    }

    /**
     * 按名称双向比较，允许列顺序、主键自增属性和业务索引不同。
     * 例如只在业务表将 nickname 改为 display_name 时，同时报告缺少新列和多出旧列。
     *
     * @param connection 当前数据库连接
     * @param source     业务表
     * @param target     归档表
     * @throws SQLException 读取数据库列定义失败
     * @throws IllegalStateException 两表业务字段不一致或存在无法显式写入的生成列
     */
    private void validateStrictly(Connection connection, Table source, Table target) throws SQLException {
        Map<String, Definition> expected = definitions(connection, source);
        Map<String, Definition> actual = definitions(connection, target);
        actual.remove(properties.getDeletedByColumnName());
        actual.remove(properties.getDeletedTimeColumnName());

        List<String> differences = new ArrayList<>();
        expected.forEach((name, definition) -> {
            Definition archived = actual.remove(name);
            if (archived == null) {
                differences.add("归档表缺少字段 " + name);
            } else if (!definition.equals(archived)) {
                differences.add(name + " 字段定义不一致，业务表为 " + definition.describe()
                        + "，归档表为 " + archived.describe());
            }
        });
        actual.keySet().forEach(name -> differences.add("归档表多出字段 " + name));
        if (!differences.isEmpty()) {
            throw new IllegalStateException("逻辑删除表结构不一致，业务表 " + source.name() + "，归档表 " + target.name()
                    + "\n - " + String.join("\n - ", differences));
        }
    }

    /**
     * MySQL 从数据字典读取完整列类型、排序规则和自动更新属性，避免 JDBC 丢失枚举值等细节。
     * 其他数据库使用 JDBC 提供的类型、容量、小数位、可空性和默认值。
     *
     * @param connection 当前数据库连接
     * @param table      已通过主键检查的表
     * @return 按列名索引、忽略列名大小写的业务字段定义
     * @throws SQLException 读取列定义失败
     * @throws IllegalStateException 包含生成列或两次读取的列集合不一致
     */
    private Map<String, Definition> definitions(Connection connection, Table table) throws SQLException {
        if ("MySQL".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName())) {
            return mysqlDefinitions(connection, table);
        }
        Map<String, Definition> result = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        table.columns().forEach((name, column) -> {
            Assert.state(!column.generated(), table.name() + "." + name + " 是生成列，归档和恢复不支持显式写入");
            String type = "%s(size=%d, scale=%d)".formatted(column.typeName(), column.size(), column.scale());
            String extra = column.autoIncrement() && !name.equalsIgnoreCase(table.key()) ? "auto_increment" : "";
            result.put(name, new Definition(type, column.nullable(), column.defaultValue(), extra));
        });
        return result;
    }

    /**
     * 读取当前 MySQL 库的列定义。只忽略主键的自增属性，保留其他列的自动更新等属性。
     *
     * @param connection 业务库连接
     * @param table      对应的 JDBC 表元数据
     * @return 按列名索引的 MySQL 字段定义
     * @throws SQLException 查询数据字典失败
     * @throws IllegalStateException 包含生成列或数据字典与 JDBC 返回的列集合不一致
     */
    private Map<String, Definition> mysqlDefinitions(Connection connection, Table table) throws SQLException {
        String sql = """
                SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT, CHARACTER_SET_NAME, COLLATION_NAME,
                       EXTRA, GENERATION_EXPRESSION <> '' AS IS_GENERATED
                FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?
                """;
        Map<String, Definition> result = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, table.name());
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    String name = rs.getString("COLUMN_NAME");
                    // 某些版本的 Connector/J 会将 DEFAULT_GENERATED 也视为生成列。
                    Assert.state(!rs.getBoolean("IS_GENERATED"),
                            table.name() + "." + name + " 是生成列，归档和恢复不支持显式写入");
                    String type = rs.getString("COLUMN_TYPE");
                    String charset = rs.getString("CHARACTER_SET_NAME");
                    if (charset != null) {
                        type += " CHARACTER SET " + charset + " COLLATE " + rs.getString("COLLATION_NAME");
                    }
                    String extra = rs.getString("EXTRA");
                    if (name.equalsIgnoreCase(table.key())) {
                        extra = extra.replace("auto_increment", "").trim();
                    }
                    result.put(name, new Definition(type, "YES".equals(rs.getString("IS_NULLABLE")),
                            rs.getString("COLUMN_DEFAULT"), extra));
                }
            }
        }
        Assert.state(result.keySet().equals(table.columns().keySet()), table.name() + " 的数据字典与 JDBC 字段列表不一致");
        return result;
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
                        rs.getString("COLUMN_DEF"), "YES".equals(rs.getString("IS_AUTOINCREMENT")),
                        "YES".equals(rs.getString("IS_GENERATEDCOLUMN"))));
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
     * @param jdbcType      JDBC 类型代码
     * @param typeName      数据库报告的类型名称
     * @param size          列容量，数值类型表示总精度
     * @param scale         小数位数
     * @param nullable      是否允许写入 {@code NULL}
     * @param defaultValue  数据库报告的默认值
     * @param autoIncrement 是否自增
     * @param generated     是否为数据库计算的生成列
     */
    private record Column(int jdbcType, String typeName, int size, int scale, boolean nullable,
                          String defaultValue, boolean autoIncrement, boolean generated) {
        /**
         * 判断插入归档记录时能否省略该列。
         *
         * @return 列允许空值或数据库可自行提供列值时为 {@code true}
         */
        boolean optional() {
            return nullable || defaultValue != null || autoIncrement || generated;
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

    /**
     * 严格模式按数据库报告的字段定义逐项比较，保留枚举成员和默认值的大小写。
     *
     * @param type         含容量及字符集信息的列类型
     * @param nullable     是否允许空值
     * @param defaultValue 默认值
     * @param extra        自动更新等额外属性
     */
    private record Definition(String type, boolean nullable, String defaultValue, String extra) {
        /**
         * 返回便于对照两表差异的列定义。
         *
         * @return 用于启动异常的字段说明
         */
        String describe() {
            String description = type + (nullable ? " NULL" : " NOT NULL");
            if (defaultValue != null) {
                String value = extra.contains("DEFAULT_GENERATED") ? defaultValue : "'" + defaultValue.replace("'", "''") + "'";
                description += " DEFAULT " + value;
            }
            String attributes = extra.replace("DEFAULT_GENERATED", "").trim();
            return attributes.isEmpty() ? description : description + " " + attributes;
        }
    }
}
