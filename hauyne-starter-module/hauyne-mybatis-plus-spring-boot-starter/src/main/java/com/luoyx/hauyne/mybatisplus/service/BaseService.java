package com.luoyx.hauyne.mybatisplus.service;


import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.IService;
import com.luoyx.hauyne.mybatisplus.dto.DeletedRecord;
import com.luoyx.hauyne.mybatisplus.dto.PageResult;
import com.luoyx.hauyne.mybatisplus.injector.logicdelete.condition.LambdaLogicDeleteWrapper;
import com.luoyx.hauyne.mybatisplus.query.PageQuery;

import java.io.Serializable;
import java.util.Collection;
import java.util.List;

/**
 * 提供业务分页、归档删除和回收站操作的通用服务接口。
 * 业务需要保留删除快照时应显式调用 {@code logicDelete} 系列方法。
 *
 * @param <T> 业务表对应的实体类型
 * @author LuoYingxiong
 */
public interface BaseService<T> extends IService<T> {

    /**
     * 分页查询业务数据并统计符合条件的总条数。
     *
     * @param <U>   每行查询结果的类型
     * @param <Q>   分页查询条件的类型
     * @param query 分页参数及业务筛选条件
     * @return 当前页记录及分页统计信息
     */
    <U, Q extends PageQuery> PageResult<U> findPage(Q query);


    /**
     * 分页查询业务数据，可按需跳过总条数统计。
     *
     * @param <U>   每行查询结果的类型
     * @param <Q>   分页查询条件的类型
     * @param query 分页参数及业务筛选条件
     * @param count 是否执行总条数查询
     * @return 当前页记录及分页信息
     */
    <U, Q extends PageQuery> PageResult<U> findPage(Q query, boolean count);

    /**
     * 按主键归档一条记录，写入删除审计信息后删除原记录。
     *
     * @param id 待归档的业务主键
     * @return 实际从业务表删除的行数，未命中时为 0
     * @throws IllegalArgumentException 主键为 {@code null}
     */
    int logicDeleteById(Serializable id);

    /**
     * 按主键批量归档并删除业务记录，所有批次共用一个事务。
     *
     * @param ids 业务主键集合，重复主键只处理一次，跳过不存在的主键
     * @return 实际从业务表删除的总行数，集合为 {@code null} 或空集合时为 0
     * @throws IllegalArgumentException 集合中含有 {@code null} 元素
     */
    int logicDeleteByBatchIds(Collection<? extends Serializable> ids);

    /**
     * 锁定符合条件的主键，再按固定的主键集合分批归档和删除。
     *
     * @param wrapper 指定归档范围的 Lambda 删除条件
     * @return 实际从业务表删除的总行数
     * @throws IllegalArgumentException 条件为空或包含不支持的 SQL 子句
     */
    int logicDelete(LambdaLogicDeleteWrapper<T> wrapper);

    /**
     * 通过 {@link #logicDeleteByBatchIds(Collection)} 批量归档并删除记录。
     *
     * @param ids 业务主键集合，重复主键只处理一次，跳过不存在的主键
     * @return 实际从业务表删除的总行数，集合为 {@code null} 或空集合时为 0
     * @throws IllegalArgumentException 集合中含有 {@code null} 元素
     */
    default int logicDeleteByIds(Collection<? extends Serializable> ids) {
        return logicDeleteByBatchIds(ids);
    }

    /**
     * 按原业务主键查询回收站中的单条记录。
     *
     * @param id 原业务记录的主键
     * @return 带删除审计信息的实体快照，未命中时为 {@code null}
     */
    DeletedRecord<T> getDeletedById(Serializable id);

    /**
     * 按业务实体字段查询回收站，默认按主键倒序排列。
     *
     * @param wrapper 基于业务实体的筛选和排序条件，传 {@code null} 查询全部
     * @return 含原实体快照和删除审计信息的归档记录列表
     */
    List<DeletedRecord<T>> listDeleted(LambdaQueryWrapper<T> wrapper);

    /**
     * 查询回收站中的全部记录。
     *
     * @return 按原业务主键倒序排列的归档记录列表
     */
    default List<DeletedRecord<T>> listDeleted() {
        return listDeleted(null);
    }

    /**
     * 按业务实体字段筛选并分页查询回收站。
     *
     * @param page    分页参数，页码从 1 开始，每页 1 至 500 条
     * @param wrapper 基于业务实体的筛选和排序条件，传 {@code null} 查询全部
     * @return 含归档记录、总条数及页码信息的分页结果
     * @throws IllegalArgumentException 分页参数缺失或超出允许范围
     */
    PageResult<DeletedRecord<T>> pageDeleted(PageQuery page, LambdaQueryWrapper<T> wrapper);

    /**
     * 按原业务主键倒序分页查询回收站。
     *
     * @param page 分页参数，页码从 1 开始，每页 1 至 500 条
     * @return 含归档记录、总条数及页码信息的分页结果
     * @throws IllegalArgumentException 分页参数缺失或超出允许范围
     */
    default PageResult<DeletedRecord<T>> pageDeleted(PageQuery page) {
        return pageDeleted(page, null);
    }

    /**
     * 按原主键恢复一条业务记录，成功后将其移出回收站。
     *
     * @param id 待恢复的归档记录主键
     * @return 恢复成功时为 1，未命中时为 0
     */
    default int restoreById(Serializable id) {
        return restoreByIds(List.of(id));
    }

    /**
     * 批量恢复归档记录并移出回收站。主键或业务唯一键冲突时整笔事务回滚。
     *
     * @param ids 待恢复的归档记录主键集合，重复主键只处理一次
     * @return 成功恢复的记录数，集合为空或均未命中时为 0
     */
    int restoreByIds(Collection<? extends Serializable> ids);

    /**
     * 永久清理回收站中的一条记录。
     *
     * @param id 待清理的归档记录主键
     * @return 清理成功时为 1，未命中时为 0
     */
    default int purgeById(Serializable id) {
        return purgeByIds(List.of(id));
    }

    /**
     * 批量永久清理回收站中的记录，操作范围仅限归档表。
     *
     * @param ids 待永久清理的归档记录主键集合，重复主键只处理一次
     * @return 实际从归档表删除的行数，集合为空或均未命中时为 0
     */
    int purgeByIds(Collection<? extends Serializable> ids);
}
