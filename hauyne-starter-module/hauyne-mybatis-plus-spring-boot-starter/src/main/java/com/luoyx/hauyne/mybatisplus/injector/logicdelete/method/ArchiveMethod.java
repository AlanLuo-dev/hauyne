package com.luoyx.hauyne.mybatisplus.injector.logicdelete.method;

import com.baomidou.mybatisplus.core.injector.AbstractMethod;
import com.baomidou.mybatisplus.core.metadata.TableFieldInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.luoyx.hauyne.mybatisplus.dto.DeletedRecord;
import com.luoyx.hauyne.mybatisplus.injector.logicdelete.LogicDeleteProperties;
import org.apache.ibatis.executor.keygen.NoKeyGenerator;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.ResultFlag;
import org.apache.ibatis.mapping.ResultMap;
import org.apache.ibatis.mapping.ResultMapping;
import org.apache.ibatis.mapping.SqlCommandType;
import org.apache.ibatis.mapping.SqlSource;
import org.apache.ibatis.mapping.StatementType;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 为每个业务 Mapper 生成归档、恢复、清理和回收站查询所需的 SQL 映射。
 * 每个实例只注册一条语句，写操作由执行器在同一事务内按顺序调用。
 */
public final class ArchiveMethod extends AbstractMethod {

    /**
     * 归档流程中可独立执行的 SQL 操作。
     */
    public enum Operation {
        LOCK_ACTIVE,	// 按主键锁定待归档的业务记录
        LOCK_MATCHING,	// 按 Lambda 条件锁定业务记录并返回主键
        LOCK_DELETED,	// 按主键锁定待恢复或清理的归档记录
        ARCHIVE,	// 将业务记录和删除审计信息写入归档表
        DELETE_ACTIVE,	// 从业务表删除已归档的记录
        RESTORE,	// 按原主键将归档记录写回业务表
        PURGE,	// 从归档表移除已恢复或待永久清理的记录
        SELECT_DELETED_BY_ID,	// 按主键查询单条归档记录
        SELECT_DELETED_LIST;	// 按条件查询归档记录列表

        /**
         * 生成 Mapper 命名空间下的语句名称。
         *
         * @return 回收站查询对应的 Mapper 方法名，或带 {@code __hauyne_} 前缀的内部语句名
         */
        public String statement() {
            return switch (this) {
                case SELECT_DELETED_BY_ID -> "selectDeletedById";
                case SELECT_DELETED_LIST -> "selectDeletedList";
                default -> "__hauyne_" + name();
            };
        }
    }

    private static final String BY_IDS = """
            WHERE <choose>
                <when test="ids != null and !ids.isEmpty()">
                    %s IN <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
                </when>
                <otherwise>1 = 0</otherwise>
            </choose>
            """;

    private final Operation operation;
    private final String sql;

    /**
     * 将一次数据库操作与它的 SQL 模板关联。
     *
     * @param operation 决定语句名称和注册方式的操作类型
     * @param sql       使用当前实体的表名和映射列生成的 SQL 模板
     */
    private ArchiveMethod(Operation operation, String sql) {
        super(operation.statement());
        this.operation = operation;
        this.sql = sql;
    }

