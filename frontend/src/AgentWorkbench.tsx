import { useEffect, useState } from "react";
import type { ReactNode } from "react";
import {
  useInfiniteQuery,
  useMutation,
  useQuery,
  useQueryClient,
} from "@tanstack/react-query";
import {
  downloadAsset,
  listContentPieces,
  listExternalIdentities,
  listMemoryItems,
  listTaskPage,
  request,
} from "./lib/api";
import { useSubmissionKey } from "./lib/useSubmissionKey";

type Row = Record<string, unknown>;
const text = (value: unknown) => (value == null ? "未知" : String(value));
const idOf = (row: Row) => text(row.id ?? row.draft_id);
const pretty = (value: unknown) => {
  if (typeof value === "string") {
    try {
      return JSON.stringify(JSON.parse(value), null, 2);
    } catch {
      return value;
    }
  }
  return JSON.stringify(value, null, 2);
};

/** 所有新增操作复用现有令牌客户端；版本冲突后刷新服务器状态，避免旧页面继续给出错误操作。 */
function useCommand() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({
      path,
      data,
      method = "POST",
    }: {
      path: string;
      data?: unknown;
      method?: string;
    }) =>
      request<Row>(path, {
        method,
        body: data == null ? undefined : JSON.stringify(data),
      }),
    onSuccess: () => client.invalidateQueries(),
    onError: () => client.invalidateQueries(),
  });
}
function ErrorNotice({ error }: { error: unknown }) {
  if (!error) return null;
  return (
    <p role="alert" className="notice warning">
      {typeof error === "object" && "message" in error
        ? String(error.message)
        : "请求失败，请重试。"}
    </p>
  );
}
function Details({
  value,
  title = "查看详细记录",
}: {
  value: unknown;
  title?: string;
}) {
  return (
    <details className="record-details">
      <summary>{title}</summary>
      <pre>{pretty(value)}</pre>
    </details>
  );
}
function State({ value }: { value: unknown }) {
  const labels: Record<string, string> = { PENDING: '待审核', APPROVED: '已批准', REJECTED: '已拒绝',
    READY: '待执行', RUNNING: '执行中', DONE: '已完成', FAILED: '失败', SUSPENDED: '等待确认',
    SENT: '已发送', SENDING: '发送中', SEND_UNCERTAIN: '发送结果待核对', EXPIRED: '已过期',
    EDITED_AND_SENT: '修改后已发送', LEGACY_REVIEW: '历史记录待审核', ACTIVE: '生效中',
    CONFIRMED: '已确认', DISMISSED: '已忽略', DRAFT: '草稿', BLOCKED: '已阻塞' };
  return <span className="workbench-state" title={text(value)}>{labels[text(value)] ?? text(value)}</span>;
}

/** before 是数据库记录游标；每页独立请求，不能把前端数组截断冒充服务端分页。 */
function Records({
  path,
  title,
  children,
}: {
  path: string;
  title: string;
  children: (row: Row) => ReactNode;
}) {
  const query = useInfiniteQuery({
    queryKey: ["records", path],
    initialPageParam: undefined as string | undefined,
    queryFn: ({ pageParam }) =>
      request<Row[]>(
        `${path}${path.includes("?") ? "&" : "?"}limit=50${pageParam ? `&before=${encodeURIComponent(pageParam)}` : ""}`,
      ),
    getNextPageParam: (page) =>
      page.length === 50 ? idOf(page[page.length - 1]) : undefined,
  });
  const rows = query.data?.pages.flat() ?? [];
  return (
    <section className="panel workbench-panel">
      <div className="workbench-heading">
        <h3>{title}</h3>
        <button onClick={() => query.refetch()} disabled={query.isFetching}>
          刷新
        </button>
      </div>
      <ErrorNotice error={query.error} />
      {query.isPending && <p role="status">正在读取…</p>}
      {!query.isPending && !query.error && !rows.length && (
        <div className="workbench-empty"><strong>暂时没有{title}</strong><p>有新的记录时会显示在这里，你也可以稍后刷新查看。</p></div>
      )}
      <div className="workbench-records">
        {rows.map((row) => (
          <article className="workbench-record" key={idOf(row)}>
            {children(row)}
          </article>
        ))}
      </div>
      {query.hasNextPage && (
        <button
          disabled={query.isFetchingNextPage}
          onClick={() => query.fetchNextPage()}
        >
          加载下一页
        </button>
      )}
    </section>
  );
}

