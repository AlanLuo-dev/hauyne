package com.luoyx.hauyne.admin.sys.mapper;

import com.luoyx.hauyne.admin.sys.query.DictTypeQuery;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

class DictTypeSqlTest {

    private static final Configuration configuration = new Configuration();

    @BeforeAll
    static void loadMappers() throws IOException {
        for (String path : List.of("mapper/GenericMapper.xml", "mapper/sys/DictTypeMapper.xml",
                "mapper/sys/DictItemMapper.xml")) {
            try (var resource = Resources.getResourceAsStream(path)) {
                new XMLMapperBuilder(resource, configuration, path, configuration.getSqlFragments()).parse();
            }
        }
    }

    @Test
    void locksParentBeforeDeletionAndWhileWritingItems() {
        assertTrue(sql(DictTypeMapper.class, "selectForDeletion", Map.of("ids", List.of(1L, 2L)))
                .endsWith("ORDER BY id FOR UPDATE"));
        assertTrue(sql(DictTypeMapper.class, "selectIdForShare", Map.of("id", 1L))
                .endsWith("WHERE id = ? FOR SHARE"));
        assertTrue(sql(DictItemMapper.class, "findReferencedTypeName", Map.of("dictTypeIds", List.of(1L)))
                .endsWith("LIMIT 1 FOR SHARE"));
    }

    @Test
    void recycleBinMapsKnownSortKeysAndFallsBackToStableDeletionTimeOrder() {
        DictTypeQuery query = new DictTypeQuery();
        assertTrue(sql(DictTypeMapper.class, "findDeletedPage", query).endsWith("ORDER BY t.deleted_time DESC , t.id DESC"));
        query.setSortField("dictTypeCode");
        query.setSortOrder("ascend");
        assertTrue(sql(DictTypeMapper.class, "findDeletedPage", query).endsWith("ORDER BY t.dict_type_code ASC , t.id DESC"));
        query.setSortField("unknownField");
        query.setSortOrder("unknownOrder");
        assertTrue(sql(DictTypeMapper.class, "findDeletedPage", query).endsWith("ORDER BY t.deleted_time DESC , t.id DESC"));
    }

    private String sql(Class<?> mapper, String method, Object values) {
        return configuration.getMappedStatement(mapper.getName() + "." + method)
                .getBoundSql(values).getSql().replaceAll("\\s+", " ").trim();
    }
}
