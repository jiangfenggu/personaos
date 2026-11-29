import type {
  AiGatewayCandidate,
  AiGatewayCandidateInput,
  AiGatewayEndpoint,
  AiGatewayEndpointUpdate,
  AiProvider,
  ApiProblem,
  ContentPiece,
  DailyReview,
  DreamInsight,
  DreamApproveResult,
  ExternalIdentity,
  GatewayValidationResult,
  McpTool,
  McpToolResult,
  MemoryItem,
  MemoryProfile,
  MemoryRecallLog,
  McpStatus,
  PendingToolCall,
  RagSearchResult,
  ResearchReport,
  TaskEvent,
  TaskItem,
  TaskRun,
  TaskStatus
} from './types';

const apiBase = '/api';

export interface ConsoleSession {
  mode: 'local' | 'token';
  authenticated: boolean;
  approvalAuthenticated: boolean;
  mcpEnabled: boolean;
  csrfToken: string;
}
let consoleCsrf = '';
export function setConsoleCsrf(value: string): void { consoleCsrf = value; }
async function sessionRequest(method: string, body?: object): Promise<ConsoleSession> {
  const response = await fetch('/api/console/session', {
    method, credentials: 'same-origin', cache: 'no-store',
    headers: { ...(body ? { 'Content-Type': 'application/json' } : {}),
      ...(consoleCsrf ? { 'X-PersonaOS-CSRF': consoleCsrf } : {}) },
    body: body ? JSON.stringify(body) : undefined
  });
  if (!response.ok) throw await toProblem(response);
  return response.json();
}
export const getConsoleSession = () => sessionRequest('GET');
export const loginConsole = (adminToken: string, approvalToken: string) => sessionRequest('POST', { adminToken, approvalToken });
export const logoutConsole = () => sessionRequest('DELETE');

export async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const headers = new Headers(init?.headers);
  if (init?.body) headers.set('Content-Type', 'application/json');
  if (consoleCsrf && init?.method && !['GET', 'HEAD', 'OPTIONS'].includes(init.method.toUpperCase())) headers.set('X-PersonaOS-CSRF', consoleCsrf);
  const response = await fetch(`${apiBase}${path}`, {
    ...init,
    credentials: 'same-origin',
    headers
  });

  if (!response.ok) {
    const problem = await toProblem(response);
    if (problem.code === 'ADMIN_TOKEN_INVALID' || problem.code === 'ADMIN_TOKEN_NOT_CONFIGURED') {
      window.dispatchEvent(new Event('personaos:session-expired'));
    }
    throw problem;
  }

  if (response.status === 204) {
    return null as T;
  }

  return response.json() as Promise<T>;
}

async function toProblem(response: Response): Promise<ApiProblem> {
  try {
    const body = await response.json();
    return {
      code: typeof body.code === 'string' ? body.code : undefined,
      message: typeof body.message === 'string' ? body.message : `Request failed: ${response.status}`,
      status: response.status
    };
  } catch {
    return { message: `Request failed: ${response.status}`, status: response.status };
  }
}

export async function getHealth(): Promise<string> {
  try {
    const response = await fetch(`${apiBase}/wechat/health`);
    if (!response.ok) {
      throw new Error('health unavailable');
    }
    return response.text();
  } catch {
    return 'PersonaOS backend disconnected';
  }
}

export async function listTasks(): Promise<TaskItem[]> {
  return (await listTaskPage()).items;
}

/** 游标属于服务端排序，不能对已加载的有限任务做“假分页”。 */
export async function listTaskPage(cursor?: string, status?: string, q?: string): Promise<{items: TaskItem[]; nextCursor: string | null}> {
  const params = new URLSearchParams({limit: '50'});
  if (cursor) params.set('cursor', cursor); if (status) params.set('status', status); if (q) params.set('q', q);
  const page = await request<{items: TaskStateView[]; nextCursor: string | null}>(`/task-pages?${params}`);
  return {...page, items: page.items.map(toTaskItem)};
}