    /**
     * 根据实体映射生成业务表与归档表之间的读写语句。归档时额外写入删除人和删除时间，恢复时只复制业务列。
     *
     * @param table      含主键和字段映射的业务表元数据
     * @param properties 归档表前缀和删除审计列配置
     * @return 待注入当前 Mapper 的锁定、写入和查询方法
     */
    public static List<AbstractMethod> forTable(TableInfo table, LogicDeleteProperties properties) {
        String source = table.getTableName();
        String archive = archiveName(source, properties.getDeletedTableNamePrefix());
        String key = table.getKeyColumn();
        String by = properties.getDeletedByColumnName();
        String time = properties.getDeletedTimeColumnName();
        String columns = Stream.concat(Stream.of(key), table.getFieldList().stream().map(TableFieldInfo::getColumn))
                .collect(Collectors.joining(", "));
        String filter = BY_IDS.formatted(key);
        String activeKeys = "SELECT " + key + " FROM " + source + " ";
        String deletedKeys = "SELECT " + key + " FROM " + archive + " ";
        String read = "SELECT " + table.getAllSqlSelect() + ", " + key + " AS hauyne_archive_key, "
                + by + " AS hauyne_deleted_by, " + time + " AS hauyne_deleted_time FROM " + archive + " ";
        return List.of(
                new ArchiveMethod(Operation.LOCK_ACTIVE, activeKeys + filter),
                new ArchiveMethod(Operation.LOCK_MATCHING, activeKeys),
                new ArchiveMethod(Operation.LOCK_DELETED, deletedKeys + filter),
                new ArchiveMethod(Operation.ARCHIVE, "INSERT INTO " + archive + " (" + columns + ", " + by + ", "
                        + time + ") SELECT " + columns + ", #{audit.deletedBy}, #{audit.deletedTime} FROM " + source + " " + filter),
                new ArchiveMethod(Operation.DELETE_ACTIVE, "DELETE FROM " + source + " " + filter),
                new ArchiveMethod(Operation.RESTORE, "INSERT INTO " + source + " (" + columns + ") SELECT "
                        + columns + " FROM " + archive + " " + filter),
                new ArchiveMethod(Operation.PURGE, "DELETE FROM " + archive + " " + filter),
                new ArchiveMethod(Operation.SELECT_DELETED_BY_ID, read + "WHERE " + key + " = #{id}"),
                new ArchiveMethod(Operation.SELECT_DELETED_LIST, read)
        );
    }

    /**
     * 在实际表名前插入归档前缀，保留库名和表名外层的引号。
     *
     * @param table  实体映射的业务表名，可带库名或引号
     * @param prefix 归档表名前缀
     * @return 与业务表位于同一库的归档表名
     */
    private static String archiveName(String table, String prefix) {
        int start = table.lastIndexOf('.') + 1;
        if (table.charAt(start) == '`' || table.charAt(start) == '"') {
            start++;
        }
        return table.substring(0, start) + prefix + table.substring(start);
    }

    /**
     * 按操作类型注册语句。归档和恢复都沿用原主键，因此插入时无需生成新主键。
     *
     * @param mapper 接收 SQL 映射的业务 Mapper 接口
     * @param entity Mapper 对应的业务实体类型
     * @param table  业务表的映射信息
     * @return 当前操作注册的 MyBatis 语句映射
     */
    @Override
    public MappedStatement injectMappedStatement(Class<?> mapper, Class<?> entity, TableInfo table) {
        return switch (operation) {
            case ARCHIVE, RESTORE -> addInsertMappedStatement(mapper, Map.class, script(sql), NoKeyGenerator.INSTANCE, null, null);
            case DELETE_ACTIVE, PURGE -> addDeleteMappedStatement(mapper, methodName, script(sql));
            case LOCK_ACTIVE, LOCK_MATCHING, LOCK_DELETED -> lockStatement(table);
            case SELECT_DELETED_BY_ID, SELECT_DELETED_LIST -> readStatement(mapper, table);
        };
    }

    /**
     * 注册回收站查询。列表查询支持实体条件和排序，未指定排序或附加 SQL 时默认按主键倒序。
     *
     * @param mapper 查询所属的业务 Mapper 接口
     * @param table  用于构造查询条件和快照映射的业务表元数据
     * @return 将归档行映射为 {@link DeletedRecord} 的查询语句
     */
    private MappedStatement readStatement(Class<?> mapper, TableInfo table) {
        String query = sql;
        if (operation == Operation.SELECT_DELETED_LIST) {
            query += sqlWhereEntityWrapper(true, table)
                    + " <if test=\"ew == null or (ew.expression.orderBy.isEmpty() and ew.sqlSegment == ew.expression.sqlSegment)\">ORDER BY "
                    + table.getKeyColumn() + " DESC</if>";
        }
        return addMappedStatement(mapper, methodName, script(query), SqlCommandType.SELECT, Map.class,
                deletedRecordMap(mapper, table), null, NoKeyGenerator.INSTANCE, null, null);
    }

