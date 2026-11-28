# 指定会话微信网关

Windows 个人微信的首版实时网关。复用 wxauto 3.9 的消息解析，监听指定独立聊天窗口，
通过 PersonaOS 现有草稿审批链发送文本。默认 `mock`、只监控、关闭发送。
已在真实微信 **3.9.12.55** 完成文件传输助手的 HTTP 发送、本机回显监听及重复请求去重验证。
尚未验证其他好友入站、群消息、远程送达或完整 AI 草稿审批链。
接口分层、监听和发送步骤、去重机制及检测风险的说明见
[微信桌面自动化原理](../../docs/wechat-ui-automation-principles.md)。

## 能力与边界

- 每个会话设置 `monitor`（仅本地记录）或 `draft`（转后端生成 AI 待审草稿）。
- 群消息当前只监控；记录作者显示名，不把它宣称为稳定 wxid。群发送只能来自已审批调用。
- 只读取启动后新出现的消息；启动时可见历史成为基线，不重放旧消息。
- 已采集事件先写 SQLite 再投递；后端离线后重试时复用事件 ID。
- UI 控件 ID 不是永久微信消息 ID。重启期间漏收、窗口滚动截断和 UI 重建无法保证补齐；
  基线失去交集时停止该会话并显示 `BASELINE_LOST_RESTART_REQUIRED`，不会把历史当新消息重发。
- 发送请求绑定 `requestId`、目标和正文，持久化后串行操作界面。
  同键同载荷返回原结果，同键不同载荷拒绝；发送中崩溃或回执不明确保留 UNKNOWN。
- 微信必须保持登录、桌面解锁、指定窗口未最小化；运行中不要手工操作被监听的窗口。
- 不支持图片/语音内容解析、主动添加好友、按模糊名字搜索、全量数据库增量或云端无人值守。

## 准备配置

核心、HTTP 和模拟驱动只需要 Python 3.10+ 标准库。真实驱动另安装 Windows 依赖。
将配置、令牌和状态目录放在仓库外的本机私有目录；事件库包含聊天正文，不提交、不公开。
例如在自己的目录中复制 [config.example.json](config.example.json)，并创建独立令牌：

```powershell
$gatewayDir = 'C:\example-private\wechat-gateway'
New-Item -ItemType Directory -Force -Path $gatewayDir | Out-Null
Copy-Item 'C:\projects\personaos\services\wechat-gateway\config.example.json' (Join-Path $gatewayDir 'config.json')
# 首次初始化使用；已有文件不要覆盖，否则已有进程会失去认证。
$tokenPath = Join-Path $gatewayDir 'gateway-token.txt'
if (!(Test-Path $tokenPath)) {
  [IO.File]::WriteAllText($tokenPath, ([guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N')))
}
python 'C:\projects\personaos\services\wechat-gateway\main.py' check --config (Join-Path $gatewayDir 'config.json')
```

文件目录权限由使用者或部署工具限制为当前用户；服务不把令牌打印出来。
`inboundTokenFile` 仅在存在 `draft` 会话时必需，其内容应与后端入站令牌一致。
`monitor` 不调用后端或 AI，不需要开后端。历史查询服务仍保持独立。

| 字段 | 意义 |
| --- | --- |
| `account` | 本地稳定账号别名，不是微信账号或昵称 |
| `driver` | `mock` 或 `wxauto`；模拟日志不能复用作真实驱动日志 |
| `expectedVersion` | 精确允许的客户端版本；默认 3.9.12.55，版本变化时拒绝运行 |
| `expectedAccountName` | 真实驱动必填，本人微信昵称，用于单账号窗口二次校验；不是强认证身份 |
| `stateDir` | 相对配置文件的日志目录，保存事件、发送结果和进程锁 |
| `tokenFile` | 网关专用令牌文件，至少 32 个非空白字符 |
| `backendUrl` | 本机后端，当前仅允许 `http://127.0.0.1:端口` |
| `sendingEnabled` | 总发送开关，默认 false |
| `contacts[].id` | 自定义、不可随意复用的会话别名 |
| `contacts[].title` | 手动打开的独立聊天窗口的精确标题；应先核实唯一备注名 |
| `contacts[].kind` | `private` 或 `group`，配置者明确指定，不凭标题猜测 |
| `contacts[].mode` | `monitor` 或 `draft`；群仅支持 monitor |
| `contacts[].allowSend` | 该会话允许审批后发送，默认 false |

