package com.luoyx.hauyne.mybatisplus.mapper;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.github.pagehelper.PageInterceptor;
import com.luoyx.hauyne.mybatisplus.dto.DeletedRecord;
import com.luoyx.hauyne.mybatisplus.injector.MySqlInjector;
import com.luoyx.hauyne.mybatisplus.injector.logicdelete.ArchiveSchemaValidator;
import com.luoyx.hauyne.mybatisplus.injector.logicdelete.LogicDeleteProperties;
import com.luoyx.hauyne.mybatisplus.injector.logicdelete.condition.LambdaLogicDeleteWrapper;
import com.luoyx.hauyne.mybatisplus.injector.logicdelete.condition.LogicDeleteByBatchIdsCondition;
import com.luoyx.hauyne.mybatisplus.injector.logicdelete.condition.LogicDeleteByIdCondition;
import com.luoyx.hauyne.mybatisplus.query.PageQuery;
import com.luoyx.hauyne.mybatisplus.service.impl.BaseServiceImpl;
import com.luoyx.hauyne.security.context.UserContextHolder;
import lombok.Getter;
import lombok.Setter;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.*;

/** 默认 H2。可用 HAUYNE_TEST_MYSQL_PORT 在隔离的本地 MySQL 库运行相同用例。 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LogicDeleteIntegrationTest {

    private AnnotationConfigApplicationContext context;
    private JdbcTemplate jdbc;
    private SampleMapper mapper;
    private SampleService service;
    private WrongCount wrongCount;
    private boolean createdActive;
    private boolean createdArchive;

    @BeforeAll
    void start() {
        context = new AnnotationConfigApplicationContext(TestConfig.class);
        jdbc = new JdbcTemplate(context.getBean(DataSource.class));
        mapper = context.getBean(SampleMapper.class);
        service = context.getBean(SampleService.class);
        wrongCount = context.getBean(WrongCount.class);
        jdbc.execute("CREATE TABLE hyn_archive_test (record_key bigint PRIMARY KEY, display_text varchar(50) UNIQUE)");
        createdActive = true;
        jdbc.execute("CREATE TABLE bin_hyn_archive_test (record_key bigint PRIMARY KEY, display_text varchar(50), "
                + "operator_id bigint, removed_at datetime)");
        createdArchive = true;
        var properties = context.getBean(LogicDeleteProperties.class);
        properties.setValidateTables(List.of("hyn_archive_test"));
        new ArchiveSchemaValidator(jdbc.getDataSource(), properties).afterSingletonsInstantiated();
    }

    @BeforeEach
    void seed() {
        jdbc.update("DELETE FROM bin_hyn_archive_test");
        jdbc.update("DELETE FROM hyn_archive_test");
        jdbc.update("INSERT INTO hyn_archive_test VALUES (1,'one'), (2,'two'), (3,'three')");
    }

    @AfterEach
    void clear() {
        wrongCount.suffix = null;
        UserContextHolder.clear();
    }

    @AfterAll
    void stop() {
        if (createdArchive) {
            jdbc.execute("DROP TABLE bin_hyn_archive_test");
        }
        if (createdActive) {
            jdbc.execute("DROP TABLE hyn_archive_test");
        }
        if (context != null) {
            context.close();
        }
    }

    @Test
    void archiveRestoreDeleteAgainAndPurge() {
        UserContextHolder.setUserId(42L);
        assertEquals(1, service.logicDeleteById(1L));
        assertNull(mapper.selectById(1L));
        assertEquals(0, service.logicDeleteById(1L));
        DeletedRecord<Sample> record = service.getDeletedById(1L);
        assertEquals(1L, record.getId());
        assertEquals("one", record.getEntity().getLabel());
        assertEquals(42L, record.getDeletedBy());
        assertNotNull(record.getDeletedTime());
        assertEquals(1, service.restoreById(1L));
        assertEquals("one", mapper.selectById(1L).getLabel());
        assertNull(service.getDeletedById(1L));
        assertEquals(1, mapper.logicDeleteById(new LogicDeleteByIdCondition(1L)));
        assertEquals(1, service.purgeById(1L));
        assertNull(service.getDeletedById(1L));
        assertNull(mapper.selectById(1L));
        assertEquals(0, service.restoreById(1L));
        assertEquals(0, service.purgeById(1L));
    }

    @Test
    void emptyDuplicateAndMissingIds() {
        assertEquals(0, service.logicDeleteByBatchIds(null));
        assertThrows(IllegalArgumentException.class, () -> service.logicDeleteById(null));
        assertEquals(0, service.logicDeleteByIds(List.of()));
        assertEquals(0, mapper.logicDeleteByBatchIds(new LogicDeleteByBatchIdsCondition(List.of())));
        assertThrows(IllegalArgumentException.class, () -> service.logicDeleteByIds(Arrays.asList(1L, null)));
        assertEquals(2, service.logicDeleteByIds(List.of(2L, 1L, 2L, 99L)));
        assertEquals(2, service.listDeleted(null).size());
        assertEquals(0L, service.getDeletedById(1L).getDeletedBy());
        assertEquals(2, service.restoreByIds(List.of(1L, 2L, 1L, 99L)));
        assertCounts(3, 0);
    }

    @Test
    void rejectEmptyWrapperThroughBothEntryPoints() {
        assertThrows(IllegalArgumentException.class, () -> mapper.logicDelete(null));
        assertThrows(IllegalArgumentException.class, () -> service.logicDelete(new LambdaLogicDeleteWrapper<>()));
        assertThrows(IllegalArgumentException.class, () -> mapper.logicDelete(
                new LambdaLogicDeleteWrapper<Sample>().eq(false, Sample::getId, 1L)));
        assertThrows(IllegalArgumentException.class, () -> mapper.logicDelete(
                new LambdaLogicDeleteWrapper<Sample>().and(w -> w.eq(false, Sample::getId, 1L))));
        assertThrows(IllegalArgumentException.class, () -> mapper.logicDelete(
                new LambdaLogicDeleteWrapper<Sample>().exists("SELECT 1")));
        assertThrows(IllegalArgumentException.class, () -> mapper.logicDelete(
                new LambdaLogicDeleteWrapper<Sample>().in(Sample::getId, List.of())));
        assertThrows(IllegalArgumentException.class, () -> mapper.logicDelete(
                new LambdaLogicDeleteWrapper<Sample>().notIn(Sample::getId, new Object[0])));
        assertThrows(IllegalArgumentException.class, () -> mapper.logicDelete(
                new LambdaLogicDeleteWrapper<Sample>().orderByAsc(Sample::getId)));
        assertThrows(IllegalArgumentException.class, () -> mapper.logicDelete(
                new LambdaLogicDeleteWrapper<Sample>().eq(Sample::getId, 1L).last("limit 1")));
        assertThrows(IllegalArgumentException.class, () -> mapper.logicDelete(
                new LambdaLogicDeleteWrapper<Sample>().apply("1 = 1")));
        assertCounts(3, 0);
    }

    @Test
    void rejectsReadOnlyTransactionsAndMissingSpringProxy() {
        var transaction = new TransactionTemplate(context.getBean(DataSourceTransactionManager.class));
        transaction.setReadOnly(true);
        assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(
                status -> service.logicDeleteById(1L)));
        SampleMapper rawMapper = context.getBean(SqlSessionTemplate.class).getMapper(SampleMapper.class);
        assertThrows(IllegalStateException.class, () -> rawMapper.logicDeleteById(new LogicDeleteByIdCondition(1L)));
        assertCounts(3, 0);
    }

    @Test
    void lambdaInAndEntityConditionsOnlyArchiveMatchingRows() {
        var entity = new Sample();
        entity.setLabel("two");
        assertEquals(1, service.logicDelete(new LambdaLogicDeleteWrapper<>(entity)));
        assertEquals(1, service.logicDelete(new LambdaLogicDeleteWrapper<Sample>().in(Sample::getId, List.of(2L, 3L))));
        assertEquals(1, service.listDeleted(new LambdaQueryWrapper<Sample>().last("LIMIT 1")).size());
        assertCounts(1, 2);
    }

    @Test
    void nestedLambdaUsesExecutionTimeAuditAndSupportsRecycleBinPagination() {
        var filter = new LambdaLogicDeleteWrapper<Sample>().ge(Sample::getId, 1L)
                .and(w -> w.eq(Sample::getLabel, "one").or().eq(Sample::getLabel, "three"));
        UserContextHolder.setUserId(58L);
        assertEquals(2, service.logicDelete(filter));
        assertEquals(58L, service.getDeletedById(3L).getDeletedBy());
        assertEquals(List.of(3L, 1L), service.listDeleted(null).stream().map(DeletedRecord::getId).toList());
        var query = new LambdaQueryWrapper<Sample>().like(Sample::getLabel, "thr");
        assertEquals("three", service.listDeleted(query).get(0).getEntity().getLabel());
        PageQuery page = new PageQuery();
        page.setPageIndex(2);
        page.setPageSize(1);
        var results = service.pageDeleted(page, new LambdaQueryWrapper<Sample>().orderByAsc(Sample::getId));
        assertEquals(2L, results.getTotal());
        assertEquals(3L, results.getRows().get(0).getId());
        assertEquals(2, service.purgeByIds(List.of(1L, 3L)));
        assertCounts(1, 0);
    }

    @Test
    void restoreUniqueConflictLeavesArchiveAndExistingRowsIntact() {
        service.logicDeleteByIds(List.of(1L, 2L));
        jdbc.update("INSERT INTO hyn_archive_test VALUES (4, 'two')");
        assertThrows(DataIntegrityViolationException.class, () -> service.restoreByIds(List.of(1L, 2L)));
        assertCounts(2, 2);
        assertNull(mapper.selectById(1L));
        assertEquals("two", mapper.selectById(4L).getLabel());
    }

    @Test
    void mismatchedCountsRollBackBothStepsEvenForDirectMapperCalls() {
        for (String suffix : List.of("_ARCHIVE", "_DELETE_ACTIVE")) {
            wrongCount.suffix = suffix;
            assertThrows(IllegalStateException.class, () -> mapper.logicDeleteById(new LogicDeleteByIdCondition(1L)));
            assertCounts(3, 0);
        }
        wrongCount.suffix = null;
        service.logicDeleteById(1L);
        wrongCount.suffix = "_PURGE";
        assertThrows(IllegalStateException.class, () -> service.restoreById(1L));
        assertCounts(2, 1);
    }

    @Test
    void rollbackOfOuterTransactionIncludesArchive() {
        var transaction = new TransactionTemplate(context.getBean(DataSourceTransactionManager.class));
        transaction.executeWithoutResult(status -> {
            assertEquals(1, service.logicDeleteById(2L));
            assertCounts(2, 1);
            status.setRollbackOnly();
        });
        assertCounts(3, 0);
    }

    @Test
    void competingDeleteWaitsForAnUncommittedUpdateAndArchivesTheNewVersion() throws Exception {
        var transaction = new TransactionTemplate(context.getBean(DataSourceTransactionManager.class));
        var started = new CountDownLatch(1);
        CompletableFuture<Integer> result = transaction.execute(status -> {
            jdbc.update("UPDATE hyn_archive_test SET display_text='edited' WHERE record_key=1");
            var removal = CompletableFuture.supplyAsync(() -> {
                started.countDown();
                return service.logicDeleteById(1L);
            });
            assertDoesNotThrow(() -> assertTrue(started.await(5, TimeUnit.SECONDS)));
            assertThrows(TimeoutException.class, () -> removal.get(200, TimeUnit.MILLISECONDS));
            return removal;
        });
        assertEquals(1, result.get(10, TimeUnit.SECONDS));
        assertEquals("edited", service.getDeletedById(1L).getEntity().getLabel());
        assertCounts(2, 1);
    }

    @Test
    void secondBatchConflictRollsBackFirstBatch() {
        List<Long> ids = LongStream.rangeClosed(1L, 501L).boxed().toList();
        jdbc.batchUpdate("INSERT INTO hyn_archive_test VALUES (?,?)", ids.subList(3, 501), 500,
                (ps, id) -> { ps.setLong(1, id); ps.setString(2, "row" + id); });
        jdbc.update("INSERT INTO bin_hyn_archive_test (record_key) VALUES (501)");
        assertThrows(DataIntegrityViolationException.class, () -> service.logicDeleteByIds(ids));
        assertCounts(501, 1);
    }

    private void assertCounts(int active, int deleted) {
        assertEquals(active, jdbc.queryForObject("SELECT COUNT(*) FROM hyn_archive_test", Integer.class));
        assertEquals(deleted, jdbc.queryForObject("SELECT COUNT(*) FROM bin_hyn_archive_test", Integer.class));
    }

    @Getter
    @Setter
    @TableName("hyn_archive_test")
    public static class Sample {
        @TableId("record_key")
        private Long id;
        @TableField("display_text")
        private String label;
    }

    public interface SampleMapper extends GenericMapper<Sample> {
    }

    public static class SampleService extends BaseServiceImpl<SampleMapper, Sample> {
    }

    @Intercepts(@Signature(type = Executor.class, method = "update", args = {MappedStatement.class, Object.class}))
    public static class WrongCount implements Interceptor {
        String suffix;

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            Object count = invocation.proceed();
            var statement = (MappedStatement) invocation.getArgs()[0];
            return suffix != null && statement.getId().endsWith(suffix) ? 0 : count;
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement(proxyTargetClass = true)
    static class TestConfig {
        @Bean
        DataSource dataSource() {
            String port = System.getenv("HAUYNE_TEST_MYSQL_PORT");
            if (port == null) {
                return new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
            }
            String url = "jdbc:mysql://127.0.0.1:" + Integer.parseInt(port)
                    + "/hauyne_test?allowMultiQueries=false&useServerPrepStmts=true&emulateUnsupportedPstmts=false";
            return new DriverManagerDataSource(url, System.getenv("HAUYNE_TEST_MYSQL_USER"), System.getenv("HAUYNE_TEST_MYSQL_PASSWORD"));
        }

        @Bean
        DataSourceTransactionManager transactionManager(DataSource source) {
            return new DataSourceTransactionManager(source);
        }

        @Bean
        LogicDeleteProperties properties() {
            LogicDeleteProperties properties = new LogicDeleteProperties();
            properties.setDeletedTableNamePrefix("bin_");
            properties.setDeletedByColumnName("operator_id");
            properties.setDeletedTimeColumnName("removed_at");
            return properties;
        }

        @Bean
        WrongCount wrongCount() {
            return new WrongCount();
        }

        @Bean
        SqlSessionTemplate template(DataSource source, LogicDeleteProperties properties, WrongCount wrongCount) throws Exception {
            var factory = new MybatisSqlSessionFactoryBean();
            var configuration = new MybatisConfiguration();
            factory.setConfiguration(configuration);
            factory.setGlobalConfig(GlobalConfigUtils.defaults().setSqlInjector(new MySqlInjector(properties)));
            factory.setDataSource(source);
            var pages = new PageInterceptor();
            Properties options = new Properties();
            options.setProperty("helperDialect", "mysql");
            pages.setProperties(options);
            factory.setPlugins(pages, wrongCount);
            var sessions = factory.getObject();
            configuration.addMapper(SampleMapper.class);
            return new SqlSessionTemplate(sessions);
        }

        @Bean
        SampleMapper mapper(SqlSessionTemplate template) {
            return template.getMapper(SampleMapper.class);
        }

        @Bean
        SampleService service() {
            return new SampleService();
        }
    }
}
