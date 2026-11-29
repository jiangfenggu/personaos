import { useEffect, useMemo, useState } from 'react';
import { useSubmissionKey } from './lib/useSubmissionKey';
import type { CSSProperties, ReactNode } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Activity,
  AppWindow,
  Bot,
  BrainCircuit,
  CheckCircle2,
  ChevronRight,
  CircleAlert,
  CircleDashed,
  Database,
  FileText,
  Gauge,
  GitBranch,
  Layers3,
  Menu,
  Library,
  MessageSquare,
  Moon,
  Network,
  PlayCircle,
  Plus,
  RefreshCw,
  Search,
  ShieldCheck,
  Sparkles,
  UserRound,
  Workflow,
  XCircle
} from 'lucide-react';
import {
  approveDreamInsight,
  approveToolCall,
  callMcpTool,
  createAiGatewayCandidate,
  deleteAiGatewayEndpoint,
  getHealth,
  getLatestContentPiece,
  getLatestDailyReview,
  getMcpStatus,
  ingestRag,
  listAiProviders,
  listAiGatewayCandidates,
  listAiGatewayEndpoints,
  listContentPieces,
  listDreamInsights,
  listExternalIdentities,
  listMcpTools,
  listMemoryItems,
  listMemoryRecallLogs,
  listPendingToolCalls,
  listPersonaMasks,
  listProfiles,
  listResearchReports,
  listTaskEvents,
  listTaskRuns,
  listTasks,
  promoteAiGatewayCandidate,
  produceContent,
  rejectDreamInsight,
  rejectToolCall,
  retryDreamAction,
  runDream,
  searchRag,
  updateAiGatewayEndpoint,
  updateMemoryStatus,
  validateAiGatewayCandidate
} from './lib/api';
import { useConsoleStore } from './lib/store';
import Landing from './landing/Landing';
import { ExecutionSubmit, HypothesisReview, ResearchTrigger, ToolRecovery } from './OperationsPanels';
import { ConsoleAccess, ConsoleSessionBoundary, ToolAccessHint, useConsoleSession } from './ConsoleSession';
import { RiskReviewPanel, DraftGovernance, TaskExplorer, PlansWorkspace, MemoryTracing, IdentityEditor, GraphWorkspace, ProactiveWorkspace, IndependentPublish, AssetWorkspace, OperationsWorkspace } from './AgentWorkbench';
import type {
  AiGatewayCandidate,
  AiGatewayCandidateInput,
  AiGatewayEndpoint,
  AiProvider,
  ApiProblem,
  ContentPiece,
  DreamInsight,
  ExternalIdentity,
  GatewayValidationResult,
  McpStatus,
  McpTool,
  McpToolResult,
  MemoryItem,
  MemoryProfile,
  MemoryRecallLog,
  PendingToolCall,
  PersonaMask,
  RagSearchResult,
  ResearchReport,
  TaskEvent,
  TaskItem,
  TaskStatus
} from './lib/types';

const navItems = [
  { id: 'plans', label: '目标与计划', icon: GitBranch },
  { id: 'overview', label: '系统概览', icon: AppWindow },
  { id: 'tasks', label: '任务流转', icon: Workflow },
  { id: 'approvals', label: '审批队列', icon: ShieldCheck },
  { id: 'masks', label: '人格面具', icon: Sparkles },
  { id: 'profiles', label: '用户画像', icon: UserRound },
  { id: 'memory', label: '记忆治理', icon: Database },
  { id: 'ai', label: 'AI 路由', icon: Bot },
  { id: 'gateways', label: '中转池', icon: Network },
  { id: 'dream', label: '梦境复盘', icon: Moon },
  { id: 'content', label: '内容生产', icon: FileText },
  { id: 'mcp', label: 'MCP 工具', icon: Layers3 },
  { id: 'rag', label: 'RAG 检索', icon: Library },
  { id: 'research', label: '每日复盘', icon: Gauge }
  ,{ id: 'knowledge', label: '知识关系', icon: Network }
  ,{ id: 'proactive', label: '主动建议', icon: BrainCircuit }
  ,{ id: 'assets', label: '媒体资产', icon: FileText }
  ,{ id: 'operations', label: '运行诊断', icon: Activity }
];

const viewMeta: Record<string, { eyebrow: string; title: string; description: string }> = {
  plans: {eyebrow: '目标执行',title: '目标与计划',description: '审核执行步骤，跟踪依赖与结果，确认可复用经验。'},
  knowledge: {eyebrow: '知识治理',title: '知识关系',description: '查看事实关系及其来源，审核候选推断。'},
  proactive: {eyebrow: '主动发现',title: '主动建议',description: '关注联系人与主题，决定哪些建议值得执行。'},
  assets: {eyebrow: '内容产物',title: '媒体资产',description: '校验并查看真实生成的本地视频。'},
  operations: {eyebrow: '运维',title: '运行诊断',description: '区分进程存活、依赖就绪与待恢复任务。'},
  overview: { eyebrow: '工作台', title: '系统概览', description: '先处理风险，再查看运行状态与最近产出。' },
  tasks: { eyebrow: '运行时', title: '任务流转', description: '检查任务状态、执行记录和事件时间线。' },
  approvals: { eyebrow: '主人决策', title: '审批队列', description: '集中处理暂停任务、工具调用和待审洞察。' },
  masks: { eyebrow: '身份上下文', title: '人格面具', description: '控制社交表达方式，不改变系统底层决策。' },
  profiles: { eyebrow: '身份上下文', title: '用户画像', description: '查看联系人、群组与主人的长期上下文。' },
  memory: { eyebrow: '记忆系统', title: '记忆治理', description: '审查事实、召回记录和外部身份映射。' },
  ai: { eyebrow: '智能运行', title: 'AI 路由', description: '查看模型能力、路由边界与当前可用性。' },
  gateways: { eyebrow: '智能运行', title: '中转池', description: '验证候选端点并维护生产路由策略。' },
  mcp: { eyebrow: '工具平面', title: 'MCP 工具', description: '发现、调用并审批外部工具能力。' },
  content: { eyebrow: '生成系统', title: '内容生产', description: '提交选题并跟踪脚本任务与最近产出。' },
  rag: { eyebrow: '知识系统', title: 'RAG 检索', description: '检索长期知识或写入新的可召回内容。' },
  dream: { eyebrow: '夜间维护', title: '梦境复盘', description: '从运行事实中审核系统归纳出的洞察。' },
  research: { eyebrow: '运行研究', title: '每日复盘', description: '阅读内部运行数据生成的复盘报告。' }
};

const statusMeta: Record<TaskStatus, { label: string; icon: typeof PlayCircle; tone: string }> = {
  QUEUED: { label: '排队', icon: CircleDashed, tone: 'queued' },
  READY: { label: '就绪', icon: CheckCircle2, tone: 'ready' },
  RUNNING: { label: '运行中', icon: PlayCircle, tone: 'running' },
  SUSPENDED: { label: '待审批', icon: CircleAlert, tone: 'suspended' },
  RESUMED: { label: '已恢复', icon: Activity, tone: 'resumed' },
  BLOCKED: { label: '阻塞', icon: CircleAlert, tone: 'blocked' },
  DONE: { label: '完成', icon: CheckCircle2, tone: 'done' },
  FAILED: { label: '失败', icon: XCircle, tone: 'failed' },
  ARCHIVED: { label: '归档', icon: Layers3, tone: 'archived' }
};

const flowOrder: TaskStatus[] = ['QUEUED', 'READY', 'RUNNING', 'SUSPENDED', 'RESUMED', 'DONE'];

const apiGroups = [
  { name: '任务运行', endpoints: ['GET /api/tasks', 'GET /api/tasks/{id}/runs', 'GET /api/tasks/{id}/events'] },
  { name: '人格与画像', endpoints: ['GET /api/persona/masks', 'GET /api/memory/profiles', 'GET /api/memory/items'] },
  { name: '审批与工具', endpoints: ['GET /api/mcp/pending', 'POST /api/mcp/approve', 'POST /api/mcp/reject'] },
  { name: '智能模块', endpoints: ['GET /api/ai/providers', 'GET /api/dream/insights', 'GET /api/research/daily/latest'] },
  { name: 'AI 中转池', endpoints: ['GET /api/admin/ai-gateways/candidates', 'POST /api/admin/ai-gateways/candidates/{id}/promote', 'PATCH /api/admin/ai-gateways/{id}'] },
  { name: '内容与知识', endpoints: ['GET /api/content/latest', 'POST /api/content/produce', 'GET /api/rag/search'] }
];

