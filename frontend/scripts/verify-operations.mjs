// Standalone browser QA: built frontend, isolated mock API, native Chrome DevTools protocol.
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { spawn } from 'node:child_process';
import assert from 'node:assert/strict';
const root = path.resolve('frontend/dist');
const calls = [];
let recovery = [{ id: 9, toolName: 'content_publish', argumentsJson: '{"title":"QA"}', status: 'UNCERTAIN', executionToken: 'attempt-qa', createdAt: '2026-10-15T12:00:00', decisionNote: 'connection interrupted' }];
const server = http.createServer(async (req, res) => {
  res.setHeader('Cache-Control', 'no-store');
  if (req.url.startsWith('/api/')) {
    let raw = ''; for await (const chunk of req) raw += chunk;
    calls.push({ url: req.url, method: req.method, headers: req.headers, body: raw ? JSON.parse(raw) : null });
    res.setHeader('Content-Type', 'application/json');
    const url = req.url.split('?')[0];
    if (url === '/api/wechat/health') return res.end('PersonaOS backend healthy');
    if (url === '/api/task-pages') return res.end('{"items":[],"nextCursor":null}');
    if (url.endsWith('/latest')) { res.statusCode = 204; return res.end(); }
    if (url === '/api/mcp/status') return res.end(JSON.stringify({ enabled: true, configuredServers: 1, discoveredTools: 0, servers: [] }));
    if (url === '/api/mcp/recovery') return res.end(JSON.stringify(recovery));
    if (url === '/api/mcp/reconcile') { recovery = []; return res.end('{"reconciled":true}'); }
    if (url === '/api/execution/tool-call' || url === '/api/research/pipeline') return res.end('{"taskId":"qa-task"}');
    if (url === '/api/memory/hypotheses') return res.end(JSON.stringify([
      {id: 1, ruleType: 'FACT', status: 'PENDING_REVIEW', conditionJson: {subject: 'QA'}, actionJson: {action: 'review'}},
      {id: 2, ruleType: 'FACT', status: 'APPROVED', activationNote: 'source unavailable'}
    ]));
    if (req.method === 'PATCH') return res.end('{"id":1,"status":"ACTIVATED"}');
    return res.end('[]');
  }
  const file = path.join(root, req.url === '/' ? 'index.html' : req.url.split('?')[0]);
  if (!file.startsWith(root) || !fs.existsSync(file)) { res.statusCode = 404; return res.end(); }
  res.setHeader('Content-Type', file.endsWith('.js') ? 'text/javascript' : file.endsWith('.css') ? 'text/css' : 'text/html');
  res.end(fs.readFileSync(file));
});
await new Promise(resolve => server.listen(5186, '127.0.0.1', resolve));
const chrome = spawn(process.env.PERSONAOS_CHROME_BIN || 'C:/Program Files/Google/Chrome/Application/chrome.exe', [
  '--headless=new', '--disable-gpu', '--no-first-run', '--no-default-browser-check', '--remote-debugging-port=9228',
  `--user-data-dir=${path.resolve('target/browser-profile')}`, 'about:blank'
], { windowsHide: true, stdio: 'ignore' });
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));
let socket;
let closeBrowser;
try {
  let tabs;
  for (let n = 0; n < 60; n++) { try { tabs = await (await fetch('http://127.0.0.1:9228/json')).json(); break; } catch { await sleep(250); } }
  assert(tabs, 'Chrome debugging endpoint unavailable');
  socket = new WebSocket(tabs.find(t => t.type === 'page').webSocketDebuggerUrl);
  await new Promise(resolve => socket.addEventListener('open', resolve, {once:true}));
  let seq = 0; const pending = new Map(); const errors = [];
  socket.addEventListener('message', ({data}) => {
    const message = JSON.parse(data);
    if (message.id) { const promise = pending.get(message.id); pending.delete(message.id); message.error ? promise.reject(message.error) : promise.resolve(message.result); }
    if (message.method === 'Runtime.exceptionThrown') errors.push(message.params);
  });
  const send = (method, params = {}) => new Promise((resolve,reject) => { const id=++seq; pending.set(id,{resolve,reject}); socket.send(JSON.stringify({id,method,params})); });
  closeBrowser = () => send('Browser.close');
  const evaluate = async expression => { const r = await send('Runtime.evaluate',{expression,returnByValue:true,awaitPromise:true}); if(r.exceptionDetails) throw Error(JSON.stringify(r.exceptionDetails)); return r.result.value; };
  // Wait for refetched data and React renders, instead of assuming every machine finishes within a fixed delay.
  const click = async text => {
    for (let attempt = 0; attempt < 50; attempt++) {
      const clicked = await evaluate(`(()=>{const b=Array.from(document.querySelectorAll('button')).find(b=>b.textContent.trim()===${JSON.stringify(text)});if(!b || b.disabled)return false;b.click();return true;})()`);
      if (clicked) return;
      await sleep(100);
    }
    throw Error(`Button unavailable: ${text}; rendered buttons: ${await evaluate("[...document.querySelectorAll('button')].map(b=>b.textContent).join(',')")}`);
  };
  const input = (selector, value) => evaluate(`(()=>{const e=document.querySelector(${JSON.stringify(selector)});const proto=e.tagName==='TEXTAREA'?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;Object.getOwnPropertyDescriptor(proto,'value').set.call(e,${JSON.stringify(value)});e.dispatchEvent(new Event('input',{bubbles:true}));})()`);
  const route = async hash => { await evaluate(`location.hash=${JSON.stringify(hash)}`); await sleep(600); };
  await send('Runtime.enable'); await send('Page.enable');
  await send('Network.enable'); await send('Network.setCacheDisabled', {cacheDisabled:true});
  await send('Emulation.setDeviceMetricsOverride', {width:1440,height:1000,deviceScaleFactor:1,mobile:false});
  // A surviving browser may already have this URL; a hash-only navigation would keep the previous JS bundle.
  await send('Page.navigate',{url:'about:blank'}); await sleep(200);
  await send('Page.navigate',{url:'http://127.0.0.1:5186/#mcp'}); await sleep(1200);
  await evaluate("document.querySelector('.access-panel').open=true");
  await input('.access-panel input:nth-of-type(1)', 'admin-qa');
  await input('.access-panel label:nth-of-type(2) input', 'approval-qa');
  await click('应用令牌'); await sleep(600);
  assert(calls.some(c => c.url === '/api/mcp/recovery' && c.headers['x-personaos-approval-token']==='approval-qa'));
  assert(calls.some(c => c.url.startsWith('/api/memory/profiles') && c.headers['x-personaos-admin-token']==='admin-qa'));
  await evaluate("document.querySelector('.access-panel').open=false");
  await evaluate("document.querySelector('.operations-panel').scrollIntoView()");
  const recoveryDesktop = await send('Page.captureScreenshot',{format:'png'});
  fs.writeFileSync('target/recovery-desktop-qa.png',Buffer.from(recoveryDesktop.data,'base64'));
  await send('Emulation.setDeviceMetricsOverride', {width:390,height:844,deviceScaleFactor:1,mobile:true});
  await evaluate("document.querySelector('.operations-panel').scrollIntoView()"); await sleep(200);
  const recoveryMobile = await send('Page.captureScreenshot',{format:'png'});
  fs.writeFileSync('target/recovery-mobile-qa.png',Buffer.from(recoveryMobile.data,'base64'));
  assert.equal(await evaluate('document.documentElement.scrollWidth <= window.innerWidth'),true,'recovery form overflow');
  await send('Emulation.setDeviceMetricsOverride', {width:1440,height:1000,deviceScaleFactor:1,mobile:false});
  assert.equal(await evaluate("[...document.querySelectorAll('button')].find(b=>b.textContent==='提交核对结论').disabled"), true);
  await evaluate("(()=>{const e=document.querySelector('.operations-panel select');e.value='NOT_EXECUTED';e.dispatchEvent(new Event('change',{bubbles:true}));})()");
  await input('.operations-panel textarea', 'checked remote records');
  await evaluate("document.querySelector('.confirm-check input').click()");
  await click('提交核对结论'); await sleep(500);
  const reconcile = calls.find(c=>c.url==='/api/mcp/reconcile');
  assert.equal(reconcile.body.executionToken,'attempt-qa'); assert.equal(reconcile.body.resolution,'NOT_EXECUTED');
  assert(!calls.some(c=>c.url==='/api/mcp/call'), 'recovery must not dispatch tools');
  await route('#tasks'); await input('.operations-panel input', 'read_status'); await input('.operations-panel textarea', '[]');
  await click('提交任务'); await sleep(200);
  assert(!calls.some(c=>c.url==='/api/execution/tool-call'), 'invalid arguments reached backend');
  await input('.operations-panel textarea', '{"taskId":"qa"}'); await click('提交任务'); await sleep(300);
  assert.equal(calls.find(c=>c.url==='/api/execution/tool-call').body.arguments.taskId,'qa');
  await route('#research'); await click('启动研究流水线'); await sleep(300);
  assert(calls.some(c=>c.url==='/api/research/pipeline' && c.headers['x-personaos-admin-token']==='admin-qa'));
  await route('#memory'); await click('通过规则'); await sleep(300);
  assert(calls.some(c=>c.url==='/api/memory/hypotheses/1/status' && c.body.status==='APPROVED'));
  await click('重试规则生效'); await sleep(300);
  assert(calls.some(c=>c.url==='/api/memory/hypotheses/2/status' && c.body.status==='APPROVED'));
  await route('#mcp');
  const screenshot = await send('Page.captureScreenshot',{format:'png'}); fs.writeFileSync('target/console-desktop-qa.png',Buffer.from(screenshot.data,'base64'));
  await send('Emulation.setDeviceMetricsOverride', {width:390,height:844,deviceScaleFactor:1,mobile:true}); await sleep(300);
  const mobile = await send('Page.captureScreenshot',{format:'png'}); fs.writeFileSync('target/console-mobile-qa.png',Buffer.from(mobile.data,'base64'));
  assert.equal(await evaluate('document.documentElement.scrollWidth <= window.innerWidth'),true,'mobile horizontal overflow');
  assert.equal(errors.length,0,'browser exceptions');
  assert.equal(await evaluate('localStorage.length + sessionStorage.length'),0,'credentials persisted');
  console.log('PASS: credentials, recovery token/evidence, no recovery dispatch, execution validation, research, hypothesis, desktop/mobile, no JS exceptions');
} finally {
  // Chrome can hand off to an existing process using our dedicated profile; close that browser via CDP too.
  if (closeBrowser) await Promise.race([closeBrowser().catch(() => {}), sleep(1000)]);
  socket?.close(); chrome.kill(); server.close();
}
