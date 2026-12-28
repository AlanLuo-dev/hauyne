package com.luoyx.hauyne.admin.sys.service.impl;

import com.github.pagehelper.PageHelper;
import com.luoyx.hauyne.admin.api.sys.enums.YesNoEnum;
import com.luoyx.hauyne.admin.sys.converter.DictTypeConverter;
import com.luoyx.hauyne.admin.sys.entity.DictType;
import com.luoyx.hauyne.admin.sys.mapper.DictItemMapper;
import com.luoyx.hauyne.admin.sys.mapper.DictTypeMapper;
import com.luoyx.hauyne.admin.sys.query.DictTypeQuery;
import com.luoyx.hauyne.admin.sys.request.DictTypeCreateDTO;
import com.luoyx.hauyne.admin.sys.request.DictTypeEditDTO;
import com.luoyx.hauyne.admin.sys.response.DeletedDictTypePageResultVO;
import com.luoyx.hauyne.admin.sys.response.DictTypeDetailVO;
import com.luoyx.hauyne.admin.sys.service.DictTypeService;
import com.luoyx.hauyne.common.enums.EnableStatusEnum;
import com.luoyx.hauyne.mybatisplus.dto.PageResult;
import com.luoyx.hauyne.mybatisplus.service.impl.BaseServiceImpl;
import com.luoyx.hauyne.web.exception.ResourceNotFoundException;
import com.luoyx.hauyne.web.exception.ValidateException;
import lombok.RequiredArgsConstructor;
import org.apache.commons.collections4.CollectionUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/**
 * <p>
 * 数据字典类型表 服务实现类
 * </p>
 *
 * @author LuoYingxiong
 * @since 2021-04-15
 */
@Service
@RequiredArgsConstructor
public class DictTypeServiceImpl extends BaseServiceImpl<DictTypeMapper, DictType> implements DictTypeService {

    private final DictItemMapper dictItemMapper;
    private final DictTypeConverter dictTypeConverter;

    /**
     * 新增字典类型时，检查字典类型表单数据的唯一性（字典类型编码、字典类型名称）
     *
     * @param dictTypeCreateDTO
     */
    @Override
    public void checkUniqueDictType(DictTypeCreateDTO dictTypeCreateDTO) {

        // 检查字典类型编码是否重复
        String dictTypeCode = dictTypeCreateDTO.getDictTypeCode();
        if (isDictTypeCodeDuplicate(null, dictTypeCode)) {
            throw new ValidateException("字典类型编码【" + dictTypeCode + "】已存在，请勿重复添加 ");
        }
        String dictTypeName = dictTypeCreateDTO.getDictTypeName();
        if (isDictTypeNameDuplicate(null, dictTypeName)) {
            throw new ValidateException("字典类型名称【" + dictTypeName + "】已存在，请勿重复添加 ");
        }
    }

    /**
     * 修改字典类型时，检查字典类型表单数据的唯一性（字典类型编码、字典类型名称）
     *
     * @param dictTypeEditDTO 修改字典类型 表单参数
     */
    @Override
    public void checkUniqueDictType(DictTypeEditDTO dictTypeEditDTO) {
        Long id = dictTypeEditDTO.getId();

        // 检查字典类型编码是否重复
        String dictTypeCode = dictTypeEditDTO.getDictTypeCode();
        if (isDictTypeCodeDuplicate(id, dictTypeCode)) {
            throw new ValidateException("字典类型编码【" + dictTypeCode + "】已存在，请勿重复添加 ");
        }
        String dictTypeName = dictTypeEditDTO.getDictTypeName();
        if (isDictTypeNameDuplicate(id, dictTypeName)) {
            throw new ValidateException("字典类型名称【" + dictTypeName + "】已存在，请勿重复添加 ");
        }
    }

    /**
     * 检查输入的【字典类型编码】是否重复
     *
     * @param excludeDictTypeId 要排除的字典类型Id（编辑场景）
     * @param dictTypeCode      字典类型编码
     * @return true=重复  false=可用
     */
    @Override
    public boolean isDictTypeCodeDuplicate(Long excludeDictTypeId, String dictTypeCode) {
        return baseMapper.countDictTypeCode(excludeDictTypeId, dictTypeCode) > 0;
    }

