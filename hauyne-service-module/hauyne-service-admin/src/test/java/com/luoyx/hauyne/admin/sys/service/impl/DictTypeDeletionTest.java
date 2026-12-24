package com.luoyx.hauyne.admin.sys.service.impl;

import com.luoyx.hauyne.admin.api.sys.enums.YesNoEnum;
import com.luoyx.hauyne.admin.sys.entity.DictType;
import com.luoyx.hauyne.admin.sys.mapper.DictItemMapper;
import com.luoyx.hauyne.admin.sys.mapper.DictTypeMapper;
import com.luoyx.hauyne.web.exception.ValidateException;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.*;

class DictTypeDeletionTest {

    private final DictTypeMapper types = mock(DictTypeMapper.class);
    private final DictItemMapper items = mock(DictItemMapper.class);
    private final DictTypeServiceImpl service = spy(new DictTypeServiceImpl(items, null));

    DictTypeDeletionTest() {
        ReflectionTestUtils.setField(service, "baseMapper", types);
    }

    @Test
    void locksAndArchivesDistinctIdsOnlyAfterCheckingReferences() {
        List<Long> ids = List.of(1L, 2L);
        when(types.selectForDeletion(ids)).thenReturn(List.of(type(1L, YesNoEnum.NO), type(2L, YesNoEnum.NO)));
        doReturn(2).when(service).logicDeleteByBatchIds(ids);

        service.deleteByIds(List.of(2L, 1L, 1L));

        var order = inOrder(types, items, service);
        order.verify(types).selectForDeletion(ids);
        order.verify(items).findReferencedTypeName(ids);
        order.verify(service).logicDeleteByBatchIds(ids);
    }

    @Test
    void rejectsEmptyPartialBuiltinAndReferencedBatchesBeforeArchiving() {
        List<Long> ids = List.of(1L, 2L);
        DictType first = type(1L, YesNoEnum.NO);
        when(types.selectForDeletion(ids)).thenReturn(List.of(first))
                .thenReturn(List.of(first, type(2L, YesNoEnum.YES)))
                .thenReturn(List.of(first, type(2L, YesNoEnum.NO)));
        when(items.findReferencedTypeName(ids)).thenReturn("示例");

        assertThrows(ValidateException.class, () -> service.deleteByIds(List.of()));
        assertThrows(ValidateException.class, () -> service.deleteByIds(ids));
        assertThrows(ValidateException.class, () -> service.deleteByIds(ids));
        assertThrows(ValidateException.class, () -> service.deleteByIds(ids));
        verify(items).findReferencedTypeName(ids);
        verify(service, never()).logicDeleteByBatchIds(anyCollection());
    }

    @Test
    void reportsDeletionCountMismatchToTheTransaction() {
        List<Long> ids = List.of(1L);
        when(types.selectForDeletion(ids)).thenReturn(List.of(type(1L, YesNoEnum.NO)));
        doReturn(0).when(service).logicDeleteByBatchIds(ids);

        assertThrows(ValidateException.class, () -> service.deleteByIds(ids));
        verify(service).logicDeleteByBatchIds(ids);
    }

    private DictType type(Long id, YesNoEnum builtin) {
        DictType type = new DictType();
        type.setId(id);
        type.setBuiltin(builtin);
        return type;
    }
}
