> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# Awwwards 级落地首页设计计划（v2）

> 日期：2026-07-10（v2 修订：2026-07-11）
> 触发：主人要「极致美观、极致动效」，参照 Stripe / Awwwards / siteinspire。
> 方向（主人已定）：**先做一个惊艳的落地首页，控制台维持现状**。
> 配套 skill：`high-end-visual-design`（Awwwards-Tier，目标 $150k+ agency 级）。
> 本文性质：可执行施工图（计划 + token + 挂载 + 签名 + 动效表 + 文案草案 + 终检）。
> 本轮交付范围：只更新本计划；**不写页面代码**（实现按 §十二 分期，每期确认后进行）。

---

## 一、方向确认（相对前一份计划的转向）

前一份 `frontend-redesign-plan` 定的是「克制、MOTION 2 的控制台重设计」。主人随后转向：要 **Awwwards 级极致美观 + 极致动效**，且明确「先做落地首页，控制台另说」。

因此本计划**取代**前一份的方向：
- 目标物：一个独立的**营销/展示落地首页**（不是控制台）。
- 美学基准：Stripe 首页级的排版与动效、Awwwards 获奖站的视觉冲击--**学其秩序，不抄其色值**。
- Dial：**MOTION 9-10 / VARIANCE 8-9 / DENSITY 2-3**（大留白、强动效、高差异）。

### Variance Engine 锁定（实现前不再重掷）

| 轴 | 选择 | 说明 |
|----|------|------|
| Vibe | **Soft Structuralism × Ethereal 点缀** | 浅色银白底 + 大字 Grotesk；mesh/光晕仅作 Hero 点缀，不做深色 OLED 全站 |
| Layout | **Asymmetrical Bento + Editorial Split Hero** | Hero 左文右视觉；能力区非对称 Bento；How-it-works 用轻 Z 轴层叠（桌面） |
| 签名 | **Console 玻璃预览 + 感知→认知→执行 纵深** | 见 §七（产品专属，避免通用 SaaS 脸） |

---

## 二、为什么「落地页」是对的选择

- Awwwards 级极致动效适合**内容少、以震撼为目的**的落地页；控制台信息密集，满屏动效会帮倒忙。
- 落地页独立挂载，**完全不碰控制台业务逻辑**，零功能回归风险。
- 最快让主人看到「极致好看」，控制台后续单独优化。

---

## 三、挂载方式（零回归 · 真实分支，不可省）

### 3.1 现状（必须正视）

现有逻辑**不会**在空 hash 时自动出 Landing：

```ts
// App.tsx 现状
const hashView = window.location.hash.replace('#', '');
const view = (hashView || activeView) === 'dashboard' ? 'overview' : (hashView || activeView);
// activeView 默认 'dashboard' → 空 hash 仍进控制台
```

### 3.2 目标行为

| URL | 渲染 |
|-----|------|
| `/` 或 hash 为空 | **Landing** |
| `/#overview` 等任意非空 hash | **现有控制台**（业务代码不动） |
| Landing「进入控制台」 | `location.hash = '#overview'` |
| 控制台「回首页」（可选） | `location.hash = ''` |

### 3.3 顶层伪代码（实现时唯一改动点）

```tsx
// App.tsx 顶层 - 仅加路由壳，不改各 View 内部
function App() {
  const [hash, setHash] = useState(() => window.location.hash.replace(/^#/, ''));

  useEffect(() => {
    const onHash = () => setHash(window.location.hash.replace(/^#/, ''));
    window.addEventListener('hashchange', onHash);
    return () => window.removeEventListener('hashchange', onHash);
  }, []);

  useEffect(() => {
    document.title = hash ? 'PersonaOS Console' : 'PersonaOS - 有人格的运行时';
  }, [hash]);

  if (!hash) {
    return (
      <Landing
        onEnterConsole={() => {
          window.location.hash = '#overview';
        }}
      />
    );
  }

  return <ConsoleShell initialHash={hash} />; // 现有主体原样迁入或内联
}
```

### 3.4 新增文件

