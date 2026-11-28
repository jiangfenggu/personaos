import { useCallback, useEffect, useRef, useState, type PointerEvent as ReactPointerEvent } from 'react';
import {
  Bot,
  BrainCircuit,
  Database,
  Layers3,
  LayoutGrid,
  Network,
  Server,
  ShieldCheck,
  UserRound,
  Workflow,
  type LucideIcon
} from 'lucide-react';
import { useInView } from '../hooks/useInView';

type ModuleCard = {
  id: string;
  icon: LucideIcon;
  title: string;
  kicker: string;
  body: string;
  points: string[];
  art: 'orbit' | 'shield' | 'flow' | 'brain' | 'agents' | 'layers' | 'nodes' | 'memory' | 'infra' | 'overview';
  accent: string;
};

const modules: ModuleCard[] = [
  {
    id: 'overview',
    icon: LayoutGrid,
    title: '架构总览',
    kicker: 'Overview',
    body: '九个模块围着主人运转：入口与安全、运行时与认知、专职 Agent 与分级执行、MCP 与记忆、基础设施与成本路由。',
    points: ['以你为中心', '进程生命周期', '高权限必审', '开放 MCP'],
    art: 'overview',
    accent: '#8b7cff'
  },
  {
    id: 'owner',
    icon: UserRound,
    title: '主人入口',
    kicker: '01 · Owner',
    body: '微信自然语言、控制台观测与复盘、定时任务自动触发。草稿用 y / n / e 确认；金融与发布主动推审批。',
    points: ['微信指挥', '控制台观测', '定时任务'],
    art: 'orbit',
    accent: '#7c6cff'
  },
  {
    id: 'security',
    icon: ShieldCheck,
    title: '安全层三道关',
    kicker: '02 · Security',
    body: '注入检测 → 白名单 → 金融强制审批，顺序不可颠倒。第一关规则引擎零 token，拦截群消息攻击路径。',
    points: ['注入检测', '白名单', '金融必审'],
    art: 'shield',
    accent: '#2ee6d6'
  },
  {
    id: 'runtime',
    icon: Workflow,
    title: '运行时内核',
    kicker: '03 · Runtime',
    body: '常驻 / 长任务 / 即时三类进程。状态机 QUEUED → RUNNING → SUSPENDED → DONE，高风险可挂起等你一句话恢复。',
    points: ['可挂起', '快照续跑', '即时插队'],
    art: 'flow',
    accent: '#5a9dff'
  },
  {
    id: 'cognition',
    icon: BrainCircuit,
    title: '认知内核',
    kicker: '04 · Cognition',
    body: '规则匹配 → 价值评分 → 经验检索。能零 token 解决就不烧模型；结果写回程序记忆，变更需你确认。',
    points: ['规则优先', '价值评分', '经验复用'],
    art: 'brain',
    accent: '#9b8cff'
  },
  {
    id: 'agents',
    icon: Bot,
    title: '四专职 Agent',
    kicker: '05 · Agents',
    body: '社交 / 内容 / 研究 / 执行各司其职。决策中立；社交输出才做风格格式化，不向其他模块暴露。',
    points: ['社交', '内容', '研究', '执行'],
    art: 'agents',
    accent: '#6ad8ff'
  },
  {
    id: 'exec',
    icon: Layers3,
    title: '分级执行器',
    kicker: '06 · Executor',
    body: 'L1 只读沙箱自动跑；L2 受控需预授权或草稿；L3 支付与删改每次强制挂起审批。权限隔离，互不共用。',
    points: ['L1 只读', 'L2 受控', 'L3 必审'],
    art: 'layers',
    accent: '#ff9a6a'
  },
  {
    id: 'mcp',
    icon: Network,
    title: 'MCP Skill 层',
    kicker: '07 · MCP',
    body: '对齐 Model Context Protocol：本地 / 远程 / 自建 Server 统一注册与调用，对接开放生态。',
    points: ['本地', '远程', '统一调用'],
    art: 'nodes',
    accent: '#5ad1c5'
  },
  {
    id: 'memory',
    icon: Database,
    title: '可进化记忆',
    kicker: '08 · Memory',
    body: '工作 / 情节 / 语义 / 程序记忆分层。夜间合并与遗忘；假设规则确认后才入库，支持回滚。',
    points: ['分层记忆', '夜间进化', '可回滚'],
    art: 'memory',
    accent: '#c4a0ff'
  },
  {
    id: 'infra',
    icon: Server,
    title: '基础设施与成本',
    kicker: '09 · Infra',
    body: 'PostgreSQL / Chroma / Redis / MinIO。Token 按优先级路由，本地模型优先，月均可控。',
    points: ['本地优先', '规则路由', '成本池'],
    art: 'infra',
    accent: '#8fb4ff'
  }
];

