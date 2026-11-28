import { useInView } from '../hooks/useInView';
import { LandingCta } from './LandingCta';

type Props = {
  onEnterConsole: () => void;
};

export function FooterCta({ onEnterConsole }: Props) {
  const [secRef, secIn] = useInView<HTMLElement>({ threshold: 0.1, rootMargin: '0px 0px -4% 0px' });
  const [ref, inView] = useInView<HTMLDivElement>();

  return (
    <footer ref={secRef} className={`landing-footer section-footer ${secIn ? 'is-lit' : ''}`}>
      <div className="section-wash" aria-hidden />
      <div className="landing-shell">
        <div className={`footer-cta-box reveal ${inView ? 'is-in' : ''}`} ref={ref}>
          <div className="l-eyebrow">Console</div>
          <h2>打开控制台，看清系统在跑什么</h2>
          <p>任务状态、审批挂起、Agent 产出与复盘——都为「主人」准备，不是给路人演示的聊天窗。</p>
          <div className="footer-cta-actions">
            <LandingCta onClick={onEnterConsole}>打开控制台</LandingCta>
          </div>
        </div>
        <p className="footer-meta">© PersonaOS · 以你为中心的个人 Agent 操作系统</p>
      </div>
    </footer>
  );
}
