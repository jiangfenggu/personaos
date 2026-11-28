import { LandingCta } from './LandingCta';
import { scrollToLandingSection } from '../scroll';

type Props = {
  onEnterConsole: () => void;
};

export function Hero({ onEnterConsole }: Props) {
  return (
    <section className="landing-hero" aria-labelledby="hero-title">
      <div className="hero-raycast" aria-hidden>
        <span className="hero-ray-bloom" />
        <span className="hero-ray-core" />
        <span className="hero-ray-beam" />
        <span className="hero-ray-grid" />
        <span className="hero-ray-ring" />
      </div>

      <div className="landing-shell hero-layout">
        <div className="hero-copy hero-copy-solo">
          <div className="l-eyebrow hero-reveal hero-reveal-1">
            <span className="l-eyebrow-dot" aria-hidden />
            Personal Agent OS
          </div>
          <h1 id="hero-title" className="hero-title hero-reveal hero-reveal-2">
            <span className="title-line">以你为中心的</span>
            <span className="title-line title-grad">个人 Agent OS</span>
          </h1>
          <p className="hero-sub hero-reveal hero-reveal-3">
            微信指挥 · 三道安全关 · 进程调度 · 分级执行 · 成本可控
          </p>
          <div className="hero-actions hero-reveal hero-reveal-4">
            <LandingCta onClick={onEnterConsole}>打开控制台</LandingCta>
            <LandingCta variant="ghost" onClick={() => scrollToLandingSection('capabilities')}>
              系统架构
            </LandingCta>
          </div>
          <ul className="hero-pills hero-reveal hero-reveal-5" aria-label="核心能力">
            <li>安全过闸</li>
            <li>可挂起任务</li>
            <li>四 Agent</li>
            <li>L1–L3</li>
            <li>MCP</li>
          </ul>
        </div>

        <div className="hero-console hero-reveal hero-reveal-6" aria-hidden>
          <div className="hero-console-shell">
            <div className="hero-console-bar">
              <span className="hc-dot hc-r" />
              <span className="hc-dot hc-y" />
              <span className="hc-dot hc-g" />
              <span className="hc-title">PersonaOS · Runtime</span>
              <span className="hc-live">LIVE</span>
            </div>
            <div className="hero-console-body">
              <div className="hc-row">
                <span className="hc-badge ok">RUNNING</span>
                <span className="hc-label">微信指令 · 日程整理</span>
                <span className="hc-meta">L2</span>
              </div>
              <div className="hc-row">
                <span className="hc-badge wait">SUSPENDED</span>
                <span className="hc-label">支付审批 · 等待主人</span>
                <span className="hc-meta">HIGH</span>
              </div>
              <div className="hc-row">
                <span className="hc-badge idle">QUEUED</span>
                <span className="hc-label">定时巡检 · 22:00</span>
                <span className="hc-meta">L1</span>
              </div>
              <div className="hc-meters">
                <div className="hc-meter">
                  <span>安全闸</span>
                  <i style={{ width: '92%' }} />
                </div>
                <div className="hc-meter">
                  <span>成本池</span>
                  <i className="teal" style={{ width: '38%' }} />
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </section>
  );
}
