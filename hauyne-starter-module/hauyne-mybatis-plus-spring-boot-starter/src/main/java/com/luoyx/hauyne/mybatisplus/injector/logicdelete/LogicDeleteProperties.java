package com.luoyx.hauyne.mybatisplus.injector.logicdelete;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 绑定 {@code hauyne.logic-delete} 下的归档表命名规则、审计列名及启动校验范围。
 * 归档表与业务表共用同一数据源。
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "hauyne.logic-delete")
public class LogicDeleteProperties {

    private static final Pattern IDENTIFIER = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_]*");

    /**
     * 添加到业务表名前的归档表前缀。
     */
    private String deletedTableNamePrefix = "_deleted_";

    /**
     * 归档表中记录删除人 ID 的列名。
     */
    private String deletedByColumnName = "deleted_by";

    /**
     * 归档表中记录删除时间的列名。
     */
    private String deletedTimeColumnName = "deleted_time";

    /**
     * 启动时需要校验的业务表名列表。列表为空时跳过数据库结构检查。
     */
    private List<String> validateTables = List.of();

    /**
     * 检查参与 SQL 拼接的归档表前缀和审计列名，并忽略大小写比较两个审计列名。
     *
     * @throws IllegalArgumentException 标识符非法或两个审计列同名
     */
    public void validate() {
        checkIdentifier(deletedTableNamePrefix);
        checkIdentifier(deletedByColumnName);
        checkIdentifier(deletedTimeColumnName);
        if (deletedByColumnName.equalsIgnoreCase(deletedTimeColumnName)) {
            throw new IllegalArgumentException("归档审计列名不能相同");
        }
    }

    /**
     * 检查 SQL 标识符是否以字母或下划线开头，且仅包含英文字母、数字和下划线。
     *
     * @param name 待检查的表名、归档表前缀或审计列名
     * @throws IllegalArgumentException 标识符为空或格式不合法
     */
    static void checkIdentifier(String name) {
        if (name == null || !IDENTIFIER.matcher(name).matches()) {
            throw new IllegalArgumentException("表名、归档表前缀和审计列名必须是非空的 SQL 标识符");
        }
    }
}