    /**
     * 将 SQL 模板解析成支持 MyBatis 动态标签的脚本。
     *
     * @param query 包含参数占位符或动态标签的 SQL 模板
     * @return 使用 {@link Map} 接收参数的 SQL 源
     */
    private SqlSource script(String query) {
        return createSqlSource(configuration, "<script>" + query + "</script>", Map.class);
    }

    /**
     * 注册按主键排序的 {@code SELECT ... FOR UPDATE}，让锁定查询直接访问数据库。
     * 动态条件展开后再次检查 WHERE 子句，防止空条件锁定整张表。
     *
     * @param table 提供主键列名、主键类型和条件映射的业务表元数据
     * @return 仅返回已锁定主键的查询语句
     */
    private MappedStatement lockStatement(TableInfo table) {
        String query = sql;
        if (operation == Operation.LOCK_MATCHING) {
            query += sqlWhereEntityWrapper(true, table);
        }
        SqlSource source = script(query + " ORDER BY " + table.getKeyColumn() + " FOR UPDATE");
        // 再检查实际生成的 WHERE，防止动态条件全部消失。锁定读必须跳过一、二级缓存。
        SqlSource guarded = parameter -> {
            var bound = source.getBoundSql(parameter);
            if (!bound.getSql().matches("(?is).*\\sWHERE\\s+.+\\sORDER BY\\s.*")) {
                throw new IllegalArgumentException("禁止无条件锁定整张表");
            }
            return bound;
        };
        return builderAssistant.addMappedStatement(methodName, guarded, StatementType.PREPARED, SqlCommandType.SELECT,
                null, null, null, Map.class, null, table.getKeyType(), null,
                true, false, false, NoKeyGenerator.INSTANCE, null, null, configuration.getDatabaseId(), languageDriver, null);
    }

    /**
     * 为当前 Mapper 创建或复用回收站结果映射。原实体作为嵌套快照，主键和删除审计信息单独映射。
     *
     * @param mapper 用于区分不同实体结果映射的业务 Mapper 接口
     * @param table  提供主键类型和原实体查询映射的业务表元数据
     * @return {@link DeletedRecord} 结果映射的完整标识
     */
    private String deletedRecordMap(Class<?> mapper, TableInfo table) {
        String prefix = mapper.getName() + ".__hauyne_";
        String id = prefix + "deletedRecord";
        if (configuration.hasResultMap(id)) {
            return id;
        }
        String entityMap = table.getResultMap();
        if (entityMap == null) {
            entityMap = prefix + "snapshot";
            configuration.addResultMap(new ResultMap.Builder(configuration, entityMap,
                    table.getEntityType(), List.of(), true).build());
        }
        List<ResultMapping> mappings = new ArrayList<>();
        mappings.add(new ResultMapping.Builder(configuration, "id", "hauyne_archive_key", table.getKeyType())
                .flags(List.of(ResultFlag.ID)).build());
        mappings.add(new ResultMapping.Builder(configuration, "entity", null, table.getEntityType())
                .nestedResultMapId(entityMap).build());
        mappings.add(new ResultMapping.Builder(configuration, "deletedBy", "hauyne_deleted_by", Long.class).build());
        mappings.add(new ResultMapping.Builder(configuration, "deletedTime", "hauyne_deleted_time", LocalDateTime.class).build());
        configuration.addResultMap(new ResultMap.Builder(configuration, id, DeletedRecord.class, mappings, false).build());
        return id;
    }
}