/** 下载沿用同源 HttpOnly 会话，返回 Blob URL 给播放器；调用者负责撤销 URL。 */
export async function downloadAsset(id: string): Promise<Blob> {
  const response = await fetch(`/api/assets/${encodeURIComponent(id)}/content`, { credentials: 'same-origin' });
  if (!response.ok) throw await toProblem(response); return response.blob();
}

export async function listTaskRuns(taskId: string): Promise<TaskRun[]> {
  if (!taskId) return [];
  return request<TaskRun[]>(`/tasks/${encodeURIComponent(taskId)}/runs`);
}

export async function listTaskEvents(taskId: string): Promise<TaskEvent[]> {
  if (!taskId) return [];
  return request<TaskEvent[]>(`/tasks/${encodeURIComponent(taskId)}/events`);
}

export async function listPersonaMasks(): Promise<PersonaMaskView[]> {
  return (await request<PersonaMaskView[]>('/persona/masks')).map((mask) => ({
    id: mask.id,
    name: mask.name || 'PersonaOS',
    style: mask.style || '未配置风格',
    rules: mask.rules ?? [],
    active: mask.active
  }));
}

export async function listProfiles(): Promise<MemoryProfile[]> {
  const profileViews = await request<MemoryProfileView[]>('/memory/profiles?limit=80');
  return profileViews.map(toMemoryProfile);
}

export async function listAiProviders(): Promise<AiProvider[]> {
  return request<AiProvider[]>('/ai/providers');
}

export async function listAiGatewayCandidates(): Promise<AiGatewayCandidate[]> {
  return request<AiGatewayCandidate[]>('/admin/ai-gateways/candidates?limit=80');
}

export async function createAiGatewayCandidate(input: AiGatewayCandidateInput): Promise<AiGatewayCandidate> {
  return request<AiGatewayCandidate>('/admin/ai-gateways/candidates', {
    method: 'POST',
    body: JSON.stringify(input)
  });
}

export async function validateAiGatewayCandidate(id: number): Promise<GatewayValidationResult> {
  return request<GatewayValidationResult>(`/admin/ai-gateways/candidates/${id}/validate`, {
    method: 'POST'
  });
}

export async function promoteAiGatewayCandidate(id: number): Promise<AiGatewayEndpoint> {
  return request<AiGatewayEndpoint>(`/admin/ai-gateways/candidates/${id}/promote`, {
    method: 'POST'
  });
}

export async function listAiGatewayEndpoints(): Promise<AiGatewayEndpoint[]> {
  return request<AiGatewayEndpoint[]>('/admin/ai-gateways?limit=80');
}

export async function updateAiGatewayEndpoint(id: number, input: AiGatewayEndpointUpdate): Promise<AiGatewayEndpoint> {
  return request<AiGatewayEndpoint>(`/admin/ai-gateways/${id}`, {
    method: 'PATCH',
    body: JSON.stringify(input)
  });
}

export async function deleteAiGatewayEndpoint(id: number): Promise<{ deleted: boolean }> {
  return request<{ deleted: boolean }>(`/admin/ai-gateways/${id}`, {
    method: 'DELETE'
  });
}

export async function getLatestDailyReview(): Promise<DailyReview | null> {
  return request<DailyReview | null>('/research/daily/latest');
}

export async function listResearchReports(): Promise<ResearchReport[]> {
  return request<ResearchReport[]>('/research/daily?limit=14');
}

export async function listDreamInsights(): Promise<DreamInsight[]> {
  return request<DreamInsight[]>('/dream/insights?limit=50');
}

export async function runDream(hours = 24): Promise<DreamInsight[]> {
  return request<DreamInsight[]>(`/dream/run?hours=${hours}`, { method: 'POST' });
}

export async function approveDreamInsight(id: number): Promise<DreamApproveResult> {
  return request<DreamApproveResult>(`/dream/insights/${id}/approve`, { method: 'POST' });
}

/** Repeating approval never retries a failed action; retries use an explicit endpoint. */
export function retryDreamAction(id: number): Promise<DreamApproveResult> {
  return request<DreamApproveResult>(`/dream/insights/${id}/retry-action`, { method: 'POST' });
}

