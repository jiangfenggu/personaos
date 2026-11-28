"""Run isolated local acceptance: real JVM/PostgreSQL/MCP/MP4/browser, fixture model and message gateway.

By default no real account credentials are used. --model deepseek opts into the
configured real model; messages always use an isolated fixture. PostgreSQL is
disposable; Redis is deliberately unavailable to exercise database dispatch.
Screenshots and logs go to --output (default target/e2e). The browser receives
real backend responses, not intercepted API mocks.
"""
from __future__ import annotations
import functools
import http.server
import json
import os
from pathlib import Path
import shutil
import socket
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
import uuid
import argparse
from concurrent.futures import ThreadPoolExecutor

ROOT = Path(__file__).resolve().parents[1]
if hasattr(sys.stdout,"reconfigure"): sys.stdout.reconfigure(encoding="utf-8")
if hasattr(sys.stderr,"reconfigure"): sys.stderr.reconfigure(encoding="utf-8")
OUT = ROOT / "target/e2e"
ADMIN, APPROVAL, INGRESS, MEDIA = ["fixture-" + uuid.uuid4().hex for _ in range(4)]
REPORT = {"title": "本地验收报告", "summary": "数据库恢复与审批流程已执行。", "actions": ["核对未知结果", "查看任务断点"]}
PLAN = {"schemaVersion": 2, "nodes": [
    {"key": "collect", "type": "INTERNAL", "dependsOn": [], "input": {"action": "collect_research", "windowHours": 24}, "inputRefs": {}},
    {"key": "analyze", "type": "AI_CALL", "dependsOn": ["collect"], "input": {"systemPrompt": "输出报告 JSON"}, "inputRefs": {"userMessage": "collect.summary"}},
    {"key": "save", "type": "INTERNAL", "dependsOn": ["analyze"], "input": {"action": "save_report"}, "inputRefs": {"reportText": "analyze.text"}}
]}


def free_port():
    with socket.socket() as server:
        server.bind(("127.0.0.1", 0))
        return server.getsockname()[1]


def wait_for(fn, label, seconds=90):
    end = time.monotonic() + seconds
    last = None
    while time.monotonic() < end:
        try:
            value = fn()
            if value: return value
        except Exception as error:
            last = error
        time.sleep(.3)
    raise AssertionError(f"Timed out waiting for {label}: {last}")


def request(base, path, data=None, headers=None, method=None):
    payload = None if data is None else json.dumps(data, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(base + path, data=payload, method=method or ("POST" if data is not None else "GET"),
                                 headers={"X-PersonaOS-Admin-Token": ADMIN, "Content-Type": "application/json", **(headers or {})})
    with urllib.request.urlopen(req, timeout=40) as response:
        raw = response.read()
        if "application/json" in response.headers.get("Content-Type", ""):
            return json.loads(raw) if raw else None
        return raw


class Fixture(http.server.SimpleHTTPRequestHandler):
    backend = ""
    sends = []

    def __init__(self, *args, **kwargs):
        super().__init__(*args, directory=str(ROOT / "frontend/dist"), **kwargs)

    def log_message(self, *_): pass

    def reply(self, value, status=200):
        raw = json.dumps(value, ensure_ascii=False).encode("utf-8")
        self.send_response(status); self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw))); self.end_headers(); self.wfile.write(raw)

    def proxy(self):
        raw = self.rfile.read(int(self.headers.get("Content-Length", "0")))
        headers = {key: value for key, value in self.headers.items() if key.lower() not in {"host", "connection", "content-length"}}
        req = urllib.request.Request(self.backend + self.path, data=raw or None, headers=headers, method=self.command)
        try:
            response = urllib.request.urlopen(req, timeout=45)
        except urllib.error.HTTPError as error:
            response = error
        with response:
            body = response.read(); self.send_response(response.status)
            self.send_header("Content-Type", response.headers.get("Content-Type", "application/octet-stream"))
            self.send_header("Content-Length", str(len(body))); self.end_headers(); self.wfile.write(body)

    def do_GET(self):
        if self.path.startswith("/api/"): return self.proxy()
        if self.path == "/news":
            self.send_response(200); self.send_header("Content-Type", "application/rss+xml"); self.end_headers()
            self.wfile.write(b"<rss><channel><title>Fixture</title></channel></rss>"); return
        return super().do_GET()

    def do_POST(self):
        if self.path.startswith("/api/"): return self.proxy()
        raw = json.loads(self.rfile.read(int(self.headers.get("Content-Length", "0"))) or "{}")
        if self.path == "/send":
            self.sends.append(raw); return self.reply({"success": True})
        if self.path == "/v1/chat/completions":
            system = next((message["content"] for message in raw.get("messages", []) if message.get("role") == "system"), "")
            if "schemaVersion" in system:
                content = json.dumps(PLAN, ensure_ascii=False)
            elif "口播脚本" in system:
                content = "Agent 会先保存任务，再判断是否需要人工批准。执行中记录每个步骤，重启后从已完成的位置继续。"
            elif "报告" in system or "actions" in system:
                content = json.dumps(REPORT, ensure_ascii=False)
            else:
                content = "收到，我先核对一下，稍后回复你。"
            return self.reply({"choices": [{"message": {"content": content}}], "usage": {"prompt_tokens": 17, "completion_tokens": 23}})
        return self.reply({"error": "fixture route missing"}, 404)

    def do_PATCH(self): return self.proxy()
    def do_DELETE(self): return self.proxy()