export default function App() {
  const [hash, setHash] = useState(() =>
    typeof window === 'undefined' ? '' : window.location.hash.replace(/^#/, '')
  );

  useEffect(() => {
    const onHash = () => setHash(window.location.hash.replace(/^#/, ''));
    window.addEventListener('hashchange', onHash);
    return () => window.removeEventListener('hashchange', onHash);
  }, []);

  useEffect(() => {
    document.title = hash ? 'PersonaOS 控制台' : 'PersonaOS — 个人 Agent 操作系统';
  }, [hash]);

  useEffect(() => {
    const onConsole = Boolean(hash && [
      'overview', 'dashboard', 'tasks', 'approvals', 'masks', 'profiles', 'memory',
      'ai', 'gateways', 'dream', 'content', 'mcp', 'rag', 'research', 'plans', 'knowledge', 'proactive', 'assets', 'operations'
    ].includes(hash));
    document.body.classList.toggle('is-console', onConsole);
    return () => document.body.classList.remove('is-console');
  }, [hash]);

  // Only known console routes leave landing. Never use #capabilities / #how as hash anchors.
  const consoleRoutes = new Set([
    'overview', 'dashboard', 'tasks', 'approvals', 'masks', 'profiles', 'memory',
    'ai', 'gateways', 'dream', 'content', 'mcp', 'rag', 'research', 'plans', 'knowledge', 'proactive', 'assets', 'operations'
  ]);
  const isConsole = Boolean(hash && consoleRoutes.has(hash));

  if (!isConsole) {
    return (
      <Landing
        onEnterConsole={() => {
          window.location.hash = '#overview';
        }}
      />
    );
  }

  return <ConsoleSessionBoundary><ConsoleApp /></ConsoleSessionBoundary>;
}

function ConsoleApp() {
  const [navigationOpen, setNavigationOpen] = useState(false);
  const { session } = useConsoleSession();
  const toolsAvailable = session.mcpEnabled && session.approvalAuthenticated;
  const { activeView, setActiveView } = useConsoleStore();
  // replaceState does not fire hashchange — read live hash on each render (switchView setState re-renders)
  const hashView = typeof window === 'undefined' ? '' : window.location.hash.replace(/^#/, '');
  const view = (hashView || activeView) === 'dashboard' ? 'overview' : (hashView || activeView);

  const switchView = (id: string) => {
    setNavigationOpen(false);
    if (typeof window !== 'undefined') {
      window.history.replaceState(null, '', `#${id}`);
    }
    setActiveView(id);
  };
  const healthQuery = useQuery({ queryKey: ['health'], queryFn: getHealth, refetchInterval: 15000 });
  const tasksQuery = useQuery({ queryKey: ['tasks'], queryFn: listTasks, refetchInterval: 8000 });
  const masksQuery = useQuery({ queryKey: ['persona-masks'], queryFn: listPersonaMasks });
  const profilesQuery = useQuery({ queryKey: ['memory-profiles'], queryFn: listProfiles });
  const providersQuery = useQuery({ queryKey: ['ai-providers'], queryFn: listAiProviders });
  const pendingToolsQuery = useQuery({ queryKey: ['mcp-pending'], queryFn: listPendingToolCalls, refetchInterval: 10000, enabled: toolsAvailable });
  const dreamQuery = useQuery({ queryKey: ['dream-insights'], queryFn: listDreamInsights, refetchInterval: 10000 });
  const latestContentQuery = useQuery({ queryKey: ['content-latest'], queryFn: getLatestContentPiece });
  const latestReviewQuery = useQuery({ queryKey: ['daily-review-latest'], queryFn: getLatestDailyReview });

  const health = healthQuery.isError ? 'PersonaOS backend disconnected' : healthQuery.data ?? 'PersonaOS backend disconnected';
  const tasks = tasksQuery.data ?? [];
  const masks = masksQuery.data ?? [];
  const profiles = profilesQuery.data ?? [];
  const providers = providersQuery.data ?? [];
  const pendingTools = pendingToolsQuery.data ?? [];
  const dreamInsights = dreamQuery.data ?? [];
  const latestContent = latestContentQuery.data ?? null;
  const latestReview = latestReviewQuery.data ?? null;
  const approvalCount = tasks.filter((task) => task.status === 'SUSPENDED').length
    + pendingTools.length
    + dreamInsights.filter((insight) => insight.reviewStatus === 'PENDING_REVIEW').length;
  const approvalLabel = approvalCount > 99 ? '99+' : String(approvalCount);
  const dashboardErrors = [
    tasksQuery.error,
    masksQuery.error,
    profilesQuery.error,
    providersQuery.error,
    pendingToolsQuery.error,
    dreamQuery.error,
    latestContentQuery.error,
    latestReviewQuery.error
  ].filter(isGlobalDashboardError);

  return (
    <div className="app-shell">
      <aside className="sidebar">
        <div className="brand">
          <div className="brand-mark"><BrainCircuit size={21} /></div>
          <div>
            <strong>PersonaOS</strong>
            <span>personal automation system</span>
          </div>
        </div>

        <button className="mobile-nav-toggle" aria-controls="console-navigation" aria-expanded={navigationOpen}
          onClick={() => setNavigationOpen(value => !value)}><Menu size={18} />{viewMeta[view]?.title ?? '导航菜单'}<ChevronRight size={16} /></button>
        <nav id="console-navigation" className={`nav-list${navigationOpen ? ' is-open' : ''}`} aria-label="主导航">
          {navItems.map((item) => {
            const Icon = item.icon;
            const itemCount = item.id === 'approvals' ? approvalCount : 0;
            return (
              <button
                type="button"
                key={item.id}
                className={view === item.id ? 'nav-item active' : 'nav-item'}
                aria-current={view === item.id ? 'page' : undefined}
                onClick={() => switchView(item.id)}
              >
                <Icon size={16} strokeWidth={1.6} />
                <span>{item.label}</span>
                {itemCount > 0 && <b className="nav-count">{approvalLabel}</b>}
              </button>
            );
          })}
        </nav>

        <div className="system-card">
          <span className="eyebrow">runtime</span>
          <strong>{health.includes('disconnected') ? '后端未连接' : '后端在线'}</strong>
          <p>{health.includes('disconnected') ? '请检查本机服务是否运行' : '本机工作台连接正常'}</p>
        </div>
      </aside>

      <main className="main-panel">
        <Header view={view} health={health} masks={masks} profiles={profiles} />
        <ConsoleAccess />
        <ApiErrorStrip errors={dashboardErrors} />
        {view === 'overview' && (
          <Overview
            health={health}
            tasks={tasks}
            masks={masks}
            profiles={profiles}
            providers={providers}
            pendingTools={pendingTools}
            dreamInsights={dreamInsights}
            latestContent={latestContent}
            latestReview={latestReview}
            loading={tasksQuery.isLoading || masksQuery.isLoading || profilesQuery.isLoading || providersQuery.isLoading}
            unavailable={dashboardErrors.length > 0}
            onNavigate={switchView}
          />
        )}
        {view === 'tasks' && <><ExecutionSubmit /><TaskExplorer /></>}
        {view === 'approvals' && <><RiskReviewPanel /><DraftGovernance /><ApprovalDesk connected={!health.includes('disconnected')} tasks={tasks} pendingTools={pendingTools} dreams={dreamInsights} /></>}
        {view === 'masks' && <MaskCenter masks={masks} profiles={profiles} />}
        {view === 'profiles' && <ProfileCenter profiles={profiles} masks={masks} />}
        {view === 'memory' && <><MemoryGovernance connected={!health.includes('disconnected')} /><MemoryTracing /><IdentityEditor /><HypothesisReview /></>}
        {view === 'ai' && <AiProviders providers={providers} />}
        {view === 'gateways' && <AiGatewayAdmin connected={!health.includes('disconnected')} />}
        {view === 'dream' && <DreamView connected={!health.includes('disconnected')} insights={dreamInsights} />}
        {view === 'content' && <><ContentView connected={!health.includes('disconnected')} latest={latestContent} /><IndependentPublish /></>}
        {view === 'mcp' && (toolsAvailable ? <><McpView connected={!health.includes('disconnected')} pending={pendingTools} /><ToolRecovery /></> : <ToolAccessHint />)}
        {view === 'rag' && <RagView connected={!health.includes('disconnected')} />}
        {view === 'research' && <><ResearchTrigger /><ResearchView latest={latestReview} /></>}
        {view === 'plans' && <PlansWorkspace />}
        {view === 'knowledge' && <GraphWorkspace />}
        {view === 'proactive' && <ProactiveWorkspace />}
        {view === 'assets' && <AssetWorkspace />}
        {view === 'operations' && <OperationsWorkspace />}
      </main>
    </div>
  );
}

function Header({ view, health, masks, profiles }: { view: string; health: string; masks: PersonaMask[]; profiles: MemoryProfile[] }) {
  const { activeMaskId, setActiveMaskId, selectedProfileId, setSelectedProfileId } = useConsoleStore();
  const activeMask = masks.find((mask) => mask.id === activeMaskId) ?? masks.find((mask) => mask.active) ?? masks[0];
  const profile = profiles.find((item) => item.id === selectedProfileId) ?? profiles[0];
  const connected = !health.includes('disconnected');
  const meta = viewMeta[view] ?? viewMeta.overview;

  return (
    <header className="topbar">
      <div className="page-heading">
        <span className="eyebrow">{meta.eyebrow}</span>
        <h1>{meta.title}</h1>
        <p>{meta.description}</p>
      </div>
      <div className="topbar-pills">
        <ContextPill tone={connected ? 'online' : 'warning'} icon={<Activity size={15} />}>
          {connected ? '后端已连接' : '后端未连接'}
        </ContextPill>
        <ContextSelect
          icon={<Sparkles size={15} />}
          label="人格面具"
          value={activeMask?.id ?? ''}
          disabled={!masks.length}
          onChange={setActiveMaskId}
        >
          {masks.length ? masks.map((mask) => <option key={mask.id} value={mask.id}>{mask.name}</option>) : <option value="">未配置面具</option>}
        </ContextSelect>
        <ContextSelect
          icon={<UserRound size={15} />}
          label="用户画像"
          value={profile?.id ?? ''}
          disabled={!profiles.length}
          onChange={setSelectedProfileId}
        >
          {profiles.length ? profiles.map((item) => <option key={item.id} value={item.id}>{item.displayName}</option>) : <option value="">暂无画像</option>}
        </ContextSelect>
      </div>
    </header>
  );
}

function Overview({
  health,
  tasks,
  masks,
  profiles,
  providers,
  pendingTools,
  dreamInsights,
  latestContent,
  latestReview,
  loading,
  unavailable,
  onNavigate
}: {
  health: string;
  tasks: TaskItem[];
  masks: PersonaMask[];
  profiles: MemoryProfile[];
  providers: AiProvider[];
  pendingTools: PendingToolCall[];
  dreamInsights: DreamInsight[];
  latestContent: ContentPiece | null;
  latestReview: ResearchReport | null;
  loading: boolean;
  unavailable: boolean;
  onNavigate: (view: string) => void;
}) {
  const queryClient = useQueryClient();
  const running = tasks.filter((task) => task.status === 'RUNNING');
  const suspended = tasks.filter((task) => task.status === 'SUSPENDED');
  const availableProviders = providers.filter((provider) => provider.available);
  const pendingDreams = dreamInsights.filter((item) => item.reviewStatus === 'PENDING_REVIEW');
  const failedOrBlocked = tasks.filter((task) => task.status === 'FAILED' || task.status === 'BLOCKED');
  const pendingApprovals = suspended.length + pendingTools.length + pendingDreams.length;
  const connected = !health.includes('disconnected');

  if (loading) {
    return <ConsoleSkeleton />;
  }
  if (unavailable || !connected) {
    return <BackendUnavailablePanel onRetry={() => queryClient.invalidateQueries()} />;
  }

  return (
    <section className="view-stack overview-view">
      {!tasks.length && <section className="getting-started">
        <div><span className="eyebrow">开始使用</span><h2>给工作台一个目标</h2>
          <p>先描述你希望完成的事情，再查看执行步骤。需要发送消息或调用外部写入工具时，会请你确认。</p>
          <div className="action-row"><button className="primary-action" onClick={() => onNavigate('plans')}><Plus size={16} />创建第一个目标</button>
            <button className="text-action" onClick={() => onNavigate('operations')}>检查运行环境<ChevronRight size={15} /></button></div>
        </div>
        <ol className="setup-checklist">
          <li><CheckCircle2 size={18} /><div><strong>工作台已连接</strong><span>任务与审批状态会自动更新</span></div></li>
          <li><Bot size={18} /><div><strong>检查模型配置</strong><span>{availableProviders.length ? `有 ${availableProviders.length} 个可用路由，实际调用以服务端状态为准` : '暂未发现可用模型，请先完成配置'}</span></div></li>
          <li><ShieldCheck size={18} /><div><strong>重要操作由你确认</strong><span>在审批队列查看待处理事项</span></div></li>
        </ol>
      </section>}
      <section className={pendingApprovals || failedOrBlocked.length || !connected ? 'priority-queue has-items' : 'priority-queue'}>
        <div>
          <span className="eyebrow">现在需要处理</span>
          <strong>{!connected ? '运行时连接中断' : pendingApprovals ? `${pendingApprovals} 项等待主人决策` : failedOrBlocked.length ? `${failedOrBlocked.length} 项运行异常` : '当前没有阻塞事项'}</strong>
          <p>{!connected ? '恢复连接后，任务与审批队列会自动同步。' : pendingApprovals ? '前往审批队列，核对操作内容后再决定是否继续。' : failedOrBlocked.length ? '前往任务流转，查看失败原因和恢复记录。' : tasks.length ? '当前已加载的任务中没有需要立即处理的事项。' : '还没有任务。创建目标后，可在这里跟踪进展。'}</p>
          {(pendingApprovals > 0 || failedOrBlocked.length > 0) && <button className="text-action" onClick={() => onNavigate(pendingApprovals ? 'approvals' : 'tasks')}>查看待处理事项<ChevronRight size={14} /></button>}
        </div>
        <span className="priority-count">{pendingApprovals || failedOrBlocked.length}</span>
      </section>

      <div className="metric-grid runtime-metrics">
        <MetricCard label="等待处理" value={pendingApprovals} icon={ShieldCheck} tone="suspended" />
        <MetricCard label="运行中" value={running.length} icon={PlayCircle} tone="running" />
        <MetricCard label="失败 / 阻塞" value={failedOrBlocked.length} icon={CircleAlert} tone="failed" />
      </div>

      <SystemSignal
        connected={connected}
        tasks={tasks.length}
        masks={masks.length}
        profiles={profiles.length}
        providers={availableProviders.length}
        pendingApprovals={pendingApprovals}
        latestContent={Boolean(latestContent)}
        latestReview={Boolean(latestReview)}
      />

      {!connected && <BackendUnavailablePanel onRetry={() => queryClient.invalidateQueries()} />}

      <div className="overview-grid">
        <section className="panel span-2">
          <PanelTitle icon={Workflow} title="最近任务" subtitle="实时任务快照与当前执行状态" />
          {tasks.length ? (
            <div className="task-stack">
              {tasks.slice(0, 6).map((task) => <TaskCard key={task.taskId} task={task} compact />)}
            </div>
          ) : (
            <EmptyState title="还没有任务" body="从目标与计划提交一项工作，执行进度和需要你确认的步骤会出现在这里。" />
          )}
        </section>

        <section className="panel">
          <PanelTitle icon={Sparkles} title="当前人格层" subtitle="动态选择面具，不改变系统底层决策" />
          {masks.length ? <MaskCard mask={masks.find((item) => item.active) ?? masks[0]} dense /> : <EmptyState title="尚未配置人格" body="配置社交表达风格后，可以在这里查看当前使用的人格。" />}
        </section>

        <section className="panel">
          <PanelTitle icon={Moon} title="梦境待复盘" subtitle="从运行事实归纳出的待审洞察" />
          {pendingDreams.length ? (
            <div className="mini-list">
              {pendingDreams.slice(0, 3).map((insight) => <MiniLine key={insight.id} title={insight.insightType} body={insight.summary} />)}
            </div>
          ) : (
            <EmptyState title="暂无待审洞察" body="有新的复盘建议时会出现在这里，审核后才会用于后续工作。" />
          )}
        </section>

        <section className="panel">
          <PanelTitle icon={FileText} title="最新内容" subtitle="Content Agent 最近一次产出" />
          {latestContent ? <ContentPreview piece={latestContent} /> : <EmptyState title="还没有内容产出" body="在内容生产中提交选题，完成后的最新作品会显示在这里。" />}
        </section>

        <section className="panel span-2">
          <PanelTitle icon={Gauge} title="最新每日复盘" subtitle="Research Agent 对内部运行数据的只读聚合" />
          {latestReview ? (
            <ReportPreview report={latestReview} />
          ) : (
            <EmptyState title="还没有复盘报告" body="积累任务记录后，前往每日复盘生成运行总结与行动建议。" />
          )}
        </section>
      </div>
    </section>
  );
}

function BackendUnavailablePanel({ onRetry }: { onRetry: () => void }) {
  return (
    <section className="offline-contract">
      <div className="offline-copy">
        <span className="eyebrow">连接需要检查</span>
        <strong>暂时无法完整读取工作台数据</strong>
        <p>请确认后端仍在运行，或稍后重试。恢复连接后，任务与审批记录会自动同步。</p>
        <button className="secondary-action" onClick={onRetry}>
          <RefreshCw size={15} />
          重新连接
        </button>
      </div>
      <details className="record-details"><summary>查看连接诊断</summary><p>开发服务通过 /api 代理访问本机后端。</p><div className="api-contract-grid">
        {apiGroups.map((group) => (
          <article className="api-contract-card" key={group.name}>
            <strong>{group.name}</strong>
            {group.endpoints.map((endpoint) => <code key={endpoint} title={endpoint}>{endpoint}</code>)}
          </article>
        ))}
      </div></details>
    </section>
  );
}

function SystemSignal({
  connected,
  tasks,
  masks,
  profiles,
  providers,
  pendingApprovals,
  latestContent,
  latestReview
}: {
  connected: boolean;
  tasks: number;
  masks: number;
  profiles: number;
  providers: number;
  pendingApprovals: number;
  latestContent: boolean;
  latestReview: boolean;
}) {
  const modules = [
    { label: '运行时', value: connected ? '在线' : '离线', active: connected },
    { label: '任务', value: connected ? `${tasks}` : '无信号', active: connected && tasks > 0 },
    { label: '面具', value: connected ? `${masks}` : '无信号', active: connected && masks > 0 },
    { label: '画像', value: connected ? `${profiles}` : '无信号', active: connected && profiles > 0 },
    { label: 'AI', value: connected ? `${providers}` : '无信号', active: connected && providers > 0 },
    { label: '审批', value: connected ? `${pendingApprovals}` : '无信号', active: connected && pendingApprovals > 0 },
    { label: '内容', value: latestContent ? '就绪' : connected ? '空' : '无信号', active: latestContent },
    { label: '复盘', value: latestReview ? '就绪' : connected ? '空' : '无信号', active: latestReview }
  ];

  return (
    <section className="system-signal">
      <div>
        <span className="eyebrow">系统信号</span>
        <strong>{connected ? '工作台状态' : '正在等待服务连接'}</strong>
      </div>
      <div className="signal-track">
        {modules.map((item) => (
          <span className={item.active ? 'signal-node active' : 'signal-node'} key={item.label}>
            <i />
            <em>{item.label}</em>
            <b>{item.value}</b>
          </span>
        ))}
      </div>
    </section>
  );
}

function TaskRuntime({ tasks }: { tasks: TaskItem[] }) {
  const { selectedTaskId, setSelectedTaskId } = useConsoleStore();
  const selected = tasks.find((task) => task.taskId === selectedTaskId) ?? tasks[0];
  const selectedId = selected?.taskId ?? '';
  const runsQuery = useQuery({
    queryKey: ['task-runs', selectedId],
    queryFn: () => listTaskRuns(selectedId),
    enabled: Boolean(selectedId)
  });
  const eventsQuery = useQuery({
    queryKey: ['task-events', selectedId],
    queryFn: () => listTaskEvents(selectedId),
    enabled: Boolean(selectedId)
  });
  const counts = useMemo(() => {
    return tasks.reduce<Record<string, number>>((acc, task) => {
      acc[task.status] = (acc[task.status] ?? 0) + 1;
      return acc;
    }, {});
  }, [tasks]);

  if (!selected) {
    return <EmptyState title="暂无任务数据" body="前端已经连接 /api/tasks；当前系统没有任务快照可展示。" />;
  }

  return (
    <section className="runtime-layout">
      <div className="runtime-main">
        <div className="status-summary">
          {(['READY', 'RUNNING', 'SUSPENDED', 'BLOCKED', 'DONE', 'FAILED'] as TaskStatus[]).map((status) => (
            <StatusBadge key={status} status={status} count={counts[status] ?? 0} />
          ))}
        </div>
        <section className="panel">
          <PanelTitle icon={Workflow} title="任务流转" subtitle="任务状态机、执行代理和当前节点" />
          <div className="task-stack">
            {tasks.map((task) => (
              <button
                key={task.taskId}
                className={selected.taskId === task.taskId ? 'task-row selected' : 'task-row'}
                onClick={() => setSelectedTaskId(task.taskId)}
              >
                <TaskCard task={task} compact />
                <TaskFlowRail status={task.status} />
              </button>
            ))}
          </div>
        </section>
      </div>

      <aside className="detail-drawer">
        <PanelTitle icon={GitBranch} title="任务详情" subtitle={selected.taskId} />
        <TaskCard task={selected} />
        <h3>运行记录</h3>
        <div className="mini-list">
          {(runsQuery.data ?? []).length ? (runsQuery.data ?? []).map((run) => (
            <MiniLine key={run.runId} title={`${run.agentName} · ${run.status}`} body={run.summary || run.outcome || `attempt ${run.attempt}`} />
          )) : <SmallEmpty text="暂无运行记录" />}
        </div>
        <h3>事件时间线</h3>
        <EventTimeline events={eventsQuery.data ?? []} />
      </aside>
    </section>
  );
}

function ApprovalDesk({ connected, tasks, pendingTools, dreams }: { connected: boolean; tasks: TaskItem[]; pendingTools: PendingToolCall[]; dreams: DreamInsight[] }) {
  const suspendedTasks = tasks.filter((task) => task.status === 'SUSPENDED');
  const pendingDreams = dreams.filter((item) => item.reviewStatus === 'PENDING_REVIEW');

  return (
    <section className="view-stack">
      <div className="section-head">
        <div>
          <span className="eyebrow">owner gate</span>
          <h2>需要主人确认的动作</h2>
        </div>
        <p>这里聚合任务暂停、MCP 工具审批和梦境洞察审核。所有动作来自真实接口。</p>
      </div>

      <div className="approval-grid">
        <section className="panel">
          <PanelTitle icon={Workflow} title="暂停任务" subtitle="/api/tasks 中的 SUSPENDED" />
          {suspendedTasks.length ? suspendedTasks.map((task) => <TaskCard key={task.taskId} task={task} />) : <EmptyState title="暂无暂停任务" body="当前没有 SUSPENDED 任务。" />}
        </section>
        <section className="panel">
          <PanelTitle icon={Network} title="工具调用" subtitle="/api/mcp/pending" />
          {pendingTools.length ? <PendingToolList canSubmit={connected} pending={pendingTools} /> : <EmptyState title="暂无工具审批" body="当前没有待审批的 MCP 工具调用。" />}
        </section>
        <section className="panel">
          <PanelTitle icon={Moon} title="梦境洞察" subtitle="/api/dream/insights" />
          {pendingDreams.length ? <DreamList canSubmit={connected} insights={pendingDreams} compact /> : <EmptyState title="暂无待审洞察" body="当前没有 PENDING_REVIEW 的梦境洞察。" />}
        </section>
      </div>
    </section>
  );
}

function MaskCenter({ masks, profiles }: { masks: PersonaMask[]; profiles: MemoryProfile[] }) {
  const { activeMaskId, setActiveMaskId, selectedProfileId } = useConsoleStore();
  const activeMask = masks.find((mask) => mask.id === activeMaskId) ?? masks.find((mask) => mask.active) ?? masks[0];
  const profile = profiles.find((item) => item.id === selectedProfileId) ?? profiles[0];

  return (
    <section className="split-layout">
      <section className="panel">
        <PanelTitle icon={Sparkles} title="人格面具" subtitle="点击即可切换前端当前上下文" />
        {masks.length ? (
          <div className="mask-list">
            {masks.map((mask) => (
              <button
                key={mask.id}
                className={(activeMask?.id === mask.id ? 'mask-button active' : 'mask-button')}
                onClick={() => setActiveMaskId(mask.id)}
              >
                <MaskCard mask={mask} />
              </button>
            ))}
          </div>
        ) : <EmptyState title="暂无面具配置" body="/api/persona/masks 当前没有返回数据。" />}
      </section>

      <aside className="detail-drawer">
        <PanelTitle icon={MessageSquare} title="面具 × 画像" subtitle="真实接口尚未提供社交预览，所以这里只展示上下文组合" />
        {activeMask ? <MaskCard mask={activeMask} dense /> : <SmallEmpty text="未选择面具" />}
        {profile ? <ProfileSummary profile={profile} compact /> : <SmallEmpty text="暂无用户画像" />}
      </aside>
    </section>
  );
}

function ProfileCenter({ profiles, masks }: { profiles: MemoryProfile[]; masks: PersonaMask[] }) {
  const { selectedProfileId, setSelectedProfileId, activeMaskId } = useConsoleStore();
  const selected = profiles.find((profile) => profile.id === selectedProfileId) ?? profiles[0];
  const mask = masks.find((item) => item.id === activeMaskId) ?? masks.find((item) => item.active) ?? masks[0];

  if (!selected) {
    return <EmptyState title="暂无画像数据" body="/api/memory/profiles 当前没有画像数据。" />;
  }

  return (
    <section className="profile-layout">
      <section className="panel">
        <PanelTitle icon={UserRound} title="画像索引" subtitle="联系人、群组和主人画像" />
        <div className="profile-list">
          {profiles.map((profile) => (
            <button
              key={profile.id}
              className={selected.id === profile.id ? 'profile-row active' : 'profile-row'}
              onClick={() => setSelectedProfileId(profile.id)}
            >
              <strong>{profile.displayName}</strong>
              <span>{profile.subjectType} · v{profile.version}</span>
            </button>
          ))}
        </div>
      </section>

      <section className="panel">
        <PanelTitle icon={BrainCircuit} title={selected.displayName} subtitle={`${selected.channel} · ${selected.subjectId}`} />
        <ProfileSummary profile={selected} />
      </section>

      <aside className="detail-drawer">
        <PanelTitle icon={Sparkles} title="当前面具" subtitle="用户画像会影响上下文，面具只影响表达" />
        {mask ? <MaskCard mask={mask} dense /> : <SmallEmpty text="暂无面具" />}
      </aside>
    </section>
  );
}

function MemoryGovernance({ connected }: { connected: boolean }) {
  const queryClient = useQueryClient();
  const itemsQuery = useQuery({ queryKey: ['memory-items'], queryFn: listMemoryItems });
  const recallQuery = useQuery({ queryKey: ['memory-recall-logs'], queryFn: listMemoryRecallLogs });
  const identitiesQuery = useQuery({ queryKey: ['external-identities'], queryFn: listExternalIdentities });
  const statusMutation = useMutation({
    mutationFn: ({ id, status }: { id: number; status: string }) => updateMemoryStatus(id, status),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['memory-items'] })
  });

  return (
    <section className="view-stack">
      <div className="section-head">
        <div>
          <span className="eyebrow">memory governance</span>
          <h2>事实、召回和外部身份映射</h2>
        </div>
        <p>长期记忆不是装饰数据，必须能审查来源、状态和召回效果。</p>
      </div>

      <div className="memory-grid">
        <section className="panel span-2">
          <PanelTitle icon={Database} title="记忆条目" subtitle="/api/memory/items" />
          {!connected && <Notice tone="warning">后端未连接，记忆状态更新暂不可用。</Notice>}
          <MemoryItemTable canSubmit={connected} items={itemsQuery.data ?? []} onStatus={(id, status) => statusMutation.mutate({ id, status })} />
        </section>
        <section className="panel">
          <PanelTitle icon={Activity} title="召回审计" subtitle="/api/memory/recall-logs" />
          <RecallList logs={recallQuery.data ?? []} />
        </section>
        <section className="panel span-3">
          <PanelTitle icon={UserRound} title="外部身份" subtitle="/api/memory/identities" />
          <IdentityList identities={identitiesQuery.data ?? []} />
        </section>
      </div>
    </section>
  );
}

function AiProviders({ providers }: { providers: AiProvider[] }) {
  return (
    <section className="view-stack">
      <div className="section-head">
        <div>
          <span className="eyebrow">ai router</span>
          <h2>模型路由和能力边界</h2>
        </div>
        <p>来自 /api/ai/providers，展示本地/云端路由、模型和可用状态。</p>
      </div>
      {providers.length ? (
        <div className="provider-grid">
          {providers.map((provider) => <ProviderCard key={`${provider.name}-${provider.route}`} provider={provider} />)}
        </div>
      ) : (
        <EmptyState title="暂无 AI Provider" body="/api/ai/providers 当前没有返回可展示数据。" />
      )}
    </section>
  );
}

function AiGatewayAdmin({ connected }: { connected: boolean }) {
  const queryClient = useQueryClient();
  const canSubmit = connected;
  const candidatesQuery = useQuery<AiGatewayCandidate[], ApiProblem>({
    queryKey: ['ai-gateway-candidates'],
    queryFn: listAiGatewayCandidates,
    enabled: canSubmit,
    retry: false
  });
  const endpointsQuery = useQuery<AiGatewayEndpoint[], ApiProblem>({
    queryKey: ['ai-gateway-endpoints'],
    queryFn: listAiGatewayEndpoints,
    enabled: canSubmit,
    retry: false
  });
  const createMutation = useMutation({
    mutationFn: createAiGatewayCandidate,
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['ai-gateway-candidates'] });
    }
  });
  const validateMutation = useMutation<GatewayValidationResult, ApiProblem, number>({
    mutationFn: validateAiGatewayCandidate,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['ai-gateway-candidates'] })
  });
  const promoteMutation = useMutation({
    mutationFn: promoteAiGatewayCandidate,
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['ai-gateway-candidates'] });
      queryClient.invalidateQueries({ queryKey: ['ai-gateway-endpoints'] });
    }
  });
  const endpointUpdateMutation = useMutation({
    mutationFn: ({ id, input }: { id: number; input: { enabled?: boolean; weight?: number; priority?: number; timeoutMs?: number } }) =>
      updateAiGatewayEndpoint(id, input),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['ai-gateway-endpoints'] })
  });
  const endpointDeleteMutation = useMutation({
    mutationFn: deleteAiGatewayEndpoint,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['ai-gateway-endpoints'] })
  });
  const adminError = candidatesQuery.error ?? endpointsQuery.error;

  return (
    <section className="view-stack">
      <div className="section-head">
        <div>
          <span className="eyebrow">ai gateway pool</span>
          <h2>AI 中转站候选池与生产池</h2>
        </div>
        <p>候选先录入和验证，验证通过后才能晋升到运行时 AI 路由生产池。</p>
      </div>

      {!connected && <Notice tone="warning">后端未连接，AI 中转池管理请求暂不可用。</Notice>}
      {adminError && <Notice tone="warning">{adminError.message}</Notice>}

      <div className="gateway-layout">
        <GatewayCandidateForm
          canSubmit={canSubmit}
          isPending={createMutation.isPending}
          onSubmit={(input) => createMutation.mutate(input)}
        />

        <section className="panel span-2">
          <PanelTitle icon={CircleDashed} title="候选池" subtitle="/api/admin/ai-gateways/candidates" />
          <GatewayCandidateList
            canSubmit={canSubmit}
            candidates={candidatesQuery.data ?? []}
            onPromote={(id) => promoteMutation.mutate(id)}
            onValidate={(id) => validateMutation.mutate(id)}
          />
        </section>

        <section className="panel span-2">
          <PanelTitle icon={Network} title="生产中转池" subtitle="/api/admin/ai-gateways" />
          <GatewayEndpointList
            canSubmit={canSubmit}
            endpoints={endpointsQuery.data ?? []}
            onDelete={(id) => endpointDeleteMutation.mutate(id)}
            onUpdate={(id, input) => endpointUpdateMutation.mutate({ id, input })}
          />
        </section>
      </div>
    </section>
  );
}

