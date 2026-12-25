package com.luoyx.hauyne.admin.sys.mapper;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.injector.ISqlInjector;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.luoyx.hauyne.admin.api.sys.enums.IconTypeEnum;
import com.luoyx.hauyne.admin.api.sys.enums.YesNoEnum;
import com.luoyx.hauyne.admin.sys.service.DictTypeService;
import com.luoyx.hauyne.admin.sys.service.impl.DictTypeServiceImpl;
import com.luoyx.hauyne.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import com.luoyx.hauyne.mybatisplus.injector.logicdelete.condition.LogicDeleteByIdCondition;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 只在本地隔离库运行。用 SQL/hauyne_admin_dev.sql 初始化 hauyne_test，测试数据随事务回滚。 */
@EnabledIfEnvironmentVariable(named = "HAUYNE_TEST_MYSQL_PORT", matches = "[0-9]+")
class AdminArchiveMySqlTest {

    @Test
    void roundTripAllThreeAdminTables() {
        try (var context = new AnnotationConfigApplicationContext()) {
            start(context, "hyn_sys_dict_type,hyn_sys_dict_item,hyn_sys_login_history");
            var jdbc = new JdbcTemplate(context.getBean(DataSource.class));
            var items = context.getBean(DictItemMapper.class);
            var types = context.getBean(DictTypeService.class);
            var history = context.getBean(LoginHistoryMapper.class);
            var tx = new TransactionTemplate(context.getBean(DataSourceTransactionManager.class));
            tx.executeWithoutResult(status -> {
                status.setRollbackOnly();
                jdbc.update("""
                        INSERT INTO hyn_sys_dict_type
                        (id, dict_type_code, dict_type_name, is_enabled, icon_type, created_by, last_updated_by)
                        VALUES (-10, 'hauyne_test', 'archive_test', 1, 'iconfont', 1, 2)
                        """);
                jdbc.update("""
                        INSERT INTO hyn_sys_dict_item
                        (id, dict_type_id, dict_item_code, dict_item_name, is_enabled, icon, sort, created_by, last_updated_by)
                        VALUES (-11, -10, 'item', 'item', 1, 'sample_icon', 1, 1, 2)
                        """);
                assertEquals(-10L, context.getBean(DictTypeMapper.class).selectIdForShare(-10L));
                assertEquals("archive_test", items.findReferencedTypeName(List.of(-10L)));
                assertEquals(1, items.logicDeleteById(new LogicDeleteByIdCondition(-11L)));
                assertEquals("sample_icon", items.selectDeletedById(-11L).getEntity().getIcon());
                types.deleteByIds(List.of(-10L));
                var snapshot = types.getDeletedById(-10L).getEntity();
                assertEquals(YesNoEnum.NO, snapshot.getBuiltin());
                assertEquals(IconTypeEnum.ICONFONT, snapshot.getIconType());
                assertEquals(2L, snapshot.getLastUpdatedBy());
                assertEquals(1, types.restoreById(-10L));
                assertEquals(1, items.restoreByIds(List.of(-11L)));
                jdbc.update("""
                        INSERT INTO hyn_sys_login_history
                        (id, type, result, fail_reason, ip_address, location, browser, browser_version,
                         os_name, user_agent, login_time)
                        VALUES (-12, 1, 1, NULL, '127.0.0.1', '', '', '', '', 'test-agent', '2025-01-01 10:00:00')
                        """);
                assertEquals(1, history.logicDeleteById(new LogicDeleteByIdCondition(-12L)));
                var login = history.selectDeletedById(-12L).getEntity();
                assertNull(login.getFailReason());
                assertEquals("test-agent", login.getUserAgent());
                assertNotNull(login.getLoginTime());
                assertEquals(1, history.restoreByIds(List.of(-12L)));
            });
        }
    }

    /**
     * 验证开发配置通过 Starter 自动装配生效。即使类型容量足够，也应在启动时列出各项 MySQL 字段差异。
     */
    @Test
    void strictValidationReportsMySqlColumnDifferencesAtStartup() {
        var jdbc = new JdbcTemplate(new TestConfig().dataSource());
        jdbc.execute("""
                CREATE TABLE hyn_schema_test (
                    id bigint AUTO_INCREMENT PRIMARY KEY,
                    quantity int unsigned, label varchar(20) COLLATE utf8mb4_bin, state enum('A','B'),
                    updated_at datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, new_name int
                ) DEFAULT CHARSET=utf8mb4
                """);
        try {
            jdbc.execute("""
                    CREATE TABLE _deleted_hyn_schema_test (
                        id bigint PRIMARY KEY,
                        quantity int, label varchar(20) COLLATE utf8mb4_general_ci, state enum('A','C'),
                        updated_at datetime DEFAULT CURRENT_TIMESTAMP, old_name int,
                        deleted_by bigint, deleted_time datetime
                    ) DEFAULT CHARSET=utf8mb4
                    """);
            try (var context = new AnnotationConfigApplicationContext()) {
                var error = assertThrows(IllegalStateException.class, () -> start(context, "hyn_schema_test"));
                assertFalse(context.isActive());
                for (String detail : List.of("_deleted_hyn_schema_test", "quantity", "unsigned", "label",
                        "utf8mb4_bin", "utf8mb4_general_ci", "state", "updated_at", "new_name", "old_name")) {
                    assertTrue(error.getMessage().contains(detail), error::getMessage);
                }
            } finally {
                jdbc.execute("DROP TABLE _deleted_hyn_schema_test");
            }
        } finally {
            jdbc.execute("DROP TABLE hyn_schema_test");
        }
    }

    /**
     * 使用与 admin 开发环境相同的严格校验配置启动测试容器。
     *
     * @param context 待启动的 Spring 容器
     * @param tables  逗号分隔的业务表名
     */
    private void start(AnnotationConfigApplicationContext context, String tables) {
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", Map.of(
                "hauyne.logic-delete.strict-schema-validation", true,
                "hauyne.logic-delete.validate-tables", tables)));
        context.register(TestConfig.class);
        context.refresh();
    }

    @Configuration(proxyBeanMethods = false)
    @Import(MybatisPlusAutoConfiguration.class)
    static class TestConfig {

        @Bean
        DataSource dataSource() {
            String url = "jdbc:mysql://127.0.0.1:" + System.getenv("HAUYNE_TEST_MYSQL_PORT")
                    + "/hauyne_test?allowMultiQueries=false&useServerPrepStmts=true&emulateUnsupportedPstmts=false";
            return new DriverManagerDataSource(url, System.getenv("HAUYNE_TEST_MYSQL_USER"), System.getenv("HAUYNE_TEST_MYSQL_PASSWORD"));
        }

        @Bean
        DataSourceTransactionManager transactionManager(DataSource source) {
            return new DataSourceTransactionManager(source);
        }

        @Bean
        DictTypeService dictTypeService(DictItemMapper items) {
            return new DictTypeServiceImpl(items, null);
        }

        @Bean
        SqlSessionFactory sqlSessionFactory(DataSource source, ISqlInjector injector) throws Exception {
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(source);
            factory.setConfiguration(new MybatisConfiguration());
            factory.setGlobalConfig(GlobalConfigUtils.defaults().setSqlInjector(injector));
            factory.setMapperLocations(new PathMatchingResourcePatternResolver().getResources("classpath*:/mapper/**/*.xml"));
            return factory.getObject();
        }
    }
}
