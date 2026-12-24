package com.luoyx.hauyne.mybatisplus.mapper;

import com.baomidou.mybatisplus.core.metadata.MapperProxyMetadata;
import com.baomidou.mybatisplus.core.toolkit.MybatisUtils;
import com.luoyx.hauyne.mybatisplus.injector.logicdelete.condition.LambdaLogicDeleteWrapper;
import com.luoyx.hauyne.mybatisplus.injector.logicdelete.condition.LogicDeleteAuditValue;
import com.luoyx.hauyne.mybatisplus.injector.logicdelete.method.ArchiveMethod.Operation;
import org.apache.ibatis.session.ExecutorType;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.Serializable;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.ToIntFunction;

/**
 * 每次调用复用当前 Mapper 的 SqlSession，内部单步 SQL 不暴露为公开 Mapper 方法。
 * 所有分片共享外层事务，任一步失败都不能留下半批归档数据。
 */
final class LogicDeleteExecutor {

    private static final int BATCH_SIZE = 500;

    private final String namespace;
    private final SqlSessionTemplate session;

    LogicDeleteExecutor(GenericMapper<?> mapper) {
        MapperProxyMetadata metadata = MybatisUtils.getMapperProxy(mapper);
        namespace = metadata.getMapperInterface().getName() + ".";
        if (!(metadata.getSqlSession() instanceof SqlSessionTemplate template)
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.hasResource(template.getConfiguration().getEnvironment().getDataSource())) {
            throw new IllegalStateException("归档写操作需要同一数据源上的 Spring 事务");
        }
        session = template;
        // 其他数据源的事务也可能触发 Spring 资源绑定，不能让自动提交连接执行两步搬迁。
        try {
            if (TransactionSynchronizationManager.isCurrentTransactionReadOnly() || session.getConnection().getAutoCommit()) {
                throw new IllegalStateException("归档写操作需要可写事务且必须关闭当前连接的自动提交");
            }
        } catch (SQLException e) {
            throw new IllegalStateException("无法确认归档连接的事务状态", e);
        }
        if (session.getExecutorType() == ExecutorType.BATCH) {
            throw new IllegalStateException("归档操作需要即时校验影响行数，不支持 BATCH 执行器");
        }
        if (!session.getConfiguration().hasStatement(id(Operation.LOCK_ACTIVE), false)) {
            throw new IllegalStateException("归档操作需要单主键，且不能与 MyBatis-Plus 原生逻辑删除混用");
        }
    }

    int archive(Collection<? extends Serializable> ids, LogicDeleteAuditValue audit) {
        return byIds(ids, Operation.LOCK_ACTIVE, locked -> archiveLocked(locked, audit));
    }

    int archiveMatching(LambdaLogicDeleteWrapper<?> wrapper) {
        List<Serializable> locked = session.selectList(id(Operation.LOCK_MATCHING), Map.of("ew", wrapper));
        LogicDeleteAuditValue audit = new LogicDeleteAuditValue();
        return inBatches(locked, batch -> archiveLocked(batch, audit));
    }

    private int archiveLocked(List<Serializable> ids, LogicDeleteAuditValue audit) {
        int inserted = session.insert(id(Operation.ARCHIVE), Map.of("ids", ids, "audit", audit));
        checkRows("归档", ids.size(), inserted);
        return deleteLocked(Operation.DELETE_ACTIVE, ids);
    }

    int restore(Collection<? extends Serializable> ids) {
        return byIds(ids, Operation.LOCK_DELETED, locked -> {
            int restored = session.insert(id(Operation.RESTORE), Map.of("ids", locked));
            checkRows("恢复", locked.size(), restored);
            return deleteLocked(Operation.PURGE, locked);
        });
    }

    int purge(Collection<? extends Serializable> ids) {
        return byIds(ids, Operation.LOCK_DELETED, locked -> deleteLocked(Operation.PURGE, locked));
    }

    private int deleteLocked(Operation operation, List<Serializable> ids) {
        int deleted = session.delete(id(operation), Map.of("ids", ids));
        checkRows(operation == Operation.PURGE ? "清除归档" : "删除原记录", ids.size(), deleted);
        return deleted;
    }

    private int byIds(Collection<? extends Serializable> ids, Operation lock,
                      ToIntFunction<List<Serializable>> action) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        if (ids.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("主键集合不能包含 null");
        }
        List<Serializable> unique = new ArrayList<>(new LinkedHashSet<>(ids));
        return inBatches(unique, batch -> {
            List<Serializable> locked = session.selectList(id(lock), Map.of("ids", batch));
            return locked.isEmpty() ? 0 : action.applyAsInt(locked);
        });
    }

    private static int inBatches(List<Serializable> ids, ToIntFunction<List<Serializable>> action) {
        int rows = 0;
        for (int i = 0; i < ids.size(); i += BATCH_SIZE) {
            rows += action.applyAsInt(ids.subList(i, Math.min(i + BATCH_SIZE, ids.size())));
        }
        return rows;
    }

    private static void checkRows(String step, int expected, int actual) {
        if (actual != expected) {
            throw new IllegalStateException(step + "影响行数异常，期望 " + expected + "，实际 " + actual);
        }
    }

    private String id(Operation operation) {
        return namespace + operation.statement();
    }
}
