package com.luoyx.hauyne.rabbitmq.autoconfigure;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.amqp.autoconfigure.ConnectionFactoryCustomizer;
import org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * 在 Spring Boot 完成 AMQP 参数绑定后、首次建立连接前，准备开发者的 RabbitMQ 虚拟主机。
 * 由开发环境的配置文件显式启用，兼容仅设置 Spring Cloud Config profile 的服务。
 */
@AutoConfiguration(before = RabbitAutoConfiguration.class)
@Conditional(HauyneRabbitMqAutoConfiguration.DevelopmentOnly.class)
@ConditionalOnBooleanProperty(prefix = "hauyne.rabbitmq", name = "auto-create-vhost")
@EnableConfigurationProperties(RabbitMqIsolationProperties.class)
public class HauyneRabbitMqAutoConfiguration {

    /**
     * 至少一处显式指定 dev，且 Spring 和 Config 均不得包含其他环境。
     */
    static final class DevelopmentOnly implements Condition {

        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            var environment = context.getEnvironment();
            String[] active = environment.getActiveProfiles();
            String[] config = Binder.get(environment)
                    .bind("spring.cloud.config.profile", String[].class).orElse(null);

            if (active.length == 0 && config == null) {
                return false;
            }
            return (active.length == 0 || onlyDev(active)) && (config == null || onlyDev(config));
        }

        private static boolean onlyDev(String[] profiles) {
            return profiles.length == 1 && "dev".equals(profiles[0]);
        }
    }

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
