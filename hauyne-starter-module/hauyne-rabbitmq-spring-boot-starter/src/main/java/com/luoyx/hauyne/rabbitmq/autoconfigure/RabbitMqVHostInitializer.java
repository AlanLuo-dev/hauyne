package com.luoyx.hauyne.rabbitmq.autoconfigure;

import com.rabbitmq.client.ConnectionFactory;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.amqp.autoconfigure.ConnectionFactoryCustomizer;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

/**
 * 通过 RabbitMQ Management HTTP API 创建个人 VHost，并为已存在的 AMQP 用户补齐权限。
 * 各微服务可以独立启动，已存在的虚拟主机及其权限规则会被保留。
 */
@Slf4j
final class RabbitMqVHostInitializer implements ConnectionFactoryCustomizer {

    private static final String PERMISSIONS = """
            {"configure":".*","write":".*","read":".*"}
            """;

    private final RabbitMqIsolationProperties properties;
    private final String developerId;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    /**
     * 保存开发者标识，用于核对连接工厂最终选择的虚拟主机。
     *
     * @param properties  管理端点和管理账号配置
     * @param developerId 开发者标识，须为单个非空路径段
     */
    RabbitMqVHostInitializer(RabbitMqIsolationProperties properties, String developerId) {
        this.properties = properties;
        this.developerId = developerId;
    }

    /**
     * 先确保 VHost 存在，再独立检查业务账号权限，使上次授权失败的启动可以安全重试。
     *
     * @param factory 已应用 Spring Boot 连接参数的 RabbitMQ 客户端工厂
     * @throws IllegalArgumentException 开发者标识、目标 VHost 或管理配置无效
     * @throws IllegalStateException 管理 API 不可用、认证失败或无法创建资源
     */
    @Override
    public void customize(ConnectionFactory factory) {
        Assert.isTrue(StringUtils.hasText(developerId) && developerId.equals(developerId.strip())
                        && !developerId.contains("/") && !developerId.contains("\\")
                        && developerId.chars().noneMatch(Character::isISOControl),
                "请使用 HAUYNE_DEVELOPER_ID 指定非空且不含路径分隔符的开发者标识");
        String vhost = factory.getVirtualHost();
        Assert.isTrue(("/dev/" + developerId).equals(vhost),
                "自动创建仅适用于当前开发者的 /dev/<developer-id>，请检查 spring.rabbitmq.virtual-host");

        String api = managementApi(factory.getHost());
        String authorization = authorization(factory);
        String encodedVhost = pathSegment(vhost);
        ensureResource(api + "vhosts/" + encodedVhost, "{}", authorization);
        ensureResource(api + "permissions/" + encodedVhost + "/" + pathSegment(factory.getUsername()),
                PERMISSIONS, authorization);
        log.info("RabbitMQ 开发环境已就绪，VHost = {}", vhost);
    }

    /**
     * 解析管理 API 根路径，支持独立的 HTTPS 地址和反向代理前缀。
     *
     * @param host AMQP 连接工厂使用的主机名
     * @return 以 {@code /api/} 结尾的管理 API 地址
     */
    private String managementApi(String host) {
        URI url = properties.getManagementUrl();
        if (url == null) {
            String hostname = host.contains(":") && !host.startsWith("[") ? "[" + host + "]" : host;
            url = URI.create("http://" + hostname + ":15672");
        }
        Assert.isTrue(("http".equalsIgnoreCase(url.getScheme()) || "https".equalsIgnoreCase(url.getScheme()))
                        && url.getHost() != null && url.getUserInfo() == null
                        && url.getQuery() == null && url.getFragment() == null,
                "hauyne.rabbitmq.management-url 应为不含凭据、查询参数和片段的 HTTP(S) 根地址");
        return url.toASCIIString().replaceFirst("/+$", "") + "/api/";
    }

    /**
     * 构造管理 API 的认证头。独立管理凭据只用于 HTTP 请求，授权目标取自业务连接。
     *
     * @param factory 提供默认用户名和密码的客户端工厂
     * @return HTTP Basic 认证头的值
     */
    private String authorization(ConnectionFactory factory) {
        String user = properties.getAdminUsername();
        String password = properties.getAdminPassword();

        // 仅当管理用户名和密码均未配置时，才复用 AMQP 业务账号和密码。只配置一项时由下方断言报错。
        if (!StringUtils.hasText(user) && !StringUtils.hasLength(password)) {
            user = factory.getUsername();
            password = factory.getPassword();
        }
        Assert.isTrue(StringUtils.hasText(user) && StringUtils.hasLength(password),
                "RabbitMQ 管理用户名和密码必须同时配置");
        return "Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 将整个 VHost 名或用户名编码为一个路径段。例如 {@code /dev/zhangsan} 中的两个斜杠都需要编码。
     *
     * @param value 原始 VHost 名或用户名
     * @return 使用 UTF-8 百分号编码的路径段
     */
    private static String pathSegment(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /**
     * 只对确认不存在的资源发起幂等 PUT。并发创建出现冲突时，重新读取以确认资源已就绪。
     *
     * @param url           单个 VHost 或用户权限的管理地址
     * @param body          创建资源时提交的 JSON
     * @param authorization 管理 API 认证头
     */
    private void ensureResource(String url, String body, String authorization) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", authorization);
        HttpRequest read = request.GET().build();
        int status = send(read);
        if (status == 200) {
            return;
        }
        if (status == 404) {
            HttpRequest create = request.header("Content-Type", "application/json")
                    .PUT(HttpRequest.BodyPublishers.ofString(body)).build();
            status = send(create);
            if (status == 201 || status == 204 || (status == 409 && send(read) == 200)) {
                return;
            }
        }
        throw new IllegalStateException("RabbitMQ 初始化失败，HTTP " + status + "，请检查管理端点、管理权限及业务账号：" + url);
    }

    /**
     * 执行管理请求，仅使用 HTTP 状态码判断结果。
     *
     * @param request 包含认证头和超时限制的请求
     * @return 管理 API 响应状态码
     * @throws IllegalStateException 管理端点无法访问或当前线程被中断
     */
    private int send(HttpRequest request) {
        try {
            return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("RabbitMQ 虚拟主机初始化被中断", e);
        } catch (IOException e) {
            throw new IllegalStateException("无法访问 RabbitMQ 管理 API，请检查 rabbitmq_management 插件和管理地址："
                    + request.uri(), e);
        }
    }
}
