"""Browser regression against built UI and an isolated API fixture.

Run from repository root. Playwright serves the built assets through request
routing, avoiding a dependency on a running backend or a local HTTP server.
This verifies UI contracts, not actual PostgreSQL persistence.
"""
import json
import mimetypes
from pathlib import Path
from urllib.parse import unquote, urlsplit
from playwright.sync_api import sync_playwright, expect


def main():
    calls = []
    authenticated = False
    submissions = {}
    insights = [
        dict(id=1, insightType="TASK_FAILURE_PATTERN", summary="待审核洞察 QA", reviewStatus="PENDING_REVIEW", createdAt="2026-10-25T12:00:00"),
        dict(id=2, insightType="TASK_FAILURE_PATTERN", summary="失败动作 QA", reviewStatus="APPROVED", actionStatus="FAILED", actionOutcome="FAILED", actionDetail="待显式重试", createdAt="2026-10-25T12:00:00"),
        dict(id=3, insightType="TASK_FAILURE_PATTERN", summary="历史未知 QA", reviewStatus="APPROVED", actionStatus="LEGACY_REVIEW", actionDetail="历史动作结果未知", createdAt="2026-10-25T12:00:00"),
    ]

    def api(route):
        nonlocal authenticated
        request = route.request
        url = request.url.split("/api", 1)[1].split("?", 1)[0]
        calls.append((request.method, url, request.headers))
        if url == "/wechat/health":
            route.fulfill(status=200, content_type="text/plain", body="PersonaOS backend healthy")
            return
        if url == "/console/session":
            if request.method == "POST":
                authenticated = request.post_data_json.get('adminToken') == 'qa-secret'
            elif request.method == "DELETE":
                assert request.headers.get('x-personaos-csrf') == 'synthetic-csrf'
                authenticated = False
            route.fulfill(json={'mode':'token','authenticated':authenticated,'approvalAuthenticated':authenticated,
                                'mcpEnabled':True,'csrfToken':'synthetic-csrf' if authenticated else ''})
            return
        if not authenticated:
            route.fulfill(status=403, json={"code": "ADMIN_TOKEN_INVALID", "message": "后台管理令牌无效"})
            return
        if request.method not in ('GET', 'HEAD'):
            assert request.headers.get('x-personaos-csrf') == 'synthetic-csrf'
        if request.method == "POST" and url in ("/execution/tool-call", "/research/pipeline", "/content/produce"):
            keys = submissions.setdefault(url, [])
            keys.append(request.headers.get("idempotency-key"))
            # Simulate an accepted task whose response was lost. A retry must reuse its key.
            if len(keys) == 1:
                route.fulfill(status=503, json={"message": "模拟提交响应丢失，请重试"})
            else:
                route.fulfill(json={"taskId": "accepted-" + str(len(keys))})
        elif url == "/dream/insights":
            route.fulfill(json=insights)
        elif url.startswith("/dream/insights/"):
            identity = int(url.split("/")[3])
            insight = next(item for item in insights if item["id"] == identity)
            if url.endswith("/approve"):
                insight.update(reviewStatus="APPROVED", actionStatus="FAILED", actionOutcome="FAILED", actionDetail="模拟动作失败，请显式重试")
            elif url.endswith("/retry-action"):
                insight.update(actionStatus="SUCCEEDED", actionOutcome="CANDIDATE_CREATED", actionDetail="建议动作已转为待确认候选规则", actionRuleId=40 + identity)
            route.fulfill(json={"insight": insight, "actionResult": {"outcome": insight["actionOutcome"], "detail": insight["actionDetail"], "affected": 0, "hypothesisRuleId": insight.get("actionRuleId")}})
        elif url.endswith("/latest"):
            route.fulfill(status=204)
        elif url == "/mcp/status":
            route.fulfill(json={"enabled": True, "configuredServers": 0, "discoveredTools": 0, "servers": []})
        else:
            route.fulfill(json=[])

    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(channel="chrome", headless=True)
        try:
            page = browser.new_page(viewport={"width": 1440, "height": 1000})
            errors = []
            page.on("pageerror", lambda error: errors.append(str(error)))
            bundle = Path("frontend/dist").resolve()

            def serve(route):
                pathname = unquote(urlsplit(route.request.url).path)
                if pathname.startswith("/api/"):
                    return api(route)
                asset = (bundle / pathname.lstrip("/")).resolve() if pathname != "/" else bundle / "index.html"
                if not asset.is_relative_to(bundle) or not asset.is_file():
                    route.fulfill(status=404, body="missing asset")
                else:
                    route.fulfill(path=str(asset), content_type=mimetypes.guess_type(str(asset))[0] or "application/octet-stream")

            page.route("http://127.0.0.1:5187/**", serve)
            page.goto("http://127.0.0.1:5187/#dream")
            page.wait_for_load_state("networkidle")

            def credentials():
                page.get_by_label("管理令牌", exact=True).fill("qa-secret")
                page.get_by_text("工具审批权限（可选）", exact=True).click()
                page.get_by_label("MCP 审批令牌", exact=True).fill("qa-secret")
                page.get_by_role("button", name="连接工作台", exact=True).click()
                expect(page.get_by_text("待审核洞察 QA", exact=True)).to_be_visible()

            credentials()
            pending = page.locator(".insight-card").filter(has_text="待审核洞察 QA")
            pending.get_by_role("button", name="批准", exact=True).click()
            expect(pending.get_by_text("模拟动作失败，请显式重试", exact=True)).to_be_visible()
            expect(pending.get_by_role("button", name="重试洞察动作")).to_be_enabled()
            expect(pending.get_by_role("button", name="批准", exact=True)).to_have_count(0)
            pending.get_by_role("button", name="重试洞察动作").click()
            expect(pending.get_by_text("候选规则 #41，仍需单独审核。", exact=True)).to_be_visible()
            expect(pending.get_by_role("button", name="重试洞察动作")).to_have_count(0)

            legacy = page.locator(".insight-card").filter(has_text="历史未知 QA")
            expect(legacy.get_by_text("历史动作结果未知", exact=True)).to_be_visible()
            legacy.get_by_role("button", name="重试洞察动作").click()
            expect(legacy.get_by_text("候选规则 #43，仍需单独审核。", exact=True)).to_be_visible()
            page.screenshot(path="target/dream-actions-desktop.png", full_page=True)
            page.set_viewport_size({"width": 390, "height": 844})
            assert page.evaluate("document.documentElement.scrollWidth <= innerWidth"), "mobile horizontal overflow"
            page.screenshot(path="target/dream-actions-mobile.png", full_page=True)

            page.evaluate("location.hash = '#tasks'")
            execution = page.locator(".operations-panel").filter(has_text="提交执行任务")
            execution.get_by_label("工具名称", exact=True).fill("read_task_status")
            for attempt in range(3):
                execution.get_by_role("button", name="提交任务", exact=True).click()
                if attempt == 0:
                    expect(execution.get_by_text("模拟提交响应丢失，请重试", exact=True)).to_be_visible()
                else:
                    expect(execution.get_by_text("已接收：accepted-" + str(attempt + 1), exact=True)).to_be_visible()

            page.evaluate("location.hash = '#research'")
            research = page.locator(".operations-panel").filter(has_text="运行研究流水线")
            for attempt in range(3):
                research.get_by_role("button", name="启动研究流水线").click()
                if attempt == 0:
                    expect(research.get_by_text("模拟提交响应丢失，请重试", exact=True)).to_be_visible()
                else:
                    expect(research.get_by_text("已接收：accepted-" + str(attempt + 1), exact=True)).to_be_visible()

            page.evaluate("location.hash = '#content'")
            content = page.locator(".panel").filter(has=page.get_by_placeholder("输入内容选题"))
            for attempt in range(3):
                content.get_by_placeholder("输入内容选题").fill("同一个选题 QA")
                content.get_by_role("button", name="生成脚本任务").click()
                if attempt == 0:
                    expect(content.get_by_text("模拟提交响应丢失，请重试", exact=True)).to_be_visible()
                else:
                    expect(content.get_by_text("已接收任务：accepted-" + str(attempt + 1), exact=True)).to_be_visible()
            for path, keys in submissions.items():
                assert len(keys) == 3 and keys[0] and keys[0] == keys[1] and keys[1] != keys[2], (path, keys)
            assert len(submissions) == 3

            page.evaluate("location.hash = '#dream'")

            page.reload()
            page.wait_for_load_state("networkidle")
            # The fixture restores server-session authority after reload.
            expect(page.get_by_text("候选规则 #41，仍需单独审核。", exact=True)).to_be_visible()
            expect(page.get_by_label("管理令牌", exact=True)).to_have_count(0)
            page.get_by_role("button", name="退出登录", exact=True).click()
            expect(page.locator(".insight-card")).to_have_count(0)
            assert page.evaluate("localStorage.length + sessionStorage.length") == 0
            assert not errors, errors
            assert sum(method == "POST" and url.endswith("/approve") for method, url, _ in calls) == 1
            assert sum(method == "POST" and url.endswith("/retry-action") for method, url, _ in calls) == 2
            Path("target/dream-browser-results.json").write_text(json.dumps({"passed": True, "apiCalls": len(calls), "javascriptErrors": errors}, ensure_ascii=False), encoding="utf-8")
            print("PASS: dream recovery, explicit retries, legacy review, candidate result, execution/research/content submission keys, reload, credential clearing, desktop/mobile")
        finally:
            browser.close()


if __name__ == "__main__":
    main()