function GatewayCandidateForm({
  canSubmit,
  isPending,
  onSubmit
}: {
  canSubmit: boolean;
  isPending: boolean;
  onSubmit: (input: AiGatewayCandidateInput) => void;
}) {
  const [form, setForm] = useState<AiGatewayCandidateInput>({
    name: '',
    baseUrl: '',
    apiKey: '',
    providerType: 'OPENAI_COMPATIBLE',
    model: '',
    sourceId: 'console',
    sourceUrl: ''
  });
  const disabled = !canSubmit || isPending || !form.baseUrl.trim() || !form.apiKey.trim() || !form.model.trim();

  return (
    <section className="panel">
      <PanelTitle icon={Plus} title="手动录入候选" subtitle="POST /api/admin/ai-gateways/candidates" />
      <form
        className="form-stack"
        onSubmit={(event) => {
          event.preventDefault();
          onSubmit(form);
          setForm((value) => ({ ...value, apiKey: '' }));
        }}
      >
        <input value={form.name} onChange={(event) => setForm({ ...form, name: event.target.value })} placeholder="展示名称" />
        <input value={form.baseUrl} onChange={(event) => setForm({ ...form, baseUrl: event.target.value })} placeholder="Base URL，例如 https://gateway.example/v1" />
        <input type="password" value={form.apiKey} onChange={(event) => setForm({ ...form, apiKey: event.target.value })} placeholder="API Key，仅提交给后端加密入库" />
        <div className="form-row">
          <input value={form.providerType} onChange={(event) => setForm({ ...form, providerType: event.target.value })} placeholder="OPENAI_COMPATIBLE" />
          <input value={form.model} onChange={(event) => setForm({ ...form, model: event.target.value })} placeholder="模型名" />
        </div>
        <div className="form-row">
          <input value={form.sourceId} onChange={(event) => setForm({ ...form, sourceId: event.target.value })} placeholder="sourceId" />
          <input value={form.sourceUrl} onChange={(event) => setForm({ ...form, sourceUrl: event.target.value })} placeholder="sourceUrl，可选" />
        </div>
        <button className="primary-action" disabled={disabled}>
          <Plus size={16} />
          录入候选
        </button>
      </form>
    </section>
  );
}

