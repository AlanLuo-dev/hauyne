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

/** 每个操作单独注册。中间写操作只由 LogicDeleteExecutor 在事务内调用。 */
public final class ArchiveMethod extends AbstractMethod {

    public enum Operation {
        LOCK_ACTIVE, LOCK_MATCHING, LOCK_DELETED, ARCHIVE, DELETE_ACTIVE, RESTORE, PURGE,
        SELECT_DELETED_BY_ID, SELECT_DELETED_LIST;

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

    private ArchiveMethod(Operation operation, String sql) {
        super(operation.statement());
        this.operation = operation;
        this.sql = sql;
    }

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

    private static String archiveName(String table, String prefix) {
        int start = table.lastIndexOf('.') + 1;
        if (table.charAt(start) == '`' || table.charAt(start) == '"') {
            start++;
        }
        return table.substring(0, start) + prefix + table.substring(start);
    }

    @Override
    public MappedStatement injectMappedStatement(Class<?> mapper, Class<?> entity, TableInfo table) {
        return switch (operation) {
            case ARCHIVE, RESTORE -> addInsertMappedStatement(mapper, Map.class, script(sql), NoKeyGenerator.INSTANCE, null, null);
            case DELETE_ACTIVE, PURGE -> addDeleteMappedStatement(mapper, methodName, script(sql));
            case LOCK_ACTIVE, LOCK_MATCHING, LOCK_DELETED -> lockStatement(table);
            case SELECT_DELETED_BY_ID, SELECT_DELETED_LIST -> readStatement(mapper, table);
        };
    }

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

    private SqlSource script(String query) {
        return createSqlSource(configuration, "<script>" + query + "</script>", Map.class);
    }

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
