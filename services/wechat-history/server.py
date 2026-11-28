"""个人本机历史记录 MCP：stdio供客户端使用，鉴权HTTP供PersonaOS使用。

不导入第三方解密包、不提取进程密钥、不出站联网、不自动生成画像。
调用者只能读取配置中的既有快照，所有输出视为不可信历史证据。
"""
from __future__ import annotations

import argparse
from contextlib import asynccontextmanager
import os
from pathlib import Path
import secrets

from mcp.server.fastmcp import FastMCP
from mcp.server.transport_security import TransportSecuritySettings
from starlette.applications import Starlette
from starlette.middleware.base import BaseHTTPMiddleware
from starlette.responses import JSONResponse
from starlette.routing import Mount, Route

from history import HistoryReader

mcp = FastMCP('wechat_history_mcp', stateless_http=True, json_response=True,
              instructions='默认仅返回本机别名画像与快照统计。先查status确认范围；原始联系人/正文查询默认关闭。'
                           '画像为待审核历史观察，不是心理诊断或已确认事实。不要尝试读取加密身份映射或把原文上传云端。',
              transport_security=TransportSecuritySettings(enable_dns_rebinding_protection=True,
                  allowed_hosts=['127.0.0.1:*', 'localhost:*', '[::1]:*'],
                  allowed_origins=['http://127.0.0.1:*', 'http://localhost:*']))
READ = {'readOnlyHint': True, 'destructiveHint': False, 'idempotentHint': True, 'openWorldHint': False}


def reader() -> HistoryReader:
    config = os.getenv('PERSONAOS_WECHAT_HISTORY_CONFIG')
    if not config:
        raise ValueError('未设置PERSONAOS_WECHAT_HISTORY_CONFIG；请使用本机配置文件')
    return HistoryReader(config)


@mcp.tool(annotations=READ)
def wechat_history_alias_profiles(alias: str = '', offset: int = 0, limit: int = 20) -> dict:
    """读取别名沟通画像，不含真实身份或聊天原文。可按精确alias查询，limit为1–50。结论均待审核。"""
    return reader().profiles(alias, offset, limit)


@mcp.tool(annotations=READ)
def wechat_history_status() -> dict:
    """查看历史快照的时间覆盖、数量及只读状态；不返回聊天正文。"""
    return reader().status()


@mcp.tool(annotations=READ)
def wechat_history_find_contacts(query: str, limit: int = 20) -> dict:
    """按ID/备注/昵称查找私聊联系人。query必填，limit为1–50；结果含身份但不含消息。"""
    return reader().contacts(query, limit)


@mcp.tool(annotations=READ)
def wechat_history_read_text(contact_id: str, start: str, end: str, after_row_id: int = 0,
                             limit: int = 50, keyword: str = '') -> dict:
    """读取用户选定私聊的历史文本，返回来源行号与作者，绝不发送消息。

    contact_id须精确；start/end需带时区，例如2026-03-01T00:00:00+08:00。
    时间窗最多366天、end不含，limit为1–100；用nextCursor作为after_row_id继续。
    可选keyword是原文子串。单条最多4000字符、每页正文最多24000字符，留意truncated。
    """
    return reader().messages(contact_id, start, end, after_row_id, limit, keyword)


class Authentication(BaseHTTPMiddleware):
    """HTTP只接受媒体服务之外的独立本机令牌；stdio由父进程直接管理，无监听端口。"""
    async def dispatch(self, request, call_next):
        if request.url.path == '/health':
            return await call_next(request)
        token_file = os.getenv('PERSONAOS_WECHAT_HISTORY_TOKEN_FILE')
        expected = Path(token_file).read_text(encoding='utf-8').strip() if token_file else ''
        if not expected:
            return JSONResponse({'error': 'history token not configured'}, status_code=503)
        if not secrets.compare_digest(request.headers.get('authorization', ''), 'Bearer ' + expected):
            return JSONResponse({'error': 'unauthorized'}, status_code=403)
        body = bytearray()
        async for chunk in request.stream():
            body.extend(chunk)
            if len(body) > 65536:
                return JSONResponse({'error': 'request too large'}, status_code=413)
        request._body = bytes(body)
        return await call_next(request)


@asynccontextmanager
async def lifespan(app):
    async with mcp.session_manager.run():
        yield


async def health(request):
    return JSONResponse({'status': 'UP', 'service': 'wechat-history-readonly'})


app = Starlette(routes=[Route('/health', health), Mount('/', app=mcp.streamable_http_app())], lifespan=lifespan)
app.add_middleware(Authentication)

if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--http', action='store_true', help='本机鉴权HTTP；默认stdio')
    parser.add_argument('--port', type=int, default=5031)
    options = parser.parse_args()
    if options.http:
        import uvicorn
        uvicorn.run(app, host='127.0.0.1', port=options.port, access_log=False)
    else:
        mcp.run(transport='stdio')