function GatewayCandidateList({
  canSubmit,
  candidates,
  onPromote,
  onValidate
}: {
  canSubmit: boolean;
  candidates: AiGatewayCandidate[];
  onPromote: (id: number) => void;
  onValidate: (id: number) => void;
}) {
  if (!candidates.length) {
    return <EmptyState title="暂无候选中转" body="手动录入后会先进入 NEW 状态，再验证并晋升到生产池。" />;
  }

  return (
    <div className="gateway-card-grid">
      {candidates.map((candidate) => {
        const canPromote = candidate.status === 'VALID' || candidate.status === 'PROMOTED';
        return (
          <article className="gateway-card" key={candidate.id}>
            <div className="card-row">
              <strong>{candidate.name || candidate.baseUrl}</strong>
              <span className={`status-chip ${gatewayTone(candidate.status)}`}>{candidate.status}</span>
            </div>
            <p>{candidate.baseUrl}</p>
            <div className="gateway-meta">
              <span>{candidate.providerType}</span>
              <span>{candidate.model}</span>
              <span>key {shortKey(candidate.keyFingerprint)}</span>
              <span>{candidate.latencyMs ? `${candidate.latencyMs}ms` : '未测速'}</span>
            </div>
            {candidate.validationError && <code>{candidate.validationError}</code>}
            <div className="action-row">
              <button disabled={!canSubmit} onClick={() => onValidate(candidate.id)}>验证</button>
              <button disabled={!canSubmit || !canPromote} onClick={() => onPromote(candidate.id)}>晋升生产池</button>
            </div>
          </article>
        );
      })}
    </div>
  );
}