```
frontend/src/landing/
  Landing.tsx          # 页组装
  landing.css          # 独立样式（--l-* token），不污染 styles.css
  components/
    FluidNav.tsx
    Hero.tsx
    CapabilityBento.tsx
    HowItWorks.tsx
    TrustStrip.tsx
    FooterCta.tsx
  hooks/
    useInView.ts       # IntersectionObserver
    useMagnetic.ts     # pointer fine only
```

`App.tsx`：**只**加 hash 空/非空分支 + `hashchange` + title；控制台 JSX 可暂留同文件，避免大搬家风险。

### 3.5 SEO 说明

hash 路由对外分享能力弱；本机/内网展示 OK。若将来对外正式站，再拆 `/` vs `/app` 真路由--**不在本计划范围**。

---

## 四、技术选型

| 项 | 决策 | 理由 |
|----|------|------|
| 动效 | **纯 CSS transform/opacity + IntersectionObserver** | 不加重依赖；环境不稳少装库；GPU 友好 |
| 弹簧 | CSS `cubic-bezier` 模拟；必要时再考虑 framer-motion | 能 CSS 就不装库 |
| Magnetic | 自写 `useMagnetic`（`matchMedia('(pointer: fine)')`） | 触摸设备关闭位移 |
| 字体 | **双方案**（§4.1） | 网络受限 CDN 可能失败 |
| 图标 | lucide **stroke 1-1.25** 细线 | skill 禁厚描边；不新增图标库 |
| 滚动监听 | **禁止** `window.onscroll` 做 reveal | 用 IO；nav 缩可用 IO 或 rAF 节流读 scrollY 一次状态 |

### 4.1 字体双方案（关键约束）

本会话网络受限，Google Fonts CDN 大概率失败：

- **阶段 1 默认：系统栈先通**（不阻塞视觉骨架）
  ```css
  --l-font-sans: "Segoe UI Variable", "Segoe UI", "PingFang SC",
    "HarmonyOS Sans", "Microsoft YaHei", system-ui, sans-serif;
  --l-font-display: "Segoe UI Variable", "Segoe UI", "PingFang SC",
    "Microsoft YaHei", system-ui, sans-serif;
  ```
  靠 **字号 clamp、字重、字距、行高** 营造高级感。
- **升级（CDN 可达时）**：英文 `Plus Jakarta Sans` 或自托管 Geist；中文保持系统黑体。
- **禁用**：Inter / Roboto / Arial / Open Sans 作为主展示字体（skill Absolute Zero）。
- 阶段 1 开头测一次 CDN；失败则全程系统栈，不卡进度。

---

## 五、设计 token（实现时写入 `landing.css`）

> 方向：明亮 Soft Structuralism + 高级渐变点缀。
> **禁止原样使用 Stripe `#635bff`**--学秩序，色相 PersonaOS 化。

### 5.1 颜色（PersonaOS · 非 Stripe 原色）

```css
/* 明亮底 + 极浅冷灰，非纯白 */
--l-bg:            #f7f8fc;
--l-surface:       #ffffff;
--l-surface-2:     #eef1f8;
--l-surface-glass: rgba(255, 255, 255, 0.72);

/* 文字：深蓝墨，非纯黑 */
--l-ink:           #0c1222;
--l-ink-soft:      #3d4660;
--l-ink-faint:     #6b7389;   /* 小字需核对 AA；过浅则升到 #5c657c */

/* 强调：冷紫→记忆青（PersonaOS，非 Stripe 克隆） */
--l-accent:        #5b6cff;   /* 主 CTA / 焦点 */
--l-accent-deep:   #4a3fd9;   /* 按下/深强调 */
--l-accent-2:      #1ec8d4;   /* 记忆/链路辅色 */
--l-accent-grad:   linear-gradient(125deg, #5b6cff 0%, #6b4dff 42%, #1ec8d4 100%);

/* 语义点缀（小面积，不铺满） */
--l-dream:         #8b5cf6;   /* 做梦 */
--l-approve:       #0d9f6e;   /* 审批通过 */
--l-warn:          #c47b0a;   /* 待审 */
--l-warm:          #ff7a59;   /* 点缀高光 */

--l-line:          rgba(12, 18, 34, 0.08);
--l-line-strong:   rgba(12, 18, 34, 0.14);
```

