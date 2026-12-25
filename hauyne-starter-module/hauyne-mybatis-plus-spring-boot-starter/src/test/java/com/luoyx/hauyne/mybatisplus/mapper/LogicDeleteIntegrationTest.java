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

/**
 * 通过 Spring 管理的 Mapper 和 Service 验证归档操作、回收站查询及事务回滚。
 * 默认使用 H2，设置 {@code HAUYNE_TEST_MYSQL_PORT} 后使用本机独立的 MySQL 测试库。
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LogicDeleteIntegrationTest {

    private AnnotationConfigApplicationContext context;
    private JdbcTemplate jdbc;
    private SampleMapper mapper;
    private SampleService service;
    private WrongCount wrongCount;
    private boolean createdActive;
    private boolean createdArchive;

    /**
     * 初始化 Spring 上下文，创建业务表和归档表并校验自定义的归档配置。
     */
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

    /**
     * 清空两张测试表，并为每个用例准备三条业务记录。
     */
    @BeforeEach
    void seed() {
        jdbc.update("DELETE FROM bin_hyn_archive_test");
        jdbc.update("DELETE FROM hyn_archive_test");
        jdbc.update("INSERT INTO hyn_archive_test VALUES (1,'one'), (2,'two'), (3,'three')");
    }

    /**
     * 清除模拟的异常行数配置和当前线程的用户信息，隔离各测试用例。
     */
    @AfterEach
    void clear() {
        wrongCount.suffix = null;
        UserContextHolder.clear();
    }

    /**
     * 删除本次测试创建的表并关闭 Spring 上下文。
     */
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

    /**
     * 验证单条归档、审计信息读取、恢复、再次归档和永久清理的完整流程。
     */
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

    /**
     * 验证空集合、空主键、重复主键和不存在的主键在归档与恢复时的处理规则。
     */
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

    /**
     * 验证从 Service 或 Mapper 删除时，空条件、失效条件和原生 SQL 片段都会被拒绝。
     */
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

    /**
     * 验证只读事务和缺少 Spring 事务的 Mapper 调用均无法写入归档。
     */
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

    /**
     * 验证实体条件和 Lambda 的 {@code IN} 条件只归档匹配的业务记录。
     */
    @Test
    void lambdaInAndEntityConditionsOnlyArchiveMatchingRows() {
        var entity = new Sample();
        entity.setLabel("two");
        assertEquals(1, service.logicDelete(new LambdaLogicDeleteWrapper<>(entity)));
        assertEquals(1, service.logicDelete(new LambdaLogicDeleteWrapper<Sample>().in(Sample::getId, List.of(2L, 3L))));
        assertEquals(1, service.listDeleted(new LambdaQueryWrapper<Sample>().last("LIMIT 1")).size());
        assertCounts(1, 2);
    }

    /**
     * 验证嵌套条件按执行时的用户记录审计信息，并检查回收站筛选、排序、分页和清理结果。
     */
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

    /**
     * 验证恢复时发生唯一键冲突会回滚整批操作，保留归档记录及已有业务数据。
     */
    @Test
    void restoreUniqueConflictLeavesArchiveAndExistingRowsIntact() {
        service.logicDeleteByIds(List.of(1L, 2L));
        jdbc.update("INSERT INTO hyn_archive_test VALUES (4, 'two')");
        assertThrows(DataIntegrityViolationException.class, () -> service.restoreByIds(List.of(1L, 2L)));
        assertCounts(2, 2);
        assertNull(mapper.selectById(1L));
        assertEquals("two", mapper.selectById(4L).getLabel());
    }

    /**
     * 通过拦截器模拟归档、删除或清理行数不符，验证包括直接调用 Mapper 在内的写操作可以整体回滚。
     */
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

    /**
     * 验证外层事务回滚时，归档写入和业务表删除会一同撤销。
     */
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

    /**
     * 验证并发删除会等待更新事务提交，并归档更新后的数据。
     *
     * @throws Exception 等待并发删除结果超时、线程中断或异步任务失败
     */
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

    /**
     * 让第 501 条记录触发归档主键冲突，验证第一批 500 条记录也会回滚。
     */
    @Test
    void secondBatchConflictRollsBackFirstBatch() {
        List<Long> ids = LongStream.rangeClosed(1L, 501L).boxed().toList();
        jdbc.batchUpdate("INSERT INTO hyn_archive_test VALUES (?,?)", ids.subList(3, 501), 500,
                (ps, id) -> { ps.setLong(1, id); ps.setString(2, "row" + id); });
        jdbc.update("INSERT INTO bin_hyn_archive_test (record_key) VALUES (501)");
        assertThrows(DataIntegrityViolationException.class, () -> service.logicDeleteByIds(ids));
        assertCounts(501, 1);
    }

    /**
     * 核对业务表和归档表的记录总数。
     *
     * @param active  预期保留的业务记录数
     * @param deleted 预期保留的归档记录数
     */
    private void assertCounts(int active, int deleted) {
        assertEquals(active, jdbc.queryForObject("SELECT COUNT(*) FROM hyn_archive_test", Integer.class));
        assertEquals(deleted, jdbc.queryForObject("SELECT COUNT(*) FROM bin_hyn_archive_test", Integer.class));
    }

    /**
     * 使用自定义主键列和业务列名的测试实体，用于验证归档 SQL 及快照映射。
     */
    @Getter
    @Setter
    @TableName("hyn_archive_test")
    public static class Sample {
        @TableId("record_key")
        private Long id;
        @TableField("display_text")
        private String label;
    }

    /**
     * 继承通用 Mapper 的测试接口，用于验证归档语句的注入和直接调用。
     */
    public interface SampleMapper extends GenericMapper<Sample> {
    }

    /**
     * 通过通用 Service 入口执行归档操作的测试服务。
     */
    public static class SampleService extends BaseServiceImpl<SampleMapper, Sample> {
    }

    /**
     * 在真实写入完成后篡改指定语句的返回行数，用于验证行数校验触发的事务回滚。
     */
    @Intercepts(@Signature(type = Executor.class, method = "update", args = {MappedStatement.class, Object.class}))
    public static class WrongCount implements Interceptor {
        String suffix;

        /**
         * 执行原始写入，只对语句标识匹配指定后缀的调用模拟返回 0 行。
         *
         * @param invocation MyBatis 执行器的写操作调用
         * @return 命中指定后缀时为 0，否则为原始影响行数
         * @throws Throwable 执行原始写入失败
         */
        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            Object count = invocation.proceed();
            var statement = (MappedStatement) invocation.getArgs()[0];
            return suffix != null && statement.getId().endsWith(suffix) ? 0 : count;
        }
    }

    /**
     * 为集成测试配置数据源、事务代理、SQL 注入器及分页和行数模拟插件。
     */
    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement(proxyTargetClass = true)
    static class TestConfig {
        /**
         * 根据测试端口环境变量选择数据库。MySQL 模式使用服务端预编译并关闭多语句执行。
         *
         * @return 独立的 H2 内存数据源或本机 MySQL 测试数据源
         */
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

        /**
         * 为测试中的 Mapper 和 JDBC 操作配置同一事务管理器。
         *
         * @param source 测试数据源
         * @return 绑定测试数据源的 JDBC 事务管理器
         */
        @Bean
        DataSourceTransactionManager transactionManager(DataSource source) {
            return new DataSourceTransactionManager(source);
        }

        /**
         * 设置自定义归档表前缀和审计列名，验证 SQL 生成与结构校验使用相同配置。
         *
         * @return 与测试归档表对应的配置
         */
        @Bean
        LogicDeleteProperties properties() {
            LogicDeleteProperties properties = new LogicDeleteProperties();
            properties.setDeletedTableNamePrefix("bin_");
            properties.setDeletedByColumnName("operator_id");
            properties.setDeletedTimeColumnName("removed_at");
            return properties;
        }

        /**
         * 创建用于模拟数据库影响行数异常的测试插件。
         *
         * @return 可由测试用例指定目标语句后缀的拦截器
         */
        @Bean
        WrongCount wrongCount() {
            return new WrongCount();
        }

        /**
         * 创建启用归档 SQL、分页和异常行数模拟的 MyBatis 会话，并注册测试 Mapper。
         *
         * @param source     事务管理器使用的测试数据源
         * @param properties 测试归档表及审计列配置
         * @param wrongCount 模拟指定写操作返回异常行数的拦截器
         * @return 由 Spring 管理事务的 MyBatis 会话模板
         * @throws Exception 初始化会话工厂失败
         */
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

        /**
         * 从测试会话取得 Mapper 代理，交由 Spring 应用事务增强。
         *
         * @param template 已注册测试 Mapper 的会话模板
         * @return 用于执行归档操作的测试 Mapper
         */
        @Bean
        SampleMapper mapper(SqlSessionTemplate template) {
            return template.getMapper(SampleMapper.class);
        }

        /**
         * 注册用于验证通用 Service 调用链的测试服务。
         *
         * @return 由 Spring 注入测试 Mapper 的服务实例
         */
        @Bean
        SampleService service() {
            return new SampleService();
        }
    }
}
