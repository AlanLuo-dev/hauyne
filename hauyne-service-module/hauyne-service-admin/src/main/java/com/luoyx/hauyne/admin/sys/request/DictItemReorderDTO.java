package com.luoyx.hauyne.admin.sys.request;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * @param expectedIds 操作前的完整顺序，用于检测并发修改
 * @param orderedIds  操作后的完整顺序
 */
public record DictItemReorderDTO(
        @NotEmpty List<@NotNull Long> expectedIds,
        @NotEmpty List<@NotNull Long> orderedIds
) {
}
