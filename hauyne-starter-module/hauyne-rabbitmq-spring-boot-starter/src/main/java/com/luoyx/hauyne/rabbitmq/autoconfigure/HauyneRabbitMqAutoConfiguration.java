package com.luoyx.hauyne.rabbitmq.autoconfigure;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.amqp.autoconfigure.ConnectionFactoryCustomizer;
import org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * 在 Spring Boot 完成 AMQP 参数绑定后、首次建立连接前，准备开发者的 RabbitMQ 虚拟主机。
 * 由开发环境的配置文件显式启用，兼容仅设置 Spring Cloud Config profile 的服务。
 */
@AutoConfiguration(before = RabbitAutoConfiguration.class)
@ConditionalOnBooleanProperty(prefix = "hauyne.rabbitmq", name = "auto-create-vhost")
@EnableConfigurationProperties(RabbitMqIsolationProperties.class)
public class HauyneRabbitMqAutoConfiguration {

    /**
     * 复用 Spring Boot 创建的连接工厂，使生产者、RabbitAdmin 和监听器访问同一个 VHost。
     *
     * @param properties  管理端点和管理账号配置
     * @param developerId 当前开发者的唯一标识
     * @return 在连接工厂交给 Spring AMQP 前执行的初始化回调
     */
    @Bean
    ConnectionFactoryCustomizer rabbitMqVHostInitializer(RabbitMqIsolationProperties properties,
                                                         @Value("${hauyne.dev.developer-id}") String developerId) {
        return new RabbitMqVHostInitializer(properties, developerId);
    }
}
