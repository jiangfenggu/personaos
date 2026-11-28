"""Authenticated stateless MCP server. Tool annotations describe behavior; PersonaOS still enforces approval."""
from __future__ import annotations
import asyncio
import os
import secrets
from contextlib import asynccontextmanager
from mcp.server.fastmcp import FastMCP
from mcp.server.transport_security import TransportSecuritySettings
from starlette.applications import Starlette
from starlette.middleware.base import BaseHTTPMiddleware
from starlette.responses import JSONResponse
from starlette.routing import Mount, Route
from renderer import generate_video, publish_content

allowed_hosts = [value.strip() for value in os.getenv("PERSONAOS_MEDIA_ALLOWED_HOSTS", "127.0.0.1:*,localhost:*,[::1]:*,media:7830").split(",") if value.strip()]
mcp = FastMCP("personaos_media_mcp", stateless_http=True, json_response=True, max_request_body_size=65536,
              transport_security=TransportSecuritySettings(enable_dns_rebinding_protection=True,
                  allowed_hosts=allowed_hosts, allowed_origins=["http://127.0.0.1:*", "http://localhost:*", "http://[::1]:*"]))


@mcp.tool(name="content_generate_video", annotations={"readOnlyHint": False, "destructiveHint": False,
          "idempotentHint": True, "openWorldHint": False})
async def content_generate_video(contentPieceId: int, topic: str, script: str) -> str:
    """生成真实图文 MP4。contentPieceId 为正整数，topic 最多120字，script 最多4000字。返回 asset://资产ID；相同输入复用资产。"""
    return await asyncio.to_thread(generate_video, contentPieceId, topic, script)


@mcp.tool(name="content_publish", annotations={"readOnlyHint": False, "destructiveHint": False,
          "idempotentHint": True, "openWorldHint": False})
async def content_publish(contentPieceId: int, platform: str, topic: str, script: str, videoUrl: str) -> str:
    """把已生成资产登记到本地作品库。platform 取 local/local-library/draft；videoUrl 必须属于该内容。返回 library://资产ID。"""
    return await asyncio.to_thread(publish_content, contentPieceId, platform, videoUrl)


class Authentication(BaseHTTPMiddleware):
    async def dispatch(self, request, call_next):
        if request.url.path == "/health":
            return await call_next(request)
        expected = os.getenv("PERSONAOS_MEDIA_TOKEN", "")
        supplied = request.headers.get("authorization", "")
        if not expected:
            return JSONResponse({"error": "media authentication not configured"}, status_code=503)
        if not secrets.compare_digest(supplied, f"Bearer {expected}"):
            return JSONResponse({"error": "unauthorized"}, status_code=403)
        try:
            if int(request.headers.get("content-length", "0")) > 65536:
                return JSONResponse({"error": "request too large"}, status_code=413)
        except ValueError:
            return JSONResponse({"error": "invalid content length"}, status_code=400)
        # Enforce the same bound for chunked requests; Content-Length alone is not a size guarantee.
        body = bytearray()
        async for chunk in request.stream():
            body.extend(chunk)
            if len(body) > 65536:
                return JSONResponse({"error": "request too large"}, status_code=413)
        request._body = bytes(body)  # Starlette's cached request replays these bytes to the mounted MCP app.
        return await call_next(request)


@asynccontextmanager
async def lifespan(app):
    async with mcp.session_manager.run():
        yield


async def health(request):
    return JSONResponse({"status": "UP", "service": "personaos-media"})


app = Starlette(routes=[Route("/health", health), Mount("/", app=mcp.streamable_http_app())], lifespan=lifespan)
app.add_middleware(Authentication)

if __name__ == "__main__":
    import uvicorn
    uvicorn.run(app, host=os.getenv("PERSONAOS_MEDIA_HOST", "127.0.0.1"), port=7830, access_log=False)
