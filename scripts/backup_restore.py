"""Back up a local PersonaOS stack or rehearse restoring into a disposable PostgreSQL container.

Binary pg_dump output goes directly to a file, never through PowerShell text
redirection. Restore rehearsals create a fresh container and never touch the
source database. Secret master keys stay outside this archive by design.
"""
from __future__ import annotations
import argparse
import hashlib
import json
import os
import subprocess
import tarfile
import tempfile
import time
import uuid
from datetime import datetime, timezone
from pathlib import Path


def run(args: list[str], **kwargs):
    return subprocess.run(args, check=True, **kwargs)


def digest(path: Path) -> str:
    checksum = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            checksum.update(block)
    return checksum.hexdigest()


def backup(args):
    output = Path(args.output).resolve()
    output.mkdir(parents=True, exist_ok=False)
    dump = output / "database.dump"
    with dump.open("wb") as stream:
        run(["docker", "exec", args.container, "pg_dump", "-U", args.user, "-d", args.database, "-Fc"], stdout=stream)
    assets = Path(args.assets).resolve()
    with tarfile.open(output / "assets.tar.gz", "w:gz") as archive:
        if assets.is_dir():
            for path in sorted(assets.rglob("*")):
                if path.is_symlink():
                    raise ValueError("Asset backup refuses symbolic links")
                if path.is_file():
                    archive.add(path, arcname=str(path.relative_to(assets)))
    manifest = {"createdAt": datetime.now(timezone.utc).isoformat(), "database": args.database,
                "files": {p.name: digest(p) for p in [dump, output / "assets.tar.gz"]},
                "secretMasterKey": "Back up separately in an encrypted password manager; not included here.",
                "assetSource": str(assets)}
    (output / "manifest.json").write_text(json.dumps(manifest, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"Backup written: {output}")


def rehearse(args):
    archive = Path(args.backup).resolve()
    manifest = json.loads((archive / "manifest.json").read_text(encoding="utf-8"))
    for name in ["database.dump", "assets.tar.gz"]:
        if digest(archive / name) != manifest["files"][name]:
            raise ValueError(f"Checksum mismatch: {name}")
    name = "personaos-restore-" + uuid.uuid4().hex[:10]
    try:
        run(["docker", "run", "-d", "--name", name, "-e", "POSTGRES_PASSWORD=restore-test-only", "postgres:16-alpine"], stdout=subprocess.DEVNULL)
        for _ in range(60):
            result = subprocess.run(["docker", "exec", name, "pg_isready", "-U", "postgres"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            if result.returncode == 0: break
            time.sleep(.5)
        else: raise RuntimeError("Restore database did not become ready")
        run(["docker", "exec", name, "createdb", "-U", "postgres", "personaos_rehearsal"])
        with (archive / "database.dump").open("rb") as stream:
            run(["docker", "exec", "-i", name, "pg_restore", "--no-owner", "--exit-on-error", "-U", "postgres", "-d", "personaos_rehearsal"], stdin=stream)
        query = "SELECT max(version::int) FROM flyway_schema_history WHERE success; SELECT count(*) FROM task_snapshot;"
        run(["docker", "exec", name, "psql", "-U", "postgres", "-d", "personaos_rehearsal", "-Atc", query])
        with tempfile.TemporaryDirectory(prefix="personaos-restore-assets-") as target:
            with tarfile.open(archive / "assets.tar.gz", "r:gz") as bundle:
                bundle.extractall(target, filter="data")
            for metadata in Path(target).glob("*.json"):
                if metadata.name.endswith(".published.json"): continue
                asset = json.loads(metadata.read_text(encoding="utf-8"))
                video = Path(target) / (asset["id"] + ".mp4")
                if video.exists() and digest(video) != asset["sha256"]: raise ValueError("Restored video checksum mismatch")
        print("PASS: database restored into a disposable container; asset archive verified. Source database unchanged.")
    finally:
        subprocess.run(["docker", "rm", "-f", name], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    create = commands.add_parser("backup")
    create.add_argument("--container", default="personaos-postgres")
    create.add_argument("--database", default="persona_os")
    create.add_argument("--user", default="personaos")
    create.add_argument("--assets", default="data/assets")
    create.add_argument("--output", required=True)
    restore = commands.add_parser("rehearse")
    restore.add_argument("--backup", required=True)
    args = parser.parse_args()
    backup(args) if args.command == "backup" else rehearse(args)