const STACK_DEPTH = 4;
const Y_STEP = 54;
const SCALE_STEP = 0.11;
const X_FAN = 24;
const ROT_FAN = 3.4;

type ArtBootPhase = 'dormant' | 'booting' | 'booted';

function CardArt({
  art,
  accent,
  bootPhase
}: {
  art: ModuleCard['art'];
  accent: string;
  bootPhase: ArtBootPhase;
}) {
  return (
    <div
      className={`swipe-art art-${art} is-${bootPhase}`}
      style={{ ['--art' as string]: accent }}
      aria-hidden
    >
      <div className="swipe-art-glow" />
      <div className="swipe-art-grid" />
      {art === 'overview' && (
        <svg viewBox="0 0 200 140" className="swipe-art-svg">
          <circle className="art-core-ring" cx="100" cy="70" r="18" fill="none" stroke="currentColor" strokeWidth="1.4" opacity="0.9" />
          <circle className="art-core-dot" cx="100" cy="70" r="6" fill="currentColor" opacity="0.95" />
          {[0, 60, 120, 180, 240, 300].map((deg) => {
            const a = (deg * Math.PI) / 180;
            const x = 100 + Math.cos(a) * 48;
            const y = 70 + Math.sin(a) * 36;
            return (
              <g
                className="art-overview-branch"
                key={deg}
                style={{
                  ['--dx' as string]: `${100 - x}px`,
                  ['--dy' as string]: `${70 - y}px`,
                  ['--i' as string]: deg / 60
                }}
              >
                <line className="art-link" x1="100" y1="70" x2={x} y2={y} stroke="currentColor" strokeWidth="1" opacity="0.45" />
                <circle className="art-node" cx={x} cy={y} r="5" fill="currentColor" opacity="0.75" />
              </g>
            );
          })}
        </svg>
      )}
      {art === 'orbit' && (
        <svg viewBox="0 0 200 140" className="swipe-art-svg">
          <ellipse className="art-orbit art-orbit-wide" cx="100" cy="70" rx="70" ry="28" fill="none" stroke="currentColor" strokeWidth="1.2" opacity="0.35" />
          <ellipse className="art-orbit art-orbit-tall" cx="100" cy="70" rx="48" ry="48" fill="none" stroke="currentColor" strokeWidth="1.2" opacity="0.5" />
          <circle className="art-orbit-core" cx="100" cy="70" r="10" fill="currentColor" />
          <circle className="art-satellite art-satellite-a" cx="148" cy="70" r="6" fill="currentColor" opacity="0.85" />
          <circle className="art-satellite art-satellite-b" cx="70" cy="38" r="4" fill="currentColor" opacity="0.65" />
        </svg>
      )}
      {art === 'shield' && (
        <svg viewBox="0 0 200 140" className="swipe-art-svg">
          <path
            className="art-shield-shell"
            d="M100 18 L158 38 V72 C158 102 132 120 100 128 C68 120 42 102 42 72 V38 Z"
            fill="none"
            stroke="currentColor"
            strokeWidth="1.6"
          />
          <path className="art-shield-check" d="M78 72 L94 88 L128 54" fill="none" stroke="currentColor" strokeWidth="2.2" strokeLinecap="round" strokeLinejoin="round" />
          <line className="art-shield-signal art-shield-signal-left" x1="52" y1="48" x2="70" y2="48" stroke="currentColor" strokeWidth="1" opacity="0.4" />
          <line className="art-shield-signal art-shield-signal-right" x1="130" y1="48" x2="148" y2="48" stroke="currentColor" strokeWidth="1" opacity="0.4" />
        </svg>
      )}
      {art === 'flow' && (
        <svg viewBox="0 0 200 140" className="swipe-art-svg">
          {[28, 58, 88, 118].map((y, i) => (
            <g className="art-flow-rail" key={y} style={{ ['--i' as string]: i, ['--rail-y' as string]: `${70 - y}px`, ['--node-x' as string]: `${100 - (50 + i * 28)}px` }}>
              <rect className="art-flow-track" x="36" y={y - 10} width="128" height="20" rx="10" fill="none" stroke="currentColor" strokeWidth="1.2" opacity={0.35 + i * 0.12} />
              <circle className="art-flow-node" cx={50 + i * 28} cy={y} r="4" fill="currentColor" opacity={0.55 + i * 0.1} />
            </g>
          ))}
          <path className="art-flow-route" d="M54 28 C90 48, 110 68, 146 118" fill="none" stroke="currentColor" strokeWidth="1.4" opacity="0.55" />
        </svg>
      )}
      {art === 'brain' && (
        <svg viewBox="0 0 200 140" className="swipe-art-svg">
          <path
            className="art-brain-shell"
            d="M78 40 C62 40 52 54 56 68 C44 72 42 90 56 98 C58 112 74 118 88 110 C96 118 112 118 120 108 C136 114 150 102 146 86 C158 78 156 58 140 54 C138 38 118 32 104 42 C96 34 84 34 78 40 Z"
            fill="none"
            stroke="currentColor"
            strokeWidth="1.5"
          />
          <path className="art-brain-core" d="M88 58 C96 66 96 78 88 88 M112 58 C104 66 104 78 112 88 M100 52 V96" fill="none" stroke="currentColor" strokeWidth="1.2" opacity="0.55" />
        </svg>
      )}
      {art === 'agents' && (
        <svg viewBox="0 0 200 140" className="swipe-art-svg">
          {[
            [60, 48],
            [140, 48],
            [60, 98],
            [140, 98]
          ].map(([x, y], i) => (
            <g
              className="art-agent"
              key={`${x}-${y}`}
              style={{
                ['--dx' as string]: `${100 - x}px`,
                ['--dy' as string]: `${70 - y}px`,
                ['--i' as string]: i
              }}
            >
              <rect className="art-agent-frame" x={x - 18} y={y - 14} width="36" height="28" rx="8" fill="none" stroke="currentColor" strokeWidth="1.3" />
              <circle className="art-agent-avatar" cx={x} cy={y - 2} r="4" fill="currentColor" opacity="0.8" />
            </g>
          ))}
          <line className="art-agent-link" x1="78" y1="48" x2="122" y2="48" stroke="currentColor" strokeWidth="1" opacity="0.4" />
          <line className="art-agent-link" x1="78" y1="98" x2="122" y2="98" stroke="currentColor" strokeWidth="1" opacity="0.4" />
          <line className="art-agent-link" x1="60" y1="62" x2="60" y2="84" stroke="currentColor" strokeWidth="1" opacity="0.4" />
          <line className="art-agent-link" x1="140" y1="62" x2="140" y2="84" stroke="currentColor" strokeWidth="1" opacity="0.4" />
        </svg>
      )}
      {art === 'layers' && (
        <svg viewBox="0 0 200 140" className="swipe-art-svg">
          {[0, 1, 2].map((i) => (
            <path
              className="art-layer"
              key={i}
              style={{ ['--i' as string]: i, ['--layer-y' as string]: `${(1 - i) * 22}px` }}
              d={`M40 ${48 + i * 22} L100 ${28 + i * 22} L160 ${48 + i * 22} L100 ${68 + i * 22} Z`}
              fill="none"
              stroke="currentColor"
              strokeWidth="1.4"
              opacity={0.45 + i * 0.2}
            />
          ))}
        </svg>
      )}
      {art === 'nodes' && (
        <svg viewBox="0 0 200 140" className="swipe-art-svg">
          {[
            [48, 40],
            [100, 28],
            [152, 40],
            [64, 88],
            [136, 88],
            [100, 112]
          ].map(([x, y], i, arr) => (
            <g
              className="art-network-branch"
              key={`${x}-${y}`}
              style={{
                ['--dx' as string]: `${100 - x}px`,
                ['--dy' as string]: `${70 - y}px`,
                ['--i' as string]: i
              }}
            >
              <circle className="art-network-node" cx={x} cy={y} r="6" fill="currentColor" opacity={0.55 + (i % 3) * 0.12} />
              {i < arr.length - 1 ? (
                <line className="art-network-link" x1={x} y1={y} x2={arr[i + 1][0]} y2={arr[i + 1][1]} stroke="currentColor" strokeWidth="1" opacity="0.35" />
              ) : null}
            </g>
          ))}
          <line className="art-network-link" x1="48" y1="40" x2="64" y2="88" stroke="currentColor" strokeWidth="1" opacity="0.3" />
          <line className="art-network-link" x1="152" y1="40" x2="136" y2="88" stroke="currentColor" strokeWidth="1" opacity="0.3" />
        </svg>
      )}
      {art === 'memory' && (
        <svg viewBox="0 0 200 140" className="swipe-art-svg">
          {[36, 64, 92].map((y, i) => (
            <g className="art-memory-tier" key={y} style={{ ['--i' as string]: i, ['--tier-y' as string]: `${92 - y}px` }}>
              <ellipse className="art-memory-rim" cx="100" cy={y} rx="52" ry="14" fill="none" stroke="currentColor" strokeWidth="1.3" opacity={0.4 + i * 0.18} />
              <path className="art-memory-wall" d={`M48 ${y} V${y + 22} C48 ${y + 34} 152 ${y + 34} 152 ${y + 22} V${y}`} fill="none" stroke="currentColor" strokeWidth="1.2" opacity={0.35 + i * 0.15} />
            </g>
          ))}
        </svg>
      )}
      {art === 'infra' && (
        <svg viewBox="0 0 200 140" className="swipe-art-svg">
          {[40, 70, 100].map((y, i) => (
            <g className="art-server" key={y} style={{ ['--i' as string]: i, ['--server-y' as string]: `${70 - y}px` }}>
              <rect className="art-server-frame" x="44" y={y - 12} width="112" height="24" rx="6" fill="none" stroke="currentColor" strokeWidth="1.3" opacity={0.45 + i * 0.15} />
              <circle className="art-server-led art-server-led-primary" cx="62" cy={y} r="3.5" fill="currentColor" opacity="0.7" />
              <circle className="art-server-led art-server-led-secondary" cx="78" cy={y} r="3.5" fill="currentColor" opacity="0.45" />
              <rect className="art-server-meter" x="104" y={y - 4} width="36" height="8" rx="2" fill="currentColor" opacity="0.25" />
            </g>
          ))}
        </svg>
      )}
    </div>
  );
}