同一日志目录会绑定 account、driver 以及已出现的 `id → title/kind`，
禁止把旧会话 ID 改绑到另一个人。改名需新 ID 或另建日志目录并核对未完成发送。
将 draft 改为 monitor 或移除会话后，未投递事件变为 HELD，不会继续发给模型，
也不会在重新开启时自动释放这些旧事件。

## 运行和查看消息

```powershell
python 'C:\projects\personaos\services\wechat-gateway\main.py' serve --config 'C:\example-private\wechat-gateway\config.json'
```

另一个终端查看状态与消息：

```powershell
python 'C:\projects\personaos\services\wechat-gateway\main.py' status --config 'C:\example-private\wechat-gateway\config.json'
python 'C:\projects\personaos\services\wechat-gateway\main.py' events --config 'C:\example-private\wechat-gateway\config.json' --after 0
```

`events` 输出含正文，只在本机使用；用返回的 `nextAfter` 查询下一批。
`serve` 持续轮询采集，Ctrl+C 停止。第二个进程无法同时打开同一日志目录。
可以使用同目录 [PowerShell 包装脚本](personaos-wechat-gateway.ps1)，
在当前终端 dot-source [complete.ps1](complete.ps1) 启用命令补全。

状态中的 `connected` 表示驱动已初始化，**不代表每个会话可用**。
应同时检查 contacts 的 `state`、`lastPollAt`、`deliveryState` 和积压数量。
本版不自动删除事件或发送日志，也没有修改 PersonaOS 控制台页面。

## 配置真实微信

1. 在独立虚拟环境安装 [requirements-windows.txt](requirements-windows.txt)，
   wxauto 固定到已核查的源码提交，不能混用 wxauto4/wxautox。
2. 改 `driver` 为 `wxauto`，填 `expectedAccountName`；使用新状态目录，保持发送关闭。
3. 只运行一个微信账号，手动将选定好友或群打开为独立窗口（`ChatWnd`）。
   校对完整标题、实际联系人与本人账号，保留窗口可见且不最小化。
4. 启动网关，确认指定会话为 MONITORING；让选定测试联系人发送一条文本后查看 events。
5. 私聊需要生成草稿时，将该会话改成 `draft`、填写入站令牌并重启；
   从此新来信会按后端模型配置进入 AI 处理，不再只是本地监控。

示例安装命令（在自己的虚拟环境路径执行）：

```powershell
python -m venv 'C:\example-tools\wechat-gateway\.venv'
& 'C:\example-tools\wechat-gateway\.venv\Scripts\python.exe' -m pip install -r 'C:\projects\personaos\services\wechat-gateway\requirements-windows.txt'
```

安装不代表兼容性验收通过。当前会话需人工打开，网关不自动搜索或点击另一个同名对象。
真实驱动需使用安装了依赖的虚拟环境 Python。wxauto 固定提交见 [requirements-windows.txt](requirements-windows.txt)。
窗口关闭或重建时会暂停；重新打开后重启采集会重新建立基线，不补收停机期间消息。
`wxauto` 自带消息 DEBUG 日志被关闭；HTTP 错误也不回显上游含正文的异常。

## 接入 PersonaOS 的审批发送

Java 使用独立外发令牌与严格回执模式：

```powershell
$env:PERSONAOS_WECHAT_GATEWAY_URL = 'http://127.0.0.1:5032'
$env:PERSONAOS_WECHAT_GATEWAY_TOKEN = [IO.File]::ReadAllText('C:\example-private\wechat-gateway\gateway-token.txt').Trim()
$env:PERSONAOS_WECHAT_GATEWAY_STRICT_RESPONSE = 'true'
$env:PERSONAOS_WECHAT_GATEWAY_IDEMPOTENT = 'false'
$env:PERSONAOS_WECHAT_SEND_TIMEOUT_MS = '15000'
# 此文件需填写与后端现有入站令牌相同的值；不要覆盖其他运行实例使用的令牌。
$env:PERSONAOS_WECHAT_INBOUND_TOKEN = [IO.File]::ReadAllText('C:\example-private\wechat-gateway\inbound-token.txt').Trim()
```

