package com.luoyx.hauyne.mybatisplus.injector.logicdelete;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;
import java.util.regex.Pattern;

/** 归档表和业务表使用相同的数据源。 */
@Getter
@Setter
@ConfigurationProperties(prefix = "hauyne.logic-delete")
public class LogicDeleteProperties {

    private static final Pattern IDENTIFIER = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_]*");

    private String deletedTableNamePrefix = "_deleted_";
    private String deletedByColumnName = "deleted_by";
    private String deletedTimeColumnName = "deleted_time";

    /** 启动时校验的业务表名，默认不访问数据库。 */
    private List<String> validateTables = List.of();

    public void validate() {
        checkIdentifier(deletedTableNamePrefix);
        checkIdentifier(deletedByColumnName);
        checkIdentifier(deletedTimeColumnName);
        if (deletedByColumnName.equalsIgnoreCase(deletedTimeColumnName)) {
            throw new IllegalArgumentException("归档审计列名不能相同");
        }
    }

    static void checkIdentifier(String name) {
        if (name == null || !IDENTIFIER.matcher(name).matches()) {
            throw new IllegalArgumentException("表名、归档表前缀和审计列名必须是非空的 SQL 标识符");
        }
    }
}
