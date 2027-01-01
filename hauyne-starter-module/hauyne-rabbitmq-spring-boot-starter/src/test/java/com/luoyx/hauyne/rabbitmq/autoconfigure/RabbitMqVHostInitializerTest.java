package com.luoyx.hauyne.rabbitmq.autoconfigure;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.StandardEnvironment;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 用本机 HTTP 服务模拟管理 API，验证 Starter 自动发现、连接初始化时机和重复启动行为。
 */
class RabbitMqVHostInitializerTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(TestApplication.class);
    private final Queue<Integer> responses = new ConcurrentLinkedQueue<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private String expectedCredentials = "app:app-password";

    /**
     * 启动仅监听本机随机端口的管理 API。
     *
     * @throws IOException 测试端口绑定失败
     */
    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/proxy/api/", this::respond);
        server.start();
    }

    /**
     * 释放当前用例的 HTTP 监听端口。
     */
    @AfterEach
    void stop() {
        server.stop(0);
    }

    /**
     * 记录实际请求路径和请求体，并按用例指定的顺序返回状态码。
     *
     * @param exchange 本次管理 API 请求
     * @throws IOException 读取请求体或发送响应失败
     */
    private void respond(HttpExchange exchange) throws IOException {
        try (exchange) {
            String auth = "Basic " + Base64.getEncoder().encodeToString(expectedCredentials.getBytes(StandardCharsets.UTF_8));
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8).strip();
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getRawPath()
                    + (body.isEmpty() ? "" : " " + body));
            Integer status = auth.equals(exchange.getRequestHeaders().getFirst("Authorization"))
                    ? responses.poll() : Integer.valueOf(401);
            exchange.sendResponseHeaders(status != null ? status : 500, -1);
        }
    }

    /**
     * 使用开发环境的占位符规则配置 Spring Boot，业务连接本身无需连接实际 RabbitMQ。
     *
     * @return 指向当前测试管理端点的应用上下文构建器
     */
    private ApplicationContextRunner dev() {
        return enabled().withPropertyValues("spring.cloud.config.profile=dev");
    }

    private ApplicationContextRunner enabled() {
        return runner.withPropertyValues(
                "hauyne.dev.developer-id=${HAUYNE_DEVELOPER_ID:${user.name}}",
                "hauyne.rabbitmq.auto-create-vhost=true",
                "hauyne.rabbitmq.management-url=http://127.0.0.1:" + server.getAddress().getPort() + "/proxy/",
                "spring.rabbitmq.virtual-host=/dev/${hauyne.dev.developer-id}",
                "spring.rabbitmq.username=app",
                "spring.rabbitmq.password=app-password");
    }

    @ParameterizedTest
    @CsvSource({
            ",,false",
            "dev,,true",
            ",dev,true",
            "dev,dev,true",
            "prod,,false",
            ",test,false",
            "prod,dev,false",
            "dev,prod,false",
            "'dev,prod',dev,false",
            "dev,'dev,test',false"
    })
    void restrictCreationToDevelopment(String active, String config, boolean allowed) {
        var application = enabled().withPropertyValues("HAUYNE_DEVELOPER_ID=lisi");
        if (active != null) {
            application = application.withPropertyValues("spring.profiles.active=" + active);
        }
        if (config != null) {
            application = application.withPropertyValues("spring.cloud.config.profile=" + config);
        }
        if (allowed) {
            responses.add(200);
            responses.add(200);
        }
        application.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.containsBean("rabbitMqVHostInitializer")).isEqualTo(allowed);
            assertThat(requests.isEmpty()).isEqualTo(!allowed);
        });
    }

    /**
     * 未显式启用时，普通连接工厂可使用任意业务 VHost。
     */
    @Test
    void disabledByDefault() {
        runner.withPropertyValues("spring.rabbitmq.virtual-host=/production").run(context -> {
            assertThat(context).hasNotFailed().doesNotHaveBean(RabbitMqVHostInitializer.class);
            assertThat(context.getBean(CachingConnectionFactory.class).getVirtualHost()).isEqualTo("/production");
        });
    }

    /**
     * 未设置开发者标识时，验证 VHost 默认使用启动服务的 JVM 用户名。
     */
    @Test
    void defaultsToSystemUserName() {
        responses.addAll(List.of(200, 200));
        dev().withInitializer(context -> {
            var sources = context.getEnvironment().getPropertySources();
            sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
            sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        }).withPropertyValues("user.name=zhangsan").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(CachingConnectionFactory.class).getVirtualHost()).isEqualTo("/dev/zhangsan");
        });
        assertThat(requests).startsWith("GET /proxy/api/vhosts/%2Fdev%2Fzhangsan");
    }

    /**
     * 开发者标识为空或含路径分隔符时，禁止调用管理 API。
     *
     * @param developerId 无法用作个人 VHost 名的开发者标识
     */
    @ParameterizedTest
    @ValueSource(strings = {"", "dev/zhangsan", "dev\\lisi"})
    void rejectsInvalidDeveloperId(String developerId) {
        dev().withPropertyValues("HAUYNE_DEVELOPER_ID=" + developerId).run(context ->
                assertThat(context.getStartupFailure()).hasStackTraceContaining("HAUYNE_DEVELOPER_ID"));
        assertThat(requests).isEmpty();
    }

    /**
     * 管理凭据只配置一项时，不得混用管理账号和业务账号的凭据。
     *
     * @param credential 单独设置的管理用户名或密码
     */
    @ParameterizedTest
    @ValueSource(strings = {"admin-username=admin", "admin-password=admin-password"})
    void rejectsIncompleteManagementCredentials(String credential) {
        dev().withPropertyValues("HAUYNE_DEVELOPER_ID=lisi", "hauyne.rabbitmq." + credential).run(context ->
                assertThat(context.getStartupFailure()).hasStackTraceContaining("管理用户名和密码必须同时配置"));
        assertThat(requests).isEmpty();
    }

    /**
     * 验证首次创建、独立管理账号、路径段编码，以及后续启动复用既有权限。
     */
    @Test
    void provisionsOnceAndKeepsBusinessCredentials() {
        expectedCredentials = "admin:admin-password";
        responses.addAll(List.of(404, 201, 404, 204, 200, 200));
        var application = dev().withPropertyValues(
                "HAUYNE_DEVELOPER_ID=张 三+1",
                "hauyne.rabbitmq.admin-username=admin",
                "hauyne.rabbitmq.admin-password=admin-password",
                "spring.rabbitmq.username=app/test");
        application.run(context -> {
            assertThat(context).hasNotFailed();
            var connection = context.getBean(CachingConnectionFactory.class);
            assertThat(connection.getVirtualHost()).isEqualTo("/dev/张 三+1");
            assertThat(connection.getUsername()).isEqualTo("app/test");
        });
        application.run(context -> assertThat(context).hasNotFailed());
        String vhost = "%2Fdev%2F%E5%BC%A0%20%E4%B8%89%2B1";
        String hostPath = "/proxy/api/vhosts/" + vhost;
        String permissions = "/proxy/api/permissions/" + vhost + "/app%2Ftest";
        assertThat(requests).containsExactly("GET " + hostPath, "PUT " + hostPath + " {}",
                "GET " + permissions, "PUT " + permissions + " {\"configure\":\".*\",\"write\":\".*\",\"read\":\".*\"}",
                "GET " + hostPath, "GET " + permissions);
    }

    /**
     * 首次授权失败后，重启只补齐缺失的权限，既有 VHost 保持原样。
     */
    @Test
    void retriesMissingPermissionAfterPartialFailure() {
        responses.addAll(List.of(404, 201, 404, 403, 200, 404, 204));
        var application = dev().withPropertyValues("HAUYNE_DEVELOPER_ID=lisi");
        application.run(context -> assertThat(context.getStartupFailure()).hasStackTraceContaining("HTTP 403"));
        application.run(context -> assertThat(context).hasNotFailed());
        assertThat(requests.stream().filter(path -> path.startsWith("PUT "))).hasSize(3);
        assertThat(requests.get(6)).startsWith("PUT /proxy/api/permissions/%2Fdev%2Flisi/app ");
    }

    /**
     * 多个服务同时创建同一个 VHost 时，收到冲突响应的服务需要再次确认资源可用。
     */
    @Test
    void rechecksConcurrentCreation() {
        responses.addAll(List.of(404, 409, 200, 200));
        dev().withPropertyValues("HAUYNE_DEVELOPER_ID=zhangsan").run(context -> assertThat(context).hasNotFailed());
        assertThat(requests.get(2)).isEqualTo("GET /proxy/api/vhosts/%2Fdev%2Fzhangsan");
    }

    /**
     * 自动创建关闭时，仍连接按开发者标识选择的现有 VHost。
     */
    @Test
    void canUsePreProvisionedVHost() {
        dev().withPropertyValues("HAUYNE_DEVELOPER_ID=lisi", "hauyne.rabbitmq.auto-create-vhost=false")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(CachingConnectionFactory.class).getVirtualHost()).isEqualTo("/dev/lisi");
                });
        assertThat(requests).isEmpty();
    }

    /**
     * 拒绝在根 VHost、其他环境或另一位开发者的 VHost 上写入权限。
     *
     * @param vhost 与配置的开发者不匹配的连接目标
     */
    @ParameterizedTest
    @ValueSource(strings = {"/", "/prod", "/dev/other"})
    void rejectsUnexpectedVHost(String vhost) {
        dev().withPropertyValues("HAUYNE_DEVELOPER_ID=lisi", "spring.rabbitmq.virtual-host=" + vhost)
                .run(context -> assertThat(context.getStartupFailure()).hasStackTraceContaining("spring.rabbitmq.virtual-host"));
        assertThat(requests).isEmpty();
    }

    /**
     * 权限错误和服务异常不能被当成资源缺失处理。
     *
     * @param status 管理端点返回的错误码
     */
    @ParameterizedTest
    @ValueSource(ints = {401, 403, 500})
    void failsClosedOnManagementError(int status) {
        responses.add(status);
        dev().withPropertyValues("HAUYNE_DEVELOPER_ID=lisi").run(context ->
                assertThat(context.getStartupFailure()).hasStackTraceContaining("HTTP " + status));
        assertThat(requests).containsExactly("GET /proxy/api/vhosts/%2Fdev%2Flisi");
    }

    /**
     * 通过 Spring Boot 的自动配置清单加载 Starter。
     */
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class TestApplication {
    }
}