function GatewayEndpointList({
  canSubmit,
  endpoints,
  onDelete,
  onUpdate
}: {
  canSubmit: boolean;
  endpoints: AiGatewayEndpoint[];
  onDelete: (id: number) => void;
  onUpdate: (id: number, input: { enabled?: boolean; weight?: number; priority?: number; timeoutMs?: number }) => void;
}) {
  if (!endpoints.length) {
    return <EmptyState title="暂无生产中转" body="候选验证通过并晋升后，会出现在生产中转池并参与 AI 路由。" />;
  }

  return (
    <div className="gateway-card-grid">
      {endpoints.map((endpoint) => (
        <GatewayEndpointCard
          canSubmit={canSubmit}
          endpoint={endpoint}
          key={endpoint.id}
          onDelete={onDelete}
          onUpdate={onUpdate}
        />
      ))}
    </div>
  );
}

function GatewayEndpointCard({
  canSubmit,
  endpoint,
  onDelete,
  onUpdate
}: {
  canSubmit: boolean;
  endpoint: AiGatewayEndpoint;
  onDelete: (id: number) => void;
  onUpdate: (id: number, input: { enabled?: boolean; weight?: number; priority?: number; timeoutMs?: number }) => void;
}) {
  const [enabled, setEnabled] = useState(endpoint.enabled);
  const [weight, setWeight] = useState(String(endpoint.weight));
  const [priority, setPriority] = useState(String(endpoint.priority));
  const [timeoutMs, setTimeoutMs] = useState(String(endpoint.timeoutMs));

  return (
    <article className="gateway-card">
      <div className="card-row">
        <strong>{endpoint.name || endpoint.baseUrl}</strong>
        <span className={`status-chip ${endpoint.enabled ? gatewayTone(endpoint.circuitStatus) : 'blocked'}`}>
          {endpoint.enabled ? endpoint.circuitStatus : 'DISABLED'}
        </span>
      </div>
      <p>{endpoint.baseUrl}</p>
      <div className="gateway-meta">
        <span>{endpoint.providerType}</span>
        <span>{endpoint.model}</span>
        <span>trust {endpoint.trustLevel}</span>
        <span>{endpoint.successCount} ok / {endpoint.failureCount} fail</span>
      </div>
      <div className="gateway-settings">
        <label>
          <input type="checkbox" checked={enabled} onChange={(event) => setEnabled(event.target.checked)} />
          启用
        </label>
        <input value={weight} onChange={(event) => setWeight(event.target.value)} placeholder="权重" />
        <input value={priority} onChange={(event) => setPriority(event.target.value)} placeholder="优先级" />
        <input value={timeoutMs} onChange={(event) => setTimeoutMs(event.target.value)} placeholder="超时 ms" />
      </div>
      <div className="action-row">
        <button
          disabled={!canSubmit}
          onClick={() => onUpdate(endpoint.id, {
            enabled,
            weight: Number(weight),
            priority: Number(priority),
            timeoutMs: Number(timeoutMs)
          })}
        >
          保存策略
        </button>
        <button disabled={!canSubmit} onClick={() => onDelete(endpoint.id)}>删除</button>
      </div>
    </article>
  );
}

function gatewayTone(status: string): string {
  if (status === 'VALID' || status === 'PROMOTED' || status === 'CLOSED') return 'done';
  if (status === 'NEW' || status === 'VALIDATING' || status === 'UNKNOWN' || status === 'HALF_OPEN') return 'ready';
  if (status === 'INVALID' || status === 'OPEN') return 'failed';
  return 'queued';
}

function shortKey(value?: string): string {
  if (!value) return 'unknown';
  return value.length > 10 ? `${value.slice(0, 6)}...${value.slice(-4)}` : value;
}

