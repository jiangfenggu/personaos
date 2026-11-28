> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# PersonaOS 本地运行环境

## 目标

本文档说明如何在本地启动 PersonaOS 依赖服务，并通过环境变量配置数据库、
Redis、AI key、微信网关和多通道主人身份。

## 1. 准备环境变量

复制示例文件：

```bash
cp .env.example .env
```

Windows PowerShell 可以使用：

```powershell
Copy-Item .env.example .env
```

`.env.example` 不包含真实密钥。真实开发时至少需要填写：

```text
PERSONAOS_OWNER_WECHAT_ID=
PERSONAOS_WECHAT_GATEWAY_URL=
PERSONAOS_AI_DEEPSEEK_API_KEY=
PERSONAOS_ADMIN_TOKEN=
PERSONAOS_WECHAT_INBOUND_TOKEN=
```

如果暂时只跑测试，可以保持 AI key 为空。

`mvn spring-boot:run` 不会自动加载 `.env`，请将配置放入启动进程或 IDE 的环境变量。
微信网关回调必须带 `X-PersonaOS-Gateway-Token`，值与 `PERSONAOS_WECHAT_INBOUND_TOKEN` 一致。
管理接口缺少令牌返回 503，不再匿名放行。完整状态恢复与配置说明见
[安全、审批与运行时修复](security-approval-runtime-repair-2026-10-14.md)。

控制台顶部可填写管理令牌和 MCP 审批令牌，仅保存在当前页面内存中，刷新后重新填写。
V19 升级后的执行恢复、核对操作及新增配置见 [MCP 与控制台补全说明](mcp-console-readiness-2026-10-15.md)。

## 2. 启动 PostgreSQL 和 Redis

启动依赖：

```bash
docker compose up -d
```

默认端口：

| 服务 | 地址 |
|---|---|
| PostgreSQL | `localhost:5433/persona_os` |
| Redis | `localhost:6379` |

数据库结构由应用启动时的 Flyway 迁移管理。不要执行遗留的：

```text
src/main/sql/personaos.sql
```

## 3. 配置说明

开发环境默认配置来自：

```text
src/main/resources/application-dev.yml
src/main/resources/config/persona.yml
src/main/resources/config/ai.yml
src/main/resources/config/security.yml
```

关键环境变量：

| 变量 | 作用 |
|---|---|
| `SPRING_DATASOURCE_URL` | PostgreSQL JDBC 地址 |
| `SPRING_DATASOURCE_USERNAME` | PostgreSQL 用户名 |
| `SPRING_DATASOURCE_PASSWORD` | PostgreSQL 密码 |
| `SPRING_DATA_REDIS_HOST` | Redis host |
| `SPRING_DATA_REDIS_PORT` | Redis port |
| `PERSONAOS_AI_ACTIVE` | 默认 AI 路由 |
| `PERSONAOS_AI_DEEPSEEK_API_KEY` | DeepSeek API key |
| `PERSONAOS_AI_CLAUDE_API_KEY` | Claude API key |
| `PERSONAOS_WECHAT_GATEWAY_URL` | 外部微信 gateway 地址 |
| `PERSONAOS_WECHAT_INBOUND_TOKEN` | 微信网关入站认证令牌 |
| `PERSONAOS_ADMIN_TOKEN` | 管理接口认证令牌 |
| `PERSONAOS_SERVER_ADDRESS` | 默认 127.0.0.1；远程访问需显式修改 |
| `PERSONAOS_WECHAT_GATEWAY_IDEMPOTENT` | 默认 false；仅网关支持 requestId 去重时开启重试 |
| `PERSONAOS_OWNER_DEFAULT_CHANNEL` | 主人默认通知通道 |
| `PERSONAOS_OWNER_WECHAT_ID` | 主人微信 ID |
| `PERSONAOS_OWNER_TELEGRAM_ID` | 主人 Telegram ID |
| `PERSONAOS_OWNER_FEISHU_ID` | 主人飞书 ID |

## 4. 多通道主人身份

配置结构：

```yaml
personaos:
  owner:
    default-channel: WECHAT
    identities:
      WECHAT: ${PERSONAOS_OWNER_WECHAT_ID:${PERSONAOS_WECHAT_OWNER_ID:}}
      TELEGRAM: ${PERSONAOS_OWNER_TELEGRAM_ID:}
      FEISHU: ${PERSONAOS_OWNER_FEISHU_ID:}
```

兼容规则：

- 新配置优先：`personaos.owner.identities.WECHAT`
- 旧配置兜底：`personaos.wechat.owner-id`
- owner 不需要进入 whitelist
- owner 仍然会经过 prompt injection 和危险内容检查

## 5. 运行测试

```bash
mvn test
```

根据环境和改动范围，记录实际通过项以及未运行或被环境跳过的检查：

```text
BUILD SUCCESS（示例）
```

## 6. 启动应用

```bash
mvn spring-boot:run
```

默认端口：

默认仅监听回环地址。使用 `SPRING_PROFILES_ACTIVE=prod` 时缺少管理员或微信网关令牌将启动失败。

```text
http://localhost:7824
```

健康检查：

```text
GET /api/wechat/health
```

## 7. 后续扩展

Telegram 和飞书接入时，不需要修改运行时主链路。新增平台应实现：

```text
<Platform>Channel implements MessageChannel
<Platform>Controller 或 webhook converter
```

然后把入站消息转换成：

```java
IncomingMessage.builder()
        .channel("TELEGRAM")
        .fromId(...)
        .content(...)
        .build();
```

## 8. Memory Governance Runtime Notes

Long-term memory schema changes are versioned through Flyway migrations under
`src/main/resources/db/migration`.

Current memory governance additions:

- `V3__add_long_term_memory_tables.sql`: memory items, evidence, and profiles.
- `V4__add_memory_audit_and_identity_tables.sql`: recall audit logs and
  cross-platform external identity mapping.

Useful read/control endpoints after the app starts:

```text
GET   /api/memory/items
GET   /api/memory/items/{memoryId}/evidence
PATCH /api/memory/items/{memoryId}/status
GET   /api/memory/profiles
GET   /api/memory/recall-logs
GET   /api/memory/identities
POST  /api/memory/identities
PATCH /api/memory/identities/{identityId}/status
```

The memory layer intentionally does not use persona style. Sensitive facts are
filtered before write, and recalled memory is logged for audit.

Runtime task board endpoints:

```text
GET /api/tasks
GET /api/tasks?status=SUSPENDED&taskType=SOCIAL_REPLY
GET /api/tasks/{taskId}
GET /api/tasks/{taskId}/runs
GET /api/tasks/{taskId}/events
```
