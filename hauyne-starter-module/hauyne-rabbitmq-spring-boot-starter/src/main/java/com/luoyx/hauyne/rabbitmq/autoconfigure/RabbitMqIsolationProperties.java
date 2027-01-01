package com.luoyx.hauyne.rabbitmq.autoconfigure;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;

/**
 * 开发环境的 RabbitMQ 虚拟主机初始化配置。业务连接仍使用 {@code spring.rabbitmq} 下的参数。
 */
@Getter
@Setter
@ConfigurationProperties("hauyne.rabbitmq")
public class RabbitMqIsolationProperties {

    /**
     * 是否在首次连接前创建个人 VHost 并补齐业务账号权限，默认关闭。
     */
    private boolean autoCreateVhost;

    /**
     * 管理服务根地址，可包含反向代理前缀，默认使用 AMQP 主机的 HTTP 15672 端口。
     */
    private URI managementUrl;

    /**
     * 管理 API 用户名。未指定独立管理凭据时复用 AMQP 账号。
     */
    private String adminUsername;

    /**
     * 管理 API 密码，需与管理用户名一并配置。
     */
    private String adminPassword;
}