export function RiskReviewPanel() {
  return (
    <Records title="风险复核" path="/risk-reviews?status=PENDING">
      {(row) => <RiskReview row={row} />}
    </Records>
  );
}
function RiskReview({ row }: { row: Row }) {
  const [note, setNote] = useState("");
  const command = useCommand();
  const decide = (decision: string) =>
    command.mutate({
      path: `/risk-reviews/${row.id}/decisions`,
      data: { version: row.version, decision, note },
    });
  return (
    <>
      <div className="workbench-heading">
        <strong>{text(row.reason)}</strong>
        <State value={row.status} />
      </div>
      <p>{text(row.summary)}</p>
      <p className="workbench-meta">
        {text(row.channel)} · 任务 {text(row.task_id)} · 审核版本{" "}
        {text(row.version)}
      </p>
      <label>
        复核备注
        <textarea
          maxLength={2000}
          value={note}
          onChange={(e) => setNote(e.target.value)}
        />
      </label>
      <p>允许继续后会生成待审草稿，消息仍需单独批准发送。</p>
      <div className="action-row">
        <button disabled={command.isPending} onClick={() => decide("APPROVED")}>
          允许继续生成草稿
        </button>
        <button disabled={command.isPending} onClick={() => decide("REJECTED")}>
          拒绝此任务
        </button>
      </div>
      <ErrorNotice error={command.error} />
    </>
  );
}

export function DraftGovernance() {
  const [status, setStatus] = useState("PENDING");
  return (
    <>
      <label className="workbench-filter">
        草稿状态
        <select value={status} onChange={(e) => setStatus(e.target.value)}>
          {[
            "PENDING",
            "SENDING",
            "SEND_UNCERTAIN",
            "SENT",
            "EDITED_AND_SENT",
            "REJECTED",
            "EXPIRED",
            "LEGACY_REVIEW",
            "",
          ].map((s) => (
            <option key={s} value={s}>
              {s || "全部"}
            </option>
          ))}
        </select>
      </label>
      <Records
        title="草稿治理"
        path={`/drafts${status ? `?status=${status}` : ""}`}
      >
        {(row) => <DraftRow row={row} />}
      </Records>
    </>
  );
}
function DraftRow({ row }: { row: Row }) {
  const [content, setContent] = useState(text(row.draft_content));
  const [checked, setChecked] = useState(false);
  const command = useCommand();
  useEffect(() => setContent(text(row.draft_content)), [row.draft_content]);
  const decide = (decision: string) =>
    command.mutate({
      path: `/drafts/${row.draft_id}/decisions`,
      data: { version: row.version, decision, content },
    });
  const reconcile = (resolution: string) =>
    command.mutate({
      path: `/drafts/${row.draft_id}/reconciliation`,
      data: { version: row.version, attempt: row.send_attempt, resolution },
    });
  return (
    <>
      <div className="workbench-heading">
        <strong>
          {text(row.to_name)} · {text(row.channel)}
        </strong>
        <State value={row.status} />
      </div>
      <p className="workbench-meta">
        收件人 {text(row.to_id)} · 草稿 {text(row.draft_id)}
      </p>
      <Details title="查看原消息" value={row.original_content} />
      <label>
        回复内容
        <textarea
          maxLength={8000}
          value={content}
          readOnly={row.status !== "PENDING"}
          onChange={(e) => setContent(e.target.value)}
        />
      </label>
      {row.status === "PENDING" && (
        <div className="action-row">
          <button
            disabled={command.isPending}
            onClick={() =>
              decide(
                content === row.draft_content
                  ? "APPROVED"
                  : "EDITED_AND_APPROVED",
              )
            }
          >
            批准发送此内容
          </button>
          <button
            disabled={command.isPending}
            onClick={() => decide("REJECTED")}
          >
            拒绝草稿
          </button>
        </div>
      )}
      {row.status === "SEND_UNCERTAIN" && (
        <>
          <label className="confirm-check">
            <input
              type="checkbox"
              checked={checked}
              onChange={(e) => setChecked(e.target.checked)}
            />
            已在实际消息平台核对本次发送结果
          </label>
          <div className="action-row">
            <button
              disabled={!checked || command.isPending || !row.send_attempt}
              onClick={() => reconcile("CONFIRMED_SENT")}
            >
              确认已经发送
            </button>
            <button
              disabled={!checked || command.isPending || !row.send_attempt}
              onClick={() => reconcile("CONFIRMED_NOT_SENT")}
            >
              确认未发送，重新开放审批
            </button>
          </div>
          {!row.send_attempt && (
            <p>历史记录没有发送尝试标识，请通过已认证的主人命令核对。</p>
          )}
        </>
      )}
      {["UNKNOWN", "FAILED"].includes(text(row.notification_status)) && (
        <NotificationReview row={row} />
      )}
      {row.status === "LEGACY_REVIEW" && (
        <p>这是升级保留的历史重复草稿，仅供核对，不会自动发送。</p>
      )}
      <ErrorNotice error={command.error} />
    </>
  );
}
function NotificationReview({ row }: { row: Row }) {
  const [checked, setChecked] = useState(false);
  const command = useCommand();
  return (
    <details>
      <summary>草稿通知需要核对：{text(row.notification_status)}</summary>
      <p>{text(row.notification_error)}</p>
      <label className="confirm-check">
        <input
          type="checkbox"
          checked={checked}
          onChange={(e) => setChecked(e.target.checked)}
        />
        已核对主人通知通道
      </label>
      <div className="action-row">
        {[
          ["CONFIRMED_SENT", "通知已送达"],
          ["CONFIRMED_NOT_SENT", "通知未送达，允许重试"],
        ].map(([resolution, label]) => (
          <button
            key={resolution}
            disabled={!checked || command.isPending}
            onClick={() =>
              command.mutate({
                path: `/drafts/${row.draft_id}/notification-reconciliation`,
                data: {
                  version: row.version,
                  attempt: row.notification_attempt,
                  resolution,
                },
              })
            }
          >
            {label}
          </button>
        ))}
      </div>
      <ErrorNotice error={command.error} />
    </details>
  );
}

