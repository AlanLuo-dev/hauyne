# Hauyne

Hauyne 是一个基于 Spring Boot、Spring Cloud 和 Angular 的前后端分离后台管理项目。后端采用 Maven 多模块结构，提供统一认证、系统管理、权限控制、审计日志、网关、文件服务等能力；前端使用 Angular 与 NG-ZORRO 构建管理界面。

## 项目预览

![Hauyne Admin 角色权限配置界面](docs/images/role-config-authority.png)

*角色权限配置：支持以树形结构展示菜单和操作权限，并可进行父子联动勾选。*

## Swagger 接口文档（网关聚合）

打开 [Swagger UI](http://127.0.0.1:8700/swagger-ui/index.html)，在右上角选择 `admin`、`audit-log` 或 `uaa` 查看对应服务的接口。建议使用 `127.0.0.1` 访问，使用 `localhost` 时 Servers 地址可能显示异常。

![Swagger UI 展开网关聚合的服务列表，包含 admin、audit-log 和 uaa](docs/images/Swagger.png)

## 主要技术

- **后端**：Java 17、Spring Boot 4、Spring Cloud、Spring Security、Spring Authorization Server
- **数据访问**：MyBatis-Plus、MySQL、Redis
- **微服务基础设施**：Eureka、Spring Cloud Config、Spring Cloud Gateway、OpenFeign
- **消息与审计**：RabbitMQ、JaVers
- **前端**：Angular、TypeScript、NG-ZORRO、NgRx
- **其他**：MinIO 文件服务、Springdoc OpenAPI

## 项目结构

```text
.
├── pom.xml                         # Maven 父工程
├── hauyne-api-module/              # 微服务间共享的 API、DTO 和常量
├── hauyne-starter-module/          # 通用 Starter 与基础能力
├── hauyne-service-module/
│   ├── hauyne-service-register/    # Eureka 注册中心
│   ├── hauyne-service-config/      # 配置中心
│   ├── hauyne-service-gateway/     # API 网关
│   ├── hauyne-service-uaa/         # 认证与授权服务
│   ├── hauyne-service-admin/       # 系统管理服务
│   ├── hauyne-service-audit-log/   # 审计日志服务
│   ├── hauyne-service-file/       # 文件服务
│   ├── hauyne-monitor-server/      # 服务监控
│   └── ...                         # Redis、消息、工作流等公共模块
├── hauyne-front-end/               # Angular 前端
└── SQL/
    ├── hauyne_admin_dev.sql        # 管理服务数据库初始化脚本
    ├── hauyne_uaa_dev.sql          # 认证服务数据库初始化脚本
    ├── hauyne_audit_log_dev.sql    # 审计日志服务数据库初始化脚本
    └── flowable.sql                # Flowable 工作流相关脚本
```

## 本地部署与运行

以下步骤用于本地开发环境。请按顺序完成环境准备、数据库初始化、前端依赖安装和服务启动。

### 1. 安装运行环境

请先安装并启动以下软件：

- **JDK 17 或更高版本**
- **MySQL 8.x**
- **Redis**
- **RabbitMQ**
- **Node.js 24 或更高版本**（安装后可通过 `node -v` 和 `npm -v` 检查）

请确保相关服务正常运行，并且本机端口未被其他程序占用。后端使用 Maven 构建，项目根目录提供了父工程 `pom.xml`。

### 2. 配置本地服务账号

本项目当前开发配置使用以下连接信息，请将本地中间件配置为对应值，或按实际环境修改项目的开发配置文件。

| 服务 | 地址/端口 | 用户名 | 密码 |
|---|---|---|---|
| MySQL | `localhost:3306` | `root` | `123456` |
| Redis | `localhost:6379` | — | `123456` |
| RabbitMQ | `localhost:5672` | `guest` | `guest` |

> **注意：** RabbitMQ 默认的 `guest` 账号通常仅允许从本机连接。以上账号密码仅用于本地开发环境，请勿用于生产环境或暴露到公网。

#### RabbitMQ 开发者隔离

自动创建 VHost 需要同时开启 `hauyne.rabbitmq.auto-create-vhost` 并明确使用开发环境。Spring 活动环境和 `spring.cloud.config.profile` 至少有一处指定 `dev`，另一处只能未设置或同为 `dev`。未指定环境、混用多个环境或两处配置冲突时，Starter 不会调用管理 API。

四个业务服务的 `bootstrap.yml` 默认指定 `spring.cloud.config.profile=dev`。部署到测试或生产环境时，请将其覆盖为对应环境，并预先配置 VHost 和账号权限。

UAA、Admin、AuditLog 和 Message 通过 [rabbitmq-dev.yml](hauyne-service-module/hauyne-service-config/src/main/resources/dev/rabbitmq-dev.yml) 连接各自的 `/dev/<开发者标识>`。同一开发者启动的所有服务使用同一个标识。默认取 JVM 的 `user.name`，多人使用相同系统用户名时，在各自电脑上设置唯一的 `HAUYNE_DEVELOPER_ID`，例如 `zhangsan`。修改环境变量后重启 IDEA 及相关服务。

首次使用时，在 RabbitMQ 服务器上启用管理插件（`rabbitmq-plugins enable rabbitmq_management`）。先启动 Eureka 和 Config，再启动业务服务。[RabbitMQ Starter](hauyne-starter-module/hauyne-rabbitmq-spring-boot-starter) 会在首次 AMQP 连接前创建缺失的 VHost，给已有的业务账号补齐该 VHost 的配置、写入、读取权限。已配置的权限规则会保留。管理 API 请求失败时服务会中止启动，修正配置后即可重试。

| 环境变量 | 用途及默认值 |
|---|---|
| `HAUYNE_MQ_HOST`、`HAUYNE_MQ_PORT` | AMQP 地址，默认 `localhost:5672`。共享服务器时将主机设为团队地址，例如 `192.168.1.100` |
| `HAUYNE_MQ_USERNAME`、`HAUYNE_MQ_PASSWORD` | 已有的业务账号和密码，本机默认使用 `guest` |
| `HAUYNE_MQ_MANAGEMENT_URL` | 管理服务根地址，默认使用 AMQP 主机的 HTTP 15672 端口。可设为 `https://mq.example.com`，省略 `/api` |
| `HAUYNE_MQ_ADMIN_USERNAME`、`HAUYNE_MQ_ADMIN_PASSWORD` | 管理 API 需要具备创建 VHost 和授权能力的账号。默认复用业务凭据，独立管理凭据须成对设置 |
| `HAUYNE_MQ_AUTO_CREATE_VHOST` | 开发配置默认 `true`。已预置个人 VHost 和权限时可设为 `false`，跳过管理 API 调用 |

共享服务器时，建议使用专用的开发环境 RabbitMQ，设置 HTTPS 管理地址，通过本机环境变量提供凭据。共用业务账号时，个人 VHost 能防止同名队列互抢消息。若还需要限制开发者访问他人的 VHost，请分别配置业务账号，由管理员预先授权并关闭自动创建，避免向开发者分发管理凭据。

接入其他微服务时，引入 `com.luoyx.hauyne:hauyne-rabbitmq-spring-boot-starter` 并在配置中心的开发配置列表中加入 `rabbitmq`。Starter 默认关闭自动创建，只有显式启用 `hauyne.rabbitmq.auto-create-vhost` 时才会为匹配当前开发者的 `/dev/<开发者标识>` 执行初始化。原 VHost 的消息保留在原队列中。

### 3. 创建数据库并导入 SQL

在 MySQL 中创建以下三个数据库：

- `hauyne_admin_dev`
- `hauyne_uaa_dev`
- `hauyne_audit_log_dev`

然后在项目根目录的 `SQL` 文件夹中，分别执行对应的初始化脚本：

| 数据库 | 对应 SQL 文件 |
|---|---|
| `hauyne_admin_dev` | `SQL/hauyne_admin_dev.sql` |
| `hauyne_uaa_dev` | `SQL/hauyne_uaa_dev.sql` |
| `hauyne_audit_log_dev` | `SQL/hauyne_audit_log_dev.sql` |

也可以使用 MySQL 命令行导入（根据本机 MySQL 安装情况执行）：

```bash
mysql -u root -p123456 -e "CREATE DATABASE IF NOT EXISTS hauyne_admin_dev DEFAULT CHARACTER SET utf8mb4;"
mysql -u root -p123456 -e "CREATE DATABASE IF NOT EXISTS hauyne_uaa_dev DEFAULT CHARACTER SET utf8mb4;"
mysql -u root -p123456 -e "CREATE DATABASE IF NOT EXISTS hauyne_audit_log_dev DEFAULT CHARACTER SET utf8mb4;"

mysql -u root -p123456 hauyne_admin_dev < SQL/hauyne_admin_dev.sql
mysql -u root -p123456 hauyne_uaa_dev < SQL/hauyne_uaa_dev.sql
mysql -u root -p123456 hauyne_audit_log_dev < SQL/hauyne_audit_log_dev.sql
```

如果使用数据库客户端，请确保每份 SQL 文件都导入到名称对应的数据库中。

### 4. 安装前端依赖

进入前端目录并安装 npm 依赖：

```bash
cd hauyne-front-end
npm install
```

等待依赖安装完成后，保持当前终端目录为 `hauyne-front-end`。

### 5. 启动后端微服务

在 IntelliJ IDEA 中将项目作为 Maven 工程导入，使用 JDK 17。在运行配置列表中选择对应的[共享配置](.run/)启动或调试服务，例如 `Admin`。这些配置统一读取项目根目录的 [dev.vmoptions](dev.vmoptions)，修改后重启对应服务即可生效。

建议按以下顺序启动：

1. **Eureka**：`hauyne-service-register`
2. **Config**：`hauyne-service-config`
3. **Gateway**：`hauyne-service-gateway`
4. **UAA**：`hauyne-service-uaa`
5. **Admin**：`hauyne-service-admin`
6. **AuditLog**：`hauyne-service-audit-log`

按需启动 `Message`、`Monitor` 和 `ToolBox`。`File` 当前运行文件模块的 Java 示例入口，仅输出 `Hello World!`。

请等待每个服务启动完成后，再启动下一个服务。启动过程中如果出现连接异常，请先检查 MySQL、Redis、RabbitMQ 是否已启动，以及配置中心中的连接信息是否与本地环境一致。

常用地址：

| 服务 | 地址 |
|---|---|
| Eureka 注册中心 | `http://localhost:8761` |
| Config 配置中心 | `http://localhost:8769` |
| API Gateway | `http://localhost:8700` |

### 6. 启动前端

在 `hauyne-front-end` 目录执行：

```bash
npm run hmr
```

该命令会以 HMR（热模块替换）模式启动 Angular 开发服务器，并启用 HTTPS。

### 7. 访问系统并登录

启动完成后，**请使用 HTTPS 访问**：

[https://localhost:4200](https://localhost:4200)

默认登录账号：

- **用户名：** `admin`
- **密码：** `123456`

本地开发 HTTPS 证书可能由开发服务器生成或使用自签名证书。若浏览器显示证书安全提示，请确认访问地址为本机开发环境后再继续。

## 常见问题

- **前端无法访问后端接口**：确认 Gateway 已成功启动，并检查前端代理配置 `hauyne-front-end/proxy.conf.js`。
- **微服务启动时读取配置失败**：确认 Eureka 和 Config 已先启动，并检查 `hauyne-service-config/src/main/resources/dev/` 下的开发配置。
- **数据库连接失败**：确认数据库名称、MySQL 用户密码以及 SQL 导入目标是否正确。
- **Redis / RabbitMQ 连接失败**：检查服务运行状态、端口和密码是否与开发配置一致；RabbitMQ 的 `guest` 用户一般仅允许本机连接。
- **浏览器无法打开前端页面**：确认运行的是 `npm run hmr`，并访问 `https://localhost:4200`，不要改用 HTTP。

## 安全提示

文档中的账号密码是本地开发配置，仅供开发环境使用。部署到测试或生产环境前，请替换默认凭据，并妥善管理数据库、Redis、RabbitMQ 及系统管理员账号的密码。
