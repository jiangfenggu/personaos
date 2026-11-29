# PersonaOS

面向单主人本地使用的个人 Agent 系统，提供持久化任务、AI 路由、人工审批、记忆治理、
研究与内容工作流，以及 React 控制台。

这是经过公开前清理的源码快照。运行时凭据、私人聊天、联系人画像、浏览器会话、
机器配置、旧提交历史和本地产物不包含在仓库中。

## 技术与模块

- Java 17、Spring Boot 3、Maven、MyBatis-Plus、PostgreSQL、Redis、Flyway。
- React 18、TypeScript、Vite；前端位于 `frontend/`。
- PostgreSQL 保存任务真实状态，Redis 提供调度信号；支持断点恢复、审计和审批。
- 模型调用统一经过 `AiRouterService`，需自行配置供应商与凭据。
- Telegram、飞书及可选 Windows 微信网关；平台账号必须单独配置和验证。
- 可选本地媒体 MCP、历史快照只读 MCP、pgvector 和 S3/MinIO 存储。

## 本地启动

需要 Java 17、Maven、Node.js 22 和 Docker。默认服务端口为 7824，PostgreSQL 为 5433，
Redis 为 6379。开发环境示例仅绑定本机回环地址。

```text
git clone https://github.com/jiangfenggu/personaos.git
cd personaos
docker compose up -d
```

参考 [.env.example](.env.example) 配置环境变量。Spring Boot 不会自动加载 `.env`；
使用 IDE 环境变量或终端设置管理令牌、微信入站令牌以及所需模型凭据。
即使暂不接微信，`prod` 模式也要求配置独立入站令牌。

```text
mvn spring-boot:run
```

另开终端启动控制台：

```text
cd frontend
npm ci
npm run dev
```

打开终端显示的本地地址。模型、外部工具和消息发送按配置启用；外部写操作保留审批链。
完整步骤见 [使用手册](docs/user-guide.md) 和 [运行与测试](docs/local-runtime-setup.md)。

首次进入控制台时只需登录一次，切页与刷新会恢复 HttpOnly 会话。工具审批令牌可选，
权限单独验证；错误令牌会明确提示。本机可信开发环境可显式设置
`PERSONAOS_CONSOLE_LOCAL_ACCESS=true`，重启后免输入；默认关闭，prod 或非回环监听禁止开启。
业务写操作仍保留 CSRF 和人工审批。详见 [控制台登录更新](docs/console-session-update-2026-11-29.md)。

## 微信监听

[指定会话微信网关](services/wechat-gateway/README.md) 是独立的 Windows/Python 服务。
默认模拟驱动、只监控、关闭发送；真实模式依赖精确版本的微信及可用的交互桌面。
它是非官方界面自动化方案，不能保证不可检测或账号不受限制。
不要在公开仓库放入真实联系人配置、令牌、聊天记录或状态数据库。

## 验证

```text
mvn verify
python scripts/assert_test_results.py
python scripts/verify_docs.py
python -m unittest discover -s services/wechat-gateway -p "test_*.py"
```

本次公开副本已通过 484 项后端测试（含数据库集成）、44 项 Python 测试和前端生产构建。
初始发布未自动启用 Actions；完整工作流已保留为文档模板。
前端执行 `npm run build`。Python 服务测试需先安装对应 `requirements.txt`。
PostgreSQL/pgvector 集成测试需要 Docker；没有 Docker 的跳过不算数据库验收通过。

## 文档

- [文档导航](docs/README.md)
- [系统设计](docs/system-design.md)
- [项目进度与限制](docs/project-status.md)
- [代码与接口](docs/code-reference.md)
- [微信自动化原理](docs/wechat-ui-automation-principles.md)
- [公开版本说明](docs/publication-review-2026-11-29.md)
- [安全与凭据](SECURITY.md)
- [GitHub Actions 模板与启用说明](docs/ci/README.md)

历史设计文档保留写作时点，不代表当前已全部实现。公开可见不等于已授予开源许可；
本仓库目前未指定项目级 LICENSE，第三方依赖遵循各自许可证。
