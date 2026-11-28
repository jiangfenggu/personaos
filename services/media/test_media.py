"""Offline acceptance tests exercise actual FFmpeg bytes, idempotency and HTTP authorization."""
import hashlib
import json
import subprocess
import pytest
from starlette.testclient import TestClient
from renderer import generate_video, publish_content, ffmpeg_binary
from storage import AssetStorage


def test_real_mp4_is_decodable_and_repeated_call_reuses_asset(tmp_path, monkeypatch):
    monkeypatch.setenv("PERSONAOS_STORAGE_MODE", "filesystem")
    storage = AssetStorage(tmp_path)
    uri = generate_video(7, "Agent 开发学习", "任务先持久化，再执行工具。审批通过后继续执行。", storage)
    assert uri == generate_video(7, "Agent 开发学习", "任务先持久化，再执行工具。审批通过后继续执行。", storage)
    asset_id = uri.removeprefix("asset://")
    manifest = storage.manifest(asset_id)
    video = storage.path(asset_id, "mp4")
    assert manifest["sha256"] == hashlib.sha256(video.read_bytes()).hexdigest()
    assert manifest["size"] > 1000
    decoded = subprocess.run([ffmpeg_binary(), "-v", "error", "-i", str(video), "-f", "null", "-"], capture_output=True, timeout=30)
    assert decoded.returncode == 0, decoded.stderr.decode(errors="replace")
    assert publish_content(7, "local", uri, storage) == f"library://{asset_id}"
    assert storage.path(asset_id, "published.json").exists()
    with pytest.raises(ValueError, match="belong"):
        publish_content(8, "local", uri, storage)


def test_paths_and_external_publish_targets_are_rejected(tmp_path):
    storage = AssetStorage(tmp_path)
    with pytest.raises(ValueError): storage.manifest("../../secret")
    with pytest.raises(ValueError): publish_content(1, "external-platform", "asset://" + "a" * 64, storage)
    with pytest.raises(ValueError): generate_video(1, "topic", "", storage)


def test_mcp_requires_dedicated_token_and_exposes_real_tool_schemas(monkeypatch):
    monkeypatch.setenv("PERSONAOS_MEDIA_TOKEN", "test-media-token")
    from server import app
    headers = {"Accept": "application/json, text/event-stream", "MCP-Protocol-Version": "2025-03-26"}
    with TestClient(app, base_url="http://127.0.0.1:7830") as client:
        request = {"jsonrpc": "2.0", "id": 1, "method": "tools/list", "params": {}}
        assert client.post("/mcp", json=request, headers=headers).status_code == 403
        headers["Authorization"] = "Bearer test-media-token"
        response = client.post("/mcp", json=request, headers=headers)
        assert response.status_code == 200, response.text
        tools = response.json()["result"]["tools"]
        assert {tool["name"] for tool in tools} == {"content_generate_video", "content_publish"}
        assert all(tool["annotations"]["idempotentHint"] for tool in tools)
        oversized = client.post("/mcp", content=b"x" * 65537, headers=headers)
        assert oversized.status_code == 413
        container_request=client.post("/mcp",json=request,headers={**headers,"Host":"media:7830"})
        assert container_request.status_code==200
        untrusted=client.post("/mcp",json=request,headers={**headers,"Host":"attacker.example"})
        assert untrusted.status_code==421


def test_s3_storage_reads_manifest_using_expected_object_key(tmp_path, monkeypatch):
    """S3 protocol contract with botocore Stubber; this does not claim a real bucket was reached."""
    import io
    import boto3
    from botocore.stub import Stubber
    from botocore.response import StreamingBody
    monkeypatch.setenv("PERSONAOS_STORAGE_MODE", "filesystem")
    storage = AssetStorage(tmp_path)
    client = boto3.client("s3", endpoint_url="http://127.0.0.1:9000", region_name="us-east-1",
                          aws_access_key_id="fixture", aws_secret_access_key="fixture")
    asset_id = "a" * 64
    metadata = {"id": asset_id, "contentPieceId": 1}
    raw = json.dumps(metadata).encode()
    with Stubber(client) as stub:
        stub.add_response("get_object", {"Body": StreamingBody(io.BytesIO(raw), len(raw))},
                          {"Bucket": "assets", "Key": asset_id + ".json"})
        storage.s3, storage.bucket = client, "assets"
        assert storage.manifest(asset_id) == metadata
        stub.assert_no_pending_responses()
