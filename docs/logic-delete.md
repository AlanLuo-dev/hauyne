# 归档删除和回收站

`hauyne-mybatis-plus-spring-boot-starter` 将删除前的实体快照保存在独立归档表。业务通过 `BaseService` 显式调用。MyBatis-Plus 的 `removeByIds`、`deleteById` 等原生方法保持原有行为。admin 现有字典类型、登录历史使用归档删除。字典项原有删除接口仍按原业务规则执行。

## 升级已有 admin 库

1. 备份并暂停相关写入。确认目标为 MySQL 8 的 admin 库，三张原表和三张归档表均使用 InnoDB。
2. 在同一会话选中目标库，执行 [SQL/upgrade_admin_logic_delete.sql](../SQL/upgrade_admin_logic_delete.sql)。遇错停止并检查，MySQL 的 DDL 会隐式提交。脚本可在修正问题后重复执行。**不要在已有库上重新导入全量初始化脚本。**
3. 对照备份核查三张归档表的行数和历史登录时间。旧表未保存的 `is_builtin` 用业务默认值 `0` 补齐，图标、User-Agent、缺失的删除审计信息保留 `NULL`。旧登录记录的 `created_time` 用作 `login_time`。旧数据无法还原的属性应在业务恢复前核实。
4. 部署新 Starter 及依赖服务。滚动更新时，等所有依赖旧版多语句的实例退出后再移除其数据源中的 `allowMultiQueries=true`，重建连接池。仓库内三个服务的开发配置已移除该参数。
5. admin 开发配置会在启动时检查下列三组表。启动校验只读 JDBC 元数据，缺表、主键不匹配、缺字段、列不兼容或审计列异常都会阻止启动。

新开发库直接使用 [SQL/hauyne_admin_dev.sql](../SQL/hauyne_admin_dev.sql)。新增归档业务表时，与业务表一起维护对应的建表和迁移脚本。归档表保留原主键，去掉业务唯一索引，补充删除审计列。配置中的表名填写原业务表名。

```yaml
hauyne:
  logic-delete:
    deleted-table-name-prefix: "_deleted_"
    deleted-by-column-name: "deleted_by"
    deleted-time-column-name: "deleted_time"
    validate-tables:
      - hyn_sys_dict_type
      - hyn_sys_dict_item
      - hyn_sys_login_history
```

其他服务默认不校验表。校验列表仅控制启动检查。业务实体必须有单一主键，完整映射需要归档的列，且不能同时使用 MyBatis-Plus 的 `@TableLogic`。不支持复合主键、依赖数据库计算生成的写入列或跨数据源搬迁。

## Service API

| 方法 | 行为 |
| --- | --- |
| `logicDeleteById(id)` | 将一行归档后从业务表删除 |
| `logicDeleteByIds(ids)`、`logicDeleteByBatchIds(ids)` | 批量归档，返回实际物理删除条数 |
| `logicDelete(wrapper)` | 用 `LambdaLogicDeleteWrapper<T>` 筛选，锁定一次后按固定主键处理 |
| `getDeletedById(id)` | 返回 `DeletedRecord<T>`，未命中时返回 `null` |
| `listDeleted()`、`listDeleted(wrapper)` | 查询原实体快照、主键、删除人和删除时间 |
| `pageDeleted(page)`、`pageDeleted(page, wrapper)` | 返回 `PageResult<DeletedRecord<T>>`，页码从 1 开始，每页 1 到 500 条 |
| `restoreById(id)`、`restoreByIds(ids)` | 使用原主键恢复业务数据，成功后移出回收站 |
| `purgeById(id)`、`purgeByIds(ids)` | 永久删除归档记录，不触碰业务表 |

