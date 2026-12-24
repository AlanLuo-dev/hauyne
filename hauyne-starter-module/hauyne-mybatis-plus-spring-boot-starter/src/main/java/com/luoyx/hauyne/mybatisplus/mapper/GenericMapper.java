package com.luoyx.hauyne.mybatisplus.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.Constants;
import com.luoyx.hauyne.mybatisplus.dto.DeletedRecord;
import com.luoyx.hauyne.mybatisplus.injector.logicdelete.condition.LambdaLogicDeleteWrapper;
import com.luoyx.hauyne.mybatisplus.injector.logicdelete.condition.LogicDeleteByBatchIdsCondition;
import com.luoyx.hauyne.mybatisplus.injector.logicdelete.condition.LogicDeleteByIdCondition;
import com.luoyx.hauyne.mybatisplus.query.PageQuery;
import org.apache.ibatis.annotations.Param;
import org.springframework.transaction.annotation.Transactional;

import java.io.Serializable;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * 业务 Mapper 的公共接口。归档写操作的事务边界位于公开入口，
 * Service 转发和直接调用 Spring 管理的 Mapper 均执行同一套校验。
 */
public interface GenericMapper<T> extends BaseMapper<T> {

    <U, Q extends PageQuery> List<U> findPage(Q query);

    @Transactional(rollbackFor = Exception.class)
    default int logicDeleteById(LogicDeleteByIdCondition condition) {
        Objects.requireNonNull(condition, "删除条件不能为空");
        return new LogicDeleteExecutor(this).archive(List.of(condition.getId()), condition);
    }

    @Transactional(rollbackFor = Exception.class)
    default int logicDeleteByBatchIds(LogicDeleteByBatchIdsCondition condition) {
        Objects.requireNonNull(condition, "删除条件不能为空");
        return new LogicDeleteExecutor(this).archive(condition.getIds(), condition);
    }

    @Transactional(rollbackFor = Exception.class)
    default int logicDelete(LambdaLogicDeleteWrapper<T> wrapper) {
        if (wrapper == null) {
            throw new IllegalArgumentException("归档删除条件不能为空");
        }
        wrapper.validateForDelete();
        return new LogicDeleteExecutor(this).archiveMatching(wrapper);
    }

    DeletedRecord<T> selectDeletedById(@Param("id") Serializable id);

    List<DeletedRecord<T>> selectDeletedList(@Param(Constants.WRAPPER) LambdaQueryWrapper<T> wrapper);

    /** 恢复成功后移出回收站。主键或业务唯一键冲突时整个事务回滚。 */
    @Transactional(rollbackFor = Exception.class)
    default int restoreByIds(Collection<? extends Serializable> ids) {
        return new LogicDeleteExecutor(this).restore(ids);
    }

    /** 仅删除回收站中的记录，业务表不受影响。 */
    @Transactional(rollbackFor = Exception.class)
    default int purgeByIds(Collection<? extends Serializable> ids) {
        return new LogicDeleteExecutor(this).purge(ids);
    }
}
