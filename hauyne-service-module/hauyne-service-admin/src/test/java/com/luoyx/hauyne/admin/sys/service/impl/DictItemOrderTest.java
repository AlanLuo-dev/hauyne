package com.luoyx.hauyne.admin.sys.service.impl;

import com.luoyx.hauyne.admin.sys.converter.DictItemConverter;
import com.luoyx.hauyne.admin.sys.entity.DictItem;
import com.luoyx.hauyne.admin.sys.mapper.DictItemMapper;
import com.luoyx.hauyne.admin.sys.mapper.DictTypeMapper;
import com.luoyx.hauyne.admin.sys.request.DictItemCreateDTO;
import com.luoyx.hauyne.admin.sys.request.DictItemReorderDTO;
import com.luoyx.hauyne.web.exception.ValidateException;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DictItemOrderTest {

    private final DictTypeMapper types = mock(DictTypeMapper.class);
    private final DictItemMapper items = mock(DictItemMapper.class);
    private final DictItemConverter converter = mock(DictItemConverter.class);
    private final DictItemServiceImpl service = spy(new DictItemServiceImpl(converter, types, null));
    private final List<Long> original = List.of(1L, 2L, 3L);
    private final List<Long> moved = List.of(3L, 1L, 2L);

    DictItemOrderTest() {
        ReflectionTestUtils.setField(service, "baseMapper", items);
        when(types.selectIdForUpdate(9L)).thenReturn(9L);
        when(items.selectOrderedIdsForUpdate(9L)).thenReturn(original);
    }

    @Test
    void appendsAfterHighestStoredSortUnderParentLock() {
        DictItemCreateDTO form = new DictItemCreateDTO();
        form.setDictTypeId(9L);
        when(converter.toEntity(form)).thenReturn(new DictItem());
        when(items.maxSort(9L)).thenReturn(17);

        DictItem created = service.save(form);

        assertEquals(18, created.getSort());
        var order = inOrder(types, items);
        order.verify(types).selectIdForUpdate(9L);
        order.verify(items).maxSort(9L);
        order.verify(items).insert(created);
    }

    @Test
    void assignsContinuousRanksForMoveAndUndo() {
        when(items.selectOrderedIdsForUpdate(9L)).thenReturn(original, moved);
        doReturn(true).when(service).updateBatchById(anyCollection());
        service.reorder(9L, new DictItemReorderDTO(original, moved));
        service.reorder(9L, new DictItemReorderDTO(moved, original));
        for (List<Long> ids : List.of(moved, original)) {
            verify(service).updateBatchById(argThat(rows ->
                    ids.equals(rows.stream().map(DictItem::getId).toList())
                            && List.of(1, 2, 3).equals(rows.stream().map(DictItem::getSort).toList())));
        }
    }

    @Test
    void rejectsStaleUndoAndInvalidPermutationsWithoutWriting() {
        assertThrows(ValidateException.class, () -> service.reorder(9L, new DictItemReorderDTO(moved, original)));
        for (List<Long> ids : List.of(List.of(1L, 2L), List.of(1L, 2L, 2L), List.of(1L, 2L, 4L))) {
            assertThrows(ValidateException.class, () -> service.reorder(9L, new DictItemReorderDTO(original, ids)));
        }
        verify(service, never()).updateBatchById(anyCollection());
    }
}
