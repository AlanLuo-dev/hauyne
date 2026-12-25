package com.luoyx.hauyne.mybatisplus.service.impl;


import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.github.pagehelper.Page;
import com.github.pagehelper.PageHelper;
import com.luoyx.hauyne.mybatisplus.dto.DeletedRecord;
import com.luoyx.hauyne.mybatisplus.dto.PageResult;
import com.luoyx.hauyne.mybatisplus.injector.logicdelete.condition.LambdaLogicDeleteWrapper;
import com.luoyx.hauyne.mybatisplus.injector.logicdelete.condition.LogicDeleteByBatchIdsCondition;
import com.luoyx.hauyne.mybatisplus.injector.logicdelete.condition.LogicDeleteByIdCondition;
import com.luoyx.hauyne.mybatisplus.mapper.GenericMapper;
import com.luoyx.hauyne.mybatisplus.query.PageQuery;
import com.luoyx.hauyne.mybatisplus.service.BaseService;

import java.io.Serializable;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * 使用 PageHelper 处理分页，将归档、恢复和清理操作委托给业务 Mapper。
 *
 * @param <N> 提供业务查询和归档操作的 Mapper 类型
 * @param <T> 业务表对应的实体类型
 * @author LuoYingxiong
 */
public class BaseServiceImpl<N extends GenericMapper<T>, T> extends ServiceImpl<N, T> implements BaseService<T> {

    /**
     * 使用默认的总条数统计方式分页查询业务数据。
     *
     * @param <U>   每行查询结果的类型
     * @param <Q>   分页查询条件的类型
     * @param query 分页参数及业务筛选条件
     * @return 当前页记录及分页统计信息
     */
    @Override
    public <U, Q extends PageQuery> PageResult<U> findPage(Q query) {
        return findPage(query, true);
    }

    /**
     * 将当前请求的分页参数交给 PageHelper，再执行业务 Mapper 的查询。
     *
     * @param <U>   每行查询结果的类型
     * @param <Q>   分页查询条件的类型
     * @param query 分页参数及业务筛选条件
     * @param count 是否执行总条数查询
     * @return 当前页记录及分页信息
     */
    @Override
    public <U, Q extends PageQuery> PageResult<U> findPage(Q query, boolean count) {
        PageHelper.startPage(query.getPageIndex(), query.getPageSize(), count);
        return setPageResult(baseMapper.findPage(query));
    }

    /**
     * 将 PageHelper 返回的分页列表转换为统一分页结果。
     *
     * @param <U>  每行查询结果的类型
     * @param list 业务 Mapper 返回的查询结果
     * @return 从 {@link Page} 提取的记录和分页信息，其他列表类型返回未填充的分页对象
     */
    public <U> PageResult<U> setPageResult(List<U> list) {
        PageResult<U> pageResult = new PageResult<>();
        if (list instanceof Page) {
            Page<U> page = (Page<U>) list;
            pageResult.setTotal(page.getTotal());
            pageResult.setRows(list);
            pageResult.setPageNum(page.getPageNum());
            pageResult.setSize(page.size());
            pageResult.setPages(page.getPages());
            pageResult.setSort(page.getOrderBy());
            pageResult.setHasPre(page.getPageNum() - 1 >= 1);
            pageResult.setHasNext(page.getPageNum() + 1 <= page.getPages());
        }

        return pageResult;
    }

    /**
     * 将业务主键和当前删除审计信息封装为单条归档条件。
     *
     * @param id 待归档的业务主键
     * @return 实际从业务表删除的行数，未命中时为 0
     * @throws IllegalArgumentException 主键为 {@code null}
     */
    @Override
    public int logicDeleteById(Serializable id) {
        return baseMapper.logicDeleteById(new LogicDeleteByIdCondition(id));
    }

    /**
     * 为本次批量归档创建一组共用的删除人和删除时间。
     *
     * @param ids 业务主键集合，重复主键只处理一次，跳过不存在的主键
     * @return 实际从业务表删除的总行数，集合为 {@code null} 或空集合时为 0
     * @throws IllegalArgumentException 集合中含有 {@code null} 元素
     */
    @Override
    public int logicDeleteByBatchIds(Collection<? extends Serializable> ids) {
        return baseMapper.logicDeleteByBatchIds(new LogicDeleteByBatchIdsCondition(ids));
    }

    /**
     * 将筛选条件交给 Mapper 校验并执行归档删除。
     *
     * @param wrapper 指定归档范围的 Lambda 删除条件
     * @return 实际从业务表删除的总行数
     * @throws IllegalArgumentException 条件为空或包含不支持的 SQL 子句
     */
    @Override
    public int logicDelete(LambdaLogicDeleteWrapper<T> wrapper) {
        return baseMapper.logicDelete(wrapper);
    }

    /**
     * 校验业务主键并读取对应的归档快照。
     *
     * @param id 原业务记录的主键
     * @return 带删除审计信息的实体快照，未命中时为 {@code null}
     */
    @Override
    public DeletedRecord<T> getDeletedById(Serializable id) {
        return baseMapper.selectDeletedById(Objects.requireNonNull(id, "主键不能为空"));
    }

    /**
     * 将实体筛选和排序条件传给回收站查询。
     *
     * @param wrapper 基于业务实体的筛选和排序条件，传 {@code null} 查询全部
     * @return 含原实体快照和删除审计信息的归档记录列表
     */
    @Override
    public List<DeletedRecord<T>> listDeleted(LambdaQueryWrapper<T> wrapper) {
        return baseMapper.selectDeletedList(wrapper);
    }

    /**
     * 校验页码及每页条数，使用 PageHelper 分页读取归档记录并在查询结束后清理分页上下文。
     *
     * @param page    分页参数，页码从 1 开始，每页 1 至 500 条
     * @param wrapper 基于业务实体的筛选和排序条件，传 {@code null} 查询全部
     * @return 含归档记录、总条数及页码信息的分页结果
     * @throws IllegalArgumentException 分页参数缺失或超出允许范围
     */
    @Override
    public PageResult<DeletedRecord<T>> pageDeleted(PageQuery page, LambdaQueryWrapper<T> wrapper) {
        if (page == null || page.getPageIndex() == null || page.getPageIndex() < 1
                || page.getPageSize() == null || page.getPageSize() < 1 || page.getPageSize() > 500) {
            throw new IllegalArgumentException("回收站页码必须为正数，每页记录数范围为 1 到 500");
        }
        try (Page<DeletedRecord<T>> ignored = PageHelper.startPage(page.getPageIndex(), page.getPageSize())) {
            return setPageResult(baseMapper.selectDeletedList(wrapper));
        }
    }

    /**
     * 委托 Mapper 在同一事务中恢复业务记录并清理对应的归档记录。
     *
     * @param ids 待恢复的归档记录主键集合，重复主键只处理一次
     * @return 成功恢复的记录数，集合为空或均未命中时为 0
     */
    @Override
    public int restoreByIds(Collection<? extends Serializable> ids) {
        return baseMapper.restoreByIds(ids);
    }

    /**
     * 委托 Mapper 锁定并永久清理指定的归档记录。
     *
     * @param ids 待永久清理的归档记录主键集合，重复主键只处理一次
     * @return 实际从归档表删除的行数，集合为空或均未命中时为 0
     */
    @Override
    public int purgeByIds(Collection<? extends Serializable> ids) {
        return baseMapper.purgeByIds(ids);
    }
}