### 5.2 排版（模块化 ~1.333，落地页大字）

```css
--fs-hero:   clamp(48px, 7.2vw, 96px);
--fs-h2:     clamp(32px, 4vw, 52px);
--fs-h3:     clamp(22px, 2vw, 28px);
--fs-body:   clamp(16px, 1.2vw, 18px);
--fs-small:  14px;
--fs-micro:  11px;            /* eyebrow */
--lh-tight:  1.06;
--lh-body:   1.65;            /* 中文略松 */
--track-eyebrow: 0.18em;
--track-hero:   -0.02em;      /* 大标题微收字距 */
```

### 5.3 间距与壳层

```css
--sp: 8px;
/* 8 / 16 / 24 / 32 / 48 / 64 / 96 */
--sp-section-y: clamp(96px, 14vw, 200px);
--sp-block: 48px;
--l-max: 1180px;              /* 内容最大宽 */
--l-gutter: clamp(20px, 5vw, 72px);
--l-nav-top: 20px;
--l-nav-blur: 20px;
```

### 5.4 圆角 / 阴影（柔和高级）

```css
--r-lg: 24px;
--r-md: 16px;
--r-sm: 12px;
--r-pill: 999px;

/* 高度扩散的柔和环境阴影；禁止 rgba(0,0,0,0.3) 硬投影 */
--shadow-float:
  0 40px 80px -24px rgba(45, 55, 105, 0.18),
  0 8px 24px -12px rgba(45, 55, 105, 0.10);
--shadow-card:
  0 24px 48px -20px rgba(45, 55, 105, 0.14),
  0 4px 12px -6px rgba(45, 55, 105, 0.08);
--ring-hair: inset 0 0 0 1px rgba(12, 18, 34, 0.06);
--ring-hair-strong: inset 0 0 0 1px rgba(12, 18, 34, 0.10);
```

### 5.5 动效曲线与时长

```css
--ease-out-expo: cubic-bezier(0.16, 1, 0.3, 1);
--ease-spring:   cubic-bezier(0.32, 0.72, 0, 1);
--dur-reveal: 800ms;
--dur-hover:  400ms;
--dur-nav:    500ms;
--stagger:    70ms;
```

```css
@media (prefers-reduced-motion: reduce) {
  *, *::before, *::after {
    animation-duration: 0.01ms !important;
    animation-iteration-count: 1 !important;
    transition-duration: 0.01ms !important;
    scroll-behavior: auto !important;
  }
  .reveal { opacity: 1 !important; transform: none !important; filter: none !important; }
}
```

---

## 六、落地页内容结构

1. **Fluid Island 导航** - 浮动玻璃药丸；锚点 + 右侧「进入控制台」（button-in-button 箭头）。
2. **Hero** - Editorial Split：左文案 + 右 Console 玻璃预览；mesh 光晕底。
3. **能力 Bento** - 非对称网格展示核心能力（见 §8.2）。
4. **How it works** - 「感知 → 认知 → 执行」三步纵深（轻 Z 轴，桌面可微叠）。
5. **信任/数据条** - 克制指标；**禁止假 99.99%**；用诚实文案或静态产品事实。
6. **Footer CTA** - 大标题 + 进入控制台。

---

## 七、Signature Moment（产品专属 · 必须落地）

通用 SaaS 结构（Nav + Hero + Bento + Steps + Footer）只能到「精致」；要 Awwwards 记忆点，固定 **一个主签名 + 一个辅签名**：

### 主签名：Hero 右侧「Console 玻璃预览」

- Double-Bezel 外框 + 内层假控制台 UI（侧栏缩略 + 状态 chip + 待审数字）。
- 桌面：指针移动时 **极弱 3D tilt**（`rotateX/Y` ≤ 4deg，transform only）。
- 数据：静态示意即可（不必接 API）；视觉上像「真实产品的一瞥」。
- 移动端：取消 tilt，预览缩为 Hero 下方单卡。

