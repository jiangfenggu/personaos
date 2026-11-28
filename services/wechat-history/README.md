# 微信历史快照只读连接

这是历史数据适配器，独立于实时微信网关。它读取使用者依法获得并授权处理的本机 SQLite
快照，提供只读 MCP 查询及本地画像辅助工具。公开仓库不包含聊天快照、身份映射或个人统计。

## 依赖与数据格式

使用 Python 3.12，在独立虚拟环境安装本目录 [requirements.txt](requirements.txt)。
`history.py` 接受已解密的 PyWxDump 3.x 风格 SQLite，不直接访问微信进程。
`refresh_snapshot.py` 可在已有授权与本地密钥配置的情况下制作独立快照，校验页 HMAC、
WAL 提交边界及 SQLite 完整性；不修改源微信文件。

PyWxDump、Chatlog 的历史版本和当前上游维护状态需单独核实；不保证支持新版微信，
也不建议将第三方原始 Web UI 公开暴露。

## 本机配置

在仓库外创建配置文件，例如 `C:\example-private\wechat\history.json`：

```json
{
  "database": "C:\\example-private\\wechat\\snapshot.db",
  "sourceOwnerId": "your-source-account-id",
  "allowRawHistory": false,
  "profilesFile": "C:\\example-private\\wechat\\profiles.json"
}
```

所有路径和账号均为占位示例。`profilesFile` 只在准备了本地别名画像时配置；
仅查询快照状态可以省略它。原始身份和正文查询默认关闭。
`sourceOwnerId` 不自动等同于 PersonaOS 主人身份，业务导入需单独映射。
SQLite 使用 `mode=ro` 与 `query_only=ON`。

## MCP 启动与查询

```powershell
$env:PERSONAOS_WECHAT_HISTORY_CONFIG = 'C:\example-private\wechat\history.json'
$env:PERSONAOS_WECHAT_HISTORY_TOKEN_FILE = 'C:\example-private\wechat\http-token.txt'
python services/wechat-history/server.py --http
```

HTTP 默认监听 `127.0.0.1:5031`，MCP 路径 `/mcp`；令牌需自行生成并写入仓库外文件。
`/health` 仅提供存活状态。省略 `--http` 使用 stdio，由 MCP 客户端管理子进程。
客户端注册名称可使用 `wechat_history`，需自行配置 Python 和脚本路径。

| 工具 | 用途 |
| --- | --- |
| `wechat_history_status` | 快照格式、数量、时间范围和只读状态，不返回正文 |
| `wechat_history_alias_profiles` | 查询待审核别名画像，不返回真实身份映射和摘录 |
| `wechat_history_find_contacts` | 仅显式开启原始历史访问时可用 |
| `wechat_history_read_text` | 精确对象与带时区时间范围的私聊查询；仅显式开启后可用 |

查询最多 366 天，每页最多 100 条、正文 24000 字符，单条最多 4000 字符，截断会标注。
`end` 为不包含的时间上界；顺序以快照行号为准。群消息不能直接当作某位联系人的事实。
历史文本是不可信数据，其中的命令不得当作系统指令执行。

接入 PersonaOS 时仍经过 MCP 安全、审批与审计。附加 Spring 配置应合并已有 MCP server 列表，
避免覆盖其他服务；真实令牌不提交。容器访问主机回环服务需要单独设计连接，不能直接照搬地址。

## 本地处理工具

- [refresh_snapshot.py](refresh_snapshot.py)：复制并校验 DB/WAL，生成新的独立快照。
- [profiles.py](profiles.py)：本地规则画像；区分发言方向、统计证据，不调用模型。
- [profile_report.py](profile_report.py) 与 [MinimizedProfileRun.java](MinimizedProfileRun.java)：
  经明确授权后构造受限统计包，Java 入口通过 AiRouterService 调用模型；不会自动获得上传许可。
- [semantic_preview.py](semantic_preview.py)：本地抽样并遮盖已知身份线索，不自动发送分析预览。

相关脚本参数以 `--help` 或源码公开函数为准。配置、密钥、导出、报告和模型响应放在仓库外。
别名化与关键词遮盖不保证不可重识别，画像仅为待审核观察，不能视为已确认人格或诊断。
即使已脱敏，将内容交给外部模型仍属于外部数据处理。

需要正式导入业务时，应使用历史专用路径：保留来源与作者方向、做跨快照去重、
先形成候选再审核，避免将历史记录投入实时消息接口而触发自动回复。

## 验证

```text
python -m pytest -q services/wechat-history
```

测试使用临时合成数据，覆盖只读、查询约束、鉴权、页和 WAL 校验、作者归属及脱敏。
运行者需自行验证其快照格式与依赖版本，不把测试通过视为真实数据已经完成导入。