def browser_checks(base, risk_id, task_id):
    from playwright.sync_api import sync_playwright
    with sync_playwright() as playwright:
        options = {"headless": True}
        chrome = os.getenv("PERSONAOS_CHROME_BIN")
        if not chrome and os.name == "nt" and Path("C:/Program Files/Google/Chrome/Application/chrome.exe").is_file():
            chrome = "C:/Program Files/Google/Chrome/Application/chrome.exe"
        if chrome: options["executable_path"] = chrome
        browser = playwright.chromium.launch(**options)
        try:
            page = browser.new_page(viewport={"width": 1440, "height": 1000})
            errors = []; page.on("pageerror", lambda error: errors.append(str(error)))
            page.goto(base + "/#approvals"); page.wait_for_load_state("networkidle")
            page.get_by_text("控制台访问令牌", exact=True).click()
            page.get_by_label("管理令牌", exact=True).fill(ADMIN)
            page.get_by_label("MCP 审批令牌", exact=True).fill(APPROVAL)
            page.get_by_role("button", name="应用令牌", exact=True).click()
            page.get_by_role("button", name="允许继续生成草稿", exact=True).wait_for()
            page.get_by_role("button", name="允许继续生成草稿", exact=True).click()
            wait_for(lambda: request(Fixture.backend, f"/api/tasks/{task_id}")["currentStep"] == "AWAITING_APPROVAL", "risk approval produces draft")
            page.reload(); page.wait_for_load_state("networkidle")
            # Tokens intentionally disappear on reload; restoring access is a user-visible action.
            page.get_by_text("控制台访问令牌", exact=True).click()
            page.get_by_label("管理令牌", exact=True).fill(ADMIN); page.get_by_label("MCP 审批令牌", exact=True).fill(APPROVAL)
            page.get_by_role("button", name="应用令牌", exact=True).click()
            page.get_by_role("button", name="拒绝草稿", exact=True).wait_for()
            page.get_by_role("button", name="拒绝草稿", exact=True).click()
            wait_for(lambda: request(Fixture.backend, f"/api/tasks/{task_id}")["status"] == "FAILED", "draft rejection")
            for view, heading in [("plans", "目标与计划"), ("knowledge", "知识关系"), ("proactive", "主动建议"), ("assets", "媒体资产"), ("tasks", "任务流转"), ("memory", "记忆治理"), ("operations", "运行诊断")]:
                page.evaluate("hash => { location.hash = hash; }", "#" + view)
                page.get_by_role("heading", name=heading, exact=True, level=1).wait_for()
                page.wait_for_load_state("networkidle")
            page.evaluate("location.hash='#plans'"); page.wait_for_load_state("networkidle")
            page.get_by_label("目标", exact=True).fill("浏览器验证：生成运行报告")
            page.get_by_role("button", name="生成执行计划", exact=True).click()
            page.get_by_text("已接收任务：", exact=False).wait_for()
            page.get_by_role("img",name="计划依赖图").wait_for(timeout=30000)
            page.get_by_role("button",name="查看节点 collect").click()
            page.get_by_text("节点 collect 的输入与结果",exact=True).wait_for()
            page.screenshot(path=str(OUT / "desktop.png"), full_page=True)
            page.set_viewport_size({"width": 390, "height": 844}); page.screenshot(path=str(OUT / "mobile.png"), full_page=True)
            assert page.evaluate("document.documentElement.scrollWidth <= innerWidth + 2"), "mobile page overflows viewport"
            assert not errors, errors
        finally:
            browser.close()