export function TaskExplorer() {
  const [status, setStatus] = useState("");
  const [search, setSearch] = useState("");
  const [filter, setFilter] = useState("");
  const [selected, setSelected] = useState("");
  const query = useInfiniteQuery({
    queryKey: ["task-pages", status, filter],
    initialPageParam: undefined as string | undefined,
    queryFn: ({ pageParam }) => listTaskPage(pageParam, status, filter),
    getNextPageParam: (page) => page.nextCursor || undefined,
  });
  const tasks = query.data?.pages.flatMap((p) => p.items) ?? [];
  return (
    <section className="panel workbench-panel">
      <h3>任务查询与排障</h3>
      <form
        className="workbench-filters"
        onSubmit={(e) => {
          e.preventDefault();
          setFilter(search);
        }}
      >
        <label>
          状态
          <select value={status} onChange={(e) => setStatus(e.target.value)}>
            {["", "READY", "RUNNING", "SUSPENDED", "DONE", "FAILED"].map(
              (s) => (
                <option key={s} value={s}>
                  {s || "全部状态"}
                </option>
              ),
            )}
          </select>
        </label>
        <label>
          搜索任务内容
          <input
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            maxLength={200}
          />
        </label>
        <button>查询</button>
      </form>
      <ErrorNotice error={query.error} />
      <div className="workbench-table-wrap">
        <table className="workbench-table">
          <thead>
            <tr>
              <th>任务</th>
              <th>状态 / 步骤</th>
              <th>执行 Agent</th>
              <th>通道 / 风险</th>
            </tr>
          </thead>
          <tbody>
            {tasks.map((task) => (
              <tr key={task.taskId}>
                <td>
                  <button
                    className="workbench-link"
                    onClick={() => setSelected(task.taskId)}
                  >
                    {task.taskId.slice(0, 12)}
                  </button>
                  <p>{task.content.slice(0, 100)}</p>
                </td>
                <td>
                  {task.status}
                  <br />
                  {task.currentStep}
                </td>
                <td>{task.agentName}</td>
                <td>
                  {task.channel}
                  <br />
                  {task.risk}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {!query.error && !query.isPending && !tasks.length && (
        <p>没有符合条件的任务。</p>
      )}
      {query.hasNextPage && (
        <button
          disabled={query.isFetchingNextPage}
          onClick={() => query.fetchNextPage()}
        >
          加载更多任务
        </button>
      )}
      {selected && <TaskDiagnostics taskId={selected} />}
    </section>
  );
}
function TaskDiagnostics({ taskId }: { taskId: string }) {
  const run = useQuery({
    queryKey: ["task-runs", taskId],
    queryFn: () => request<Row[]>(`/tasks/${taskId}/runs`),
  });
  const events = useQuery({
    queryKey: ["task-events", taskId],
    queryFn: () => request<Row[]>(`/tasks/${taskId}/events`),
  });
  const checkpoints = useQuery({
    queryKey: ["task-checkpoints", taskId],
    queryFn: () => request<Row[]>(`/tasks/${taskId}/checkpoints`),
  });
  return (
    <div className="workbench-detail">
      <h4>任务 {taskId}</h4>
      <ErrorNotice error={run.error || events.error || checkpoints.error} />
      <Details
        title={`执行记录（${run.data?.length ?? 0}）`}
        value={run.data}
      />
      <Details
        title={`事件时间线（${events.data?.length ?? 0}）`}
        value={events.data}
      />
      <Details
        title={`业务断点（${checkpoints.data?.length ?? 0}）`}
        value={checkpoints.data}
      />
      <PlanDetails taskId={taskId} />
    </div>
  );
}

type PlanNode = {
  key: string;
  type: string;
  dependsOn: string[];
  input: Row;
  inputRefs: Record<string, string>;
};
type PlanView = Row & {
  definition?: { nodes: PlanNode[] };
  steps: Row[];
  approvals: Row[];
  reports: Row[];
};
export function PlansWorkspace() {
  const [goal, setGoal] = useState("");
  const [selected, setSelected] = useState("");
  const submission = useSubmissionKey();
  const client = useQueryClient();
  const mutation = useMutation({
    mutationFn: () =>
      request<{ taskId: string }>("/goals", {
        method: "POST",
        headers: { "Idempotency-Key": submission.forPayload(goal.trim()) },
        body: JSON.stringify({ goal: goal.trim() }),
      }),
    onSuccess: (data) => {
      submission.accepted();
      setSelected(data.taskId);
      return client.invalidateQueries();
    },
  });
  const pending = useQuery({
    queryKey: ["plan-approvals"],
    queryFn: () => request<Row[]>("/plans/approvals"),
    refetchInterval: 8000,
  });
  return (
    <>
      <section className="panel workbench-panel">
        <h3>提交研究目标</h3>
        <p>生成计划后先审核步骤；执行过程中的外部写入还会单独请求批准。</p>
        <form
          className="form-stack"
          onSubmit={(e) => {
            e.preventDefault();
            mutation.mutate();
          }}
        >
          <label>
            目标
            <textarea
              required
              maxLength={4000}
              value={goal}
              onChange={(e) => setGoal(e.target.value)}
              placeholder="整理本地运行情况，生成一份带来源和行动建议的报告。"
            />
          </label>
          <button type="submit" disabled={!goal.trim() || mutation.isPending}>
            {mutation.isPending ? '正在提交目标…' : '生成执行计划'}
          </button>
        </form>
        <ErrorNotice error={mutation.error} />
        {mutation.data && (
          <p role="status">已接收任务：{mutation.data.taskId}</p>
        )}
      </section>
      <section className="panel workbench-panel">
        <h3>待审核计划与步骤</h3>
        <ErrorNotice error={pending.error} />
        <div className="workbench-records">
          {(pending.data ?? []).map((row) => (
            <article className="workbench-record" key={idOf(row)}>
              <strong>{text(row.goal)}</strong>
              <p>
                审核点：
                {row.step_key === "__plan__" ? "整个计划" : text(row.step_key)}
              </p>
              <button onClick={() => setSelected(text(row.task_id))}>
                查看计划与审核
              </button>
            </article>
          ))}
        </div>
        {pending.data?.length === 0 && <p>没有待审核计划。</p>}
      </section>
      {selected && <PlanDetails taskId={selected} />}
      <Records title="执行经验" path="/experiences">
        {(row) => <ExperienceRow row={row} />}
      </Records>
    </>
  );
}
function PlanDetails({ taskId }: { taskId: string }) {
  const query = useQuery({
    queryKey: ["task-plan", taskId],
    queryFn: () => request<PlanView>(`/tasks/${taskId}/plan`),
    retry: false,
    refetchInterval: 8000,
  });
  const command = useCommand();
  const [selected, setSelected] = useState("");
  const plan = query.data;
  const budget = plan?.budget as Row | undefined;
  if (
    query.error &&
    typeof query.error === "object" &&
    "status" in query.error &&
    query.error.status === 404
  )
    return <p>此任务尚未创建计划。</p>;
  return (
    <section className="panel workbench-panel">
      <h3>执行计划</h3>
      <ErrorNotice error={query.error} />
      {plan && (
        <>
          <div className="workbench-heading">
            <strong>{text(plan.goal)}</strong>
            <State value={plan.status} />
          </div>
          <p className="workbench-meta">
            来源：{text(plan.plan_source)} · 已执行{" "}
            {Math.round(Number(plan.active_ms || 0) / 1000)} 秒 / 预算{" "}
            {Number(plan.budget_ms || 0) / 1000} 秒
          </p>
          <p>
            {text(plan.selection_reason)}
            {plan.source_path_id != null && ` · 经验 #${plan.source_path_id}`}
          </p>
          {plan.approval_status === 'PLANNING' && <p role="status">正在生成并验证计划，规划调用已计入执行预算。</p>}
          {budget && <div className="workbench-meta">
            <p>规划 {Number(budget.planning_ms || 0) / 1000} 秒 · 步骤 {Number(budget.step_ms || 0) / 1000} 秒 · 批准后的工具执行 {Number(budget.tool_ms || 0) / 1000} 秒</p>
            <p>已报告输入 {text(budget.measured_input_tokens)} / 输出 {text(budget.measured_output_tokens)} tokens；未报告用量的调用 {text(budget.unknown_model_calls)} 次。外部工具费用未知。</p>
            {budget.accountingVersion !== 2 && <p>历史计划的统计范围不完整，不能作为完整成本测量。</p>}
          </div>}
          {plan.definition?.nodes && (
            <PlanGraph
              nodes={plan.definition.nodes}
              steps={plan.steps}
              select={setSelected}
            />
          )}
          <ol className="plan-step-list">
            {plan.steps.map((step) => (
              <li key={text(step.id)}>
                <button onClick={() => setSelected(text(step.stepKey))}>
                  {text(step.stepKey)}
                </button>{" "}
                <State value={step.status} />
              </li>
            ))}
          </ol>
          {selected && (
            <Details
              title={`节点 ${selected} 的输入与结果`}
              value={plan.steps.find((s) => s.stepKey === selected)}
            />
          )}
          {plan.approvals
            .filter((a) => a.status === "PENDING")
            .map((approval) => (
              <div className="workbench-record" key={idOf(approval)}>
                <p>
                  {approval.step_key === "__plan__"
                    ? "审核整个计划"
                    : "审核步骤 " + text(approval.step_key)}
                </p>
                <div className="action-row">
                  {[
                    ["APPROVED", "批准继续"],
                    ["REJECTED", "拒绝继续"],
                  ].map(([decision, label]) => (
                    <button
                      key={decision}
                      disabled={command.isPending}
                      onClick={() =>
                        command.mutate({
                          path: `/plans/approvals/${approval.id}/decisions`,
                          data: { version: approval.version, decision },
                        })
                      }
                    >
                      {label}
                    </button>
                  ))}
                </div>
              </div>
            ))}
          <ErrorNotice error={command.error} />
          {plan.reports.map((report) => (
            <Details
              key={text(report.id)}
              title={text(report.title)}
              value={report.content}
            />
          ))}
        </>
      )}
    </section>
  );
}
function PlanGraph({
  nodes,
  steps,
  select,
}: {
  nodes: PlanNode[];
  steps: Row[];
  select: (key: string) => void;
}) {
  const levels = new Map<string, number>();
  let changed = true;
  for (let pass = 0; pass < nodes.length && changed; pass++) {
    changed = false;
    for (const node of nodes) {
      if (levels.has(node.key)) continue;
      if (node.dependsOn.every((d) => levels.has(d))) {
        levels.set(
          node.key,
          node.dependsOn.length
            ? Math.max(...node.dependsOn.map((d) => levels.get(d)!)) + 1
            : 0,
        );
        changed = true;
      }
    }
  }
  const positions = new Map<string, { x: number; y: number }>();
  const counts = new Map<number, number>();
  for (const node of nodes) {
    const level = levels.get(node.key) ?? 0;
    const row = counts.get(level) ?? 0;
    counts.set(level, row + 1);
    positions.set(node.key, { x: 20 + level * 230, y: 20 + row * 105 });
  }
  const width = Math.max(700, ...[...positions.values()].map((p) => p.x + 210));
  const height = Math.max(125, ...[...positions.values()].map((p) => p.y + 90));
  return (
    <div className="plan-graph-scroll">
      <svg width={width} height={height} role="img" aria-label="计划依赖图">
        <defs>
          <marker
            id="plan-arrow"
            viewBox="0 0 10 10"
            refX="9"
            refY="5"
            markerWidth="6"
            markerHeight="6"
            orient="auto"
          >
            <path d="M 0 0 L 10 5 L 0 10 z" fill="currentColor" />
          </marker>
        </defs>
        {nodes.flatMap((n) =>
          n.dependsOn.map((d) => {
            const a = positions.get(d),
              b = positions.get(n.key);
            return a && b ? (
              <path
                key={`${d}-${n.key}`}
                d={`M${a.x + 190},${a.y + 35} C${a.x + 215},${a.y + 35} ${b.x - 25},${b.y + 35} ${b.x},${b.y + 35}`}
                fill="none"
                stroke="currentColor"
                markerEnd="url(#plan-arrow)"
              />
            ) : null;
          }),
        )}
        {nodes.map((n) => {
          const p = positions.get(n.key)!;
          return (
            <g
              key={n.key}
              role="button"
              tabIndex={0}
              aria-label={`查看节点 ${n.key}`}
              onClick={() => select(n.key)}
              onKeyDown={(e) => {
                if (e.key === "Enter" || e.key === " ") select(n.key);
              }}
            >
              <rect x={p.x} y={p.y} width="190" height="75" rx="7" />
              <text x={p.x + 12} y={p.y + 27}>
                {n.key.slice(0, 20)}
              </text>
              <text x={p.x + 12} y={p.y + 53} className="plan-node-status">
                {text(steps.find((s) => s.stepKey === n.key)?.status)}
              </text>
            </g>
          );
        })}
      </svg>
    </div>
  );
}
function ExperienceRow({ row }: { row: Row }) {
  const command = useCommand();
  return (
    <>
      <strong>{text(row.task_goal_summary)}</strong>
      <p>
        成功 {text(row.success_count)} 次 · 失败 {text(row.failure_count)} 次 ·
        用量 {row.token_used == null ? "未知" : text(row.token_used)}
      </p>
      <p>
        {row.reusable
          ? row.confirmed
            ? "已确认，可参与相关任务推荐"
            : "待人工确认"
          : "仅作执行观察；不满足原样复用契约，不自动采用"}
      </p>
      {row.reuse_note != null && <p className="workbench-meta">复用检查：{text(row.reuse_note)}</p>}
      <Details title="查看路径与来源" value={row.execution_path} />
      {row.reusable === true && row.success === true && (
        <button
          disabled={command.isPending}
          onClick={() =>
            command.mutate({
              path: `/experiences/${row.id}/decisions`,
              data: {
                version: row.version,
                decision: row.confirmed ? "REJECTED" : "APPROVED",
              },
            })
          }
        >
          {row.confirmed ? "撤销复用许可" : "确认此经验可复用"}
        </button>
      )}
      <ErrorNotice error={command.error} />
    </>
  );
}

export function MemoryTracing() {
  const items = useQuery({
    queryKey: ["memory-items"],
    queryFn: listMemoryItems,
  });
  const [id, setId] = useState("");
  const evidence = useQuery({
    queryKey: ["memory-evidence", id],
    queryFn: () => request<Row[]>(`/memory/items/${id}/evidence`),
    enabled: !!id,
  });
  const evolution = useQuery({
    queryKey: ["memory-evolution"],
    queryFn: () => request<Row[]>("/memory/evolution-logs?limit=50"),
  });
  return (
    <section className="panel workbench-panel">
      <h3>记忆证据与进化追溯</h3>
      <label>
        选择事实
        <select value={id} onChange={(e) => setId(e.target.value)}>
          <option value="">请选择</option>
          {(items.data ?? []).map((item) => (
            <option key={item.id} value={item.id}>
              #{item.id} {item.content.slice(0, 70)}
            </option>
          ))}
        </select>
      </label>
      <ErrorNotice error={items.error || evidence.error || evolution.error} />
      {id && <Details title="事实来源证据" value={evidence.data} />}
      <Details title="最近记忆进化日志" value={evolution.data} />
    </section>
  );
}
export function IdentityEditor() {
  const identities = useQuery({
    queryKey: ["external-identities"],
    queryFn: listExternalIdentities,
  });
  const command = useCommand();
  const empty = {
    subjectType: "CONTACT",
    subjectId: "",
    channel: "WECHAT",
    externalId: "",
    displayName: "",
  };
  const [form, setForm] = useState(empty);
  return (
    <section className="panel workbench-panel">
      <h3>维护外部身份</h3>
      <form
        className="workbench-filters"
        onSubmit={(e) => {
          e.preventDefault();
          command.mutate(
            { path: "/memory/identities", data: form },
            { onSuccess: () => setForm(empty) },
          );
        }}
      >
        <label>
          主体类型
          <select
            value={form.subjectType}
            onChange={(e) => setForm({ ...form, subjectType: e.target.value })}
          >
            <option>CONTACT</option>
            <option>GROUP</option>
          </select>
        </label>
        <label>
          统一主体 ID
          <input
            required
            maxLength={128}
            value={form.subjectId}
            onChange={(e) => setForm({ ...form, subjectId: e.target.value })}
          />
        </label>
        <label>
          通道
          <select
            value={form.channel}
            onChange={(e) => setForm({ ...form, channel: e.target.value })}
          >
            {["WECHAT", "TELEGRAM", "FEISHU"].map((c) => (
              <option key={c}>{c}</option>
            ))}
          </select>
        </label>
        <label>
          平台身份 ID
          <input
            required
            maxLength={128}
            value={form.externalId}
            onChange={(e) => setForm({ ...form, externalId: e.target.value })}
          />
        </label>
        <label>
          显示名称
          <input
            maxLength={200}
            value={form.displayName}
            onChange={(e) => setForm({ ...form, displayName: e.target.value })}
          />
        </label>
        <button disabled={command.isPending}>保存身份映射</button>
      </form>
      <ErrorNotice error={identities.error || command.error} />
      <div className="workbench-records">
        {(identities.data ?? []).map((identity) => (
          <article className="workbench-record" key={identity.id}>
            <strong>{identity.displayName || identity.subjectId}</strong>
            <p>
              {identity.channel} · {identity.externalId} · {identity.status}
            </p>
            <div className="action-row">
              <button
                onClick={() =>
                  setForm({
                    subjectType: identity.subjectType,
                    subjectId: identity.subjectId,
                    channel: identity.channel,
                    externalId: identity.externalId,
                    displayName: identity.displayName || "",
                  })
                }
              >
                编辑映射
              </button>
              <button
                disabled={command.isPending}
                onClick={() =>
                  command.mutate({
                    path: `/memory/identities/${identity.id}/status`,
                    method: "PATCH",
                    data: {
                      status:
                        identity.status === "ACTIVE" ? "DISABLED" : "ACTIVE",
                    },
                  })
                }
              >
                {identity.status === "ACTIVE" ? "停用身份" : "启用身份"}
              </button>
            </div>
          </article>
        ))}
      </div>
    </section>
  );
}

export function GraphWorkspace() {
  const [subject, setSubject] = useState("");
  const graph = useQuery({
    queryKey: ["knowledge-graph"],
    queryFn: () =>
      request<{ nodes: Row[]; relations: Row[] }>("/knowledge/graph"),
  });
  const command = useCommand();
  return (
    <section className="panel workbench-panel">
      <div className="workbench-heading">
        <h3>带证据的知识关系</h3>
        <button
          disabled={command.isPending}
          onClick={() => command.mutate({ path: "/knowledge/graph/refresh" })}
        >
          从确认事实重建关系
        </button>
      </div>
      <p>确认事实与身份映射形成可追溯关系；推断关系须人工确认后生效。</p>
      <form
        className="workbench-filters"
        onSubmit={(e) => {
          e.preventDefault();
          command.mutate({
            path: "/knowledge/graph/infer",
            data: { subjectType: "CONTACT", subjectId: subject },
          });
        }}
      >
        <label>
          推断联系人的主体 ID
          <input
            required
            value={subject}
            onChange={(e) => setSubject(e.target.value)}
          />
        </label>
        <button disabled={command.isPending}>生成待审关系建议</button>
      </form>
      <ErrorNotice error={graph.error || command.error} />
      <div className="workbench-records">
        {(graph.data?.relations ?? []).map((edge) => (
          <article className="workbench-record" key={idOf(edge)}>
            <strong>
              {text(
                graph.data?.nodes.find((n) => n.id === edge.source_id)?.label,
              )}{" "}
              → {text(edge.predicate)} →{" "}
              {text(
                graph.data?.nodes.find((n) => n.id === edge.target_id)?.label,
              )}
            </strong>
            <p>
              <State value={edge.status} />
            </p>
            <Details title="查看关系证据" value={edge.evidence_json} />
            {edge.status === "PENDING" && (
              <div className="action-row">
                {[
                  ["CONFIRMED", "确认关系"],
                  ["REJECTED", "拒绝关系"],
                ].map(([decision, label]) => (
                  <button
                    key={decision}
                    disabled={command.isPending}
                    onClick={() =>
                      command.mutate({
                        path: `/knowledge/relations/${edge.id}/decisions`,
                        data: { version: edge.version, decision },
                      })
                    }
                  >
                    {label}
                  </button>
                ))}
              </div>
            )}
          </article>
        ))}
      </div>
      {graph.data?.relations.length === 0 && (
        <p>没有可显示关系。确认事实或维护身份后，可以重建关系。</p>
      )}
    </section>
  );
}
export function ProactiveWorkspace() {
  const command = useCommand();
  const contacts = useQuery({
    queryKey: ["contact-watches"],
    queryFn: () => request<Row[]>("/contacts/watches"),
  });
  const [subject, setSubject] = useState("");
  const [name, setName] = useState("");
  return (
    <>
      <section className="panel workbench-panel">
        <h3>主动发现与联系人关注</h3>
        <p>扫描只产生建议。接受建议后创建任务，外发仍需审批。</p>
        <form
          className="workbench-filters"
          onSubmit={(e) => {
            e.preventDefault();
            command.mutate({
              path: "/contacts/watches",
              data: {
                subjectType: "CONTACT",
                subjectId: subject,
                displayName: name,
                enabled: true,
              },
            });
          }}
        >
          <label>
            联系人主体 ID
            <input
              required
              value={subject}
              maxLength={128}
              onChange={(e) => setSubject(e.target.value)}
              placeholder="WECHAT:联系人ID 或已映射主体"
            />
          </label>
          <label>
            显示名称
            <input
              required
              maxLength={200}
              value={name}
              onChange={(e) => setName(e.target.value)}
            />
          </label>
          <button disabled={command.isPending}>关注此联系人</button>
        </form>
        <button
          disabled={command.isPending}
          onClick={() => command.mutate({ path: "/proactive/scan" })}
        >
          现在扫描建议
        </button>
        <ErrorNotice error={contacts.error || command.error} />
        {(contacts.data ?? []).map((row) => (
          <div className="workbench-record" key={idOf(row)}>
            <strong>{text(row.display_name)}</strong>
            <p>
              最近互动：{text(row.last_interaction)} · 30天互动{" "}
              {text(row.interactions_30d)} 次 · 热度 {text(row.heat)}
            </p>
            <button
              disabled={command.isPending}
              onClick={() =>
                command.mutate({
                  path: "/contacts/watches",
                  data: {
                    subjectType: row.subject_type,
                    subjectId: row.subject_id,
                    displayName: row.display_name,
                    enabled: !row.enabled,
                  },
                })
              }
            >
              {row.enabled ? "暂停关注" : "恢复关注"}
            </button>
          </div>
        ))}
      </section>
      <Records title="主动建议" path="/proactive/suggestions">
        {(row) => (
          <div>
            <strong>{text(row.title)}</strong>
            <p>{text(row.goal)}</p>
            <State value={row.status} />
            <Details title="查看发现依据" value={row.evidence} />
            {row.status === "PENDING" && (
              <div className="action-row">
                {[
                  ["ACCEPTED", "接受并创建任务"],
                  ["DISMISSED", "忽略建议"],
                ].map(([decision, label]) => (
                  <button
                    key={decision}
                    disabled={command.isPending}
                    onClick={() =>
                      command.mutate({
                        path: `/proactive/suggestions/${row.id}/decisions`,
                        data: { version: row.version, decision },
                      })
                    }
                  >
                    {label}
                  </button>
                ))}
              </div>
            )}
            {row.task_id != null && <p>关联任务：{text(row.task_id)}</p>}
            <ErrorNotice error={command.error} />
          </div>
        )}
      </Records>
    </>
  );
}

export function IndependentPublish() {
  const pieces = useQuery({
    queryKey: ["content-pieces"],
    queryFn: listContentPieces,
  });
  const [id, setId] = useState("");
  const [platform, setPlatform] = useState("local-library");
  const submission = useSubmissionKey();
  const client = useQueryClient();
  const mutation = useMutation({
    mutationFn: () =>
      request<{ taskId: string }>("/content/publish", {
        method: "POST",
        headers: {
          "Idempotency-Key": submission.forPayload(
            JSON.stringify([id, platform]),
          ),
        },
        body: JSON.stringify({ contentPieceId: Number(id), platform }),
      }),
    onSuccess: () => {
      submission.accepted();
      return client.invalidateQueries();
    },
  });
  return (
    <section className="panel workbench-panel">
      <h3>发布已有内容</h3>
      <form
        className="workbench-filters"
        onSubmit={(e) => {
          e.preventDefault();
          mutation.mutate();
        }}
      >
        <label>
          内容
          <select required value={id} onChange={(e) => setId(e.target.value)}>
            <option value="">选择已有内容</option>
            {(pieces.data ?? []).map((p) => (
              <option key={p.id} value={p.id}>
                #{p.id} {p.topic}
              </option>
            ))}
          </select>
        </label>
        <label>
          发布目标
          <input
            required
            maxLength={64}
            value={platform}
            onChange={(e) => setPlatform(e.target.value)}
          />
        </label>
        <button disabled={!id || mutation.isPending}>创建发布审批任务</button>
      </form>
      <p>local-library 表示本地作品库；外部平台须已配置对应发布工具。</p>
      <ErrorNotice error={pieces.error || mutation.error} />
      {mutation.data && <p role="status">已接收：{mutation.data.taskId}</p>}
    </section>
  );
}
export function AssetWorkspace() {
  const command = useCommand();
  const [url, setUrl] = useState("");
  const [error, setError] = useState<unknown>(null);
  const [loading, setLoading] = useState(false);
  useEffect(
    () => () => {
      if (url) URL.revokeObjectURL(url);
    },
    [url],
  );
  async function preview(id: string) {
    setError(null);
    setLoading(true);
    try {
      setUrl(URL.createObjectURL(await downloadAsset(id)));
    } catch (e) {
      setError(e);
    } finally {
      setLoading(false);
    }
  }
  return (
    <>
      <section className="panel workbench-panel">
        <h3>真实媒体资产</h3>
        <p>从已完成的视频审批结果登记资产，并验证文件大小与摘要。</p>
        <button
          disabled={command.isPending}
          onClick={() => command.mutate({ path: "/assets/synchronize" })}
        >
          同步并校验资产
        </button>
        <ErrorNotice error={command.error || error} />
        {url && <video className="asset-player" src={url} controls />}
      </section>
      <Records title="资产列表" path="/assets">
        {(row) => (
          <>
            <strong>{text(row.title)}</strong>
            <p>
              {text(row.duration_seconds)} 秒 ·{" "}
              {(Number(row.size_bytes) / 1024 / 1024).toFixed(2)} MiB ·{" "}
              {text(row.storage_mode)}
            </p>
            <button disabled={loading} onClick={() => preview(idOf(row))}>
              加载并播放视频
            </button>
            <Details title="查看文件校验信息" value={row} />
          </>
        )}
      </Records>
    </>
  );
}

export function OperationsWorkspace() {
  const query = useQuery({
    queryKey: ["operations-health"],
    queryFn: () => request<Row>("/operations/health"),
    refetchInterval: 15000,
  });
  const retention = useQuery({
    queryKey: ["retention-preview"],
    queryFn: () => request<Row>("/operations/retention-preview"),
  });
  return (
    <section className="panel workbench-panel">
      <h3>运行依赖与保留策略</h3>
      <ErrorNotice error={query.error || retention.error} />
      {query.isPending && <p role="status">正在检查运行环境…</p>}
      {query.data && <div className="diagnostic-grid">
        {[['database', '任务数据库'], ['redis', '消息调度'], ['ready', '服务就绪']].map(([key, label]) => {
          const healthy = query.data[key] === 'UP' || query.data[key] === true;
          return <div key={key} className={`diagnostic-cell${healthy ? '' : ' degraded'}`}><span>{label}</span>
            <strong>{healthy ? '运行正常' : '需要检查'}</strong></div>;
        })}
      </div>}
      <Details title="依赖与恢复状态" value={query.data} />
      <Details title="数据保留预览（只读）" value={retention.data} />
      <p>
        模型、通道、存储与人格配置由服务端配置文件管理。页面中的选择用于查看上下文，不表示配置已经保存。
      </p>
    </section>
  );
}
