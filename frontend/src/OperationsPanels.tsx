import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { listHypotheses, listToolRecovery, reconcileTool, reviewHypothesis, setConsoleTokens, submitExecution, triggerResearch } from './lib/api';
import type { PendingToolCall } from './lib/types';
import { useSubmissionKey } from './lib/useSubmissionKey';

/** Credentials apply to all console calls but disappear when this page is reloaded. */
export function ConsoleAccess() {
  const client = useQueryClient();
  const [admin, setAdmin] = useState('');
  const [approval, setApproval] = useState('');
  const [message, setMessage] = useState('');
  return <details className="panel access-panel">
    <summary>控制台访问令牌</summary>
    <form className="form-stack" onSubmit={async e => {
      e.preventDefault();
      // Cancel older reads before clearing their cache; credentials never enter query keys.
      await client.cancelQueries();
      setConsoleTokens(admin, approval);
      await client.resetQueries();
      setAdmin(''); setApproval('');
      setMessage('令牌已应用。刷新页面后需重新填写。');
    }}>
      <p>填写服务端配置的管理令牌和 MCP 审批令牌，仅在当前页面内存中使用。</p>
      <label>管理令牌<input type="password" autoComplete="off" value={admin} onChange={e => setAdmin(e.target.value)} /></label>
      <label>MCP 审批令牌<input type="password" autoComplete="off" value={approval} onChange={e => setApproval(e.target.value)} /></label>
      <div className="action-row"><button type="submit">应用令牌</button><button type="button" onClick={async () => {
        await client.cancelQueries(); setConsoleTokens('', ''); setAdmin(''); setApproval('');
        await client.resetQueries(); setMessage('已清除令牌。');
      }}>清除令牌</button></div>
      <p role="status">{message}</p>
    </form>
  </details>;
}

function ErrorMessage({ error }: { error: unknown }) {
  if (!error) return null;
  const message = typeof error === 'object' && 'message' in error ? String(error.message) : '操作失败，请刷新后检查状态';
  return <p role="alert" className="notice warning">{message}</p>;
}

/** Exposes the existing queued execution contract; writes still wait for MCP approval. */
export function ExecutionSubmit() {
  const client = useQueryClient();
  const [tool, setTool] = useState('');
  const [args, setArgs] = useState('{}');
  const submission = useSubmissionKey();
  const mutation = useMutation({ mutationFn: () => submitExecution(tool.trim(), args, submission.forPayload(JSON.stringify([tool.trim(), args]))),
    onSuccess: () => { submission.accepted(); return client.invalidateQueries({ queryKey: ['tasks'] }); } });
  return <section className="panel operations-panel"><h3>提交执行任务</h3>
    <p>任务由执行 Agent 处理，外部写操作仍需在审批队列批准。</p>
    <form className="form-stack" onSubmit={e => { e.preventDefault(); mutation.mutate(); }}>
      <label>工具名称<input required disabled={mutation.isPending} maxLength={128} value={tool} onChange={e => setTool(e.target.value)} /></label>
      <label>工具参数（JSON 对象）<textarea required disabled={mutation.isPending} maxLength={65536} value={args} onChange={e => setArgs(e.target.value)} /></label>
      <button disabled={!tool.trim() || mutation.isPending}>提交任务</button>
    </form>
    <ErrorMessage error={mutation.error} />
    {mutation.data && <p role="status">已接收：{mutation.data.taskId}</p>}
  </section>;
}

export function ResearchTrigger() {
  const client = useQueryClient();
  const submission = useSubmissionKey();
  const mutation = useMutation({ mutationFn: () => triggerResearch(submission.forPayload('{}')),
    onSuccess: () => { submission.accepted(); return client.invalidateQueries({ queryKey: ['tasks'] }); } });
  return <section className="panel operations-panel"><h3>运行研究流水线</h3>
    <p>聚合运行数据并提炼行动建议，完成后可在任务流转中查看状态。</p>
    <button disabled={mutation.isPending} onClick={() => mutation.mutate()}>启动研究流水线</button>
    <ErrorMessage error={mutation.error} />
    {mutation.data && <p role="status">已接收：{mutation.data.taskId}</p>}
  </section>;
}

