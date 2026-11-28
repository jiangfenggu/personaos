# GitHub Actions 模板

[verify.yml](verify.yml) 保留完整验证流程：后端与数据库测试、前端构建、Python 服务、
隔离端到端验证和容器存储验证。

当前发布令牌不具备 workflow 权限，初始公开仓库没有自动启用 GitHub Actions。
本地公开副本已经完成的测试结果见 [公开版本说明](../publication-review-2026-11-29.md)。

启用方法：在 GitHub 网页创建 `.github/workflows/verify.yml`，复制此模板内容并提交；
或在拥有工作流写权限的开发环境中复制后提交。模板使用合成数据和临时凭据，不需要真实微信账号或云模型密钥。

GitHub 托管 runner 需要 Docker；完成后检查工作流状态及数据库测试跳过数量。