```java
// 示例仅展示通用 API。需要额外校验的业务应从其专用 Service 方法进入。
int removed = loginHistoryService.logicDeleteByIds(List.of(101L, 102L));
DeletedRecord<LoginHistory> record = loginHistoryService.getDeletedById(101L);

PageQuery page = new PageQuery();
page.setPageIndex(1);
page.setPageSize(20);
var history = loginHistoryService.pageDeleted(page,
        Wrappers.<LoginHistory>lambdaQuery()
                .eq(LoginHistory::getUserId, userId)
                .orderByDesc(LoginHistory::getLoginTime));

int restored = loginHistoryService.restoreById(101L);
```

回收站查询使用 `LambdaQueryWrapper<T>` 的筛选和排序，默认按主键倒序。分页只读取 `PageQuery` 的页码和大小。返回值中的 `entity` 按实体的查询映射填充，`deletedBy` 与 `deletedTime` 独立存放。业务层应检查访问权限、关联关系和恢复时的业务约束，特别是恢复字典项之前要确保父字典仍然存在。Starter 不提供对外的恢复或永久删除 HTTP 接口。

```java
var filter = new LambdaLogicDeleteWrapper<LoginHistory>()
        .eq(LoginHistory::getUserId, userId)
        .lt(LoginHistory::getLoginTime, cutoff);
int removed = loginHistoryService.logicDelete(filter);
```

- 空 Wrapper、全部条件被跳过、空嵌套条件、原生 SQL 谓词、分组、排序和尾部 SQL 都会被拒绝。旧 Wrapper 的 `select` 已移除。合法条件仍可能命中很多记录，批量清理时请按索引范围分段。
- 单主键不能为空。通用批量方法对空集合或 `null` 集合返回 0，拒绝包含 `null` 元素的集合，去重并跳过未命中的主键。字典类型的业务方法 `deleteByIds` 更严格，要求整批存在、非内置且无字典项引用。
- 删除人取自 `UserContextHolder`，没有用户上下文时为 `0`。同一次删除复用同一组审计值。

## 一致性和事务边界

`GenericMapper` 的公开写方法使用 Spring 的 `@Transactional` 默认传播方式。保留原 Mapper 调用签名，Service 和直接调用 Mapper 都会进入同一个执行器。执行器复用当前 Mapper 对应的 Spring `SqlSessionTemplate`，校验事务确实绑定同一数据源。普通 JDBC 批处理仍可使用，归档操作自身需要即时行数，因此不支持 MyBatis 的 `ExecutorType.BATCH`。

1. 用 `SELECT ... FOR UPDATE` 按主键顺序锁定记录。按 ID 操作时每 500 个 ID 一组。Lambda 筛选会先锁定并读取全部匹配主键，再对写入分组。
2. 分别执行 `INSERT INTO ... SELECT ...` 和 `DELETE`，两步只使用锁定的 ID。每一步校验影响行数，任一步不一致或数据库报错时整笔事务回滚，包括之前完成的分组。
3. 恢复采用反向搬迁。主键或业务唯一键冲突会抛出数据库异常并保留原归档，不覆盖业务数据。成功恢复后再次删除可复用同一个归档主键。回收站只保存当前已删除记录，不提供多版本历史。

## 验证

在仓库根目录执行 Starter 测试。默认使用内存 H2。

```shell
mvn -pl :hauyne-mybatis-plus-spring-boot-starter -am test
```

可选的真实 MySQL 测试只连接本机的独立 `hauyne_test` 库。先在空测试库导入初始化脚本，或导入旧版后执行升级脚本。设置环境变量 `HAUYNE_TEST_MYSQL_PORT`、`HAUYNE_TEST_MYSQL_USER`、`HAUYNE_TEST_MYSQL_PASSWORD` 后运行下方命令。测试会创建并清理两张测试表，admin 的业务样例写入使用回滚事务。连接关闭多语句，开启服务端预编译，并关闭不支持语句的客户端模拟回退。

```shell
mvn -pl :hauyne-service-admin -am "-DskipTests=false" "-Dsurefire.failIfNoSpecifiedTests=false" "-Dtest=ArchiveSchemaValidatorTest,LogicDeleteIntegrationTest,DictTypeSqlTest,DictTypeDeletionTest,AdminArchiveMySqlTest" test
```