def main():
    global OUT
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--model',choices=['fixture','deepseek'],default='fixture')
    parser.add_argument('--soak-seconds',type=int,default=0)
    parser.add_argument('--output',default='target/e2e')
    options=parser.parse_args()
    if options.soak_seconds<0 or options.soak_seconds>86400:parser.error('soak-seconds must be 0-86400')
    if options.model=='deepseek' and not os.getenv('PERSONAOS_AI_DEEPSEEK_API_KEY'):parser.error('DeepSeek environment credential is required')
    if options.model=='deepseek' and options.soak_seconds:parser.error('soak uses deterministic fixtures; run live model evaluation separately')
    OUT=(ROOT/options.output).resolve()
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "result.json").unlink(missing_ok=True)
    container = "personaos-e2e-" + uuid.uuid4().hex[:10]
    # Resolve Windows javapath launcher to the actual executable: killing a launcher can leave its JVM child alive.
    java = shutil.which("java"); assert java, "Java 17 is required"
    configured_java = Path(os.getenv("JAVA_HOME", "")) / "bin/java.exe"
    if os.name == "nt" and configured_java.is_file(): java = str(configured_java)
    if os.name == "nt" and "javapath" in java.lower() and Path("C:/Program Files/Java/jdk-17/bin/java.exe").is_file():
        java = "C:/Program Files/Java/jdk-17/bin/java.exe"
    jar = ROOT / "target/personaos-0.0.1-SNAPSHOT.jar"; assert jar.is_file(), "Run mvn package -DskipTests first"
    assert (ROOT / "frontend/dist/index.html").is_file(), "Build frontend first"
    port, media_port = free_port(), free_port()
    frontend = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Fixture)
    frontend.daemon_threads = True
    Fixture.backend = f"http://127.0.0.1:{port}"
    fixture_url = f"http://127.0.0.1:{frontend.server_port}"
    threading.Thread(target=frontend.serve_forever, daemon=True).start()
    backend = media = None
    logs = []
    env = dict(os.environ)
    env.update({"PYTHONUTF8": "1", "PERSONAOS_ADMIN_TOKEN": ADMIN, "PERSONAOS_MCP_APPROVAL_TOKEN": APPROVAL,
                "PERSONAOS_WECHAT_INBOUND_TOKEN": INGRESS, "PERSONAOS_OWNER_WECHAT_ID": "fixture-owner",
                "PERSONAOS_WECHAT_GATEWAY_URL": fixture_url, "PERSONAOS_AI_ACTIVE": "openai",
                "PERSONAOS_AI_OPENAI_API_KEY": "fixture-model-only", "PERSONAOS_AI_OPENAI_BASE_URL": fixture_url + "/v1",
                "PERSONAOS_AI_GATEWAY_POOL_ENABLED": "false", "PERSONAOS_NEWS_RSS_URL": fixture_url + "/news",
                "PERSONAOS_MCP_ENABLED": "true", "PERSONAOS_MCP_PRIMARY_ENABLED": "true",
                "PERSONAOS_MCP_PRIMARY_BASE_URL": f"http://127.0.0.1:{media_port}/mcp",
                "PERSONAOS_MCP_PRIMARY_TRANSPORT": "streamable-http", "PERSONAOS_MCP_PRIMARY_AUTHORIZATION": "Bearer " + MEDIA,
                "PERSONAOS_MEDIA_TOKEN": MEDIA, "PERSONAOS_ASSET_ROOT": str(OUT / "assets"),
                "PERSONAOS_ASSETS_ROOT": str(OUT / "assets"), "PERSONAOS_STORAGE_MODE": "filesystem", "PERSONAOS_ASSETS_MODE": "filesystem",
                "SPRING_DATASOURCE_USERNAME": "postgres", "SPRING_DATASOURCE_PASSWORD": "e2e-only",
                "SPRING_DATA_REDIS_HOST": "127.0.0.1", "SPRING_DATA_REDIS_PORT": str(free_port()), "SPRING_DATA_REDIS_TIMEOUT": "100ms",
                "PERSONAOS_TELEGRAM_INBOUND_ENABLED": "false", "PERSONAOS_FEISHU_INBOUND_ENABLED": "false", "PERSONAOS_RAG_ENABLED": "false"})
    for provider in ["DEEPSEEK", "CLAUDE", "GEMINI", "GLM"]: env[f"PERSONAOS_AI_{provider}_API_KEY"] = ""
    if options.model=='deepseek':
        env.update({'PERSONAOS_AI_ACTIVE':'deepseek','PERSONAOS_AI_DEEPSEEK_API_KEY':os.environ['PERSONAOS_AI_DEEPSEEK_API_KEY'],
                    'PERSONAOS_AI_DEEPSEEK_BASE_URL':'https://api.deepseek.com/v1','PERSONAOS_AI_DEEPSEEK_MODEL':'deepseek-chat',
                    'PERSONAOS_AI_DEEPSEEK_MAX_TOKENS':'2400','PERSONAOS_AI_DEEPSEEK_TEMPERATURE':'0',
                    'PERSONAOS_AI_OPENAI_API_KEY':''})
    args = [java, "-jar", str(jar), f"--server.port={port}", "--server.address=127.0.0.1", "--personaos.runtime.worker.enabled=false",
            "--personaos.runtime.dispatcher.scan-interval-ms=300", "--personaos.plans.recovery-ms=500", "--personaos.plans.learning-ms=500",
            "--personaos.draft.notification-recovery-ms=500", "--personaos.mcp.recovery-interval-ms=500", "--spring.datasource.hikari.connection-timeout=3000"]

    def start_backend():
        log = (OUT / f"backend-{len(logs)}.log").open("wb"); logs.append(log)
        process = subprocess.Popen(args, cwd=ROOT, env=env, stdout=log, stderr=subprocess.STDOUT,
                                   creationflags=subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0)
        wait_for(lambda: request(Fixture.backend, "/api/health/readiness"), "backend readiness", 90)
        return process

    try:
        subprocess.run(["docker", "run", "-d", "--name", container, "-e", "POSTGRES_PASSWORD=e2e-only", "-p", "127.0.0.1::5432", "postgres:16-alpine"], check=True, stdout=subprocess.DEVNULL)
        mapping = subprocess.check_output(["docker", "port", container, "5432"], text=True).strip()
        env["SPRING_DATASOURCE_URL"] = f"jdbc:postgresql://127.0.0.1:{mapping.rsplit(':', 1)[1]}/postgres"
        media_log = (OUT / "media.log").open("wb"); logs.append(media_log)
        media = subprocess.Popen([sys.executable, "-m", "uvicorn", "server:app", "--host", "127.0.0.1", "--port", str(media_port), "--no-access-log"],
                                 cwd=ROOT / "services/media", env=env, stdout=media_log, stderr=subprocess.STDOUT,
                                 creationflags=subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0)
        wait_for(lambda: request(f"http://127.0.0.1:{media_port}", "/health"), "media service")
        backend = start_backend()
        print(f"Ready: real backend and media; model={options.model}; message gateway=fixture.", flush=True)
        goal = request(Fixture.backend, "/api/goals", {"goal": "本地端到端：生成运行报告"}, {"Idempotency-Key": "e2e-goal"})
        assert goal == request(Fixture.backend, "/api/goals", {"goal": "本地端到端：生成运行报告"}, {"Idempotency-Key": "e2e-goal"})
        task_id = goal["taskId"]
        wait_for(lambda: request(Fixture.backend, f"/api/tasks/{task_id}")["currentStep"] == "PLAN_REVIEW", "plan review")
        backend.terminate(); backend.wait(20); backend = start_backend()
        plan = request(Fixture.backend, f"/api/tasks/{task_id}/plan")
        review = plan["approvals"][0]
        request(Fixture.backend, f"/api/plans/approvals/{review['id']}/decisions", {"version": review["version"], "decision": "APPROVED"})
        wait_for(lambda: request(Fixture.backend, f"/api/tasks/{task_id}")["status"] == "DONE", "DAG completion")
        completed_plan=request(Fixture.backend, f"/api/tasks/{task_id}/plan")
        assert completed_plan["reports"]
        assert completed_plan['budget']['accountingVersion']==2
        assert completed_plan['budget']['planning_ms']>0 and completed_plan['budget']['step_ms']>0
        assert int(completed_plan['active_ms'])==int(completed_plan['budget']['accounted_ms'])
        assert completed_plan['budget']['measured_input_tokens']>0 and completed_plan['budget']['measured_output_tokens']>0
        wait_for(lambda: request(Fixture.backend, "/api/experiences"), "experience capture")
        print("PASS: idempotent goal, restart during approval, report and experience.", flush=True)
        inbound = {"fromId": "fixture-friend", "fromName": "本地测试联系人", "content": "请确认付款信息", "type": "TEXT", "externalEventId": "e2e-risk-message"}
        request(Fixture.backend, "/api/wechat/message", inbound, {"X-PersonaOS-Gateway-Token": INGRESS})
        request(Fixture.backend, "/api/wechat/message", inbound, {"X-PersonaOS-Gateway-Token": INGRESS})
        risk = wait_for(lambda: request(Fixture.backend, "/api/risk-reviews?status=PENDING"), "risk review")[0]
        browser_checks(fixture_url, risk["id"], risk["task_id"])
        assert not any(message.get("to") == "fixture-friend" for message in Fixture.sends), "risk approval or draft rejection sent a message"
        print("PASS: browser risk review, draft rejection, new screens, mobile viewport.", flush=True)
        content = request(Fixture.backend, "/api/content/produce", {"topic": "Agent 工程实操"}, {"Idempotency-Key": "e2e-content"})
        for tool in ["content_generate_video", "content_publish"]:
            pending = wait_for(lambda: next((p for p in request(Fixture.backend, "/api/mcp/pending", headers={"X-PersonaOS-Approval-Token": APPROVAL}) if p["taskId"] == content["taskId"] and p["toolName"] == tool), None), tool + " approval")
            result = request(Fixture.backend, "/api/mcp/approve", {"id": pending["id"]}, {"X-PersonaOS-Approval-Token": APPROVAL})
            assert result["success"], result
        wait_for(lambda: request(Fixture.backend, f"/api/tasks/{content['taskId']}")["status"] == "DONE", "content completion")
        request(Fixture.backend, "/api/assets/synchronize", {})
        assets = request(Fixture.backend, "/api/assets"); assert assets
        video = request(Fixture.backend, f"/api/assets/{assets[0]['id']}/content"); assert len(video) == assets[0]["size_bytes"]
        (OUT / "sample.mp4").write_bytes(video)
        print("PASS: real MCP video, separate publish approval, checksum validation and authenticated download.", flush=True)
        soak_result=None
        if options.soak_seconds:
            import psutil
            started=time.monotonic();samples=[];completed=0;cycles=0
            while time.monotonic()-started<options.soak_seconds:
                cycle_start=time.monotonic();cycles+=1
                payload={'goal':f'持续运行复盘 {cycles}：采集、分析并保存报告'}
                keys=[f'soak-{cycles}-{n}' for n in range(4)]
                with ThreadPoolExecutor(max_workers=4) as pool:
                    jobs=list(pool.map(lambda key:request(Fixture.backend,'/api/goals',payload,{'Idempotency-Key':key}),keys))
                assert jobs[0]==request(Fixture.backend,'/api/goals',payload,{'Idempotency-Key':keys[0]})
                for job in jobs:
                    current=job['taskId']
                    wait_for(lambda:request(Fixture.backend,f'/api/tasks/{current}')['currentStep']=='PLAN_REVIEW','soak plan review')
                    approval=request(Fixture.backend,f'/api/tasks/{current}/plan')['approvals'][0]
                    request(Fixture.backend,f"/api/plans/approvals/{approval['id']}/decisions",{'version':approval['version'],'decision':'APPROVED'})
                for job in jobs:
                    wait_for(lambda:request(Fixture.backend,f"/api/tasks/{job['taskId']}")['status']=='DONE','soak completion');completed+=1
                process=psutil.Process(backend.pid)
                health=request(Fixture.backend,'/api/operations/health')
                assert health['database']=='UP' and health['redisRecoveryAvailable']
                sample={'elapsedSeconds':round(time.monotonic()-started,2),'cycle':cycles,'completed':completed,'rssBytes':process.memory_info().rss,'threads':process.num_threads(),'cycleMs':round((time.monotonic()-cycle_start)*1000), 'unknownToolResults':health['unknownToolResults'],'unknownDraftResults':health['unknownDraftResults']}
                assert sample['unknownToolResults']==0 and sample['unknownDraftResults']==0
                samples.append(sample)
                (OUT/'soak-progress.json').write_text(json.dumps({'running':True,'samples':samples},indent=2),encoding='utf8')
                if cycles%5==0:print(f'SOAK: cycles={cycles} completed={completed} elapsed={sample["elapsedSeconds"]}s',flush=True)
                time.sleep(min(5,max(0,options.soak_seconds-(time.monotonic()-started))))
            soak_result={'passed':True,'durationSeconds':round(time.monotonic()-started,2),'cycles':cycles,'completedTasks':completed,'concurrentSubmitters':4,'samples':samples,
                         'scope':'bounded local baseline, not a one-week stability claim'}
            (OUT/'soak.json').write_text(json.dumps(soak_result,indent=2),encoding='utf8')
        backup = OUT / ("backup-" + uuid.uuid4().hex[:8])
        subprocess.run([sys.executable, "scripts/backup_restore.py", "backup", "--container", container, "--database", "postgres", "--user", "postgres", "--assets", str(OUT / "assets"), "--output", str(backup)], cwd=ROOT, check=True)
        subprocess.run([sys.executable, "scripts/backup_restore.py", "rehearse", "--backup", str(backup)], cwd=ROOT, check=True)
        (OUT / "result.json").write_text(json.dumps({"passed": True, "backend": "real", "database": "real PostgreSQL", "media": "real MP4/MCP", "model": options.model, "messageGateway": "fixture", "redis": "deliberately unavailable; DB dispatcher tested", "video": "sample.mp4",'soak':soak_result}, indent=2), encoding="utf-8")
        print(f"PASS: acceptance complete; model={options.model}; no real messaging account used.")
    finally:
        for process in [backend, media]:
            if process and process.poll() is None:
                process.terminate()
                try: process.wait(20)
                except subprocess.TimeoutExpired: process.kill(); process.wait()
        frontend.shutdown(); frontend.server_close()
        for log in logs: log.close()
        subprocess.run(["docker", "rm", "-f", container], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


if __name__ == "__main__": main()