function DreamView({ connected, insights }: { connected: boolean; insights: DreamInsight[] }) {
  const queryClient = useQueryClient();
  const runMutation = useMutation({
    mutationFn: () => runDream(24),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['dream-insights'] })
  });

  return (
    <section className="view-stack">
      <div className="section-head">
        <div>
          <span className="eyebrow">dream review</span>
          <h2>夜间复盘洞察</h2>
        </div>
        <button className="primary-action" onClick={() => runMutation.mutate()} disabled={!connected || runMutation.isPending}>
          <RefreshCw size={16} />
          {runMutation.isPending ? '运行中' : '运行 24 小时复盘'}
        </button>
      </div>
      {!connected && <Notice tone="warning">后端未连接，已禁用运行复盘和审核提交。列表仍按 /api/dream/insights 的真实返回展示。</Notice>}
      <DreamList canSubmit={connected} insights={insights} />
    </section>
  );
}

function ContentView({ connected, latest }: { connected: boolean; latest: ContentPiece | null }) {
  const queryClient = useQueryClient();
  const [topic, setTopic] = useState('');
  const submission = useSubmissionKey();
  const recentQuery = useQuery({ queryKey: ['content-recent'], queryFn: listContentPieces });
  const produceMutation = useMutation({
    mutationFn: () => produceContent(topic.trim(), submission.forPayload(topic.trim())),
    onSuccess: () => {
      submission.accepted();
      setTopic('');
      queryClient.invalidateQueries({ queryKey: ['tasks'] });
      queryClient.invalidateQueries({ queryKey: ['content-recent'] });
      queryClient.invalidateQueries({ queryKey: ['content-latest'] });
    }
  });

  return (
    <section className="content-layout">
      <section className="panel">
        <PanelTitle icon={Plus} title="提交选题" subtitle="POST /api/content/produce，生成异步任务" />
        <div className="form-stack">
          <input disabled={produceMutation.isPending} maxLength={120} value={topic} onChange={(event) => setTopic(event.target.value)} placeholder="输入内容选题" />
          <button className="primary-action" onClick={() => produceMutation.mutate()} disabled={!connected || !topic.trim() || produceMutation.isPending}>
            <PlayCircle size={16} />
            {produceMutation.isPending ? '提交中' : '生成脚本任务'}
          </button>
          {produceMutation.data?.taskId && <ResultNote>已接收任务：{produceMutation.data.taskId}</ResultNote>}
          {produceMutation.error && <Notice tone="warning">{toProblem(produceMutation.error).message}</Notice>}
          {!connected && <Notice tone="warning">后端未连接，暂不能提交内容生产任务。</Notice>}
        </div>
      </section>

      <section className="panel">
        <PanelTitle icon={FileText} title="最新脚本" subtitle="/api/content/latest" />
        {latest ? <ContentPreview piece={latest} /> : <EmptyState title="暂无最新内容" body="Content Agent 尚未产出脚本。" />}
      </section>

      <section className="panel span-2">
        <PanelTitle icon={Layers3} title="最近内容" subtitle="/api/content?limit=14" />
        <ContentList pieces={recentQuery.data ?? []} />
      </section>
    </section>
  );
}

function McpView({ connected, pending }: { connected: boolean; pending: PendingToolCall[] }) {
  const [selectedTool, setSelectedTool] = useState('');
  const [args, setArgs] = useState('{}');
  const canQuery = connected;
  const statusQuery = useQuery<McpStatus, ApiProblem>({
    queryKey: ['mcp-status'],
    queryFn: getMcpStatus,
    enabled: canQuery,
    retry: false
  });
  const toolsQuery = useQuery<McpTool[], ApiProblem>({
    queryKey: ['mcp-tools'],
    queryFn: listMcpTools,
    enabled: canQuery,
    retry: false
  });
  const pendingQuery = useQuery<PendingToolCall[], ApiProblem>({
    queryKey: ['mcp-pending'],
    queryFn: listPendingToolCalls,
    enabled: canQuery,
    retry: false
  });
  const callMutation = useMutation<McpToolResult, ApiProblem>({
    mutationFn: () => callMcpTool(selectedTool, args, 'console', 'Console'),
    onSuccess: () => {
      toolsQuery.refetch();
      pendingQuery.refetch();
      statusQuery.refetch();
    }
  });
  const mcpError = statusQuery.error ?? toolsQuery.error ?? pendingQuery.error ?? callMutation.error;
  const effectivePending = canQuery ? (pendingQuery.data ?? []) : pending;

  return (
    <section className="view-stack">
      <div className="section-head">
        <div>
          <span className="eyebrow">tool plane</span>
          <h2>MCP 工具发现与审批</h2>
        </div>
        <p>工具读取、调用和主人审批分别来自 /tools、/call、/pending。</p>
      </div>

      {!connected && <Notice tone="warning">后端未连接，工具发现、调用和审批提交暂不可用。</Notice>}
      {mcpError && <Notice tone="warning">{mcpError.message}</Notice>}

      <div className="mcp-grid">
        <section className="panel">
          <PanelTitle icon={Gauge} title="MCP 状态" subtitle="/api/mcp/status" />
          <div className="form-stack">
            {statusQuery.data && (
              <ResultNote>
                server {statusQuery.data.configuredServers} · tools {statusQuery.data.discoveredTools}
              </ResultNote>
            )}
          </div>
        </section>
        <section className="panel span-2">
          <PanelTitle icon={Network} title="工具列表" subtitle="/api/mcp/tools" />
          <ToolList tools={toolsQuery.data ?? []} selected={selectedTool} onSelect={setSelectedTool} />
        </section>
        <section className="panel">
          <PanelTitle icon={PlayCircle} title="调用工具" subtitle="危险工具会进入审批" />
          <div className="form-stack">
            <input value={selectedTool} onChange={(event) => setSelectedTool(event.target.value)} placeholder="tool name" />
            <textarea value={args} onChange={(event) => setArgs(event.target.value)} />
            <button className="primary-action" onClick={() => callMutation.mutate()} disabled={!canQuery || !selectedTool || callMutation.isPending}>
              <PlayCircle size={16} />
              调用
            </button>
            {callMutation.data && <ResultNote>{callMutation.data.content || callMutation.data.error || `待审批 #${callMutation.data.pendingId}`}</ResultNote>}
          </div>
        </section>
        <section className="panel span-3">
          <PanelTitle icon={ShieldCheck} title="待审批工具调用" subtitle="/api/mcp/pending" />
          <PendingToolList canSubmit={canQuery} pending={effectivePending} />
        </section>
      </div>
    </section>
  );
}