### 辅签名：感知 → 认知 → 执行 纵深卷轴

- 三步不是并排三等分图标，而是 **编辑式分栏 + 序号 + 连接轨迹**。
- 滚动进入时 stagger 上浮；桌面允许轻微重叠与深度阴影。
- 文案贴 PersonaOS：外部信号 / 面具·记忆·做梦 / 任务·审批·路由。

### 明确不做（防散焦）

- 全页粒子系统、Lottie 大片、自动播放视频、强视差多层（性能与环境不稳）。

---

## 八、布局解剖

### 8.1 Fluid Island Nav

| 态 | 规格 |
|----|------|
| 默认 | `position: fixed; top: var(--l-nav-top); left:50%; translateX(-50%); width: max-content; max-width: calc(100% - 2*gutter)`；`backdrop-filter: blur(var(--l-nav-blur))`；`background: var(--l-surface-glass)`；pill；`--ring-hair` + 轻 shadow |
| scrolled（scrollY > 24） | 略缩 padding、阴影略加强、可选加 hairline |
| 桌面链接 | 能力 / 原理 / 进入控制台 |
| 移动 | hamburger → morph 为 X；全屏玻璃 overlay；链接 stagger fade-up |
| z-index | 系统层：nav = 40；overlay = 50；不写 9999 |

### 8.2 Hero（Editorial Split）

```
┌─ gutter ─┬──────────────── max 1180 ────────────────┬─ gutter ─┐
│          │  LEFT (~52%)          RIGHT (~48%)       │          │
│          │  eyebrow pill         Console glass      │          │
│          │  H1 clamp hero        preview (tilt)     │          │
│          │  sub 18-20            double-bezel       │          │
│          │  CTA primary+ghost                       │          │
│          │  mesh orbs behind (fixed/absolute, 不随正文 blur 滚动) │
└──────────┴──────────────────────────────────────────┴──────────┘
min-height: min(100dvh, 920px) - 不用 h-screen
```

**入场时间轴（mount）**

| t | 元素 | 动作 |
|---|------|------|
| 0ms | mesh 光晕 | opacity 0→1，1200ms |
| 80ms | eyebrow | fade-up 16px |
| 160ms | H1 | fade-up 24px + 可选轻微 blur 清除 |
| 280ms | 副标 | fade-up 16px |
| 360ms | CTA 组 | fade-up |
| 420ms | Console 预览 | fade-up 32px + scale 0.98→1 |

### 8.3 Capability Bento（12 栏桌面）

桌面 `grid-template-columns: repeat(12, 1fr); gap: 16-20px`：

| 卡 | span | 主题 | 一行说明方向 |
|----|------|------|--------------|
| A | 7×2 | 长期记忆与画像 | 关系热度、事实、召回可治理 |
| B | 5×1 | 做梦复盘 | 夜间洞察 → 待审 |
| C | 5×1 | 审批台 | 高风险动作人工闸门 |
| D | 4×1 | 多模型路由 | 提供方 + 能力 |
| E | 4×1 | AI 中转池 | 候选校验 / 熔断 |
| F | 4×1 | 任务运行时 | 状态机与事件时间线 |

- 每卡：**Double-Bezel**（外 shell p-1.5 + 内 core）。
- 图标：细线 lucide；标题 + 一行 body；hover：`translateY(-4px)` + shadow-card，**400ms spring**。
- 移动：`grid-cols-1`，顺序 A→B→C→D→E→F，gap-6，取消 span。

### 8.4 How it works

三步竖排或桌面左序号右内容：
1. **感知** - 信道、任务、外部身份
2. **认知** - 面具、记忆、做梦洞察
3. **执行** - 运行时、审批、模型/网关

桌面允许第二步卡片 `-2deg` 微倾；`<768px` 去旋转、去负 margin。

### 8.5 信任条

