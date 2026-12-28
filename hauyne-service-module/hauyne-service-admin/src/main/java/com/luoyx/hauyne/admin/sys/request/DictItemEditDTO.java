package com.luoyx.hauyne.admin.sys.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 修改字典选项 表单参数VO 类
 */
@Getter
@Setter
@ToString
public class DictItemEditDTO extends DictItemCreateDTO {

    /**
     * id
     */
    @Schema(description = "Id")
    @NotNull(message = "ID不能为空")
    private Long id;
}
