# 微服务命名约定

新建微服务时，Spring Boot 启动类直接使用微服务名称，不加 `Application` 后缀。例如，`hauyne-service-audit-log` 的启动类命名为 `AuditLog`。

# Javadoc 参数注释对齐约定

同一段 Javadoc 中，所有 `@param` 的参数说明从同一列开始，左对齐。最长参数名后留一个空格，较短的参数名后用空格补齐。`@return` 和 `@throws` 保持各自的常规间距。

```java
/**
 * @param condition 是否启用该条件
 * @param sql       调用方提供的原生 SQL 片段
 * @param values    片段中的占位符参数
 * @return 条件未启用时返回当前构造器
 * @throws IllegalArgumentException 条件启用时拒绝原生 SQL
 */
```
