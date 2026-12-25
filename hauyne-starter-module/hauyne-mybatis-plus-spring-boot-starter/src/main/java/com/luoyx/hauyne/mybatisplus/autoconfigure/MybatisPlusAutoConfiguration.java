package com.luoyx.hauyne.mybatisplus.autoconfigure;

import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.baomidou.mybatisplus.core.injector.ISqlInjector;
import com.luoyx.hauyne.mybatisplus.injector.MySqlInjector;
import com.luoyx.hauyne.mybatisplus.injector.logicdelete.ArchiveSchemaValidator;
import com.luoyx.hauyne.mybatisplus.injector.logicdelete.LogicDeleteProperties;
import lombok.extern.slf4j.Slf4j;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;

/**
 * 扫描业务 Mapper，启用 Spring 事务管理，并注册审计字段填充、归档 SQL 注入和表结构校验组件。
 * {@code @MapperScan} 的包路径中，{@code *} 匹配一层目录，{@code **} 匹配任意多层目录。
 *
 * @author 罗英雄
 */
@Slf4j
@Configuration
@EnableConfigurationProperties(LogicDeleteProperties.class)
@EnableTransactionManagement
@MapperScan("com.luoyx.hauyne.**.mapper")
public class MybatisPlusAutoConfiguration {

    /**
     * 创建启动时按配置检查业务表与归档表的校验器。
     *
     * @param dataSource 业务表与归档表共用的数据源
     * @param properties 归档表命名规则、审计列及待校验的业务表配置
     * @return 启动阶段检查表结构的校验器，即使应用开启全局懒加载也会初始化
     */
    @Bean
    @Lazy(false)
    @ConditionalOnMissingBean
    public ArchiveSchemaValidator archiveSchemaValidator(DataSource dataSource, LogicDeleteProperties properties) {
        return new ArchiveSchemaValidator(dataSource, properties);
    }

    /**
     * 在业务侧未提供自定义处理器时，注册默认审计字段填充器。
     *
     * @return 插入和更新实体时填充审计字段的处理器
     */
    @Bean
    @ConditionalOnMissingBean(value = MetaObjectHandler.class)
    public MetaObjectHandler metaObjectHandler() {
        MetaObjectHandler auditMetaObjectHandler = new AuditMetaObjectHandler();
        log.info("MyBatis-Plus配置: 已创建自动审计Bean -> {}", AuditMetaObjectHandler.class);

        return auditMetaObjectHandler;
    }

    /**
     * 注册扩展 MyBatis-Plus 默认 CRUD 的归档 SQL 注入器。
     *
     * @param logicDeleteProperties 生成归档表名和审计列名所用的配置
     * @return 为符合条件的业务 Mapper 注册归档语句的注入器
     */
    @Bean
    public ISqlInjector sqlInjector(LogicDeleteProperties logicDeleteProperties) {
        ISqlInjector sqlInjector = new MySqlInjector(logicDeleteProperties);
        log.info("MyBatis-Plus配置: 已自定义Mapper通用方法 -> {}", MySqlInjector.class);

        return sqlInjector;
    }
}
