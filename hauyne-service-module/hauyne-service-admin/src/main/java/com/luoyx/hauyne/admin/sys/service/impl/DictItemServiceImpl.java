package com.luoyx.hauyne.admin.sys.service.impl;

import com.luoyx.hauyne.admin.sys.converter.DictItemConverter;
import com.luoyx.hauyne.admin.sys.entity.DictItem;
import com.luoyx.hauyne.admin.sys.mapper.DictItemMapper;
import com.luoyx.hauyne.admin.sys.mapper.DictTypeMapper;
import com.luoyx.hauyne.admin.sys.query.DictItemCodeUniqueCheckQuery;
import com.luoyx.hauyne.admin.sys.query.DictItemNameUniqueCheckQuery;
import com.luoyx.hauyne.admin.sys.query.DictItemQuery;
import com.luoyx.hauyne.admin.sys.request.DictItemCreateDTO;
import com.luoyx.hauyne.admin.sys.request.DictItemEditDTO;
import com.luoyx.hauyne.admin.sys.request.DictItemReorderDTO;
import com.luoyx.hauyne.admin.sys.response.DictItemDetailVO;
import com.luoyx.hauyne.admin.sys.response.DictItemDropdownDTO;
import com.luoyx.hauyne.admin.sys.response.DictDropdownVO;
import com.luoyx.hauyne.admin.sys.response.DictItemResultVO;
import com.luoyx.hauyne.admin.sys.service.DictItemService;
import com.luoyx.hauyne.common.enums.EnableStatusEnum;
import com.luoyx.hauyne.mybatisplus.service.impl.BaseServiceImpl;
import com.luoyx.hauyne.web.exception.ResourceNotFoundException;
import com.luoyx.hauyne.web.exception.ValidateException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * <p>
 * 数据字典选项表 服务实现类
 * </p>
 *
 * @author LuoYingxiong
 * @since 2021-04-15
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DictItemServiceImpl extends BaseServiceImpl<DictItemMapper, DictItem> implements DictItemService {

    private final DictItemConverter dictItemConverter;
    private final DictTypeMapper dictTypeMapper;
    private final AsyncTaskExecutor taskExecutor;

    /**
     * 新增字典选项
     *
     * @param dictItemCreateDTO 新增字典选项表单参数
     * @return 新增后的字典选项对象
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public DictItem save(DictItemCreateDTO dictItemCreateDTO) {
        checkDictItemAddForm(dictItemCreateDTO);

        DictItem dictItem = dictItemConverter.toEntity(dictItemCreateDTO);
        dictItem.setEnabled(EnableStatusEnum.ENABLE.getBoolValue());
        int maxSort = baseMapper.maxSort(dictItemCreateDTO.getDictTypeId());
        if (maxSort >= Short.MAX_VALUE) {
            throw new ValidateException("排序值已达上限，请先重新排序");
        }
        dictItem.setSort(maxSort + 1);
        baseMapper.insert(dictItem);

        return dictItem;
    }

    /**
     * 按字典类型id查询字典选项
     *
     * @param query
     * @return
     */
    @Override
    public List<DictItemResultVO> selectDictItemByTypeId(DictItemQuery query) {
        return baseMapper.selectDictItemByTypeId(query);
    }

    /**
     * 按字典类型编码 查询字典选项，升序排序
     *
     * @param dictTypeCodes 字典类型编码
     * @return
     */
    @Override
    public List<DictDropdownVO> selectDropdownData(List<String> dictTypeCodes) {
        Set<String> dictTypeCodeSet = new LinkedHashSet<>(dictTypeCodes);
        List<DictItemDropdownDTO> dictItemDropdownList = baseMapper.selectDropdownData(dictTypeCodeSet);
        Map<String, List<DictItemDropdownDTO>> dictItemDropdownMap = dictItemDropdownList.stream()
                .collect(
                        Collectors.groupingBy(
                                DictItemDropdownDTO::getDictTypeCode,
                                LinkedHashMap::new,
                                Collectors.toList()
                        )
                );
        List<DictDropdownVO> dictDropdownVoList = new ArrayList<>();
        for (Map.Entry<String, List<DictItemDropdownDTO>> entry : dictItemDropdownMap.entrySet()) {
            DictDropdownVO vo = new DictDropdownVO();
            vo.setDictTypeCode(entry.getKey());
            vo.setOptions(entry.getValue().stream()
                    .map(dto -> {
                        DictDropdownVO.OptionVO option = new DictDropdownVO.OptionVO();
                        option.setValue(dto.getValue());
                        option.setLabel(dto.getLabel());
                        option.setIconType(dto.getIconType());
                        option.setIcon(dto.getIcon());
                        return option;
                    })
                    .toList());
            dictDropdownVoList.add(vo);
        }

        return dictDropdownVoList;
    }


    /**
     * 检查 新增字典选项表单参数
     *
     * @param addFormVO 新增表单参数
     */
    @Override
    public void checkDictItemAddForm(DictItemCreateDTO addFormVO) {
        Long dictTypeId = addFormVO.getDictTypeId();
        lockDictType(dictTypeId);
        String dictItemCode = addFormVO.getDictItemCode();
        DictItemCodeUniqueCheckQuery dictItemCodeUniqueCheckQuery = new DictItemCodeUniqueCheckQuery(null, dictTypeId, dictItemCode);
        if (!checkDictItemCodeUnique(dictItemCodeUniqueCheckQuery)) {
            throw new ValidateException("字典选项编码\"" + dictItemCode + "\"已被占用，请填写其他值");
        }

        String dictItemName = addFormVO.getDictItemName();
        DictItemNameUniqueCheckQuery dictItemNameUniqueCheckQuery = new DictItemNameUniqueCheckQuery(null, dictTypeId, dictItemName);
        if (!checkDictItemNameUnique(dictItemNameUniqueCheckQuery)) {
            throw new ValidateException("字典选项名称\"" + dictItemName + "\"已被占用，请填写其他值");
        }
    }

    /**
     * 检查 编辑字典选项表单参数
     *
     * @param editFormVO
     */
    @Override
    public void checkDictItemEditForm(DictItemEditDTO editFormVO) {
        final Long dictTypeId = editFormVO.getDictTypeId();
        requireDictType(dictTypeId);

        Long id = editFormVO.getId();
        String dictItemCode = editFormVO.getDictItemCode();

        DictItemCodeUniqueCheckQuery dictItemCodeUniqueCheckQuery = new DictItemCodeUniqueCheckQuery(id, dictTypeId, dictItemCode);
        if (!checkDictItemCodeUnique(dictItemCodeUniqueCheckQuery)) {
            throw new ValidateException("字典选项编码\"" + dictItemCode + "\"已被占用，请填写其他值");
        }

        String dictItemName = editFormVO.getDictItemName();
        DictItemNameUniqueCheckQuery dictItemNameUniqueCheckQuery = new DictItemNameUniqueCheckQuery(id, dictTypeId, dictItemName);
        if (!checkDictItemNameUnique(dictItemNameUniqueCheckQuery)) {
            throw new ValidateException("字典选项名称\"" + dictItemName + "\"已被占用，请填写其他值");
        }
    }

    private void lockDictType(Long dictTypeId) {
        if (dictTypeMapper.selectIdForUpdate(dictTypeId) == null) {
            throw new ValidateException("字典类型不存在");
        }
    }

    private void requireDictType(Long dictTypeId) {
        // 与删除时的 FOR UPDATE 互斥，在字典选项完成写入前保留父记录。
        if (dictTypeMapper.selectIdForShare(dictTypeId) == null) {
            throw new ValidateException("字典类型不存在");
        }
    }

    /**
     * 启用某个字典选项
     *
     * @param id 主键id
     */
    @Override
    public void enable(Long id) {
        DictItem dictItem = getById(id);
        if (null == dictItem) {
            throw new ResourceNotFoundException("该字典选项不存在");
        }
        if (EnableStatusEnum.ENABLE.getBoolValue().equals(dictItem.getEnabled())) {
            throw new ValidateException("该字典选项已启用，请勿重复操作");
        }
        baseMapper.updateStatus(id, EnableStatusEnum.ENABLE);
    }

    /**
     * 禁用某个字典选项
     *
     * @param id 主键id
     */
    @Override
    public void disable(Long id) {
        DictItem dictItem = getById(id);
        if (null == dictItem) {
            throw new ResourceNotFoundException("该字典选项不存在");
        }
        if (EnableStatusEnum.DISABLE.getBoolValue().equals(dictItem.getEnabled())) {
            throw new ValidateException("该字典选项已禁用，请勿重复操作");
        }
        baseMapper.updateStatus(id, EnableStatusEnum.DISABLE);
    }

    /**
     * 检查输入的【字典选项编码】是否已被占用
     *
     * @param query 条件
     * @return 布尔值
     */
    @Override
    public boolean checkDictItemCodeUnique(DictItemCodeUniqueCheckQuery query) {
        return baseMapper.countDictItemCode(query) == 0;
    }

    /**
     * 检查输入的【字典选项编码】是否已被占用
     *
     * @param query 条件
     * @return true=可用，false=已被占用
     */
    @Override
    public boolean checkDictItemNameUnique(DictItemNameUniqueCheckQuery query) {
        return baseMapper.countDictItemName(query) == 0;
    }

    /**
     * 更新字典选项
     *
     * @param editFormVO
     * @return
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public DictItem update(DictItemEditDTO editFormVO) {

        // 参数校验
        this.checkDictItemEditForm(editFormVO);

        DictItem dictItem = dictItemConverter.toEntity(editFormVO);
        this.updateById(dictItem);

        return dictItem;
    }

    /**
     * 重新排序某个字典类型下的所有字典选项
     *
     * @param dictTypeId 字典类型id
     * @param request    操作前后的完整顺序
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void reorder(Long dictTypeId, DictItemReorderDTO request) {
        lockDictType(dictTypeId);
        List<Long> current = baseMapper.selectOrderedIdsForUpdate(dictTypeId);
        if (!current.equals(request.expectedIds())) {
            throw new ValidateException("字典选项已变更，请刷新后重试");
        }
        List<Long> ordered = request.orderedIds();
        if (ordered.size() != current.size() || !new LinkedHashSet<>(ordered).containsAll(current)) {
            throw new ValidateException("排序必须包含当前字典的全部选项且不能重复");
        }
        List<DictItem> items = new ArrayList<>();
        for (int i = 0; i < ordered.size(); i++) {
            DictItem item = new DictItem();
            item.setId(ordered.get(i));
            item.setSort(i + 1);
            items.add(item);
        }
        if (!this.updateBatchById(items)) {
            throw new ValidateException("保存排序失败");
        }
    }


    public int countByDictTypeId(Long dictTypeId) {
        return baseMapper.countByDictTypeId(dictTypeId);
    }

    /**
     * 查询字典选项的详情
     *
     * @param id 字典选项id
     * @return 字典选项详情
     */
    @Override
    public DictItemDetailVO details(Long id) {
        return baseMapper.details(id);
    }
}
