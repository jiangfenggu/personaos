import { createContext, useContext, useEffect, useRef, useState } from 'react';
import type { FormEvent, ReactNode } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { ArrowRight, BrainCircuit, Check, KeyRound, LogOut, Monitor, RefreshCw, ShieldCheck } from 'lucide-react';
import { getConsoleSession, loginConsole, logoutConsole, setConsoleCsrf } from './lib/api';
import type { ConsoleSession } from './lib/api';

const SessionContext = createContext<{ session: ConsoleSession; reconnect: () => void; logout: () => void } | null>(null);
export function useConsoleSession() {
  const context = useContext(SessionContext);
  if (!context) throw new Error('ConsoleSessionBoundary is required');
  return context;
}

/** Cookies retain the session across routes/reloads; raw credentials only live in the login form. */
export function ConsoleSessionBoundary({ children }: { children: ReactNode }) {
  const client = useQueryClient();
  const [session, setSession] = useState<ConsoleSession | null>(null);
  const [checking, setChecking] = useState(true);
  const [busy, setBusy] = useState(false);
  const [editing, setEditing] = useState(false);
  const [error, setError] = useState('');
  const [admin, setAdmin] = useState('');
  const [approval, setApproval] = useState('');
  const [advanced, setAdvanced] = useState(false);
  const attempt = useRef(0);

  async function bootstrap() {
    const current = ++attempt.current;
    setChecking(true); setError('');
    try {
      const value = await getConsoleSession();
      if (current !== attempt.current) return;
      setConsoleCsrf(value.csrfToken); setSession(value);
    } catch {
      if (current === attempt.current) setError('暂时无法连接后端。请确认服务已启动，再重新连接。');
    } finally { if (current === attempt.current) setChecking(false); }
  }

  useEffect(() => {
    void bootstrap();
    const expire = () => {
      ++attempt.current;
      setConsoleCsrf(''); setSession(null); setChecking(false); setEditing(false);
      setError('登录已失效，请重新输入管理令牌。');
      void client.cancelQueries().then(() => client.clear());
    };
    window.addEventListener('personaos:session-expired', expire);
    return () => { ++attempt.current; window.removeEventListener('personaos:session-expired', expire); };
  }, [client]);

  async function login(event: FormEvent) {
    event.preventDefault();
    if (busy || !admin.trim()) return;
    setBusy(true); setError('');
    try {
      const value = await loginConsole(admin.trim(), approval.trim());
      await client.cancelQueries(); client.clear();
      setConsoleCsrf(value.csrfToken); setSession(value); setEditing(false);
      setAdmin(''); setApproval('');
    } catch (problem) {
      setError(problem && typeof problem === 'object' && 'message' in problem
        ? String(problem.message) : '连接失败，请检查后端是否在线。');
    } finally { setBusy(false); }
  }

  async function logout() {
    setBusy(true); setError('');
    try {
      await logoutConsole();
      await client.cancelQueries(); client.clear();
      setConsoleCsrf(''); setSession(null); setAdmin(''); setApproval(''); setEditing(false);
    } catch { setError('退出失败，请确认后端连接后重试。'); }
    finally { setBusy(false); }
  }

  if (session?.authenticated && !editing) {
    return <SessionContext.Provider value={{ session, reconnect: () => { setEditing(true); setAdvanced(true); }, logout }}>
      {error && <div className="session-global-error" role="alert">{error}</div>}
      {children}
    </SessionContext.Provider>;
  }

  return <main className="console-login">
    <section className="login-intro" aria-label="控制台介绍">
      <a href="#" className="login-brand"><BrainCircuit size={25} /> PersonaOS</a>
      <span className="login-kicker">你的个人工作台</span>
      <h1>让想法有计划，<br />让执行可掌控。</h1>
      <p>在一个工作台中管理目标、记忆与待办。重要操作由你审核，过程随时可以追溯。</p>
      <ol className="login-steps">
        <li><span>01</span><div><strong>连接工作台</strong><p>登录一次，在当前浏览器会话中持续使用。</p></div></li>
        <li><span>02</span><div><strong>提交一个目标</strong><p>查看执行计划，确认步骤与所需能力。</p></div></li>
        <li><span>03</span><div><strong>审核重要操作</strong><p>消息发送和外部写入保留人工审批。</p></div></li>
      </ol>
    </section>
    <section className="login-card" aria-labelledby="login-heading">
      <div className="login-icon"><KeyRound size={22} /></div>
      <span className="login-kicker">连接你的服务</span>
      <h2 id="login-heading">{checking ? '正在恢复登录状态' : '登录控制台'}</h2>
      <p>使用后端启动配置中的管理令牌。模型 API Key 与登录令牌不同。</p>
      {checking ? <div className="login-loading" role="status"><RefreshCw size={18} className="spin" /> 正在连接…</div> : <form onSubmit={login} className="form-stack">
        <label htmlFor="console-admin-token">管理令牌
          <input id="console-admin-token" type="password" autoComplete="current-password" required
            value={admin} onChange={event => setAdmin(event.target.value)} placeholder="输入管理令牌" disabled={busy} />
        </label>
        <details open={advanced} onToggle={event => setAdvanced(event.currentTarget.open)} className="login-advanced">
          <summary>工具审批权限（可选）</summary>
          <label htmlFor="console-approval-token">MCP 审批令牌
            <input id="console-approval-token" type="password" autoComplete="off" value={approval}
              onChange={event => setApproval(event.target.value)} placeholder="仅在使用 MCP 工具时填写" disabled={busy} />
          </label>
          <p>可以先留空，进入后随时连接工具权限。</p>
        </details>
        {error && <p role="alert" className="login-error">{error}</p>}
        <button className="primary-action" disabled={busy || !admin.trim()} type="submit">
          {busy ? <RefreshCw size={17} className="spin" /> : <ArrowRight size={17} />} {busy ? '正在验证…' : '连接工作台'}
        </button>
        <div className="login-secondary-actions">
          <button type="button" className="text-action" onClick={() => void bootstrap()} disabled={busy}><RefreshCw size={14} />重新检测连接</button>
          {session?.authenticated && <button type="button" className="text-action" onClick={() => setEditing(false)}>返回工作台</button>}
        </div>
      </form>}
      <div className="login-note"><ShieldCheck size={17} /><span>令牌只用于本次验证。登录状态由 HttpOnly 会话 Cookie 保存，切页与刷新无需重复输入。</span></div>
      <details className="login-help"><summary>本地启动如何免令牌？</summary>
        <p>启动后端前设置 <code>PERSONAOS_CONSOLE_LOCAL_ACCESS=true</code>。仅支持 dev 配置和本机回环监听，重启后自动进入工作台。</p>
      </details>
    </section>
  </main>;
}

