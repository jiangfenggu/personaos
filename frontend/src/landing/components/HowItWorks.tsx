import { useInView } from '../hooks/useInView';

const steps = [
  {
    num: '01',
    title: '入口与安全',
    body: '微信消息或控制台指令进入系统后，先过三道关：Prompt 注入检测、信任白名单、金融类强制审批。不过关的请求不会进入调度。',
    tags: ['SecurityFilter', '白名单', '金融必审']
  },
  {
    num: '02',
    title: '调度与决策',
    body: '运行时按生命周期管理任务：常驻、长任务快照恢复、即时插队。认知内核先规则、再价值评分、再经验检索——能零 token 解决就不烧模型。',
    tags: ['状态机', '规则优先', '程序记忆']
  },
  {
    num: '03',
    title: '专职执行与回流',
    body: '社交 / 内容 / 研究 / 执行 Agent 分工；L1–L3 分级执行器隔离权限。结果写回记忆与复盘，规则变更要你确认，支持回滚。',
    tags: ['四 Agent', 'L1/L2/L3', '先审后用']
  }
];

export function HowItWorks() {
  const [secRef, secIn] = useInView<HTMLElement>({ threshold: 0.08, rootMargin: '0px 0px -6% 0px' });
  const [headRef, headIn] = useInView<HTMLDivElement>();

  return (
    <section
      id="how"
      ref={secRef}
      className={`landing-section section-how ${secIn ? 'is-lit' : ''}`}
      aria-labelledby="how-title"
    >
      <div className="section-wash" aria-hidden />
      <div className="landing-shell">
        <div className={`section-head reveal ${headIn ? 'is-in' : ''}`} ref={headRef}>
          <div className="l-eyebrow">How it runs</div>
          <h2 id="how-title">从指令到执行，全程可挂起</h2>
          <p>
            真正的运行时是进程调度，不是一次性脚本。关键路径永远能停在 SUSPENDED，等你一句话再走。
          </p>
        </div>

        <div className="how-steps">
          {steps.map((step, index) => (
            <HowStep key={step.num} step={step} delay={index * 110} />
          ))}
        </div>
      </div>
    </section>
  );
}

function HowStep({
  step,
  delay
}: {
  step: (typeof steps)[number];
  delay: number;
}) {
  const [ref, inView] = useInView<HTMLDivElement>();
  return (
    <div
      ref={ref}
      className={`how-step-shell reveal ${inView ? 'is-in' : ''}`}
      style={{ transitionDelay: inView ? `${delay}ms` : '0ms' }}
    >
      <article className="how-step">
        <div className="how-num" aria-hidden>
          {step.num}
        </div>
        <div>
          <h3>{step.title}</h3>
          <p>{step.body}</p>
          <div className="how-tags">
            {step.tags.map((tag) => (
              <span key={tag}>{tag}</span>
            ))}
          </div>
        </div>
      </article>
    </div>
  );
}