后端接收的 `fromId` 和发送目标为 `wxui:<account>:<contact.id>`，这是本地映射 ID，
不是 wxid。白名单要用这个 ID；不要把某个联系人别名误配为主人身份。
本人账号同时作为机器人时建议通过管理控制台批准草稿。
既有主人通知可能需要另一个已配置通道；通知失败状态要单独核对。

确认测试收件人后才打开 `sendingEnabled` 和该会话的 `allowSend`。
应用中的社交发送仍经过 `DraftService` 审批，Agent 工具仍应使用 MCP 审批链；
不要把网关令牌交给模型，或把底层 `/send` 直接注册为无需审批的工具。
网关令牌是受信任调用者的发送能力凭据，网关自身不替代业务审批。

发送会先确认账号、窗口和输入框为空，再粘贴文字、校验焦点与内容、按一次 Enter。
使用系统剪贴板，不承诺保存原剪贴板内容。当前没有远程收件人送达或已读凭据：
`SENT` / `CLIENT_ACCEPTED` 仅表示在本机观察到匹配的新发出消息，仍需核对微信发送失败提示。
模拟驱动返回 `SIMULATED`，严格模式的 Java 客户端拒绝把它记为真实发送成功。

如果返回 UNKNOWN、超时或进程在发送中结束，不要用新 requestId 直接重发；
先用现有控制台核对结果。若确认未发送，由草稿审批链创建新的发送尝试。
保持网关日志，不通过删除日志来恢复发送。

## HTTP 契约

固定绑定 `127.0.0.1`，所有接口需要 `X-PersonaOS-Gateway-Token`。
拒绝非本机 Host、带 Origin 的浏览器请求和重定向，不提供 CORS。

| 方法/路径 | 内容 |
| --- | --- |
| `GET /status` | 驱动状态、会话别名与计数，不含正文/昵称/令牌 |
| `GET /events?after=0&limit=50` | 顺序游标事件页；包含正文和群作者显示名，最多 100 条 |
| `POST /send` | 精确字段 `to`、`content`、`requestId`；只接受允许发送的已配置目标 |

发送结果：200 + SENT（本机发出记录）、200 + SIMULATED（仅模拟）、
403/422（操作前拒绝）、409（请求键冲突）、429（尚未执行的排队请求拒绝）、
503 + UNKNOWN（结果未知，不自动重发）。HTTP 2xx 不单独代表真实发送成功。

投递到后端时只把 200 + `success` 确认为入队成功；503 或旧版的
200 + `failed_but_intercepted` 都重试。策略拒绝不无限重投。
私聊媒体占位符和本人消息只监控，不触发 AI 草稿。

## 测试

```text
python -m unittest discover -s services/wechat-gateway -p "test_*.py" -v
mvn test
```

合成测试覆盖初始历史、相同正文不同消息、群/本人/媒体隔离、窗口重建、断线重投、
禁用转发后的积压、身份改绑拒绝、发送幂等、发送崩溃、HTTP 鉴权和焦点/草稿保护。
测试不会连接真实微信或读取真实聊天。

2026-11-06 本轮结果：21 项 Python 合成测试通过；`check/serve/status/events` 命令行模拟启动检查通过。
完整 Maven 共 475 项，433 项通过、42 项因 Docker Engine 不可用跳过、无失败；
跳过项为 PostgreSQL/pgvector 容器集成测试，不把此前其他任务的通过记录算作本轮验证。
文档链接检查和 Git diff 格式检查通过。

2026-11-07 用户明确授权向文件传输助手发送“PersonaOS 收发测试”后，完成真实客户端验证：

- 精确绑定本人微信进程及文件传输助手独立窗口，输入框为空。
- 通过网关 HTTP `/send` 返回 SENT / CLIENT_ACCEPTED，监听到一条 `self` 新消息。
- 同一 requestId 重投返回原结果，重新读取窗口仍仅一条匹配消息，输入框为空。
- 测试后关闭总发送开关及会话发送权限，重启为文件传输助手的 `monitor` 模式。
- 本轮只验证本机发出记录和监听，不证明对方入站、群兼容性、远程送达或 AI 审批链。

配置、令牌和运行记录由使用者保存在仓库外的私有目录；公开仓库不附带后台实例。
使用前台 serve 命令运行时，在该终端按 Ctrl+C 停止。

上游选型与限制见 [调研记录](../../docs/wechat-live-integration-research-2026-11-06.md)。
wxauto 使用条件和兼容性仍需按所用固定版本核对。