export function ConsoleAccess() {
  const { session, reconnect, logout } = useConsoleSession();
  return <div className="console-session-bar">
    <span className="session-indicator">{session.mode === 'local' ? <Monitor size={15} /> : <Check size={15} />}
      {session.mode === 'local' ? '本机模式 · 免令牌' : '已登录 · 会话自动保持'}</span>
    <div className="session-actions">
      <span>{session.mcpEnabled ? (session.approvalAuthenticated ? '工具权限已连接' : '工具权限未连接') : 'MCP 未启用'}</span>
      {session.mode !== 'local' && <>
        {session.mcpEnabled && !session.approvalAuthenticated && <button className="text-action" onClick={reconnect}>连接工具权限</button>}
        <button className="text-action" onClick={logout}><LogOut size={14} />退出登录</button>
      </>}
    </div>
  </div>;
}

export function ToolAccessHint() {
  const { session, reconnect } = useConsoleSession();
  return <section className="panel capability-hint"><ShieldCheck size={24} /><div>
    <h3>{session.mcpEnabled ? '连接工具审批权限' : '外部工具尚未启用'}</h3>
    <p>{session.mcpEnabled ? '补充 MCP 审批令牌后，即可查看工具、审核调用和核对执行结果。'
      : '先在服务端配置并启用 MCP 服务。其他工作台功能可以继续使用。'}</p>
    {session.mcpEnabled && <button className="secondary-action" onClick={reconnect}>连接工具权限</button>}
  </div></section>;
}
