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
 * 提供通用分页查询和归档操作的业务 Mapper 接口。
 * 公开写方法声明事务，Service 转发和直接调用 Spring 管理的 Mapper 共用同一套校验。
 *
 * @param <T> 业务表对应的实体类型
 */
public interface GenericMapper<T> extends BaseMapper<T> {

    /**
     * 执行由业务 Mapper 定义的查询。调用前通过 PageHelper 设置分页参数即可取得分页结果。
     *
     * @param <U>   每行查询结果的类型
     * @param <Q>   分页查询条件的类型
     * @param query 业务筛选条件和分页参数
     * @return 符合条件的结果列表
     */
    <U, Q extends PageQuery> List<U> findPage(Q query);

    /**
     * 按主键锁定一条业务记录，归档成功后从业务表删除。
     *
     * @param condition 包含主键、删除人和删除时间的单条删除条件
     * @return 实际从业务表删除的行数，未命中时为 0
     */
    @Transactional(rollbackFor = Exception.class)
    default int logicDeleteById(LogicDeleteByIdCondition condition) {
        Objects.requireNonNull(condition, "删除条件不能为空");
        return new LogicDeleteExecutor(this).archive(List.of(condition.getId()), condition);
    }

    /**
     * 按主键分批归档业务记录，重复主键只处理一次，跳过不存在的主键。
     *
     * @param condition 包含主键集合和本次删除审计信息的批量删除条件
     * @return 实际从业务表删除的总行数，主键集合为空时为 0
     */
    @Transactional(rollbackFor = Exception.class)
    default int logicDeleteByBatchIds(LogicDeleteByBatchIdsCondition condition) {
        Objects.requireNonNull(condition, "删除条件不能为空");
        return new LogicDeleteExecutor(this).archive(condition.getIds(), condition);
    }

    /**
     * 校验删除条件并锁定匹配的主键，随后只按这些主键归档和删除。
     *
     * @param wrapper 提供有效筛选条件的 Lambda 删除构造器
     * @return 实际从业务表删除的总行数
     * @throws IllegalArgumentException 构造器为空、缺少有效条件或含有不支持的 SQL 子句
     */
    @Transactional(rollbackFor = Exception.class)
    default int logicDelete(LambdaLogicDeleteWrapper<T> wrapper) {
        if (wrapper == null) {
            throw new IllegalArgumentException("归档删除条件不能为空");
        }
        wrapper.validateForDelete();
        return new LogicDeleteExecutor(this).archiveMatching(wrapper);
    }

    /**
     * 按原业务主键查询一条归档记录。
     *
     * @param id 原业务记录的主键
     * @return 带删除审计信息的实体快照，未命中时为 {@code null}
     */
    DeletedRecord<T> selectDeletedById(@Param("id") Serializable id);

    /**
     * 查询回收站中符合条件的记录，默认按原业务主键倒序排列。
     *
     * @param wrapper 基于业务实体的筛选和排序条件，传 {@code null} 查询全部
     * @return 含原实体快照及删除审计信息的归档记录列表
     */
    List<DeletedRecord<T>> selectDeletedList(@Param(Constants.WRAPPER) LambdaQueryWrapper<T> wrapper);

    /**
     * 按原主键恢复归档记录，成功后移出回收站。主键或业务唯一键冲突时整个事务回滚。
     *
     * @param ids 待恢复的主键集合，重复主键只处理一次
     * @return 成功恢复的记录数，集合为空或均未命中时为 0
     */
    @Transactional(rollbackFor = Exception.class)
    default int restoreByIds(Collection<? extends Serializable> ids) {
        return new LogicDeleteExecutor(this).restore(ids);
    }

    /**
     * 永久清理指定主键的归档记录，操作范围仅限回收站。
     *
     * @param ids 待清理的主键集合，重复主键只处理一次
     * @return 实际清理的归档记录数，集合为空或均未命中时为 0
     */
    @Transactional(rollbackFor = Exception.class)
    default int purgeByIds(Collection<? extends Serializable> ids) {
        return new LogicDeleteExecutor(this).purge(ids);
    }
}
