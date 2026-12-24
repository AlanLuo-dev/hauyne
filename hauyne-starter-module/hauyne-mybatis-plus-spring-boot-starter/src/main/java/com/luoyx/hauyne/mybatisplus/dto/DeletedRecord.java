package com.luoyx.hauyne.mybatisplus.dto;

import lombok.Getter;
import lombok.Setter;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 回收站中的原实体快照及本次删除的审计信息。 */
@Getter
@Setter
public class DeletedRecord<T> {
    private Serializable id;
    private T entity;
    private Long deletedBy;
    private LocalDateTime deletedTime;
}
