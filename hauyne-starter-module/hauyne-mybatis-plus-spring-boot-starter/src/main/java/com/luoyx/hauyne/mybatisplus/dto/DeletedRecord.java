package com.luoyx.hauyne.mybatisplus.dto;

import lombok.Getter;
import lombok.Setter;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 回收站中的一条记录，将删除前的业务实体快照和本次删除的审计信息一起返回。
 *
 * @param <T> 被归档的业务实体类型
 */
@Getter
@Setter
public class DeletedRecord<T> {
    /**
     * 原业务记录的主键，恢复时沿用该值。
     */
    private Serializable id;

    /**
     * 按业务实体查询映射填充的删除前快照。
     */
    private T entity;

    /**
     * 执行删除的用户 ID，缺少用户上下文时写入 0。
     */
    private Long deletedBy;

    /**
     * 本次归档记录的删除时间。
     */
    private LocalDateTime deletedTime;
}