/** Unknown outcomes require explicit evidence; no recovery action dispatches a tool. */
export function ToolRecovery() {
  const query = useQuery({ queryKey: ['mcp-recovery'], queryFn: listToolRecovery, retry: false, refetchInterval: 10000 });
  return <section className="panel operations-panel"><h3>执行恢复与结果核对</h3>
    <p>执行中请等待。结果未知时，先核实外部系统记录，再提交结论；确认未执行只会重新开放审批。</p>
    <ErrorMessage error={query.error} />
    {query.isPending && <p role="status">正在加载恢复记录…</p>}
    {query.data?.length === 0 && <p>暂无需要恢复的工具调用。</p>}
    {query.data?.map(item => <RecoveryItem key={`${item.id}:${item.executionToken}`} item={item} />)}
  </section>;
}

function RecoveryItem({ item }: { item: PendingToolCall }) {
  const client = useQueryClient();
  const [resolution, setResolution] = useState('');
  const [note, setNote] = useState('');
  const [result, setResult] = useState('');
  const [confirmed, setConfirmed] = useState(false);
  const mutation = useMutation({ mutationFn: () => reconcileTool({ id: item.id, executionToken: item.executionToken!, resolution, resultContent: result, note }),
    onSuccess: () => Promise.all(['mcp-recovery', 'mcp-pending', 'tasks'].map(key => client.invalidateQueries({ queryKey: [key] }))) });
  return <article className="tool-card"><strong>#{item.id} · {item.toolName} · {item.status}</strong>
    <pre>{item.argumentsJson}</pre><p>{item.decisionNote}</p>
    {item.status === 'UNCERTAIN' && <form className="form-stack" onSubmit={e => { e.preventDefault(); mutation.mutate(); }}>
      <label>核对结论<select required value={resolution} onChange={e => { setResolution(e.target.value); setConfirmed(false); }}>
        <option value="">请选择已核实的结论</option><option value="EXECUTED">已执行成功</option>
        <option value="FAILED">已确认执行失败</option><option value="NOT_EXECUTED">已确认未执行，重新开放审批</option>
      </select></label>
      <label>核对依据<textarea required maxLength={2000} value={note} onChange={e => setNote(e.target.value)} /></label>
      <label>执行结果或产物地址<textarea required={resolution === 'EXECUTED'} maxLength={65536} value={result} onChange={e => setResult(e.target.value)} /></label>
      <label className="confirm-check"><input type="checkbox" checked={confirmed} onChange={e => setConfirmed(e.target.checked)} />我已核实外部记录并确认此结论</label>
      <button disabled={!confirmed || !resolution || !note.trim() || (resolution === 'EXECUTED' && !result.trim()) || !item.executionToken || mutation.isPending}>提交核对结论</button>
    </form>}
    <ErrorMessage error={mutation.error} />
  </article>;
}

/** Approval results include activation notes because review and actual activation may differ. */
export function HypothesisReview() {
  const client = useQueryClient();
  const query = useQuery({ queryKey: ['hypotheses'], queryFn: listHypotheses, retry: false });
  const mutation = useMutation({ mutationFn: ({ id, status }: { id: number; status: string }) => reviewHypothesis(id, status),
    onSuccess: () => client.invalidateQueries({ queryKey: ['hypotheses'] }) });
  return <section className="panel operations-panel"><h3>候选规则审核</h3>
    <ErrorMessage error={query.error ?? mutation.error} />
    {query.isPending && <p>正在加载候选规则…</p>}
    {query.data?.length === 0 && <p>暂无候选规则。</p>}
    {query.data?.map(item => <article className="tool-card" key={item.id}>
      <strong>#{item.id} · {item.ruleType} · {item.status}</strong>
      <pre>{JSON.stringify({ condition: item.conditionJson, action: item.actionJson }, null, 2)}</pre>
      {item.activationNote && <p>{item.activationNote}</p>}
      {['PENDING_REVIEW', 'APPROVED'].includes(item.status) && <div className="action-row">
        <button disabled={mutation.isPending} onClick={() => mutation.mutate({ id: item.id, status: 'APPROVED' })}>{item.status === 'APPROVED' ? '重试规则生效' : '通过规则'}</button>
        <button disabled={mutation.isPending} onClick={() => mutation.mutate({ id: item.id, status: 'REJECTED' })}>拒绝规则</button>
      </div>}
    </article>)}
  </section>;
}
