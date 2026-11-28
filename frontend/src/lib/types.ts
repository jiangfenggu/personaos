export type TaskStatus =
  | 'QUEUED'
  | 'READY'
  | 'RUNNING'
  | 'SUSPENDED'
  | 'RESUMED'
  | 'BLOCKED'
  | 'DONE'
  | 'FAILED'
  | 'ARCHIVED';

export type AgentType = string;

export interface TaskItem {
  taskId: string;
  taskType: string;
  status: TaskStatus;
  currentStep: string;
  agentName: AgentType;
  fromName: string;
  channel: string;
  content: string;
  draftId?: string;
  errorMessage?: string;
  risk: 'low' | 'medium' | 'high' | 'unknown';
  updatedAt: string;
}

export interface TaskRun {
  runId: string;
  taskId: string;
  agentName: string;
  attempt: number;
  status: string;
  outcome: string;
  summary: string;
  startedAt: string;
  endedAt?: string;
}

export interface TaskEvent {
  id: number;
  taskId: string;
  kind: string;
  operator: string;
  createdAt: string;
  payload: Record<string, unknown>;
}

export interface PersonaMask {
  id: string;
  name: string;
  style: string;
  rules: string[];
  active?: boolean;
}

export interface MemoryProfile {
  id: string;
  subjectType: 'CONTACT' | 'GROUP' | 'OWNER';
  subjectId: string;
  displayName: string;
  channel: string;
  relationship: string;
  relationshipHeat: number | null;
  preferenceSummary: string;
  facts: string[];
  version: number;
  updatedAt: string;
}

export interface ResearchReport {
  id: number;
  reportDate: string;
  windowFrom: string;
  windowTo: string;
  summary: string;
  failedTaskCount: number;
  pendingDraftCount: number;
  rejectedDraftCount: number;
  gatewayFailureCount: number;
  recallCount: number;
  createdAt: string;
}

export type DailyReview = ResearchReport;

export interface AiProvider {
  name: string;
  route: string;
  model: string;
  cloud: boolean;
  capabilities: string[];
  available: boolean;
}

export interface AiGatewayCandidate {
  id: number;
  sourceType: string;
  sourceId?: string;
  sourceUrl?: string;
  name?: string;
  baseUrl: string;
  keyFingerprint: string;
  providerType: string;
  model: string;
  status: 'NEW' | 'VALIDATING' | 'VALID' | 'INVALID' | 'PROMOTED' | string;
  validationError?: string;
  latencyMs?: number;
}

export interface AiGatewayEndpoint {
  id: number;
  sourceCandidateId?: number;
  sourceType?: string;
  name?: string;
  baseUrl: string;
  keyFingerprint: string;
  providerType: string;
  model: string;
  enabled: boolean;
  weight: number;
  priority: number;
  timeoutMs: number;
  failureCount: number;
  successCount: number;
  circuitStatus: 'CLOSED' | 'OPEN' | 'HALF_OPEN' | string;
  trustLevel: 'LOW' | 'MEDIUM' | 'HIGH' | string;
  validationStatus: 'VALID' | 'INVALID' | 'UNKNOWN' | string;
}

export interface AiGatewayCandidateInput {
  name: string;
  baseUrl: string;
  apiKey: string;
  providerType: string;
  model: string;
  sourceId?: string;
  sourceUrl?: string;
}

export interface AiGatewayEndpointUpdate {
  enabled?: boolean;
  weight?: number;
  priority?: number;
  timeoutMs?: number;
}

export interface GatewayValidationResult {
  success: boolean;
  latencyMs: number;
  error: string;
}

export interface DreamInsight {
  id: number;
  insightType: string;
  sourceRefs?: Record<string, unknown>;
  summary: string;
  proposedAction?: Record<string, unknown>;
  confidence?: number;
  reviewStatus: 'PENDING_REVIEW' | 'APPROVED' | 'REJECTED' | string;
  createdAt: string;
  reviewedAt?: string;
  actionStatus?: 'NOT_REQUESTED' | 'PENDING' | 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'LEGACY_REVIEW';
  actionOutcome?: string;
  actionDetail?: string;
  actionAffected?: number;
  actionRuleId?: number;
  actionAttempts?: number;
  actionDeadline?: string;
}

/** Approval and action execution have separate persisted results. */
export interface DreamApproveResult {
  insight: DreamInsight;
  actionResult: { outcome: string; detail?: string; affected: number; hypothesisRuleId?: number };
}

export interface ContentPiece {
  id: number;
  topic: string;
  script: string;
  status: string;
  platform?: string;
  route?: string;
  createdAt: string;
}

export interface McpTool {
  name: string;
  description: string;
  serverName: string;
  inputSchema: string;
}

export interface McpServerStatus {
  name: string;
  enabled: boolean;
  baseUrlConfigured: boolean;
}

export interface McpStatus {
  enabled: boolean;
  configuredServers: number;
  discoveredTools: number;
  servers: McpServerStatus[];
}

export interface PendingToolCall {
  id: number;
  toolName: string;
  argumentsJson: string;
  taskId?: string;
  agentName?: string;
  risk?: string;
  status: string;
  resultContent?: string;
  createdAt: string;
  decidedAt?: string;
  executionToken?: string;
  executionDeadline?: string;
  decisionNote?: string;
}

export interface McpToolResult {
  success: boolean;
  uncertain?: boolean;
  blocked: boolean;
  content?: string;
  error?: string;
  pendingId?: number;
}

export interface RagSearchResult {
  id: number;
  content: string;
  sourceType: string;
  sourceId: string;
  distance: number;
}

export interface MemoryItem {
  id: number;
  ownerId: string;
  subjectType: string;
  subjectId: string;
  memoryType: string;
  scopeType?: string;
  scopeId?: string;
  content: string;
  summary?: string;
  attributesJson?: Record<string, unknown>;
  importanceScore?: number;
  confidenceScore?: number;
  sourceCount?: number;
  status: string;
  validFrom?: string;
  validTo?: string;
  createdAt: string;
  updatedAt?: string;
}

export interface MemoryRecallLog {
  id: number;
  taskId?: string;
  ownerId?: string;
  subjectType?: string;
  subjectId?: string;
  channel?: string;
  externalId?: string;
  recalledMemoryIds?: string;
  contextPreview?: string;
  metadataJson?: Record<string, unknown>;
  createdAt: string;
}

export interface ExternalIdentity {
  id: number;
  ownerId: string;
  subjectType: string;
  subjectId: string;
  channel: string;
  externalId: string;
  displayName?: string;
  status: string;
  createdAt: string;
  updatedAt?: string;
}

export interface ApiProblem {
  code?: string;
  message: string;
  status?: number;
}