    /**
     * 检查输入的【字典类型名称】是否重复
     *
     * @param excludeDictTypeId 要排除的字典类型Id（编辑场景）
     * @param dictTypeName      字典类型名称
     * @return true=重复  false=可用
     */
    @Override
    public boolean isDictTypeNameDuplicate(Long excludeDictTypeId, String dictTypeName) {
        return baseMapper.countDictTypeName(excludeDictTypeId, dictTypeName) > 0;
    }

    @Override
    public DictTypeDetailVO view(Long id) {
        return dictTypeConverter.toDictTypeDetailVO(baseMapper.selectById(id));
    }

    @Override
    public void enable(Long id) {
        DictType dictType = getById(id);
        if (null == dictType) {
            throw new ResourceNotFoundException("该字典类型不存在");
        }
        if (EnableStatusEnum.ENABLE.getBoolValue().equals(dictType.getEnabled())) {
            throw new ValidateException("该字典类型已启用，请勿重复操作");
        }
        baseMapper.updateStatus(id, EnableStatusEnum.ENABLE);
    }

    @Override
    public void disable(Long id) {
        DictType dictType = getById(id);
        if (null == dictType) {
            throw new ResourceNotFoundException("该字典类型不存在");
        }
        if (EnableStatusEnum.DISABLE.getBoolValue().equals(dictType.getEnabled())) {
            throw new ValidateException("该字典类型已禁用，请勿重复操作");
        }
        baseMapper.updateStatus(id, EnableStatusEnum.DISABLE);
    }

    /**
     * 锁定并校验整批字典类型，全部满足删除条件后才归档。
     *
     * @param ids 字典类型id列表
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteByIds(List<Long> ids) {
        if (CollectionUtils.isEmpty(ids) || ids.stream().anyMatch(Objects::isNull)) {
            throw new ValidateException("字典类型 ID 不能为空");
        }
        List<Long> targetIds = ids.stream().distinct().sorted().toList();
        List<DictType> types = baseMapper.selectForDeletion(targetIds);
        if (types.isEmpty()) {
            throw new ResourceNotFoundException("字典类型不存在");
        }
        if (types.size() != targetIds.size()) {
            throw new ValidateException("部分字典类型不存在，请刷新后重试");
        }
        if (types.stream().anyMatch(type -> YesNoEnum.YES.equals(type.getBuiltin()))) {
            throw new ValidateException("系统内置的字典类型禁止删除");
        }
        String referencedType = dictItemMapper.findReferencedTypeName(targetIds);
        if (referencedType != null) {
            throw new ValidateException("字典类型“" + referencedType + "”有字典选项，需要删除字典选项才能删除字典类型");
        }
        if (logicDeleteByBatchIds(targetIds) != targetIds.size()) {
            throw new ValidateException("字典类型删除数量不一致，请刷新后重试");
        }
    }

    /**
     * 新增字典类型
     *
     * @param dictTypeCreateDTO 表单参数
     */
    @Override
    public DictType create(DictTypeCreateDTO dictTypeCreateDTO) {
        checkUniqueDictType(dictTypeCreateDTO);

        DictType dictType = dictTypeConverter.toEntity(dictTypeCreateDTO);

        // 默认启用
        dictType.setEnabled(true);
        baseMapper.insert(dictType);

        return dictType;
    }

    /**
     * 修改字典类型
     *
     * @param dictTypeEditDTO 表单参数
     */
    @Override
    public void update(DictTypeEditDTO dictTypeEditDTO) {
        Long id = dictTypeEditDTO.getId();
        DictType existDictType = getById(id);
        if (null == existDictType) {
            throw new ResourceNotFoundException("字典类型不存在");
        }
        if (YesNoEnum.YES.equals(existDictType.getBuiltin())) {
            throw new ValidateException("系统内置的字典类型禁止修改");
        }
        checkUniqueDictType(dictTypeEditDTO);
        DictType dictType = dictTypeConverter.toEntity(dictTypeEditDTO);
        baseMapper.updateById(dictType);
    }

    @Override
    public PageResult<DeletedDictTypePageResultVO> findDeletedPage(DictTypeQuery query) {
        PageHelper.startPage(query.getPageIndex(), query.getPageSize());
        return setPageResult(baseMapper.findDeletedPage(query));
    }
}
