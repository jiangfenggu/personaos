# 个人微信实时收发：选型与接入设计

核查日期：2026-11-06（Asia/Shanghai）。用户确认目标为 Windows 个人微信；
本机运行进程的文件版本为 **3.9.12.55**。
本次核查项目源码、上游 README、部分关键实现和发布记录，没有安装或运行第三方收发驱动。
下文是候选与设计，不表示已完成真实账号联调。

后续实施：用户已选择“指定好友/群，先跑通收发”，对应代码和运行契约见
[指定会话微信网关](../services/wechat-gateway/README.md)。以下现状表保留调研时点；
实施已补独立出站令牌、可选严格回执及入队失败的 503 响应。
2026-11-07 已完成文件传输助手的真实 HTTP 发送、本机回显监听与重复请求去重验证；
其他好友入站、群消息和完整 AI 审批链路仍待联调，详见网关运行说明。

## 结论

PersonaOS 已具备接收入口、持久化任务、AI 草稿、人工审批和外发客户端，
缺少连接微信客户端的真实网关。推荐自写小型 Windows 网关，复用现有业务链路，
将微信驱动隔离在网关内。

- 少量指定会话：优先验证 `wxauto` 的 3.9 归档代码，`pywechat` 的 3.9 模块作为备选。
  两者有实际源代码，但都尚未在本机 3.9.12.55 验证。
- 全部新消息、跨重启补收：在本项目已有 DB/WAL 快照代码基础上开发增量采集，
  发送仍通过界面驱动；需要额外实现游标、恢复、身份映射和投递队列。
- 不建议为接入先降级客户端或采用已停止提供服务的协议项目。
  4.x 方案作为未来升级候选，不直接套到本机 3.9。

## 项目现状与接入缺口

| 模块 | 已核实的行为 | 接入时需要处理 |
| --- | --- | --- |
| [WechatController](../src/main/java/com/personaos/wechat/controller/WechatController.java) | `POST /api/wechat/message` 接收 `IncomingMessage`，提交社交或主人指令任务 | 入队异常仍返回 HTTP 200、正文 `failed_but_intercepted`；不能只判断 HTTP 状态确认消费 |
| [WechatIngressFilter](../src/main/java/com/personaos/security/WechatIngressFilter.java) | 使用 `X-PersonaOS-Gateway-Token` 认证 | 网关必须配置独立入站令牌 |
| [TaskQueue](../src/main/java/com/personaos/runtime/TaskQueue.java) | `externalEventId` 优先于 `externalMessageId`，映射成持久化提交键 | 驱动必须提供稳定事件身份；UI 控件 ID 不能当作平台永久消息 ID |
| [SocialReplyPipeline](../src/main/java/com/personaos/social/SocialReplyPipeline.java) | 处理来信、调用 `AiRouterService`、生成待审批草稿 | 现有消息入口会进入 AI 业务，不是通用的只监控消息入口 |
| [DraftService](../src/main/java/com/personaos/approval/service/DraftService.java) | 审批后发送；未知结果进入 `SEND_UNCERTAIN` | 保留人工核对和防重复发送语义 |
| [WechatGatewayClient](../src/main/java/com/personaos/wechat/WechatGatewayClient.java) | 请求网关 `POST /send`，JSON 为 `to/content/requestId`；默认不自动重试 | 当前未携带出站网关令牌；任意 2xx 都被视为发送成功，需收紧结果契约 |
| [SecurityFilter](../src/main/java/com/personaos/security/SecurityFilter.java) | 当前开启安全检查时，群消息被拒绝进入 AI 回复流程 | 群消息监控与群回复需要分别设计，不能关闭安全检查来放行 |
| [wechat-history](../services/wechat-history/README.md) | 只读历史快照和画像查询 | 不是实时事件源，也没有发送能力 |

[SecurityAspect](../src/main/java/com/personaos/security/aspect/SecurityAspect.java)
也可能返回 HTTP 200 的拦截文案。因此网关应区分“已接收”“策略拒绝”“临时失败”，
不能把每个 200 当成功，也不能把被策略拒绝的消息无限重投。

## 上游方案核查

