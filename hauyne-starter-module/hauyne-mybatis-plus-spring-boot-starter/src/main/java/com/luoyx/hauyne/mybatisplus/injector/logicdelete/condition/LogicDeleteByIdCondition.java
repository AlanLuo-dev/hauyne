package com.luoyx.hauyne.mybatisplus.injector.logicdelete.condition;

import lombok.Getter;

import java.io.Serializable;

/**
 * 按主键归档单条业务记录的条件，创建时从父类取得本次删除的审计信息。
 *
 * @author luo_yingxiong@163.com
 */
@Getter
public class LogicDeleteByIdCondition extends LogicDeleteAuditValue {

    private final Serializable id;

    /**
     * 指定待归档的业务记录。
     *
     * @param id 业务表主键
     * @throws IllegalArgumentException 主键为 {@code null}
     */
    public LogicDeleteByIdCondition(Serializable id) {
        if (id == null) {
            throw new IllegalArgumentException("主键不能为空");
        }
        this.id = id;
    }
}
