# 微信桌面自动化收发原理

维护日期：2026-11-07。对应 PersonaOS 当前的指定会话网关，以及 Windows 微信 3.9.12.55。
本文解释实现原理；安装、配置、启动和停止操作见 [网关运行说明](../services/wechat-gateway/README.md)。

这套实现将已经登录的微信客户端作为收发执行端：程序读取聊天窗口中的消息控件，
发送时定位输入框、粘贴文字、模拟按 Enter，由微信客户端完成网络通信。
PersonaOS 通过自己封装的本机 HTTP 网关使用这些能力，没有调用微信官方的个人聊天发送 API。

它的价值是接入层清楚、便于调试，也能复用 PersonaOS 的草稿审批和任务系统。
**这些工程优点不能证明它不会被检测到，也不能保证账号不会被限制或封禁。**
本次实测验证了指定场景的功能，没有验证微信的检测策略。

## 阅读导航

- [接口分别属于谁](#接口分别属于谁)
- [上游源码逐层拆解](#上游源码逐层拆解)
- [整体数据流](#整体数据流)
- [如何监听新消息](#如何监听新消息)
- [如何发送消息](#如何发送消息)
- [为什么重试不会直接重复发送](#为什么重试不会直接重复发送)
- [窗口绑定与账号身份](#窗口绑定与账号身份)
- [数据保存与权限边界](#数据保存与权限边界)
- [适用条件与已知限制](#适用条件与已知限制)
- [关于检测与封号的准确结论](#关于检测与封号的准确结论)
- [验证证据与代码索引](#验证证据与代码索引)

## 接口分别属于谁

“调用了接口”需要区分调用的是哪一层。

| 层次 | 作用 | 当前实现 |
| --- | --- | --- |
| PersonaOS 业务接口 | 处理来信、生成草稿、批准发送 | Java 后端现有安全、任务和审批链 |
| 自建 HTTP 网关 | 让 Java 调用本机微信能力 | `127.0.0.1:5032`，提供 `/status`、`/events`、`/send` |
| Windows UI Automation / 窗口 API | 读取控件、定位窗口、操作输入框 | Python 驱动复用 wxauto 的界面解析，使用 Windows 窗口与输入能力 |
| 微信客户端自己的网络通信 | 登录状态维护与实际消息传输 | 由微信程序执行，网关不直接实现微信通信协议 |

例如，后端请求 `POST /send` 后，网关执行的是一组界面操作。
`/send` 这个地址属于我们写的网关，不是腾讯提供的服务地址。
同样，接收消息使用本机窗口轮询，不是微信服务器向网关推送事件。

当前实时路径不注入微信 DLL、不修改微信二进制、不读取或解密微信聊天数据库。
项目另外的 `wechat-history` 是历史快照工具，与这条实时 UI 路径分开。

## 上游源码逐层拆解

以下结论来自本机克隆的 `cluic/wxauto` 提交
`05e5a52379c99f401dc512acfdd811b3d701da8b`，源码目录为
`C:\example-tools\wechat-gateway\wxauto`。行号对应这一固定提交，
不要套用到其他版本、wxauto4 或 wxautox。

### 底层通过 COM 访问 Windows 控件树

`wxauto/uiautomation.py` 文件头标明其来源是
`yinkaisheng/Python-UIAutomation-for-Windows`。wxauto 在通用 Windows 自动化能力上，
补充了微信控件选择、消息布局解析和菜单操作。

`_AutomationClient.__init__`（第 56 行）的关键步骤是：

```python
self.UIAutomationCore = comtypes.client.GetModule("UIAutomationCore.dll")
self.IUIAutomation = comtypes.client.CreateObject(
    "{ff48dba4-60ef-4201-aa87-54103eef594e}",
    interface=self.UIAutomationCore.IUIAutomation,
)
self.ViewWalker = self.IUIAutomation.RawViewWalker
```

这是创建 Windows 的 UI Automation COM 客户端，读取应用通过 UIA 暴露的控件属性。
它获取的是系统提供的界面描述，不是在这一流程中调用微信内部的聊天函数。
这里加载 Windows 的 UIAutomationCore，与向微信进程注入自定义 DLL 是不同操作。

控件树可以按“桌面 → 微信窗口 → 面板 → 列表/按钮/编辑框”理解。
`Control.Name`（第 5649 行）最终返回 `self.Element.CurrentName`；
`GetChildren`（第 5955 行）沿第一个子控件和后续兄弟控件遍历；
`FindControl`（第 7901 行）遍历树，并按类型、ClassName、Name、RegexName 等条件匹配。
这些属性取决于应用暴露了什么，并非 Windows 能无条件读取任意程序的全部内容。

### 微信适配层依赖明确的窗口类名与布局

`wxauto/wxauto.py:26` 以窗口类名 `WeChatMainWndForPC` 查找微信主窗口。
初始化随后把一层子控件按顺序拆成：

```python
self.NavigationBox, self.SessionBox, self.ChatBox = MainControl2.GetChildren()
self.B_Search = self.SessionBox.EditControl(Name=self._lang('搜索'))
self.C_MsgList = self.ChatBox.ListControl(Name=self._lang('消息'))
```

`wxauto/elements.py:180` 的 `ChatWnd` 则按 `ClassName='ChatWnd'` 和指定窗口标题，
找到独立聊天窗口，再取得其中的 `EditControl` 和 `ListControl`。
`languages.py` 提供简体、繁体与英文控件名称映射。

这种写法使界面定位代码直观，但也依赖窗口类名、子控件层次、顺序和语言。
微信改版或采用不同渲染方式后，即使按钮看上去一样，程序也可能定位失败。
源码里虽然存在 `_checkversion`，但 `WeChat.__init__` 对它的调用被注释了；
我们网关的精确版本校验属于额外增加的保护。

### 消息内容来自控件属性，作者方向依赖几何位置

`WeChat.GetAllMessage`（`wxauto.py:491`）读取消息列表的子控件，
交给 `WeChatBase._getmsgs`（`elements.py:65`），再逐条调用 `_split`（第 28 行）。

`_split` 的关键规则是：

- 正文取 `MsgItem.Name`，因此普通文本读取不需要 OCR。
- 高度为 33、34、45 的行分别用于判断系统提示、时间或撤回提示。
- 对普通消息，查找非空名称的按钮作为头像/用户控件，计算消息行的水平中点。
- 头像在中点左侧时按对方消息解析；在右侧时标记为 `Self`。
- 作者名称取头像按钮的 Name；在特定布局下，另取头像上方的 TextControl 作为显示信息。
- 消息 ID 取 `GetRuntimeId()` 的整数序列拼接字符串。

`ParseMessage`（`elements.py:970`）据此构造 `SysMessage`、`TimeMessage`、
`RecallMessage`、`SelfMessage` 或 `FriendMessage`。
`FriendMessage.type == 'friend'` 表示界面中对方一侧的消息分类，不能等同于服务器认证的好友身份。
字体、缩放、消息样式与控件布局变化都可能影响这些启发式规则。

### 上游监听有两条路径，都是主动检查

指定会话路径是：

```text
AddListenChat(who)
  → 必要时切到该会话并双击，打开独立 ChatWnd
  → 保存到 self.listen
调用方循环调用 GetListenMessage()
  → 遍历已保存的 ChatWnd
  → ChatWnd.GetNewMessage()
  → 比较本轮控件 ID 与内存中的 usedmsgid
```

`AddListenChat` 和 `GetListenMessage` 分别位于 `wxauto.py:562`、`wxauto.py:580`。
`ChatWnd.GetNewMessage`（`elements.py:318`）首次调用建立基线并返回空列表；
后续将不在 `usedmsgid` 中的控件视为新增，再更新内存中的列表。
它自身没有持久化游标，加载旧记录或控件重建也可能改变这个 ID 集合。

另一条路径是 `GetNextNewMessage`（`wxauto.py:184`）：
先检查当前聊天是否有新控件；如果没有发现，则检查聊天图标的红点，
读取会话列表中的未读数量，再切换到对应会话读取末尾消息。
其中 `CheckNewMessage` 调用 `utils.py:52` 的 `IsRedPixel`，
使用 `ImageGrab.grab` 截取图标区域，判断是否存在 `R > G` 且 `R > B` 的像素。

所以准确说法是“正文读取主要用 UIA，部分功能还使用像素和界面布局判断”。
不能把整个仓库描述为完全不截图，也不能把它的监听称为微信服务器推送回调。
我们当前网关采用独立窗口快照比较，没有调用这条红点检测及自动切会话路径。

### 文本发送落到剪贴板与系统输入事件

`WeChat.SendMsg`（`wxauto.py:375`）优先检查是否已有同名独立窗口；
否则定位主窗口的聊天编辑框，必要时调用 `ChatWith` 搜索并切换会话。
`clear=True` 时先用 Ctrl+A 选中已有文本，随后粘贴替换。
独立窗口对应 `ChatWnd.SendMsg`（`elements.py:224`）。两者核心都是：

```python
SetClipboardText(msg)
editbox.SendKeys('{Ctrl}v')
# 等到编辑框 Value 非空
editbox.SendKeys('{Enter}')
```

`utils.py:72` 的 `SetClipboardText` 调用 `pyperclip.copy`。
`Control.SendKeys`（`uiautomation.py:6318`）先 SetFocus，再调用通用按键解析器。
Ctrl、V、Enter 等按键最终通过 `keybd_event` 注入；直接输入 Unicode 字符的分支调用 `SendInput`。
点击操作则根据控件矩形计算坐标，最终通过 `SetCursorPos` 和 `mouse_event` 发出鼠标操作。

这说明它的优势是利用 UIA 定位后驱动输入，而不是完全依靠固定屏幕坐标盲点。
但输入仍属于程序生成的系统事件，不能由此认定其与物理键盘鼠标输入无法区分。

原生 SendMsg 主要检查输入框是否非空，没有精确核对粘贴正文，也没有在 Enter 后等待送达回执。
我们没有直接采用它的完整发送函数，而是复用控件封装与剪贴板能力，另写了
空草稿保护、窗口/焦点核对、正文比对、一次 Enter 和本机新消息回显检查。

### 图片和语音能力也主要复用微信界面

`elements.py:95` 的图片下载先点击消息图片，再在图片窗口执行保存；
`_get_voice_text`（第 154 行）操作“语音转文字”菜单，然后读取界面里出现的结果。
`WeChatImage.OCR`（第 428 行）点击微信图片窗口的文字识别控件，读取结果文本。
这些函数没有在此处自行实现语音识别或 OCR 模型。
当前 PersonaOS 网关明确关闭图片、文件下载和语音转换参数。

### 源码与文档并非完全一致

该提交的 `docs/example.md` 使用了
`AddListenChat(nickname=..., callback=...)`、`KeepRunning()`，还导入 `wxauto.msgs`。
实际源码中 `AddListenChat` 参数是 `who/savepic/savefile/savevoice`，
`WeChat` 没有 `KeepRunning`，本地源码包也没有 `msgs.py`。
因此阅读示例时必须核对所安装提交，不能把新版或其他版本的 API 直接套到这份归档代码。

| 能力 | 上游 wxauto 当前提交 | PersonaOS 的新增实现 |
| --- | --- | --- |
| 窗口与控件访问 | 提供 UIA 封装和微信布局适配 | 加账号、版本、进程与精确窗口绑定检查 |
| 消息读取 | 解析控件正文、方向和运行时 ID | 管理基线、过滤本人/群/媒体路由、建立本地事件 |
| 新消息检查 | 内存 ID 比较，或红点与未读数检查 | SQLite 记录已采集事件，支持后端断线后的同事件重投 |
| 发送 | 搜索会话、粘贴、模拟 Enter | 鉴权、权限、排队、requestId 去重、回显检查和 UNKNOWN 恢复 |
| 服务与业务 | 主要是本机操作库 | 本机 HTTP 网关、Java 接入、AI 草稿与人工审批 |

上游 `ChatWith` 还存在模糊匹配搜索结果的分支，原生发送可能替换输入框内容；
这些行为适合由调用者控制的小脚本，但接入常驻业务前需要额外约束。
上述拆解是固定版本的静态代码分析，没有运行上游示例发送消息，也没有修改上游源码。

## 整体数据流

```mermaid
flowchart TD
    Wechat["已登录的微信客户端"]
    Reader["Windows UI Automation 读取指定聊天窗口"]
    Journal["本机 SQLite 事件日志"]
    Mode{"会话模式和消息类型"}
    Monitor["仅本地监控 /events"]
    Backend["PersonaOS 入站认证与任务提交"]
    Draft["AI 生成待审草稿"]
    Approval["主人批准发送"]
    Send["本机网关 /send：鉴权、去重、排队"]
    Driver["校验窗口与输入框，粘贴并按 Enter"]
    Remote["微信服务端与收件端"]

    Wechat --> Reader --> Journal --> Mode
    Mode -->|"monitor、群、本人消息或媒体占位"| Monitor
    Mode -->|"draft 模式的对方私聊文本"| Backend
    Backend --> Draft --> Approval --> Send --> Driver --> Wechat
    Wechat <-->|"客户端自身的网络通信"| Remote
```

图中的草稿路径是应用正常业务流程。2026-11-07 的文件传输助手测试，
是在用户明确指定目标和正文后直接验证网关发送，没有执行完整 AI 草稿审批链。
因此不能把这次测试写成整个业务流程的端到端验收。

## 如何监听新消息

### 读取窗口中的结构化控件

微信聊天界面在受支持版本中会暴露消息列表、文本、头像按钮、编辑框等控件。
Windows UI Automation 允许程序读取这些控件的属性。
wxauto 根据控件结构和布局解析消息内容、发送方向及显示名；当前驱动没有使用 OCR。

这里读取的是窗口当前加载的消息，不等于读取账号的全部聊天历史。
被折叠、尚未加载、未同步到电脑或停机期间到达的消息，不一定能被采集。

### 建立基线，再比较新增控件

网关启动后，首次读取每个选定窗口，保存当时的消息控件 ID 列表作为基线。
这一步会在内存中读取已加载内容，但不会将旧消息作为新的监控事件或回复任务入库。

后续轮询找到新旧列表中仍然重合的控件，把最后一个重合位置之后的消息视为新增候选。
例如原列表是 `[A, B, C]`，随后变为 `[A, B, C, D, E]`，新增候选就是 `D、E`。
如果用户向上加载历史，列表变为 `[X, A, B, C]`，前面的 `X` 不会被当作新来信。

默认 `pollSeconds=1`。实际周期还包含读取控件和串行发送所花的时间，
所以它是近实时轮询，不能承诺每条消息都在一秒内被发现。

### 控件 ID 与事件 ID 有不同用途

| 标识 | 用途 | 限制 |
| --- | --- | --- |
| wxauto 消息控件 ID | 比较当前窗口中的消息变化 | 来源于 UI Runtime ID，不是微信平台永久消息 ID |
| `source_key` | 同一采集进程内避免重复写入同一控件消息 | 由本次进程会话、联系人别名和控件 ID 生成；不提供跨进程消息身份 |
| `externalEventId` | 已采集事件的持久化投递去重 | 入库时生成 UUID，后续重投复用该值 |

同一个人连续发送两条相同正文，可能是两条真实消息，不能按“联系人 + 正文”永久去重。
如果之前存在基线，而本次控件列表与其完全没有交集，网关暂停该会话，
显示 `BASELINE_LOST_RESTART_REQUIRED`，避免直接把整页内容当作新消息。
这是一项保守保护，不是完整的消息恢复算法。

### 监控和生成回复分开

`monitor` 只保存本地事件。`draft` 模式仅将对方发来的私聊文本投递到后端，
由后端安全检查、AI 路由和草稿审批接续处理。
本人发出的消息、群消息和被识别为媒体占位的内容只监控，不进入自动生成草稿的路径。

媒体识别目前采用控件内容前缀等简单规则，不能当作完整的微信消息类型协议。
群作者保存的是显示名，不能据此建立可靠的跨群身份映射。
`observedAt` 表示本机记录时间；本版没有保证取得每条消息的平台原始发送时间。

## 如何发送消息

业务发送路径为 `DraftService → MessageDeliveryService → WechatGatewayClient → /send`。
网关请求体包含三个字段，例如下面的合成示例：

```json
{
  "to": "wxui:personal:friend-a",
  "content": "这是一条已经审批的消息",
  "requestId": "draft-send-example-1"
}
```

这只是协议示例，不应绕过业务审批直接用于实际联系人。

网关先验证令牌、字段、请求键、发送总开关和目标会话权限，再把请求交给唯一的 UI 执行线程。
该线程执行以下步骤：

1. 核对微信版本、进程、账号昵称，以及指定独立窗口的标题和所属进程。
2. 读取发送前的消息控件 ID，作为本次发送回显的比较基线。
3. 确认输入框为空；有用户未发送的草稿时拒绝操作，避免清空或追加到用户草稿。
4. 激活目标窗口并点击编辑框，核对前台窗口和键盘焦点。
5. 将正文写入系统剪贴板，模拟 `Ctrl+V`，再校验编辑框内容和焦点。
6. 再次检查会话绑定，模拟按一次 Enter。
7. 在短时间内查找“新增控件、本人方向、正文一致”的回显，作为本机提交证据。

不会把“按键函数返回”直接当作发送成功。驱动观察到匹配的新回显后，
返回 `CLIENT_ACCEPTED`，网关将其记为 `SENT`。
**这里的 SENT 只表示本机客户端出现了对应的发出消息，不能证明微信服务端确认、对方送达或已读。**
后续出现的红色失败提示也需要人工核对。

这些窗口和焦点检查可以减少误操作，但人与程序同时操作桌面仍可能产生竞态。
程序也会使用系统剪贴板，当前不保证恢复原来的剪贴板内容。

## 为什么重试不会直接重复发送

网关用持久化的 `requestId` 记录一次发送尝试，并保存目标与正文的摘要。
UI 操作前先写入 `SENDING`，执行结束后再记录结果。

| 情况 | 处理方式 |
| --- | --- |
| 相同 requestId、相同目标与正文 | 返回已有状态，不再次操作微信 |
| 相同 requestId、不同目标或正文 | 返回冲突，不发送 |
| 请求尚未执行且队列等待超时 | 取消排队请求，返回操作前拒绝 |
| 请求已执行但 HTTP 等待超时 | 返回 UNKNOWN，不擅自判断为未发送 |
| 发送中进程退出 | 下次启动将残留 SENDING 转为 UNKNOWN |
| UNKNOWN 再次被请求 | 返回未知状态，等待人工核对 |

无法把“微信按下 Enter”和“写入本地发送结果”组成同一个数据库事务。
因此系统保留 UNKNOWN，不能承诺所有故障情况下都能做到恰好发送一次。
更换 requestId 会被视为新的尝试；去重机制不会阻止调用者用不同请求键重复发送同一正文。

Java 的严格回执模式要求 HTTP 200、`status=SENT` 和 requestId 一致。
`SIMULATED`、未知状态、格式错误或请求键不匹配都不能记为真实发送成功。
默认仍关闭自动发送重试；不把网关去重功能等同于任何情况下都能安全重试。

接收投递使用另一套恢复机制：事件先落入本地日志，再由独立线程发送到后端。
后端成功持久化提交才返回 `success`；临时失败会退避重投，同一事件保持同一 UUID。
PostgreSQL 仍是业务任务状态源，网关 SQLite 只负责本地采集与传输日志。

## 窗口绑定与账号身份

当前驱动要求只有一个微信主窗口，检查精确版本号、进程创建时间和预期账号昵称。
每个监听对象绑定一个精确标题的独立 `ChatWnd`，窗口必须属于该微信进程，且未最小化。
发现窗口句柄变化后暂停，不自动回退到当前聊天窗口。

发送目标 `wxui:<account>:<contact.id>` 是配置中的本地映射，不是微信 wxid。
网关日志绑定账号别名、驱动以及会话 ID 对应的标题和类型，防止修改配置时误用旧日志。

这些检查仍依赖配置者核实真实联系人。昵称和群名不是不可伪造的身份凭据，
精确标题也无法证明通讯录中不存在同名对象；必须先由用户确认窗口和唯一备注名。
网关不会凭界面显示名赋予任何人 PersonaOS 的主人审批权限。

## 数据保存与权限边界

事件正文、群作者显示名和状态保存在仓库外的 SQLite；发送日志保存请求键、载荷摘要和结果。
SQLite 本身没有提供内容加密。本机验证目录限制为当前 Windows 用户与 SYSTEM 访问，
新的部署目录也需要单独配置访问权限，不能将文件权限描述为数据库加密。

HTTP 服务固定监听 `127.0.0.1`，所有接口要求独立令牌，并检查 Host、拒绝带 Origin 的请求。
这是限制本机接口访问的措施，不是微信的授权，也不提供规避微信检测的能力。
掌握网关令牌的本机程序具有相应调用能力，因此令牌不能交给模型或不受信任的插件。

`monitor` 不调用后端模型；`draft` 会将符合条件的私聊文本交给后端，
是否发送到云端模型取决于 `AiRouterService` 的配置，不能把整个草稿流程称为完全离线。
社交回复沿用现有草稿审批。Agent 调用外部工具时仍须经过 MCP 安全、审批和审计链；
底层网关不负责验证一条消息是否真的在业务控制台获批。

## 适用条件与已知限制

这一路径适合在一台可保持交互桌面的 Windows 电脑上，验证少量指定会话的辅助收发。
它的可用性依赖微信当前版本是否暴露预期控件结构。

| 条件或变化 | 影响 |
| --- | --- |
| 微信已登录、桌面解锁、指定独立窗口可用 | 当前版本的基本运行前提 |
| 锁屏、睡眠、窗口关闭或最小化 | 可能无法读取或发送，需查看每个会话状态 |
| 微信升级、布局或控件结构变化 | 可能需要修改驱动并重新验证；固定版本校验不能永久解决兼容性 |
| 重启或控件基线丢失 | 暂停或重新建基线，不能保证补收停机期间消息 |
| 手工切换窗口、编辑输入框 | 可能影响焦点或造成竞态，不适合与自动发送同时操作 |
| 消息持续增多、单次发送耗时较长 | 串行 UI 操作会延迟后续轮询，不能承诺固定延迟与完整覆盖 |
| 群、多媒体、陌生联系人等场景 | 首版能力有限，不能由文件传输助手测试推定全部兼容 |

状态接口的 `connected=true` 只说明驱动初始化成功；
实际监听情况还要看每个会话的 `state`、`lastPollAt` 和事件积压。
进程存在不等于正在采集，更不等于自动发送已经启用。

## 关于检测与封号的准确结论

“没有改微信程序”“由原客户端发送”“操作看起来像人工”描述的是实现方式。
它们不能推出“微信一定无法识别自动化”。本项目没有掌握微信完整检测机制，
也没有验证系统层面的自动化输入与人工输入在所有可观测信息上完全相同。
客户端可能观察什么、服务端采用什么规则、当前账号是否被标记，都不能从本次发送成功中得出。

按 2026-11-07 核对的[腾讯微信软件许可及服务协议](https://weixin.qq.com/agreement?lang=zh_CN)：

- 第 8.2.1.6 条涉及未经腾讯授权的第三方工具进行自动化操作，及访问、读取或控制界面和数据。
- 第 8.5.1 条列出的处理措施包括警告、功能限制和账号封禁。

因此，即使只读取界面、不做批量发送，也不能据此断言符合微信规则或没有账号风险。
审批、鉴权、消息去重和低频配置主要解决误操作与系统可靠性，不能充当“不被检测”的证明。
本项目不提供隐身保证、规避检测机制或封号概率承诺。

可以用于项目说明的准确表述是：

> 通过 Windows UI Automation 读取指定会话，使用桌面输入操作驱动微信客户端发送。
> 当前版本已在文件传输助手场景验证基本功能；可检测性和账号处置风险未经验证，不能保证不封号。

## 验证证据与代码索引

2026-11-07 在 Windows 微信 3.9.12.55，用户授权向文件传输助手发送“PersonaOS 收发测试”后：

1. 网关 HTTP 发送返回 SENT / CLIENT_ACCEPTED。
2. 监听采集到一条方向为 `self` 的新消息。
3. 相同 requestId 重投返回原结果，重新读取窗口仍仅有一条匹配消息。
4. 重启后没有将已加载的旧消息重新入库；测试结束时关闭发送开关，保留监控配置。

这是一次特定版本、特定会话的验证记录，不代表当前后台进程或窗口仍然可用。
它没有验证其他好友来信、群消息、端到端 AI 审批、远程送达、长期稳定性或检测风险。
原有合成测试及 Maven 回归结果见运行说明；本文编写没有再次发送微信测试消息。

| 代码 | 阅读重点 |
| --- | --- |
| [wxauto_driver.py](../services/wechat-gateway/wxauto_driver.py) | `connect`、`_account`、`_chat`、`snapshot`、`send`：账号窗口校验、控件读取、实际输入 |
| [gateway.py](../services/wechat-gateway/gateway.py) | `poll`、`deliver_once`、`submit_send`、`execute_send`：基线、投递、串行发送与状态 |
| [store.py](../services/wechat-gateway/store.py) | `capture`、`bind`、`begin_send`、`finish_send`：持久化身份、事件与发送结果 |
| [server.py](../services/wechat-gateway/server.py) | 本机 HTTP 接口、鉴权与请求约束 |
| [configuration.py](../services/wechat-gateway/configuration.py) | 账号别名、监听对象、模式、发送权限和令牌文件 |
| [WechatGatewayClient.java](../src/main/java/com/personaos/wechat/WechatGatewayClient.java) | Java 侧 HTTP 调用、令牌、严格回执及重试开关 |
| [WechatController.java](../src/main/java/com/personaos/wechat/controller/WechatController.java) | 入站消息转换为持久化任务，以及临时失败响应 |
| [SocialReplyPipeline.java](../src/main/java/com/personaos/social/SocialReplyPipeline.java) | 私聊消息安全检查、AI 路由与草稿生成 |
| [DraftService.java](../src/main/java/com/personaos/approval/service/DraftService.java) | 业务审批、外发及不确定结果处理 |

选型比较见 [实时收发调研](wechat-live-integration-research-2026-11-06.md)；
具体配置与停止方式见 [网关运行说明](../services/wechat-gateway/README.md)。
