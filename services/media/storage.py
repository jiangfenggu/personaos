"""Asset storage shared by the renderer and authenticated backend.

An asset ID is a digest, never a user-supplied path. Metadata is written last so
readers cannot observe a manifest for a partially written video. Filesystem and
S3 adapters use the same key layout and SHA-256 integrity contract.
"""
from __future__ import annotations
import hashlib
import json
import os
import re
from pathlib import Path


def checked_id(asset_id: str) -> str:
    if not re.fullmatch(r"[a-f0-9]{64}", asset_id):
        raise ValueError("asset ID must be a SHA-256 digest")
    return asset_id


class AssetStorage:
    def __init__(self, root: str | Path | None = None):
        self.root = Path(root or os.getenv("PERSONAOS_ASSET_ROOT", "data/assets")).resolve()
        self.root.mkdir(parents=True, exist_ok=True)
        self.mode = os.getenv("PERSONAOS_STORAGE_MODE", "filesystem")
        if self.mode not in {"filesystem", "s3"}:
            raise ValueError("unsupported storage mode")
        self.s3 = None
        if self.mode == "s3":
            import boto3
            from botocore.config import Config
            self.bucket = os.environ["PERSONAOS_S3_BUCKET"]
            self.s3 = boto3.client("s3", endpoint_url=os.environ["PERSONAOS_S3_ENDPOINT"],
                aws_access_key_id=os.environ["PERSONAOS_S3_ACCESS_KEY"],
                aws_secret_access_key=os.environ["PERSONAOS_S3_SECRET_KEY"],
                region_name=os.getenv("PERSONAOS_S3_REGION", "us-east-1"),
                config=Config(signature_version="s3v4", s3={"addressing_style": "path"},
                              connect_timeout=10, read_timeout=30, retries={"max_attempts": 0}))

    def path(self, asset_id: str, extension: str) -> Path:
        checked_id(asset_id)
        if extension not in {"mp4", "json", "published.json"}:
            raise ValueError("unsupported asset extension")
        path = self.root / f"{asset_id}.{extension}"
        if path.is_symlink() or path.resolve().parent != self.root:
            raise ValueError("asset path escaped storage root")
        return path

    def manifest(self, asset_id: str) -> dict | None:
        path = self.path(asset_id, "json")
        if self.s3:
            from botocore.exceptions import ClientError
            try:
                response = self.s3.get_object(Bucket=self.bucket, Key=path.name)
                with response["Body"] as stream:
                    raw = stream.read(65537)
            except ClientError as error:
                if error.response["Error"]["Code"] in {"NoSuchKey", "404"}:
                    return None
                raise
        else:
            if not path.exists():
                return None
            raw = path.read_bytes()
        if len(raw) > 65536:
            raise ValueError("asset manifest exceeds size limit")
        return json.loads(raw)

    def save(self, asset_id: str, video: Path, metadata: dict) -> dict:
        target = self.path(asset_id, "mp4")
        if video.stat().st_size > 100 * 1024 * 1024:
            raise ValueError("video exceeds 100 MiB")
        metadata = dict(metadata, id=asset_id, filename=target.name, mediaType="video/mp4",
                        size=video.stat().st_size, sha256=hashlib.sha256(video.read_bytes()).hexdigest())
        raw = json.dumps(metadata, ensure_ascii=False, sort_keys=True).encode("utf-8")
        if self.s3:
            self.s3.upload_file(str(video), self.bucket, target.name, ExtraArgs={"ContentType": "video/mp4"})
            self.s3.put_object(Bucket=self.bucket, Key=f"{asset_id}.json", Body=raw, ContentType="application/json")
        else:
            # The temporary render directory is under root, so os.replace stays atomic on one filesystem.
            os.replace(video, target)
            temporary = self.root / f"{asset_id}.json.tmp"
            temporary.write_bytes(raw)
            os.replace(temporary, self.path(asset_id, "json"))
        return metadata

    def publish(self, asset_id: str, content_piece_id: int) -> None:
        metadata = self.manifest(asset_id)
        if metadata is None or metadata.get("contentPieceId") != content_piece_id:
            raise ValueError("asset does not belong to this content piece")
        raw = json.dumps({"assetId": asset_id, "contentPieceId": content_piece_id,
                          "target": "local-library"}, sort_keys=True).encode()
        path = self.path(asset_id, "published.json")
        if self.s3:
            self.s3.put_object(Bucket=self.bucket, Key=path.name, Body=raw, ContentType="application/json")
        else:
            temporary = self.root / f"{asset_id}.published.tmp"
            temporary.write_bytes(raw)
            os.replace(temporary, path)
