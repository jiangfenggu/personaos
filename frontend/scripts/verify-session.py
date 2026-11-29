"""Verify console login and local mode against an already running local preview.

Uses read-only business endpoints. The only business POST intentionally lacks CSRF
and must be rejected before execution. Credentials and cookies are never printed.
"""
import argparse
import json
import os
from pathlib import Path
from urllib.parse import urlsplit
from playwright.sync_api import sync_playwright, expect


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base', default='http://127.0.0.1:5173')
    parser.add_argument('--mode', choices=['token', 'local'], default='token')
    parser.add_argument('--credentials', type=Path, help='private preview environment JSON; token mode only')
    parser.add_argument('--output', type=Path, default=Path('target/console-session-check'))
    args = parser.parse_args()
    if urlsplit(args.base).hostname not in ('127.0.0.1', 'localhost'):
        parser.error('Only a local preview may be inspected')
    credentials = json.loads(args.credentials.read_text(encoding='utf-8')) if args.credentials else {}
    if args.mode == 'token' and not credentials.get('PERSONAOS_ADMIN_TOKEN'):
        parser.error('Token mode requires a local credentials file')
    args.output.mkdir(parents=True, exist_ok=True)
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(headless=True, **({'channel': 'chrome'} if os.name == 'nt' else {}))
        try:
            context = browser.new_context(viewport={'width': 1440, 'height': 1000})
            page = context.new_page()
            errors, requests = [], []
            page.on('pageerror', lambda error: errors.append(str(error)))
            page.on('request', lambda request: requests.append(urlsplit(request.url).path))
            page.goto(args.base + '/#overview', wait_until='networkidle')
            if args.mode == 'token':
                expect(page.get_by_role('heading', name='登录控制台')).to_be_visible()
                assert all(path == '/api/console/session' for path in requests if path.startswith('/api/'))
                page.screenshot(path=str(args.output / 'login-desktop.png'))
                page.get_by_label('管理令牌', exact=True).fill('invalid-synthetic-token')
                page.get_by_role('button', name='连接工作台', exact=True).click()
                expect(page.get_by_role('alert')).to_contain_text('管理令牌不正确')
                page.get_by_label('管理令牌', exact=True).fill(credentials['PERSONAOS_ADMIN_TOKEN'])
                page.get_by_role('button', name='连接工作台', exact=True).click()
                expect(page.get_by_role('heading', name='系统概览', exact=True)).to_be_visible()
                expect(page.get_by_text('已登录 · 会话自动保持', exact=True)).to_be_visible()
            else:
                expect(page.get_by_text('本机模式 · 免令牌', exact=True)).to_be_visible()
                expect(page.get_by_label('管理令牌', exact=True)).to_have_count(0)

            page.reload(wait_until='networkidle')
            expect(page.get_by_role('heading', name='系统概览', exact=True)).to_be_visible()
            expect(page.get_by_label('管理令牌', exact=True)).to_have_count(0)
            cookie = next(c for c in context.cookies() if c['name'] == 'PERSONAOS_SESSION')
            assert cookie['httpOnly'] and cookie['sameSite'] == 'Strict' and cookie['path'] == '/api'
            assert not any('TOKEN' in k.upper() for k in page.evaluate('Object.keys(localStorage).concat(Object.keys(sessionStorage))'))
            page.screenshot(path=str(args.output / f'{args.mode}-overview-desktop.png'), full_page=True)
            for label in ['目标与计划', '任务流转', '运行诊断', 'MCP 工具', '系统概览']:
                page.get_by_role('navigation', name='主导航').get_by_role('button', name=label, exact=True).click()
                expect(page.get_by_role('heading', name=label, exact=True, level=1)).to_be_visible()
                expect(page.get_by_label('管理令牌', exact=True)).to_have_count(0)

            # No CSRF => must not submit a research task, even for a logged-in/local session.
            rejected = page.evaluate("""async () => {
              const response = await fetch('/api/research/pipeline', {method:'POST', headers:{'Content-Type':'application/json'}, body:'{}'});
              return {status:response.status,body:await response.json()};
            }""")
            assert rejected['status'] == 403 and rejected['body']['code'] == 'CONSOLE_CSRF_INVALID'
            page.set_viewport_size({'width': 390, 'height': 844})
            expect(page.locator('.mobile-nav-toggle')).to_be_visible()
            expect(page.get_by_role('navigation', name='主导航')).to_be_hidden()
            assert page.evaluate('document.documentElement.scrollWidth <= innerWidth + 1')
            page.screenshot(path=str(args.output / f'{args.mode}-overview-mobile.png'), full_page=True)
            page.locator('.mobile-nav-toggle').click()
            page.get_by_role('navigation', name='主导航').get_by_role('button', name='目标与计划', exact=True).click()
            expect(page.get_by_role('heading', name='目标与计划', exact=True, level=1)).to_be_visible()
            expect(page.get_by_role('navigation', name='主导航')).to_be_hidden()
            if args.mode == 'token':
                page.get_by_role('button', name='退出登录', exact=True).click()
                expect(page.get_by_role('heading', name='登录控制台')).to_be_visible()
                page.screenshot(path=str(args.output / 'login-mobile.png'), full_page=True)
                assert context.request.get(args.base + '/api/tasks').status == 403
            assert not errors, errors
            result = {'mode': args.mode, 'passed': True, 'reload': True, 'crossPageSession': True,
                      'csrfRejection': True, 'httpOnlyCookie': True, 'mobileNavigation': True, 'javascriptErrors': errors}
            (args.output / f'{args.mode}-result.json').write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding='utf-8')
            print(json.dumps(result, ensure_ascii=False))
        finally:
            browser.close()


if __name__ == '__main__':
    main()