function stackPose(depth: number, promote: number) {
  const d = Math.max(0, depth - promote);
  const fan = Math.min(d, 3);
  const side = fan % 2 === 0 ? -1 : 1;
  return {
    x: side * fan * X_FAN * 0.42,
    y: d * Y_STEP,
    scale: Math.max(0.68, 1 - d * SCALE_STEP),
    rot: side * fan * ROT_FAN * 0.55,
    opacity: Math.max(0.34, 1 - d * 0.18)
  };
}

export function CapabilityBento() {
  const [secRef, secIn] = useInView<HTMLElement>({ threshold: 0.08, rootMargin: '0px 0px -6% 0px' });
  const [ref, inView] = useInView<HTMLDivElement>();
  const stageRef = useRef<HTMLDivElement>(null);
  const [index, setIndex] = useState(0);
  const [dragX, setDragX] = useState(0);
  const [dragging, setDragging] = useState(false);
  const [exit, setExit] = useState<{ dir: number; from: number } | null>(null);
  const [artActivation, setArtActivation] = useState<{ cardId: string; run: number; phase: ArtBootPhase } | null>(null);
  const activationTimerRef = useRef<number | null>(null);
  const activationRunRef = useRef(0);
  const dragRef = useRef({ active: false, startX: 0, startY: 0, x: 0, locked: false });
  const total = modules.length;

  const wrapIndex = useCallback((i: number) => ((i % total) + total) % total, [total]);

  const activateIndex = useCallback((rawIndex: number) => {
    const nextIndex = wrapIndex(rawIndex);
    const run = activationRunRef.current + 1;
    activationRunRef.current = run;
    if (activationTimerRef.current !== null) window.clearTimeout(activationTimerRef.current);

    setIndex(nextIndex);
    setArtActivation({ cardId: modules[nextIndex].id, run, phase: 'booting' });
    activationTimerRef.current = window.setTimeout(() => {
      setArtActivation((current) => current?.run === run ? { ...current, phase: 'booted' } : current);
      activationTimerRef.current = null;
    }, 3200);
  }, [wrapIndex]);

  useEffect(() => () => {
    if (activationTimerRef.current !== null) window.clearTimeout(activationTimerRef.current);
  }, []);

  const finishDrag = useCallback(() => {
    const d = dragRef.current;
    if (!d.active && !dragging) return;
    d.active = false;
    setDragging(false);
    const width = stageRef.current?.offsetWidth ?? 720;
    const threshold = Math.max(72, width * 0.16);
    const x = d.x;

    if (x < -threshold) {
      setExit({ dir: -1, from: index });
      setDragX(0);
      d.x = 0;
      window.setTimeout(() => {
        activateIndex(index + 1);
        setExit(null);
      }, 300);
      return;
    }
    if (x > threshold) {
      setExit({ dir: 1, from: index });
      setDragX(0);
      d.x = 0;
      window.setTimeout(() => {
        activateIndex(index - 1);
        setExit(null);
      }, 300);
      return;
    }
    setDragX(0);
    d.x = 0;
  }, [activateIndex, dragging, index]);

  useEffect(() => {
    const onMove = (e: PointerEvent) => {
      const d = dragRef.current;
      if (!d.active) return;
      const dx = e.clientX - d.startX;
      const dy = e.clientY - d.startY;
      if (!d.locked) {
        if (Math.abs(dx) < 6 && Math.abs(dy) < 6) return;
        if (Math.abs(dy) > Math.abs(dx) * 1.15) {
          d.active = false;
          setDragging(false);
          setDragX(0);
          d.x = 0;
          return;
        }
        d.locked = true;
      }
      d.x = dx;
      setDragX(dx);
      e.preventDefault();
    };
    const onUp = () => {
      if (!dragRef.current.active && !dragging) return;
      finishDrag();
    };
    window.addEventListener('pointermove', onMove, { passive: false });
    window.addEventListener('pointerup', onUp);
    window.addEventListener('pointercancel', onUp);
    return () => {
      window.removeEventListener('pointermove', onMove);
      window.removeEventListener('pointerup', onUp);
      window.removeEventListener('pointercancel', onUp);
    };
  }, [dragging, finishDrag]);

  const onPointerDown = (e: ReactPointerEvent<HTMLDivElement>) => {
    if (e.button !== 0 || exit) return;
    dragRef.current = {
      active: true,
      startX: e.clientX,
      startY: e.clientY,
      x: 0,
      locked: false
    };
    setDragging(true);
    setDragX(0);
  };

  const width = stageRef.current?.offsetWidth ?? 720;
  const progress = Math.max(-1, Math.min(1, dragX / Math.max(180, width * 0.28)));
  const absP = Math.abs(progress);
  const goingNext = exit?.dir === -1 || progress < 0;
  const goingPrev = exit?.dir === 1 || progress > 0;
  const promote = exit ? 1 : goingNext ? absP : goingPrev ? absP * 0.35 : absP * 0.12;

  type Layer = {
    card: ModuleCard;
    depth: number;
    key: string;
    role: 'front' | 'stack' | 'exit' | 'incoming';
  };

  const layers: Layer[] = [];

  if (exit) {
    layers.push({
      card: modules[exit.from],
      depth: 0,
      key: `exit-${exit.from}`,
      role: 'exit'
    });
    if (exit.dir < 0) {
      for (let d = 0; d < Math.min(STACK_DEPTH, total); d++) {
        const i = wrapIndex(exit.from + 1 + d);
        layers.push({
          card: modules[i],
          depth: d,
          key: `after-next-${d}-${i}`,
          role: d === 0 ? 'front' : 'stack'
        });
      }
    } else {
      const previousIndex = wrapIndex(exit.from - 1);
      layers.push({
        card: modules[previousIndex],
        depth: 0,
        key: `after-prev-${previousIndex}`,
        role: 'incoming'
      });
      for (let d = 0; d < Math.min(STACK_DEPTH - 1, total - 1); d++) {
        const i = wrapIndex(exit.from + d);
        layers.push({
          card: modules[i],
          depth: d + 1,
          key: `after-prev-stack-${d}-${i}`,
          role: 'stack'
        });
      }
    }
  } else {
    if (goingPrev) {
      const previousIndex = wrapIndex(index - 1);
      layers.push({
        card: modules[previousIndex],
        depth: 0,
        key: `incoming-${previousIndex}`,
        role: 'incoming'
      });
    }
    for (let d = 0; d < Math.min(STACK_DEPTH, total); d++) {
      const i = wrapIndex(index + d);
      layers.push({
        card: modules[i],
        depth: d,
        key: `live-${d}-${i}`,
        role: d === 0 ? 'front' : 'stack'
      });
    }
  }

  return (
    <section
      id="capabilities"
      ref={secRef}
      className={`landing-section swipe-section section-caps ${secIn ? 'is-lit' : ''}`}
      aria-labelledby="cap-title"
    >
      <div className="section-wash" aria-hidden />
      <div className="landing-shell">
        <div className={`section-head reveal ${inView ? 'is-in' : ''}`} ref={ref}>
          <div className="l-eyebrow">Architecture</div>
          <h2 id="cap-title">九大模块</h2>
          <p>按住卡片左右拖动，翻看整套架构。</p>
        </div>

        <div
          className={`swipe-deck reveal-deck ${secIn ? 'is-in' : ''} ${dragging ? 'is-dragging' : ''} ${exit ? 'is-exiting' : ''}`}
          ref={stageRef}
          onPointerDown={onPointerDown}
        >
          <div className="swipe-stack">
            {layers
              .slice()
              .reverse()
              .map(({ card, depth, key, role }) => {
                const Icon = card.icon;
                let x = 0;
                let y = 0;
                let scale = 1;
                let rot = 0;
                let opacity = 1;

                if (role === 'exit') {
                  const dir = exit?.dir ?? -1;
                  x = dir * width * 0.78;
                  y = 36;
                  rot = dir * 16;
                  scale = 0.92;
                  opacity = 0;
                } else if (role === 'incoming') {
                  const p = exit ? 1 : absP;
                  x = -width * 0.55 * (1 - p) + dragX * 0.08;
                  y = 18 * (1 - p);
                  rot = -10 * (1 - p);
                  scale = 0.94 + 0.06 * p;
                  opacity = 0.55 + 0.45 * p;
                } else if (role === 'front') {
                  if (exit && exit.dir < 0) {
                    const pose = stackPose(0, 1);
                    x = pose.x;
                    y = pose.y;
                    scale = pose.scale;
                    rot = pose.rot;
                    opacity = 1;
                  } else {
                    x = dragX;
                    y = absP * 14;
                    rot = progress * 12;
                    scale = 1 - absP * 0.05;
                    opacity = 1 - absP * 0.12;
                  }
                } else {
                  const pose = stackPose(depth, goingNext ? promote : absP * 0.1);
                  x = pose.x;
                  y = pose.y;
                  scale = pose.scale;
                  rot = pose.rot;
                  opacity = pose.opacity;
                }

                const isFrontVisual = role === 'front' || role === 'exit' || role === 'incoming';

                return (
                  <article
                    key={key}
                    className={isFrontVisual ? 'swipe-card is-front' : 'swipe-card is-stack'}
                    style={{
                      zIndex: role === 'exit' ? 80 : role === 'incoming' ? 70 : 40 - depth,
                      transform: `translate3d(${x}px, ${y}px, 0) rotate(${rot}deg) scale(${scale})`,
                      opacity,
                      ['--card-accent' as string]: card.accent,
                      transition:
                        dragging && (role === 'front' || role === 'incoming')
                          ? 'none'
                          : dragging
                            ? 'transform 50ms linear, opacity 50ms linear'
                            : undefined
                    }}
                  >
                    <div className="swipe-card-edge" aria-hidden />
                    <div className="swipe-card-media">
                      <CardArt
                        key={`${card.id}-${role === 'front' && !exit && artActivation?.cardId === card.id ? artActivation.run : 'static'}`}
                        art={card.art}
                        accent={card.accent}
                        bootPhase={role === 'front' && !exit && artActivation?.cardId === card.id ? artActivation.phase : 'booted'}
                      />
                      <div className="swipe-card-index">
                        {String((role === 'exit' && exit ? exit.from : index) + 1).padStart(2, '0')}
                      </div>
                      <div className="swipe-card-orb" aria-hidden />
                    </div>
                    <div className="swipe-card-body">
                      <div className="swipe-card-top">
                        <div className="swipe-card-icon" aria-hidden>
                          <Icon size={18} strokeWidth={1.5} />
                        </div>
                        <span>{card.kicker}</span>
                      </div>
                      <h3>{card.title}</h3>
                      <p>{card.body}</p>
                      <ul className="swipe-card-tags">
                        {card.points.map((p) => (
                          <li key={p}>{p}</li>
                        ))}
                      </ul>
                      {role === 'front' && !exit ? (
                        <div className="swipe-card-hint">
                          <span>
                            {index + 1} / {total}
                          </span>
                          <em>按住拖动切换</em>
                        </div>
                      ) : null}
                    </div>
                  </article>
                );
              })}
          </div>

          <label
            className="swipe-progress"
            aria-label={`当前第 ${index + 1} 张，共 ${total} 张；滑动切换卡片`}
            onPointerDown={(event) => event.stopPropagation()}
          >
            <span className="swipe-progress-track" aria-hidden>
              <i style={{ width: `${((index + 1) / total) * 100}%` }} />
            </span>
            <input
              type="range"
              min="0"
              max={total - 1}
              step="1"
              value={index}
              onChange={(event) => {
                activateIndex(Number(event.target.value));
                setDragX(0);
                setExit(null);
              }}
            />
          </label>
        </div>
      </div>
    </section>
  );
}
