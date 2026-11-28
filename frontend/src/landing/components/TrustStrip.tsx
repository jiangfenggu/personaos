import { useInView } from '../hooks/useInView';

const items = [
  {
    title: '高权限从不自动',
    body: '支付、删改、系统配置：每次强制挂起，推送你审批，没有例外。'
  },
  {
    title: '规则变更可回滚',
    body: '行为规则与程序记忆版本化；候选规则确认后才入库，支持一键回滚。'
  },
  {
    title: '成本池按优先级路由',
    body: '本地模型优先，贵模型垫底。路由由规则表驱动，目标月均可控。'
  },
  {
    title: '决策保持中立',
    body: '规则、价值评分与经验检索驱动判断；社交输出才做风格格式化，不污染调度。'
  }
];

export function TrustStrip() {
  const [secRef, secIn] = useInView<HTMLElement>({ threshold: 0.08, rootMargin: '0px 0px -6% 0px' });
  const [ref, inView] = useInView<HTMLDivElement>();

  return (
    <section
      ref={secRef}
      className={`landing-section section-trust ${secIn ? 'is-lit' : ''}`}
      aria-labelledby="trust-title"
      style={{ paddingTop: 0 }}
    >
      <div className="section-wash" aria-hidden />
      <div className="landing-shell">
        <div className={`section-head reveal ${inView ? 'is-in' : ''}`} ref={ref}>
          <div className="l-eyebrow">Design principles</div>
          <h2 id="trust-title">写在架构里的约束</h2>
          <p>来自系统说明的产品事实，不是营销口号。</p>
        </div>

        <div className="trust-strip">
          {items.map((item, index) => (
            <TrustItem key={item.title} item={item} delay={index * 80} />
          ))}
        </div>
      </div>
    </section>
  );
}

function TrustItem({
  item,
  delay
}: {
  item: (typeof items)[number];
  delay: number;
}) {
  const [ref, inView] = useInView<HTMLDivElement>();
  return (
    <div
      ref={ref}
      className={`trust-item-shell reveal ${inView ? 'is-in' : ''}`}
      style={{ transitionDelay: inView ? `${delay}ms` : '0ms' }}
    >
      <div className="trust-item">
        <strong>{item.title}</strong>
        <span>{item.body}</span>
      </div>
    </div>
  );
}
