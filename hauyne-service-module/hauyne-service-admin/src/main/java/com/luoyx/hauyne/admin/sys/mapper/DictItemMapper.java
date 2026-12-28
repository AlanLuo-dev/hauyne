package com.luoyx.hauyne.admin.sys.mapper;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.luoyx.hauyne.admin.sys.entity.DictItem;
import com.luoyx.hauyne.admin.sys.query.DictItemCodeUniqueCheckQuery;
import com.luoyx.hauyne.admin.sys.query.DictItemNameUniqueCheckQuery;
import com.luoyx.hauyne.admin.sys.query.DictItemQuery;
import com.luoyx.hauyne.admin.sys.response.DictItemDetailVO;
import com.luoyx.hauyne.admin.sys.response.DictItemDropdownDTO;
import com.luoyx.hauyne.admin.sys.response.DictItemResultVO;
import com.luoyx.hauyne.common.enums.EnableStatusEnum;
import com.luoyx.hauyne.mybatisplus.mapper.GenericMapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Set;

/**
 * <p>
 * 数据字典选项表 Mapper 接口
 * </p>
 *
 * @author LuoYingxiong
 * @since 2021-04-15
 */
public interface DictItemMapper extends GenericMapper<DictItem> {

    Integer maxSort(@Param("dictTypeId") Long dictTypeId);

    List<Long> selectOrderedIdsForUpdate(@Param("dictTypeId") Long dictTypeId);

    /**
     * 按字典类型id 查询字典选项
     *
     * @param query
     * @return
     */
    List<DictItemResultVO> selectDictItemByTypeId(DictItemQuery query);

    /**
     * 新增、编辑字典选项时，执行该查询以确保同一字典类型下的字典选项编码不重复
     * @param query 条件
     * @return
     */
    default Long countDictItemCode(DictItemCodeUniqueCheckQuery query){
        return selectCount(
                Wrappers.<DictItem>lambdaQuery()
                        .eq(DictItem::getDictItemCode, query.getDictItemCode())
                        .eq(DictItem::getDictTypeId, query.getDictTypeId())
                        .ne(query.getExcludeDictItemId() != null, DictItem::getId, query.getExcludeDictItemId())
        );
    }

    /**
     * 新增、编辑时，校验同一类型下的字典选项名称是否已存在
     *
     * @param query 条件
     * @return 记录数
     */
    default Long countDictItemName(DictItemNameUniqueCheckQuery query) {
        return selectCount(
                Wrappers.<DictItem>lambdaQuery()
                        .eq(DictItem::getDictItemName, query.getDictItemName())
                        .eq(DictItem::getDictTypeId, query.getDictTypeId())
                        .ne(query.getExcludeDictItemId() != null, DictItem::getId, query.getExcludeDictItemId())
        );
    }

    /**
     * 统计某个字典类型的字典选项数量
     *
     * @param dictTypeId 字典类型id
     * @return 字典选项数量
     */
    int countByDictTypeId(@Param("dictTypeId") Long dictTypeId);

    /**
     * 在删除事务中检查是否已有字典选项
     *
     * @param dictTypeIds 字典类型id列表
     * @return 已被引用的一个字典类型名称，无引用时为 null
     */
    String findReferencedTypeName(@Param("dictTypeIds") List<Long> dictTypeIds);

    /**
     * 按字典类型编码 查询字典选项
     *
     * @param dictTypeCodes 字典类型编码列表
     * @return 字典选项列表
     */
    List<DictItemDropdownDTO> selectDropdownData(@Param("dictTypeCodes") Set<String> dictTypeCodes);

    /**
     * 启用
     *
     * @param id 主键id
     */
    default void updateStatus(Long id, EnableStatusEnum enableStatusEnum) {
        DictItem dictItem = new DictItem();
        dictItem.setId(id);
        dictItem.setEnabled(enableStatusEnum.getBoolValue());
        updateById(dictItem);
    }

    /**
     * 查询字典选项的详情
     *
     * @param id 字典选项id
     * @return 字典选项详情
     */
    DictItemDetailVO details(Long id);
}
