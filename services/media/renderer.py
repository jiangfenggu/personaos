"""Render a real MP4 with fixed FFmpeg arguments; text never becomes a shell command."""
from __future__ import annotations
import hashlib
import json
import os
import subprocess
import tempfile
import threading
from datetime import datetime, timezone
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont
from storage import AssetStorage

_render_lock = threading.Lock()  # One renderer process; resource limits also apply at the container boundary.


def ffmpeg_binary() -> str:
    configured = os.getenv("PERSONAOS_FFMPEG_BIN")
    if configured:
        return configured
    import imageio_ffmpeg
    return imageio_ffmpeg.get_ffmpeg_exe()


def font_path() -> str:
    candidates = [os.getenv("PERSONAOS_FONT_FILE", ""),
                  "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc",
                  "C:/Windows/Fonts/msyh.ttc", "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"]
    for candidate in candidates:
        if candidate and Path(candidate).is_file():
            return candidate
    raise ValueError("Install a CJK font or set PERSONAOS_FONT_FILE")


def lines_for(text: str, draw: ImageDraw.ImageDraw, font, width: int) -> list[str]:
    result, line = [], ""
    for character in text:
        if character == "\n":
            result.append(line); line = ""; continue
        if line and draw.textlength(line + character, font=font) > width:
            result.append(line); line = character
        else:
            line += character
    if line:
        result.append(line)
    return result or [""]


def generate_video(content_piece_id: int, topic: str, script: str, storage: AssetStorage | None = None) -> str:
    if isinstance(content_piece_id, bool) or content_piece_id <= 0:
        raise ValueError("contentPieceId must be positive")
    if not topic.strip() or len(topic) > 120 or not script.strip() or len(script) > 4000:
        raise ValueError("topic must contain 1-120 characters; script 1-4000 characters")
    storage = storage or AssetStorage()
    canonical = json.dumps(["renderer-v1", content_piece_id, topic, script], ensure_ascii=False, separators=(",", ":"))
    asset_id = hashlib.sha256(canonical.encode()).hexdigest()
    with _render_lock:
        if storage.manifest(asset_id):
            return f"asset://{asset_id}"
        with tempfile.TemporaryDirectory(prefix="render-", dir=storage.root) as directory:
            work = Path(directory)
            regular = ImageFont.truetype(font_path(), 38)
            heading = ImageFont.truetype(font_path(), 48)
            canvas = Image.new("RGB", (1280, 720), "#13202b")
            body_lines = lines_for(script, ImageDraw.Draw(canvas), regular, 1120)
            pages = [body_lines[index:index + 7] for index in range(0, len(body_lines), 7)]
            if len(pages) > 30:
                raise ValueError("script exceeds 30 video pages")
            for index, page in enumerate(pages):
                frame = canvas.copy(); draw = ImageDraw.Draw(frame)
                title = lines_for(topic, draw, heading, 1120)
                draw.text((80, 60), title[0], font=heading, fill="#f5efe1")
                draw.line((80, 145, 1200, 145), fill="#65c3a5", width=3)
                for line_index, line in enumerate(page):
                    draw.text((80, 185 + line_index * 58), line, font=regular, fill="#e3e8ec")
                draw.text((80, 650), f"PersonaOS  |  {index + 1}/{len(pages)}", font=regular, fill="#94a4b0")
                frame.save(work / f"frame-{index:03d}.png")
            output = work / "video.mp4"
            command = [ffmpeg_binary(), "-nostdin", "-hide_banner", "-loglevel", "error", "-y",
                       "-framerate", "1/4", "-i", str(work / "frame-%03d.png"), "-c:v", "libx264",
                       "-threads", "2", "-pix_fmt", "yuv420p", "-r", "24", "-movflags", "+faststart", str(output)]
            subprocess.run(command, check=True, timeout=90, capture_output=True, shell=False)
            storage.save(asset_id, output, {"contentPieceId": content_piece_id, "title": topic,
                         "durationSeconds": len(pages) * 4, "rendererVersion": "v1",
                         "createdAt": datetime.now(timezone.utc).isoformat()})
            return f"asset://{asset_id}"


def publish_content(content_piece_id: int, platform: str, video_url: str, storage: AssetStorage | None = None) -> str:
    if platform not in {"local", "local-library", "draft"}:
        raise ValueError("This server publishes to local-library only; configure another MCP server for external platforms")
    if not video_url.startswith("asset://"):
        raise ValueError("videoUrl must reference a generated asset")
    asset_id = video_url.removeprefix("asset://")
    (storage or AssetStorage()).publish(asset_id, content_piece_id)
    return f"library://{asset_id}"