3-4 个指标，**诚实**：

- 示例（静态产品事实，可改）：「9+ 控制台能力域」「任务状态机全程可追踪」「Dream Insight 人工审核」「网关熔断与权重」
- 禁止：「99.99% 可用性」「全球节点」等无依据数字
- 若阶段后期要接真 API：仅展示「今日待审 / 运行中任务」等，失败则回退静态

### 8.6 Footer CTA

全宽浅 surface-2；大 H2 + 主 CTA；版权一行小字。

---

## 九、文案草案 v0（中文 · 可替换）

> 真实中文占位，非 lorem。主人可整段替换。

### 9.1 Hero

| 元素 | 草案 |
|------|------|
| Eyebrow | `PERSONA RUNTIME` · 有人格的智能体操作系统 |
| H1（主推） | 让智能体拥有记忆、分寸与睡前复盘 |
| H1 备选 A | 不只是调模型，而是经营一个会成长的人格运行时 |
| H1 备选 B | 从对话到执行：可审批、可记忆、可做梦 |
| 副标 | PersonaOS 把面具、长期记忆、任务运行时、审批闸门与多模型路由收成一套明亮可控的工作台。 |
| 主 CTA | 进入控制台 |
| 次 CTA | 看看它能做什么 →（锚点 `#capabilities`） |

### 9.2 导航

`能力` · `原理` · `进入控制台`

### 9.3 Bento 标题（短）

- 记忆与画像
- 做梦复盘
- 审批闸门
- 多模型路由
- AI 中转池
- 任务运行时

### 9.4 How it works

- 感知：接入任务与外部信号
- 认知：面具约束 + 记忆召回 + 梦境洞察
- 执行：运行、挂起、审批、路由

### 9.5 Footer

- 标题：准备好进入运行时了吗？
- CTA：打开控制台
- 小字：© PersonaOS · 本地控制台演示

---

## 十、动效与交互规格

### 10.1 逐段 choreography

| 段 | 触发 | 动作 | 时长 / 备注 |
|----|------|------|-------------|
| Hero load | mount | §8.2 时间轴 | expo-out |
| Nav | scrollY>24 | 缩垫、加阴影 | 500ms spring |
| Bento 卡 | IO ≥12% | fade-up 20px，stagger 70ms | 800ms |
| How steps | IO | 依次 fade-up | 800ms |
| CTA hover | pointer fine | magnetic 位移 ≤8px；active scale 0.98 | 400ms |
| CTA 箭头圆 | group-hover | translate 对角 + scale 1.05 | button-in-button |
| Console 预览 | pointer | tilt ≤4deg | 仅桌面 |
| 移动菜单 | click | hamburger→X；overlay；链接 stagger | skill 标准 |
| reduced-motion | media | 全部瞬时到位，无 magnetic/tilt | 必须测 |

### 10.2 组件必须项

- **Button-in-Button**：主 CTA 文字 + 内嵌圆形箭头（非裸箭头）。
- **Double-Bezel**：Bento、Console 预览、重要面板。
- **Focus**：键盘可见 focus-ring（`outline: 2px solid var(--l-accent); offset 3px`）。
- **触控目标** ≥ 44px（移动导航项）。

### 10.3 性能守卫（skill §6）

- 只动画 `transform` / `opacity`（可短暂 `filter: blur` 仅用于入场且元素小）。
- `backdrop-blur` **仅** fixed/sticky（nav、overlay）。
- 禁止对滚动大容器做 blur/noise；noise 若用则 `position: fixed; pointer-events: none`。
- 不用 `h-screen` 做整屏段，用 `min-h-[100dvh]`。

---

## 十一、反模式黑名单与终检

### 11.1 Absolute Zero（出现即失败）

- 字体：Inter / Roboto / Arial / Open Sans 作主展示
- 图标：粗描边
- 阴影：`rgba(0,0,0,0.3)` 硬投影；纯灰 1px 廉价边框铺满
- 布局：顶栏贴死全宽粘性条；三等分对称「功能卡片」无留白
- 动效：`linear` / `ease-in-out` 默认；元素无入场直接蹦出
- 色：Stripe `#635bff` 原色、紫粉 AI 网格滤镜、满屏 glow pulse