export async function rejectDreamInsight(id: number): Promise<DreamInsight> {
  return request<DreamInsight>(`/dream/insights/${id}/reject`, { method: 'POST' });
}

export async function listContentPieces(): Promise<ContentPiece[]> {
  return request<ContentPiece[]>('/content?limit=14');
}

export async function getLatestContentPiece(): Promise<ContentPiece | null> {
  return request<ContentPiece | null>('/content/latest');
}

export async function produceContent(topic: string, requestKey: string): Promise<{ taskId: string }> {
  return request<{ taskId: string }>('/content/produce', {
    method: 'POST',
    body: JSON.stringify({ topic }),
    headers: { 'Idempotency-Key': requestKey }
  });
}

export async function getMcpStatus(): Promise<McpStatus> {
  return request<McpStatus>('/mcp/status');
}

export async function listMcpTools(): Promise<McpTool[]> {
  return request<McpTool[]>('/mcp/tools');
}

export async function listPendingToolCalls(): Promise<PendingToolCall[]> {
  return request<PendingToolCall[]>('/mcp/pending');
}

/** Recovery never executes a tool; the attempt token prevents stale-page decisions. */
export const listToolRecovery = () => request<PendingToolCall[]>('/mcp/recovery');
export function reconcileTool(input: { id: number; executionToken: string; resolution: string; resultContent: string; note: string }) {
  return request<{ reconciled: boolean }>('/mcp/reconcile', { method: 'POST', body: JSON.stringify(input) });
}

/** Parse before enqueueing so malformed arguments cannot silently become an empty object. */
export function submitExecution(toolName: string, raw: string, requestKey: string) {
  const args: unknown = JSON.parse(raw);
  if (!args || Array.isArray(args) || typeof args !== 'object') throw new Error('工具参数必须是 JSON 对象');
  return request<{ taskId: string }>('/execution/tool-call', { method: 'POST', headers: { 'Idempotency-Key': requestKey }, body: JSON.stringify({ toolName, arguments: args }) });
}
export const triggerResearch = (requestKey: string) => request<{ taskId: string }>('/research/pipeline', { method: 'POST', headers: { 'Idempotency-Key': requestKey } });
export interface Hypothesis {
  id: number; ruleType: string; status: string; confidence?: number;
  conditionJson?: Record<string, unknown>; actionJson?: Record<string, unknown>; activationNote?: string;
}
export const listHypotheses = () => request<Hypothesis[]>('/memory/hypotheses?limit=50');
export const reviewHypothesis = (id: number, status: string) => request<Hypothesis>(`/memory/hypotheses/${id}/status`, {
  method: 'PATCH', body: JSON.stringify({ status })
});

export async function approveToolCall(id: number): Promise<McpToolResult> {
  return request<McpToolResult>('/mcp/approve', {
    method: 'POST',
    body: JSON.stringify({ id })
  });
}

export async function rejectToolCall(id: number): Promise<{ rejected: boolean }> {
  return request<{ rejected: boolean }>('/mcp/reject', {
    method: 'POST',
    body: JSON.stringify({ id })
  });
}

export async function callMcpTool(toolName: string, args: string, taskId = 'console', agentName = 'Console'): Promise<McpToolResult> {
  return request<McpToolResult>('/mcp/call', {
    method: 'POST',
    body: JSON.stringify({ toolName, arguments: args, taskId, agentName })
  });
}

export async function searchRag(q: string, k = 5): Promise<RagSearchResult[]> {
  return request<RagSearchResult[]>(`/rag/search?q=${encodeURIComponent(q)}&k=${k}`);
}

export async function ingestRag(content: string, sourceType: string, sourceId: string, visibility = 'OWNER_PRIVATE', subjectType?: string, subjectId?: string): Promise<{ id: number }> {
  return request<{ id: number }>('/rag/ingest', {
    method: 'POST',
    body: JSON.stringify({ content, sourceType, sourceId, visibility, subjectType, subjectId })
  });
}

export async function listMemoryItems(): Promise<MemoryItem[]> {
  return request<MemoryItem[]>('/memory/items?limit=60');
}