| 项目 | 实际依据 | 对本项目的判断 |
| --- | --- | --- |
| [wxauto](https://github.com/cluic/wxauto) | README 标注微信 3.9.X；公开源码有 `AddListenChat`、`GetListenMessage`、`GetNextNewMessage`、`SendMsg`。包描述为 3.9 archive，版本 39.2.1；实现中的校验版本是 3.9.11.17 | 指定会话原型的首选验证对象；不能因 README 写 3.9.X 就宣称 3.9.12.55 已兼容 |
| [pywechat](https://github.com/Hello-Mr-Crab/pywechat) | README 列 3.9.12.x、4.1.6+；目前主要维护 `pyweixin` 4.1 分支。3.9 模块有 `check_new_message`、`listen_on_chat` 和文本发送 | 3.9 备选；旧版文档有 x86 平台说明，需实测解释器/客户端组合和返回结构 |
| [WXAUTO-HTTP-API](https://github.com/jingyi0605/WXAUTO-HTTP-API) | 已封装 wxauto 监听和发送；发送地址为 `/api/message/send`，认证头 `X-API-Key`；README 写默认绑定 `0.0.0.0:5000` | 可参考 HTTP 封装；与 PersonaOS `/send` 契约不兼容，且需补持久化与收紧绑定地址，不能仅填 URL 使用 |
| [WeChatFerry](https://github.com/lich0821/WeChatFerry) | GitHub 标记 archived；最新发布 [v39.5.2](https://github.com/lich0821/WeChatFerry/releases/tag/v39.5.2) 明确配套 3.9.12.51，具备收消息、发送和查询能力 | 与本机 3.9.12.55 不一致，版本耦合且已归档；不作为默认路线 |
| [Gewechat](https://github.com/Devo919/Gewechat) | 当前 README 明确停止维护，历史服务、镜像与部署方式不再提供；仓库只保留客户端示例，不含完整服务端 | 当前不能作为可直接部署的方案 |
| [wechatauto-replica](https://github.com/fanyuantaier/wechatauto-replica) | README 声明支持 4.1.12+，以数据库增量读取接收消息，以 UIA/OCR 发送；其 UIA 支持还涉及运行时内存修改 | 可研究“数据库读取 + 界面发送”的结构；不是本机 3.9 的直接依赖，也不能称为纯 UI 方案 |
| [WeChatAuto.SDK](https://github.com/scottfly189/WeChatAuto.SDK) | 当前主线要求 4.1.9.30+，3.9.12.xx 目录已归档；[功能对比](https://github.com/scottfly189/WeChatAuto.SDK/blob/master/docs/ability.md) 把开放式监听、动态增删监听、主动消息轮询列入 VIP | 可评估未来 4.x 适配；免费社区版不能直接视为完整实时监听方案 |
| [Wechaty](https://github.com/wechaty/wechaty) | 提供跨平台 SDK，实际微信连接能力由 Puppet/provider 承担 | SDK 本身不证明某个个人账号现在能登录收发，需另行核实 provider，当前不优先 |

源码依据：wxauto 核查到的提交为 `05e5a52379c99f401dc512acfdd811b3d701da8b`，
pywechat 为 `8348a9131364a626a2a11f6a4eb8bacc9ae8ffd8`。
源码可访问、作者宣称支持、在本机实测成功是三个不同结论。

wxauto 的 LICENSE 为 Apache-2.0，但 README 另有仅学习、禁止生产和商业用途的表述；
若用于发布产品需要核对这一冲突。pywechat 的 LICENSE 正文为 LGPL 2.1，
GitHub 元数据将其识别为 NOASSERTION，不能仅依赖搜索结果的许可证标签。

## 三种实现路径

### A. 界面监听 + 界面发送

网关定期读取指定聊天窗口的新消息，转换成内部模型，投递到后端；
人工批准草稿后，网关将消息发送到已核实的聊天窗口。

优点是改动集中、验证快；缺点是依赖 Windows 交互桌面、窗口和焦点，
锁屏、睡眠、窗口关闭、同名会话及手工切换都可能造成失败或不确定结果。
监听间隔可从 1–2 秒开始试验，这只是配置目标，不是实测延迟保证。

wxauto 源码用 `GetRuntimeId()` 标识 UI 消息控件；该标识不能保证跨窗口重建或跨进程稳定。
网关生成并持久化的事件 ID 可以保证“同一已采集事件”的重复投递去重，
但无法单靠它保证重新扫描 UI 时不会重采或漏采。
同一人连续发两条相同正文必须保留，不能用“联系人 + 正文”永久去重。

pywechat 3.9 的 `check_new_message` 文档明确说明不能监听当前聊天页面的新消息，
带 duration 时还可能等待时间结束才汇总；因此不能直接包装成无延迟事件回调。

### B. 数据库增量采集 + 界面发送

以 [refresh_snapshot.py](../services/wechat-history/refresh_snapshot.py) 的已提交 WAL
校验、页认证和只读副本处理为基础，另建长期运行采集器。
现有脚本是整库快照重建，不能每秒重复合并全量历史来冒充增量。

新增工作包括：

1. 初次启动建立基线，只把之后的新消息纳入自动处理；历史补采明确标为历史。
2. 按来源账号、库/分片与稳定消息身份保存游标，处理 WAL checkpoint、重置、换库与迟到记录。
3. 有效 `MsgSvrID` 优先；没有稳定 ID 时保留来源库和行身份，明确降级边界。
4. 先把采集事件写入持久化投递队列，再推进采集游标；后端持久化确认后标记投递完成。
5. 识别本人发送、私聊对方和群内发言者，避免自己发出的回复再次触发回复。
6. 数据库读取只负责采集；UI 发送仍需独立的身份核对、串行执行和结果确认。

这一路线更适合广覆盖与恢复，但只覆盖本机实际落盘的数据，
不能保证微信离线、手机未同步或消息尚未落盘时仍然获得消息。
数据库读取与界面发送有不同的运行条件，不能承诺锁屏后仍可靠发送。

### C. Hook/协议网关

通常能够直接获取 wxid 和消息事件，接口看起来较完整；
代价是与精确客户端版本和上游服务状态紧密绑定。
本次核实的 WeChatFerry、Gewechat 均不足以证明可在当前机器上直接使用。
从头编写微信逆向协议不是当前项目最小、可维护的接入路径。

## 推荐网关边界

网关运行在登录微信的 Windows 用户会话中；后端继续用现有 Java 架构。
建议新建 `services/wechat-gateway/`，驱动只负责发现会话、采集和发送，
业务状态仍由 PostgreSQL 与 `TaskSnapshotStore` 管理。
网关自己的 SQLite 可用于本地投递和发送日志，不替代后端任务状态。

### 入站

- 使用真实稳定 ID，或经持久化的网关事件 ID；事件 ID 包含来源账号命名空间。
- `fromId` 需要稳定身份映射；界面显示名不能直接冒充 wxid，也不能凭重名匹配主人权限。
- 同名或身份不明确时停止自动路由；本人消息、系统消息与普通来信分别处理。
- 原始时间保持不变；重复投递使用同一事件 ID 和相同载荷。
- “只监控”与“进入 AI 草稿”分开配置。当前 `/api/wechat/message` 会进入 AI 链路，
  要做纯监控需要新增独立采集/展示路径，涉及持久化表时添加新 Flyway 迁移。
- 群消息先仅监控；若要群回复，需明确群 ID、群内作者、回复收件人及单独策略。

### 出站

- 兼容现有 `/send` 请求，增加独立网关令牌，默认只绑定 `127.0.0.1`。
- 审批后才能调用发送；Agent 主动调用微信工具时仍经过 MCP 安全、审批与审计链。
- `requestId` 与目标、正文绑定并持久化，同键不同内容拒绝，重复请求不重复操作界面。
- UI 操作串行执行；发送前校验精确窗口、聊天对象与账号，不能回退到当前任意窗口。
- 不能把“驱动调用未抛异常”视为发送成功；`SendMsg` 可能返回空值，
  需要核实可用的本机发送记录/状态。即使本机确认发出，也不等于对方已读。
- 崩溃可能发生在微信发出与结果写入之间，此时标记 UNKNOWN，交给现有
  `SEND_UNCERTAIN` 人工核对；不要自动补发，也不要将未知结果伪装成普通可重试失败。
- 保持 `gateway-idempotent=false`，直到网关去重与崩溃恢复测试证明可以安全重试。

### 运行与控制台

状态应区分网关存活、账号可用、采集器运行、桌面可操作、投递积压和发送结果未知。
现有 `/api/wechat/health` 仅代表后端存活，不能拿它表示微信已连接。
首版可复用当前草稿审批控制台；真正的实时消息列表、监听开关和状态展示另需增加。
当本人账号同时承担机器人身份时，先使用管理控制台审批，避免依赖给自己发消息的特殊行为。

## 实施与验收顺序

1. 用指定会话做兼容性探测：窗口识别、读取消息结构、身份可区分程度。
2. 完成网关协议、模拟驱动、持久化投递及发送日志；补齐后端出站鉴权和结果语义。
3. 完成只采集模式与私聊草稿路由，再验证实际客户端收消息。
4. 在用户指定的测试对象和正文上验证一次真实发送，然后验证重投不重发。
5. 若需要全会话覆盖，再实现数据库增量与恢复，不把原型窗口轮询描述为可靠全量监听。

关键验收应覆盖重复正文、重复投递、重启恢复、后端短暂离线、锁屏、窗口重建、同名对象、
本人消息回流、群作者区分、旧历史不触发回复，以及发送后崩溃的 UNKNOWN 状态。
Java 安全/审批契约修改后需跑完整 `mvn test`；持久化变化补 PostgreSQL 集成测试；
新增控制台交互后运行前端构建与对应流程检查。

## 本次验证

已运行：

```text
mvn -q -Dtest=WechatGatewayClientTest,PipelineIntegrationTest,WechatIngressFilterTest,TaskSubmissionStoreTest test
```

共 12 项测试通过，失败、错误、跳过均为 0。
这些测试证明现有 HTTP 请求、入站令牌、任务提交和发送重试契约，
不证明真实微信兼容性；其中 `PipelineIntegrationTest` 使用 mock TaskQueue，
不是实际微信或 PostgreSQL 端到端测试。

本次没有修改业务实现、启动实时监控、调用模型处理新来信或向联系人发送消息。
当前尚未验收真实驱动、群监控、窗口恢复或全量补收。
