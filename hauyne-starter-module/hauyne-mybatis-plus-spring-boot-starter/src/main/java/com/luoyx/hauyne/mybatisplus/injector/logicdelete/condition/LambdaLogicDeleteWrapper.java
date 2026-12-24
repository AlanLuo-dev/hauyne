package com.luoyx.hauyne.mybatisplus.injector.logicdelete.condition;

import com.baomidou.mybatisplus.core.conditions.AbstractLambdaWrapper;
import com.baomidou.mybatisplus.core.conditions.ISqlSegment;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;

import java.util.Collection;
import java.util.function.Consumer;

/**
 * 仅用于生成删除目标的筛选条件。审计值在实际归档时生成。
 * 不接受原生 SQL 作为删除谓词，也不允许通过 last 等方法修改锁定语句。
 */
public final class LambdaLogicDeleteWrapper<T>
        extends AbstractLambdaWrapper<T, LambdaLogicDeleteWrapper<T>> {

    public LambdaLogicDeleteWrapper() {
        this(null);
    }

    public LambdaLogicDeleteWrapper(T entity) {
        setEntity(entity);
        initNeed();
    }

    @Override
    protected LambdaLogicDeleteWrapper<T> instance() {
        LambdaLogicDeleteWrapper<T> child = new LambdaLogicDeleteWrapper<>(getEntity());
        child.setEntityClass(getEntityClass());
        child.paramNameSeq = paramNameSeq;
        child.paramNameValuePairs = paramNameValuePairs;
        return child;
    }

    @Override
    protected ISqlSegment inExpression(Collection<?> values) {
        return inExpression(values == null ? null : values.toArray());
    }

    @Override
    protected ISqlSegment inExpression(Object[] values) {
        if (values == null || values.length == 0) {
            throw new IllegalArgumentException("归档删除的 IN 和 NOT IN 条件不能为空");
        }
        return super.inExpression(values);
    }

    @Override
    protected LambdaLogicDeleteWrapper<T> addNestedCondition(boolean condition, Consumer<LambdaLogicDeleteWrapper<T>> consumer) {
        return super.addNestedCondition(condition, child -> {
            consumer.accept(child);
            if (child.isEmptyOfNormal()) {
                throw new IllegalArgumentException("归档删除不能使用空的嵌套条件");
            }
            child.validateForDelete();
        });
    }

    private LambdaLogicDeleteWrapper<T> rejectRawSql(boolean condition) {
        if (condition) {
            throw new IllegalArgumentException("归档删除不允许原生 SQL 片段，请使用 Lambda 条件");
        }
        return this;
    }

    @Override
    public LambdaLogicDeleteWrapper<T> apply(boolean condition, String sql, Object... values) {
        return rejectRawSql(condition);
    }

    @Override
    public LambdaLogicDeleteWrapper<T> exists(boolean condition, String sql, Object... values) {
        return rejectRawSql(condition);
    }

    @Override
    public LambdaLogicDeleteWrapper<T> eqSql(boolean condition, SFunction<T, ?> column, String sql) {
        return rejectRawSql(condition);
    }

    @Override
    public LambdaLogicDeleteWrapper<T> gtSql(boolean condition, SFunction<T, ?> column, String sql) {
        return rejectRawSql(condition);
    }

    @Override
    public LambdaLogicDeleteWrapper<T> geSql(boolean condition, SFunction<T, ?> column, String sql) {
        return rejectRawSql(condition);
    }

    @Override
    public LambdaLogicDeleteWrapper<T> leSql(boolean condition, SFunction<T, ?> column, String sql) {
        return rejectRawSql(condition);
    }

    @Override
    public LambdaLogicDeleteWrapper<T> ltSql(boolean condition, SFunction<T, ?> column, String sql) {
        return rejectRawSql(condition);
    }

    @Override
    public LambdaLogicDeleteWrapper<T> inSql(boolean condition, SFunction<T, ?> column, String sql) {
        return rejectRawSql(condition);
    }

    @Override
    public LambdaLogicDeleteWrapper<T> notInSql(boolean condition, SFunction<T, ?> column, String sql) {
        return rejectRawSql(condition);
    }

    public void validateForDelete() {
        if (isEmptyOfWhere() || !getExpression().getGroupBy().isEmpty()
                || !getExpression().getHaving().isEmpty() || !getExpression().getOrderBy().isEmpty()
                || !lastSql.getStringValue().isBlank()) {
            throw new IllegalArgumentException("归档删除需要有效的 WHERE 条件，不能附加分组、排序或尾部 SQL");
        }
    }
}
