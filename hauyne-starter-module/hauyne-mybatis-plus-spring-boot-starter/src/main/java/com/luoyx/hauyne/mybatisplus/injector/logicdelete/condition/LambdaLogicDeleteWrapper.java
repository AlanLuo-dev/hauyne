package com.luoyx.hauyne.mybatisplus.injector.logicdelete.condition;

import com.baomidou.mybatisplus.core.conditions.AbstractLambdaWrapper;
import com.baomidou.mybatisplus.core.conditions.ISqlSegment;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;

import java.util.Collection;
import java.util.function.Consumer;

/**
 * 用 Lambda 表达式筛选待归档的业务记录。执行器先按这些条件锁定主键，再生成删除审计信息并分批写入。
 * 删除条件禁止使用原生 SQL 谓词，也禁止用 {@code last} 等方法追加锁定查询的尾部子句。
 *
 * @param <T> 提供列映射的业务实体类型
 */
public final class LambdaLogicDeleteWrapper<T>
        extends AbstractLambdaWrapper<T, LambdaLogicDeleteWrapper<T>> {

    /**
     * 创建空的删除条件构造器，执行删除前需添加有效的筛选条件。
     */
    public LambdaLogicDeleteWrapper() {
        this(null);
    }

    /**
     * 使用实体中参与查询的字段初始化删除条件。
     *
     * @param entity 提供筛选条件的实体，传 {@code null} 时仅使用后续添加的条件
     */
    public LambdaLogicDeleteWrapper(T entity) {
        setEntity(entity);
        initNeed();
    }

    /**
     * 为嵌套条件创建独立的表达式，复用父级的参数编号和绑定值，避免参数重名。
     *
     * @return 用于构造子条件的 Lambda 删除构造器
     */
    @Override
    protected LambdaLogicDeleteWrapper<T> instance() {
        LambdaLogicDeleteWrapper<T> child = new LambdaLogicDeleteWrapper<>(getEntity());
        child.setEntityClass(getEntityClass());
        child.paramNameSeq = paramNameSeq;
        child.paramNameValuePairs = paramNameValuePairs;
        return child;
    }

    /**
     * 将集合转换为数组，统一构造 {@code IN} 或 {@code NOT IN} 的参数列表。
     *
     * @param values 参与匹配的候选值集合
     * @return 带参数占位符的 SQL 片段
     * @throws IllegalArgumentException 候选值集合为 {@code null} 或空集合
     */
    @Override
    protected ISqlSegment inExpression(Collection<?> values) {
        return inExpression(values == null ? null : values.toArray());
    }

    /**
     * 校验候选值并交给 MyBatis-Plus 生成参数化列表。
     *
     * @param values 参与 {@code IN} 或 {@code NOT IN} 匹配的候选值数组
     * @return 带参数占位符的 SQL 片段
     * @throws IllegalArgumentException 候选值数组为 {@code null} 或长度为 0
     */
    @Override
    protected ISqlSegment inExpression(Object[] values) {
        if (values == null || values.length == 0) {
            throw new IllegalArgumentException("归档删除的 IN 和 NOT IN 条件不能为空");
        }
        return super.inExpression(values);
    }

    /**
     * 构造并校验嵌套条件，防止子条件全部被跳过后留下空分组。
     *
     * @param condition 是否添加该组嵌套条件
     * @param consumer  向子构造器添加筛选条件的操作
     * @return 当前删除条件构造器
     * @throws IllegalArgumentException 启用的嵌套条件为空或包含不支持的子句
     */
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

    /**
     * 统一处理原生 SQL 条件，保留动态条件为假时跳过该条件的语义。
     *
     * @param condition 是否启用该条件
     * @return 条件未启用时返回当前构造器
     * @throws IllegalArgumentException 条件启用时拒绝原生 SQL
     */
    private LambdaLogicDeleteWrapper<T> rejectRawSql(boolean condition) {
        if (condition) {
            throw new IllegalArgumentException("归档删除不允许原生 SQL 片段，请使用 Lambda 条件");
        }
        return this;
    }

    /**
     * 限制通过 {@code apply} 直接拼接删除谓词。
     *
     * @param condition 是否启用该条件
     * @param sql       调用方提供的原生 SQL 片段
     * @param values    片段中的占位符参数
     * @return 条件未启用时返回当前构造器
     * @throws IllegalArgumentException 条件启用时拒绝原生 SQL
     */
    @Override
    public LambdaLogicDeleteWrapper<T> apply(boolean condition, String sql, Object... values) {
        return rejectRawSql(condition);
    }

    /**
     * 限制使用原生 {@code EXISTS} 子查询筛选删除目标。
     *
     * @param condition 是否启用该条件
     * @param sql       用于存在性判断的子查询
     * @param values    子查询中的占位符参数
     * @return 条件未启用时返回当前构造器
     * @throws IllegalArgumentException 条件启用时拒绝原生 SQL
     */
    @Override
    public LambdaLogicDeleteWrapper<T> exists(boolean condition, String sql, Object... values) {
        return rejectRawSql(condition);
    }

    /**
     * 限制使用原生 SQL 表达式构造“等于”条件。
     *
     * @param condition 是否启用该条件
     * @param column    参与比较的业务实体字段
     * @param sql       比较运算右侧的 SQL 表达式
     * @return 条件未启用时返回当前构造器
     * @throws IllegalArgumentException 条件启用时拒绝原生 SQL
     */
    @Override
    public LambdaLogicDeleteWrapper<T> eqSql(boolean condition, SFunction<T, ?> column, String sql) {
        return rejectRawSql(condition);
    }

    /**
     * 限制使用原生 SQL 表达式构造“大于”条件。
     *
     * @param condition 是否启用该条件
     * @param column    参与比较的业务实体字段
     * @param sql       比较运算右侧的 SQL 表达式
     * @return 条件未启用时返回当前构造器
     * @throws IllegalArgumentException 条件启用时拒绝原生 SQL
     */
    @Override
    public LambdaLogicDeleteWrapper<T> gtSql(boolean condition, SFunction<T, ?> column, String sql) {
        return rejectRawSql(condition);
    }

    /**
     * 限制使用原生 SQL 表达式构造“大于等于”条件。
     *
     * @param condition 是否启用该条件
     * @param column    参与比较的业务实体字段
     * @param sql       比较运算右侧的 SQL 表达式
     * @return 条件未启用时返回当前构造器
     * @throws IllegalArgumentException 条件启用时拒绝原生 SQL
     */
    @Override
    public LambdaLogicDeleteWrapper<T> geSql(boolean condition, SFunction<T, ?> column, String sql) {
        return rejectRawSql(condition);
    }

    /**
     * 限制使用原生 SQL 表达式构造“小于等于”条件。
     *
     * @param condition 是否启用该条件
     * @param column    参与比较的业务实体字段
     * @param sql       比较运算右侧的 SQL 表达式
     * @return 条件未启用时返回当前构造器
     * @throws IllegalArgumentException 条件启用时拒绝原生 SQL
     */
    @Override
    public LambdaLogicDeleteWrapper<T> leSql(boolean condition, SFunction<T, ?> column, String sql) {
        return rejectRawSql(condition);
    }

    /**
     * 限制使用原生 SQL 表达式构造“小于”条件。
     *
     * @param condition 是否启用该条件
     * @param column    参与比较的业务实体字段
     * @param sql       比较运算右侧的 SQL 表达式
     * @return 条件未启用时返回当前构造器
     * @throws IllegalArgumentException 条件启用时拒绝原生 SQL
     */
    @Override
    public LambdaLogicDeleteWrapper<T> ltSql(boolean condition, SFunction<T, ?> column, String sql) {
        return rejectRawSql(condition);
    }

    /**
     * 限制使用原生 {@code IN} 子查询筛选删除目标。
     *
     * @param condition 是否启用该条件
     * @param column    参与匹配的业务实体字段
     * @param sql       提供候选值的原生 SQL 片段
     * @return 条件未启用时返回当前构造器
     * @throws IllegalArgumentException 条件启用时拒绝原生 SQL
     */
    @Override
    public LambdaLogicDeleteWrapper<T> inSql(boolean condition, SFunction<T, ?> column, String sql) {
        return rejectRawSql(condition);
    }

    /**
     * 限制使用原生 {@code NOT IN} 子查询筛选删除目标。
     *
     * @param condition 是否启用该条件
     * @param column    参与匹配的业务实体字段
     * @param sql       提供候选值的原生 SQL 片段
     * @return 条件未启用时返回当前构造器
     * @throws IllegalArgumentException 条件启用时拒绝原生 SQL
     */
    @Override
    public LambdaLogicDeleteWrapper<T> notInSql(boolean condition, SFunction<T, ?> column, String sql) {
        return rejectRawSql(condition);
    }

    /**
     * 锁定主键前检查筛选范围，避免动态条件全部失效或附加子句改变锁定查询。
     *
     * @throws IllegalArgumentException 缺少有效的 WHERE 条件，或包含分组、HAVING、排序或尾部 SQL
     */
    public void validateForDelete() {
        if (isEmptyOfWhere() || !getExpression().getGroupBy().isEmpty()
                || !getExpression().getHaving().isEmpty() || !getExpression().getOrderBy().isEmpty()
                || !lastSql.getStringValue().isBlank()) {
            throw new IllegalArgumentException("归档删除需要有效的 WHERE 条件，不能附加分组、排序或尾部 SQL");
        }
    }
}
