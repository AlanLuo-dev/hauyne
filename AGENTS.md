# 微服务命名约定

新建微服务时，Spring Boot 启动类直接使用微服务名称，不加 `Application` 后缀。例如，`hauyne-service-audit-log` 的启动类命名为 `AuditLog`。

# 成员变量注释约定

新建 Java 成员变量时，若使用块注释或 Javadoc，即使正文只有一行，也要将起始标记、正文和结束标记分行书写，正文每行以 `*` 开头。参照 `com.luoyx.hauyne.rabbitmq.autoconfigure.RabbitMqIsolationProperties#adminPassword`：

```java
/**
 * 管理 API 密码，需与管理用户名一并配置。
 */
private String adminPassword;
```

# YML 配置项注释约定

在 `.yml` 文件中，具体配置项的注释写在配置值所在行的行尾。同一组内的多个配置项即使缩进层级不同，也要用空格将行尾注释的 `#` 左对齐到同一列。分组说明可以单独成行。参照 `rabbitmq-dev.yml`：

```yaml
connection-timeout: 1s        # 设置MQ的连接超时时间
template:
  retry:
    enabled: true             # 开启超时重试机制
    initial-interval: 1000ms  # 失败后的初始等待时间
```

# 方法内单行注释约定

方法内独占一行的 `//` 注释上方应留一个空行，方便阅读。