export async function updateMemoryStatus(memoryId: number, status: string): Promise<MemoryItem> {
  return request<MemoryItem>(`/memory/items/${memoryId}/status`, {
    method: 'PATCH',
    body: JSON.stringify({ status })
  });
}

export async function listMemoryRecallLogs(): Promise<MemoryRecallLog[]> {
  return request<MemoryRecallLog[]>('/memory/recall-logs?limit=40');
}

export async function listExternalIdentities(): Promise<ExternalIdentity[]> {
  return request<ExternalIdentity[]>('/memory/identities?limit=60');
}

interface TaskStateView {
  agentName?: string;
  channel?: string;
  risk?: TaskItem['risk'];
  taskId: string;
  taskType: string;
  status: string;
  currentStep: string;
  fromId?: string;
  fromName?: string;
  content?: string;
  draftId?: string;
  errorMessage?: string;
  createdAt?: string;
  updatedAt?: string;
}

interface PersonaMaskView {
  id: string;
  name: string;
  style: string;
  rules: string[];
  active?: boolean;
}

interface MemoryProfileView {
  id: number;
  ownerId: string;
  subjectType: string;
  subjectId: string;
  profileJson?: Record<string, unknown>;
  sourceMemoryIds?: string;
  version?: number;
  updatedAt?: string;
}

function toTaskItem(view: TaskStateView): TaskItem {
  return {
    taskId: view.taskId,
    taskType: view.taskType,
    status: normalizeStatus(view.status),
    currentStep: view.currentStep || 'UNKNOWN',
    agentName: view.agentName || 'unknown',
    fromName: view.fromName || view.fromId || 'unknown',
    channel: view.channel || 'UNKNOWN',
    content: view.content || view.errorMessage || '',
    draftId: view.draftId,
    errorMessage: view.errorMessage,
    risk: view.risk || 'unknown',
    updatedAt: formatDate(view.updatedAt || view.createdAt)
  };
}

function toMemoryProfile(view: MemoryProfileView): MemoryProfile {
  const profile = view.profileJson ?? {};
  const facts = Array.isArray(profile.facts) ? profile.facts.map(String) : [];
  return {
    id: String(view.id),
    subjectType: normalizeSubjectType(view.subjectType),
    subjectId: view.subjectId,
    displayName: stringValue(profile.displayName) || view.subjectId,
    channel: stringValue(profile.channel) || 'SYSTEM',
    relationship: stringValue(profile.relationship) || view.subjectType,
    relationshipHeat: profile.relationshipHeat == null && profile.heat == null ? null : clamp(Number(profile.relationshipHeat ?? profile.heat), 0, 100),
    preferenceSummary: stringValue(profile.preferenceSummary) || '暂无画像摘要',
    facts,
    version: view.version ?? 1,
    updatedAt: formatDate(view.updatedAt)
  };
}

function normalizeStatus(status: string): TaskStatus {
  const allowed: TaskStatus[] = ['QUEUED', 'READY', 'RUNNING', 'SUSPENDED', 'RESUMED', 'BLOCKED', 'DONE', 'FAILED', 'ARCHIVED'];
  return allowed.includes(status as TaskStatus) ? status as TaskStatus : 'QUEUED';
}

function normalizeSubjectType(subjectType: string): MemoryProfile['subjectType'] {
  if (subjectType === 'GROUP' || subjectType === 'OWNER') return subjectType;
  return 'CONTACT';
}

function inferAgent(taskType: string): TaskItem['agentName'] {
  if (taskType?.includes('SOCIAL') || taskType?.includes('OWNER_COMMAND')) return 'Social';
  if (taskType?.includes('RESEARCH')) return 'Research';
  if (taskType?.includes('CONTENT')) return 'Content';
  return 'Execution';
}

function stringValue(value: unknown): string {
  return typeof value === 'string' ? value : '';
}

function clamp(value: number, min: number, max: number): number {
  if (Number.isNaN(value)) return min;
  return Math.max(min, Math.min(max, value));
}

function formatDate(value?: string): string {
  return value ? value.replace('T', ' ').slice(0, 16) : '';
}
