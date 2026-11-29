# PersonaOS Console

React 18 / TypeScript / Vite 控制台。首页介绍产品，`/#overview` 进入工作台，
`/#plans` 提交目标，`/#operations` 查看数据库、调度和服务状态。

```text
npm ci
npm run dev
```

默认地址 `http://127.0.0.1:5173`，开发服务将 `/api` 代理到 `http://127.0.0.1:7824`。
运行 `npm run build` 生成生产静态文件；生产服务器需要配置同源 `/api` 反向代理。

## 登录与本机模式

首次进入控制台，在登录页填写后端的管理令牌。MCP 审批令牌可选，权限单独验证。
认证成功后使用 HttpOnly、SameSite=Strict 会话 Cookie，切页和刷新无需再次输入。
令牌不放入 localStorage、sessionStorage 或 URL；退出、令牌轮换、后端重启或 30 分钟无请求后重新登录。

本机开发可设置后端 `PERSONAOS_CONSOLE_LOCAL_ACCESS=true` 并重启，自动进入免令牌模式。
后端仅允许 dev 与显式回环绑定，拒绝跨站/代理请求；业务写操作仍使用 CSRF 和现有审批。
该模式信任本机进程，不应在公网服务或不可信电脑上使用。

## 交互与验证

未登录不会发起受保护数据请求。登录失败、服务连接失败和功能未启用分别显示对应提示。
空工作台提供目标创建与环境检查入口；手机导航可折叠，数据表仅在其容器内横向滚动。

浏览器回归脚本位于 `scripts/`，使用合成 API 或隔离测试后端。
真实数据库、模型、MCP、微信等通道配置请参考 [使用手册](../docs/user-guide.md)。