### 11.2 交付前 Checklist

- [ ] Variance：Soft Structuralism + Bento + Editorial Hero 已体现
- [ ] 主签名 Console 玻璃预览存在且移动端降级正确
- [ ] 所有主卡 Double-Bezel
- [ ] CTA button-in-button
- [ ] section 纵向呼吸 ≥ 约 py-24 量级
- [ ] 自定义 cubic-bezier，无 linear/ease-in-out
- [ ] scroll reveal 经 IO，无 scroll 刷 layout
- [ ] `<768px` 单列、`w-full`、合理 gutter
- [ ] `prefers-reduced-motion` 生效
- [ ] blur 仅 fixed/sticky
- [ ] 空 hash → Landing；`#overview` → 控制台；title 切换正确
- [ ] 整体观感：$150k agency，而非「模板换字体」

### 11.3 截图三档（每阶段）

1. 桌面 1440 × Hero 首屏
2. 桌面 1440 × Bento + How
3. 移动 390 × 首屏 + 菜单展开

---

## 十二、分期实现（按风险验证，提交需授权）

| 阶段 | 交付 | 验收 |
|------|------|------|
| **1** | hash 真实分支 + `landing/` 空壳 + token 入 `landing.css` + 系统字体 + Hero 静态（可无满动效） | build 过；`/` 见 Landing；`#overview` 控制台；截图 Hero |
| **2** | Fluid Island 两态 + Hero 入场时间轴 + mesh + CTA button-in-button + Console 预览静态 | 动效流畅；reduced-motion 抽检 |
| **3** | Bento 12 栏 + IO stagger + hover 浮起 | 移动单列；无 layout 动画 |
| **4** | How it works + 信任条 + Footer CTA + 移动菜单 morph | 全文案 v0；锚点滚动 |
| **5** | §十一 终检 + 性能扫一眼 + 微调色/间距 + title/meta | 三档截图；主人主观「够不够惊艳」 |

**回滚**：Landing 独立目录；出问题删分支判断即可回到纯控制台。

---

## 十三、风险

1. **历史文件工具异常**
   - 对策：若再次观察到异常，针对受影响文件读回并运行相关构建；正常验证遵循根目录 `AGENTS.md`，提交需有任务授权。
2. **字体 CDN 失败**
   - 对策：阶段 1 默认系统栈。
3. **动效性能**
   - 对策：§10.3；blur 限 fixed；IO 不用 scroll 狂监听。
4. **「极致好看」主观**
   - 对策：每阶段看真机渲染再调，不一次做完锁死。
5. **hash 空值与 zustand 默认 view 冲突**
   - 对策：§3.3 显式 `if (!hash) Landing`，不依赖 activeView 默认值。

---

## 十四、本轮交付

- [x] 本计划文件（**v2**：挂载真逻辑、Persona 色、Signature、壳层、文案、动效表、黑名单、分期）
- [x] 设计 token 定义（§五，实现阶段写入 `landing.css`）
- [ ] 页面代码 - **未开始**；按 §十二 阶段 1 起，任务范围已经授权时持续推进

---

## 十五、阶段 1 开工清单（下一会话直接用）

1. 改 `App.tsx` 顶层：空 hash → `<Landing />`，`hashchange` + `document.title`
2. 建 `frontend/src/landing/Landing.tsx` + `landing.css`（写入 §五 token）
3. Hero 静态：eyebrow + H1 主推句 + 副标 + 双 CTA + 右侧 Double-Bezel 占位预览
4. `vite build` + 打开 `/` 与 `/#overview` 各验一次
5. 提交按任务授权和仓库协作约定执行，不是阶段验收的固定步骤。

---

*v2 相对 v1：修正挂载假设；去 Stripe 原色；锁定 Variance 与 Signature；补壳层/Bento/时间轴/文案/终检与阶段 1 清单。*
