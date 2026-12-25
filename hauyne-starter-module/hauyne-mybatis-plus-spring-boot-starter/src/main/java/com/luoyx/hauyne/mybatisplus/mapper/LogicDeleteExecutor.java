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
 * 在当前 Mapper 的 Spring 事务中执行归档、恢复和永久清理。
 * 通过当前 Mapper 的会话调用内部 SQL，业务代码只需调用 {@link GenericMapper} 提供的完整操作。
 * 先锁定目标记录，再按锁定的主键执行写操作。各批次共享事务，任何一步行数异常都会触发回滚。
 */
final class LogicDeleteExecutor {

    private static final int BATCH_SIZE = 500;

    private final String namespace;
    private final SqlSessionTemplate session;

    /**
     * 从 Mapper 代理取得语句命名空间和会话，确认写操作能够使用当前事务并立即取得影响行数。
     *
     * @param mapper 发起操作的业务 Mapper 代理
     * @throws IllegalStateException 事务或会话不支持归档写入，或当前 Mapper 未注册归档操作
     */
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

    /**
     * 按主键分批锁定业务记录，逐批归档并删除原记录。
     *
     * @param ids   待归档的业务主键集合
     * @param audit 各批次共用的删除人和删除时间
     * @return 实际从业务表删除的总行数
     */
    int archive(Collection<? extends Serializable> ids, LogicDeleteAuditValue audit) {
        return byIds(ids, Operation.LOCK_ACTIVE, locked -> archiveLocked(locked, audit));
    }

    /**
     * 一次性锁定符合条件的全部业务记录，再按固定的主键集合分批归档。
     * 锁定完成后生成本次操作共用的审计信息。
     *
     * @param wrapper 已通过删除条件校验的筛选器
     * @return 实际从业务表删除的总行数，未命中时为 0
     */
    int archiveMatching(LambdaLogicDeleteWrapper<?> wrapper) {
        List<Serializable> locked = session.selectList(id(Operation.LOCK_MATCHING), Map.of("ew", wrapper));
        LogicDeleteAuditValue audit = new LogicDeleteAuditValue();
        return inBatches(locked, batch -> archiveLocked(batch, audit));
    }

    /**
     * 复制一批已锁定的业务记录，确认归档行数符合预期后再删除原记录。
     *
     * @param ids   当前批次已锁定的业务主键
     * @param audit 写入归档表的删除人和删除时间
     * @return 本批次从业务表删除的行数
     */
    private int archiveLocked(List<Serializable> ids, LogicDeleteAuditValue audit) {
        int inserted = session.insert(id(Operation.ARCHIVE), Map.of("ids", ids, "audit", audit));
        checkRows("归档", ids.size(), inserted);
        return deleteLocked(Operation.DELETE_ACTIVE, ids);
    }

    /**
     * 将锁定的归档记录按原主键写回业务表，核对写入行数后移出回收站。
     * 主键或业务唯一键冲突时由外层事务回滚整批恢复操作。
     *
     * @param ids 待恢复的归档记录主键集合
     * @return 实际恢复并移出回收站的记录数
     */
    int restore(Collection<? extends Serializable> ids) {
        return byIds(ids, Operation.LOCK_DELETED, locked -> {
            int restored = session.insert(id(Operation.RESTORE), Map.of("ids", locked));
            checkRows("恢复", locked.size(), restored);
            return deleteLocked(Operation.PURGE, locked);
        });
    }

    /**
     * 分批锁定并永久清理归档表中的记录。
     *
     * @param ids 待清理的归档记录主键集合
     * @return 实际从归档表删除的总行数
     */
    int purge(Collection<? extends Serializable> ids) {
        return byIds(ids, Operation.LOCK_DELETED, locked -> deleteLocked(Operation.PURGE, locked));
    }

    /**
     * 按已锁定的主键删除记录，并核对实际影响行数。
     *
     * @param operation 删除原记录使用 {@link Operation#DELETE_ACTIVE}，清理归档使用 {@link Operation#PURGE}
     * @param ids       当前批次已锁定的主键
     * @return 本批次实际删除的行数
     */
    private int deleteLocked(Operation operation, List<Serializable> ids) {
        int deleted = session.delete(id(operation), Map.of("ids", ids));
        checkRows(operation == Operation.PURGE ? "清除归档" : "删除原记录", ids.size(), deleted);
        return deleted;
    }

    /**
     * 按输入顺序去重，分批锁定实际存在的记录，只将命中的主键交给后续操作。
     *
     * @param ids    请求处理的主键集合，允许为 {@code null} 或空集合
     * @param lock   指定锁定业务表或归档表的查询操作
     * @param action 接收本批次已锁定的主键并返回实际处理行数的操作
     * @return 各批次处理行数之和，集合为空或均未命中时为 0
     * @throws IllegalArgumentException 主键集合中含有 {@code null} 元素
     */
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

    /**
     * 将主键列表按每批最多 {@value #BATCH_SIZE} 个拆分，各批次在调用方的事务内依次执行。
     *
     * @param ids    要分批处理的主键列表
     * @param action 接收一批主键并返回该批影响行数的操作
     * @return 所有批次的影响行数之和
     */
    private static int inBatches(List<Serializable> ids, ToIntFunction<List<Serializable>> action) {
        int rows = 0;
        for (int i = 0; i < ids.size(); i += BATCH_SIZE) {
            rows += action.applyAsInt(ids.subList(i, Math.min(i + BATCH_SIZE, ids.size())));
        }
        return rows;
    }

    /**
     * 校验当前写入步骤是否处理了所有已锁定的记录。
     *
     * @param step     用于定位异常的操作名称
     * @param expected 本批次锁定的记录数
     * @param actual   数据库返回的影响行数
     * @throws IllegalStateException 实际影响行数与锁定记录数不一致
     */
    private static void checkRows(String step, int expected, int actual) {
        if (actual != expected) {
            throw new IllegalStateException(step + "影响行数异常，期望 " + expected + "，实际 " + actual);
        }
    }

    /**
     * 将操作名称解析为当前业务 Mapper 下的语句标识。
     *
     * @param operation 待执行的归档操作
     * @return 包含 Mapper 命名空间的完整 MyBatis 语句标识
     */
    private String id(Operation operation) {
        return namespace + operation.statement();
    }
}