function RagView({ connected }: { connected: boolean }) {
  const [visibility, setVisibility] = useState('OWNER_PRIVATE');
  const [subjectId, setSubjectId] = useState('');
  const [subjectType, setSubjectType] = useState('CONTACT');
  const [query, setQuery] = useState('');
  const [content, setContent] = useState('');
  const [sourceId, setSourceId] = useState('console');
  const [results, setResults] = useState<RagSearchResult[]>([]);
  const searchMutation = useMutation<RagSearchResult[], ApiProblem>({
    mutationFn: () => searchRag(query, 6),
    onSuccess: setResults,
    retry: false
  });
  const ingestMutation = useMutation<{ id: number }, ApiProblem>({
    mutationFn: () => ingestRag(content, 'CONSOLE_NOTE', sourceId,visibility,visibility==='SUBJECT_PRIVATE'?subjectType:undefined,visibility==='SUBJECT_PRIVATE'?subjectId:undefined),
    retry: false
  });
  const ragError = searchMutation.error ?? ingestMutation.error;
  const canQuery = connected;

  return (
    <section className="rag-layout">
      <section className="panel workbench-panel"><h3>新知识的可见范围</h3><label>范围<select value={visibility} onChange={e=>setVisibility(e.target.value)}><option value="OWNER_PRIVATE">仅主人管理查询</option><option value="OWNER_SHARED">允许用于所有联系人的社交回复</option><option value="SUBJECT_PRIVATE">仅用于指定主体的社交回复</option></select></label>
        {visibility==='SUBJECT_PRIVATE'&&<><label>主体类型<select value={subjectType} onChange={e=>setSubjectType(e.target.value)}><option>CONTACT</option><option>GROUP</option></select></label><label>主体 ID<input required value={subjectId} onChange={e=>setSubjectId(e.target.value)}/></label></>}
        <p>共享资料可能进入发给联系人的回复草稿。历史未标注知识默认仅主人可查。</p></section>
      <section className="panel">
        <PanelTitle icon={Search} title="语义检索" subtitle="GET /api/rag/search" />
        <div className="form-stack">
          <input value={query} onChange={(event) => setQuery(event.target.value)} placeholder="搜索长期知识" />
          <button className="primary-action" onClick={() => searchMutation.mutate()} disabled={!canQuery || !query.trim() || searchMutation.isPending}>
            <Search size={16} />
            搜索
          </button>
        </div>
        {!connected && <Notice tone="warning">后端未连接，RAG 检索暂不可用。</Notice>}
        {ragError && <Notice tone="warning">{ragError.message}</Notice>}
      </section>

      <section className="panel">
        <PanelTitle icon={Plus} title="入库" subtitle="POST /api/rag/ingest" />
        <div className="form-stack">
          <input value={sourceId} onChange={(event) => setSourceId(event.target.value)} placeholder="source id" />
          <textarea value={content} onChange={(event) => setContent(event.target.value)} placeholder="写入待检索内容" />
          <button className="primary-action" onClick={() => ingestMutation.mutate()} disabled={!canQuery || !content.trim() || ingestMutation.isPending}>
            <Database size={16} />
            入库
          </button>
          {ingestMutation.data && <ResultNote>已写入向量记录 #{ingestMutation.data.id}</ResultNote>}
        </div>
      </section>

      <section className="panel span-2">
        <PanelTitle icon={Library} title="搜索结果" subtitle="distance 越小越相似" />
        <RagResults results={results} />
      </section>
    </section>
  );
}

function ResearchView({ latest }: { latest: ResearchReport | null }) {
  const reportsQuery = useQuery({ queryKey: ['research-reports'], queryFn: listResearchReports });

  return (
    <section className="research-layout">
      <section className="panel span-2">
        <PanelTitle icon={Gauge} title="最新每日复盘" subtitle="/api/research/daily/latest" />
        {latest ? <ReportPreview report={latest} full /> : <EmptyState title="暂无复盘" body="研究 Agent 尚未生成复盘报告。" />}
      </section>
      <section className="panel">
        <PanelTitle icon={Layers3} title="历史报告" subtitle="/api/research/daily" />
        <ReportList reports={reportsQuery.data ?? []} />
      </section>
    </section>
  );
}

function ConsoleSkeleton() {
  return (
    <section className="view-stack" aria-label="正在加载控制台数据" aria-busy="true">
      <div className="skeleton-block skeleton-priority" />
      <div className="metric-grid runtime-metrics">
        {[0, 1, 2].map((item) => <div className="skeleton-block skeleton-metric" key={item} />)}
      </div>
      <div className="overview-grid">
        <div className="skeleton-block skeleton-panel span-2" />
        <div className="skeleton-block skeleton-panel" />
        <div className="skeleton-block skeleton-panel" />
      </div>
    </section>
  );
}

function MetricCard({ label, value, icon: Icon, tone }: { label: string; value: number; icon: typeof PlayCircle; tone: string }) {
  return (
    <section className={`metric-card ${tone}`}>
      <Icon size={19} />
      <span>{label}</span>
      <strong>{value}</strong>
    </section>
  );
}

function PanelTitle({ icon: Icon, title, subtitle }: { icon: typeof PlayCircle; title: string; subtitle: string }) {
  return (
    <div className="panel-title">
      <span className="title-icon"><Icon size={17} /></span>
      <div>
        <h2>{title}</h2>
        <p>{subtitle}</p>
      </div>
    </div>
  );
}

function ContextPill({ children, icon, tone = '' }: { children: ReactNode; icon: ReactNode; tone?: string }) {
  return <span className={`context-pill ${tone}`}>{icon}{children}</span>;
}

function ContextSelect({
  children,
  disabled,
  icon,
  label,
  onChange,
  value
}: {
  children: ReactNode;
  disabled: boolean;
  icon: ReactNode;
  label: string;
  onChange: (value: string) => void;
  value: string;
}) {
  return (
    <label className={disabled ? 'context-select disabled' : 'context-select'}>
      {icon}
      <span>{label}</span>
      <select aria-label={label} disabled={disabled} value={value} onChange={(event) => onChange(event.target.value)}>
        {children}
      </select>
    </label>
  );
}

function StatusBadge({ status, count }: { status: TaskStatus; count: number }) {
  const meta = statusMeta[status];
  const Icon = meta.icon;
  return (
    <div className={`status-badge ${meta.tone}`}>
      <Icon size={15} />
      <span>{meta.label}</span>
      <strong>{count}</strong>
    </div>
  );
}

function TaskCard({ task, compact = false }: { task: TaskItem; compact?: boolean }) {
  const meta = statusMeta[task.status];
  const Icon = meta.icon;
  return (
    <article className={`task-card ${meta.tone}`}>
      <div className="task-card-head">
        <span className="task-id">{task.taskId}</span>
        <span className={`status-chip ${meta.tone}`}><Icon size={13} />{meta.label}</span>
      </div>
      <strong>{task.taskType}</strong>
      {!compact && <p>{task.content || task.errorMessage || '该任务没有附加内容。'}</p>}
      <div className="task-meta">
        <span>{task.agentName}</span>
        <span>{task.fromName}</span>
        <span>{task.updatedAt || 'no time'}</span>
      </div>
    </article>
  );
}

function TaskFlowRail({ status }: { status: TaskStatus }) {
  const activeIndex = Math.max(flowOrder.indexOf(status), status === 'BLOCKED' || status === 'FAILED' ? 2 : 0);
  return (
    <div className="flow-rail" aria-label={`当前状态 ${status}`}>
      {flowOrder.map((node, index) => (
        <div className={['flow-node', index <= activeIndex ? 'lit' : '', node === status ? 'current' : ''].join(' ')} key={node}>
          <span />
          <small>{node}</small>
        </div>
      ))}
    </div>
  );
}

function EventTimeline({ events }: { events: TaskEvent[] }) {
  if (!events.length) return <SmallEmpty text="暂无事件" />;
  return (
    <div className="event-timeline">
      {events.map((event) => (
        <div className="event-item" key={event.id}>
          <span className="event-dot" />
          <div>
            <strong>{event.kind}</strong>
            <span>{formatDate(event.createdAt)} · {event.operator}</span>
            <code>{JSON.stringify(event.payload)}</code>
          </div>
        </div>
      ))}
    </div>
  );
}

function MaskCard({ mask, dense = false }: { mask: PersonaMask; dense?: boolean }) {
  return (
    <article className={dense ? 'mask-card dense' : 'mask-card'}>
      <div className="signal-bar" />
      <strong>{mask.name}</strong>
      <span>{mask.style}</span>
      {!dense && <p>{mask.rules.length > 0 ? mask.rules[0] : '当前面具未配置规则。'}</p>}
      <div className="tag-row">
        {mask.rules.slice(0, dense ? 2 : 4).map((tag) => <small key={tag}>{tag}</small>)}
      </div>
    </article>
  );
}

function ProfileSummary({ profile, compact = false }: { profile: MemoryProfile; compact?: boolean }) {
  return (
    <article className={compact ? 'profile-summary compact' : 'profile-summary'}>
      <div className="heat-ring" style={{ '--heat': `${profile.relationshipHeat}%` } as CSSProperties}>
        <strong>{profile.relationshipHeat ?? '未知'}</strong>
        <span>关系温度</span>
      </div>
      <div>
        <h3>{profile.displayName}</h3>
        <p>{profile.preferenceSummary}</p>
        <div className="tag-row">
          <small>{profile.subjectType}</small>
          <small>v{profile.version}</small>
          <small>{profile.updatedAt || 'no time'}</small>
        </div>
        {!compact && profile.facts.length > 0 && (
          <ul className="fact-list">
            {profile.facts.map((fact) => <li key={fact}>{fact}</li>)}
          </ul>
        )}
      </div>
    </article>
  );
}

function DreamList({ canSubmit = true, insights, compact = false }: { canSubmit?: boolean; insights: DreamInsight[]; compact?: boolean }) {
  const queryClient = useQueryClient();
  const refresh = () => Promise.all(['dream-insights', 'hypotheses'].map(key => queryClient.invalidateQueries({ queryKey: [key] })));
  const approveMutation = useMutation({
    mutationFn: approveDreamInsight,
    onSettled: refresh
  });
  const rejectMutation = useMutation({
    mutationFn: rejectDreamInsight,
    onSettled: refresh
  });
  const retryMutation = useMutation({ mutationFn: retryDreamAction, onSettled: refresh });
  const busy = approveMutation.isPending || rejectMutation.isPending || retryMutation.isPending;
  const error = approveMutation.error ?? rejectMutation.error ?? retryMutation.error;

  if (!insights.length) return <EmptyState title="暂无洞察" body="/api/dream/insights 当前没有返回数据。" />;

  return (
    <div className={compact ? 'dream-list compact' : 'dream-list'}>
      {error && <p role="alert" className="notice warning">{toProblem(error).message}</p>}
      {insights.map((insight) => (
        <article className="insight-card" key={insight.id}>
          <div className="card-row">
            <span className="status-chip resumed">{insight.insightType}</span>
            <span className={`status-chip ${insight.reviewStatus === 'PENDING_REVIEW' ? 'suspended' : 'done'}`}>{insight.reviewStatus}</span>
          </div>
          <strong>{insight.summary}</strong>
          {insight.reviewStatus === 'APPROVED' && <div role="status">
            <p>动作状态：{insight.actionStatus || '未知'}{insight.actionOutcome ? ` · ${insight.actionOutcome}` : ''}</p>
            {insight.actionDetail && <p>{insight.actionDetail}</p>}
            {insight.actionRuleId != null && <p>候选规则 #{insight.actionRuleId}，仍需单独审核。</p>}
            {insight.actionOutcome === 'AUTO_EXECUTED' && <p>影响条数：{insight.actionAffected ?? 0}</p>}
            {insight.actionStatus === 'LEGACY_REVIEW' && <p>请先核查历史动作结果；重试只会补偿过期草稿或关联唯一候选。</p>}
            {['FAILED', 'LEGACY_REVIEW'].includes(insight.actionStatus || '') &&
              <button disabled={!canSubmit || busy} onClick={() => retryMutation.mutate(insight.id)}>重试洞察动作</button>}
          </div>}
          {!compact && (
            <>
              <p>{jsonSummary(insight.proposedAction) || '暂无建议动作。'}</p>
              <div className="tag-row">
                <small>confidence {Math.round((insight.confidence ?? 0) * 100)}%</small>
                <small>{formatDate(insight.createdAt)}</small>
              </div>
            </>
          )}
          {insight.reviewStatus === 'PENDING_REVIEW' && (
            <div className="action-row">
              <button disabled={!canSubmit || busy} onClick={() => approveMutation.mutate(insight.id)}>批准</button>
              <button disabled={!canSubmit || busy} onClick={() => rejectMutation.mutate(insight.id)}>拒绝</button>
            </div>
          )}
        </article>
      ))}
    </div>
  );
}

function ContentPreview({ piece }: { piece: ContentPiece }) {
  return (
    <article className="content-preview">
      <div className="card-row">
        <span className="status-chip ready">{piece.status}</span>
        {piece.route && <span className="status-chip queued">{piece.route}</span>}
      </div>
      <strong>{piece.topic}</strong>
      <p>{piece.script || '暂无脚本文本。'}</p>
      <span className="muted">{formatDate(piece.createdAt)}</span>
    </article>
  );
}

function ContentList({ pieces }: { pieces: ContentPiece[] }) {
  if (!pieces.length) return <EmptyState title="暂无内容记录" body="/api/content 当前没有返回数据。" />;
  return (
    <div className="content-list">
      {pieces.map((piece) => <ContentPreview key={piece.id} piece={piece} />)}
    </div>
  );
}

function PendingToolList({ canSubmit = true, pending }: { canSubmit?: boolean; pending: PendingToolCall[] }) {
  const queryClient = useQueryClient();
  const refresh = () => Promise.all(['mcp-pending', 'mcp-recovery', 'tasks'].map(key => queryClient.invalidateQueries({ queryKey: [key] })));
  const approveMutation = useMutation({
    mutationFn: approveToolCall,
    onSuccess: refresh
  });
  const rejectMutation = useMutation({
    mutationFn: rejectToolCall,
    onSuccess: refresh
  });

  return (
    <div className="tool-pending-list">
      <ApiErrorStrip errors={[approveMutation.error, rejectMutation.error]} />
      {approveMutation.data && <p role="status">{approveMutation.data.uncertain ? '执行结果未知，请到 MCP 的执行恢复面板核对。' : approveMutation.data.success ? '工具执行成功。' : approveMutation.data.error || '审批处理中，请刷新状态。'}</p>}
      {rejectMutation.data && <p role="status">{rejectMutation.data.rejected ? '已拒绝。' : '审批状态已改变，请刷新。'}</p>}
      {!pending.length && <EmptyState title="暂无待审批工具" body="当前没有等待批准的工具调用。" />}
      {pending.map((item) => (
        <article className="tool-card" key={item.id}>
          <div className="card-row">
            <strong>{item.toolName}</strong>
            <span className="status-chip suspended">{item.risk || 'RISK'}</span>
          </div>
          <code>{item.argumentsJson}</code>
          <div className="task-meta">
            <span>{item.agentName || 'unknown agent'}</span>
            <span>{item.taskId || 'no task'}</span>
            <span>{formatDate(item.createdAt)}</span>
          </div>
          <div className="action-row">
            <button disabled={!canSubmit || approveMutation.isPending || rejectMutation.isPending} onClick={() => approveMutation.mutate(item.id)}>批准执行</button>
            <button disabled={!canSubmit || approveMutation.isPending || rejectMutation.isPending} onClick={() => rejectMutation.mutate(item.id)}>拒绝</button>
          </div>
        </article>
      ))}
    </div>
  );
}

function ToolList({ tools, selected, onSelect }: { tools: McpTool[]; selected: string; onSelect: (value: string) => void }) {
  if (!tools.length) return <EmptyState title="暂无 MCP 工具" body="MCP 未启用或没有发现工具。" />;
  return (
    <div className="tool-grid">
      {tools.map((tool) => (
        <button key={`${tool.serverName}-${tool.name}`} className={selected === tool.name ? 'tool-card selectable active' : 'tool-card selectable'} onClick={() => onSelect(tool.name)}>
          <div className="card-row">
            <strong>{tool.name}</strong>
            <span className="status-chip ready">{tool.serverName}</span>
          </div>
          <p>{tool.description || '无描述'}</p>
          <code>{tool.inputSchema}</code>
        </button>
      ))}
    </div>
  );
}

function ProviderCard({ provider }: { provider: AiProvider }) {
  return (
    <article className={provider.available ? 'provider-card available' : 'provider-card unavailable'}>
      <div className="card-row">
        <strong>{provider.name}</strong>
        <span className={provider.available ? 'status-chip done' : 'status-chip failed'}>{provider.available ? 'available' : 'offline'}</span>
      </div>
      <p>{provider.model}</p>
      <div className="tag-row">
        <small>{provider.route}</small>
        <small>{provider.cloud ? 'cloud' : 'local'}</small>
        {provider.capabilities.map((item) => <small key={item}>{item}</small>)}
      </div>
    </article>
  );
}

function MemoryItemTable({ canSubmit = true, items, onStatus }: { canSubmit?: boolean; items: MemoryItem[]; onStatus: (id: number, status: string) => void }) {
  if (!items.length) return <EmptyState title="暂无记忆条目" body="/api/memory/items 当前没有返回数据。" />;
  return (
    <div className="data-table memory-table">
      {items.map((item) => (
        <article className="table-row" key={item.id}>
          <div>
            <strong>{item.summary || item.content}</strong>
            <p>{item.content}</p>
          </div>
          <span>{item.subjectType}</span>
          <span>{item.memoryType}</span>
          <span className="status-chip ready">{item.status}</span>
          <div className="action-row tight">
            <button disabled={!canSubmit} onClick={() => onStatus(item.id, 'ACTIVE')}>ACTIVE</button>
            <button disabled={!canSubmit} onClick={() => onStatus(item.id, 'DELETED')}>DELETE</button>
          </div>
        </article>
      ))}
    </div>
  );
}

function RecallList({ logs }: { logs: MemoryRecallLog[] }) {
  if (!logs.length) return <EmptyState title="暂无召回日志" body="/api/memory/recall-logs 当前为空。" />;
  return (
    <div className="mini-list">
      {logs.slice(0, 12).map((log) => (
        <MiniLine
          key={log.id}
          title={`${log.subjectType || 'SUBJECT'} · ${log.subjectId || 'unknown'}`}
          body={log.contextPreview || `recalled: ${log.recalledMemoryIds || 'none'}`}
        />
      ))}
    </div>
  );
}

function IdentityList({ identities }: { identities: ExternalIdentity[] }) {
  if (!identities.length) return <EmptyState title="暂无身份映射" body="/api/memory/identities 当前为空。" />;
  return (
    <div className="identity-grid">
      {identities.map((identity) => (
        <article className="identity-card" key={identity.id}>
          <strong>{identity.displayName || identity.subjectId}</strong>
          <span>{identity.channel} · {identity.externalId}</span>
          <div className="tag-row">
            <small>{identity.subjectType}</small>
            <small>{identity.status}</small>
          </div>
        </article>
      ))}
    </div>
  );
}

function RagResults({ results }: { results: RagSearchResult[] }) {
  if (!results.length) return <EmptyState title="暂无搜索结果" body="输入查询后调用 /api/rag/search。" />;
  return (
    <div className="rag-results">
      {results.map((result) => (
        <article className="result-card" key={result.id}>
          <div className="card-row">
            <strong>{result.sourceType} · {result.sourceId}</strong>
            <span className="status-chip queued">{result.distance?.toFixed?.(4) ?? result.distance}</span>
          </div>
          <p>{result.content}</p>
        </article>
      ))}
    </div>
  );
}

function ReportPreview({ report, full = false }: { report: ResearchReport; full?: boolean }) {
  return (
    <article className="report-preview">
      <div className="report-metrics">
        <MetricMini label="失败任务" value={report.failedTaskCount} />
        <MetricMini label="待审草稿" value={report.pendingDraftCount} />
        <MetricMini label="被拒草稿" value={report.rejectedDraftCount} />
        <MetricMini label="召回次数" value={report.recallCount} />
      </div>
      <strong>{report.reportDate}</strong>
      <p className={full ? 'markdown-text full' : 'markdown-text'}>{report.summary}</p>
    </article>
  );
}

function ReportList({ reports }: { reports: ResearchReport[] }) {
  if (!reports.length) return <EmptyState title="暂无历史报告" body="/api/research/daily 当前为空。" />;
  return (
    <div className="mini-list">
      {reports.map((report) => <MiniLine key={report.id} title={report.reportDate} body={report.summary} />)}
    </div>
  );
}

function MetricMini({ label, value }: { label: string; value: number }) {
  return (
    <span className="metric-mini">
      <strong>{value}</strong>
      {label}
    </span>
  );
}

function MiniLine({ title, body }: { title: string; body: string }) {
  return (
    <div className="mini-item">
      <strong>{title}</strong>
      <span>{body}</span>
    </div>
  );
}

function ResultNote({ children }: { children: ReactNode }) {
  return <div className="result-note">{children}</div>;
}

function ApiErrorStrip({ errors }: { errors: unknown[] }) {
  if (!errors.length) return null;
  const unique = Array.from(new Map(errors.map((error) => {
    const problem = toProblem(error);
    return [`${problem.status ?? ''}:${problem.code ?? ''}:${problem.message}`, problem] as const;
  })).values());
  return (
    <div className="api-error-strip">
      {unique.slice(0, 4).map((problem) => (
        <Notice tone="warning" key={`${problem.status ?? ''}-${problem.code ?? ''}-${problem.message}`}>
          {problem.status ? `${problem.status} · ` : ''}{problem.code ? `${problem.code} · ` : ''}{problem.message}
        </Notice>
      ))}
    </div>
  );
}

function Notice({ children, tone = '' }: { children: ReactNode; tone?: string }) {
  return <div className={`notice ${tone}`}>{children}</div>;
}

function SmallEmpty({ text }: { text: string }) {
  return <div className="small-empty">{text}</div>;
}

function EmptyState({ title, body }: { title: string; body: string }) {
  return (
    <div className="empty-state">
      <CircleDashed size={22} />
      <strong>{title}</strong>
      <p>{body}</p>
    </div>
  );
}

function jsonSummary(value?: Record<string, unknown>): string {
  if (!value) return '';
  return JSON.stringify(value, null, 2);
}

function toProblem(error: unknown): ApiProblem {
  if (error && typeof error === 'object') {
    const candidate = error as Partial<ApiProblem>;
    if (typeof candidate.message === 'string') {
      return candidate as ApiProblem;
    }
  }
  return { message: error instanceof Error ? error.message : String(error) };
}

function isGlobalDashboardError(error: unknown): boolean {
  if (!error) return false;
  const problem = toProblem(error);
  // MCP 是可选工具层，默认关闭不应在所有页面顶部显示成全局故障；
  // 进入 MCP 页面时仍会由该页面自己的错误提示明确显示 MCP_DISABLED。
  return problem.code !== 'MCP_DISABLED';
}

function formatDate(value?: string): string {
  return value ? value.replace('T', ' ').slice(0, 16) : '';
}
