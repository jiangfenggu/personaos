"""从获授权的本机微信3.x数据重新制作私有快照，不修改微信源文件。

只在内存中读取已有密钥，复制稳定的主文件和WAL，逐页校验HMAC；WAL校验链通过后
只应用最后一次完整提交之前的帧。任何源文件改变、认证失败或SQLite校验失败都不晋升。
异常只输出错误类别，不输出上游库可能夹带的密钥、路径和正文。
"""
from __future__ import annotations
import argparse
import hashlib
import hmac
import json
import os
from pathlib import Path
import re
import shutil
import sqlite3
import struct
import time

from Cryptodome.Cipher import AES

PAGE = 4096


def load_legacy(config: Path, owner: str) -> dict:
    raw = config.read_bytes()
    try:
        values = json.loads(raw.decode('utf-8-sig'))
    except UnicodeDecodeError:
        values = json.loads(raw.decode('gb18030'))
    candidates = [v for k, v in values.items() if isinstance(v, dict)
                  and v.get('key') and v.get('wx_path')
                  and (k == owner or v.get('my_wxid') == owner)]
    if len(candidates) != 1 or not re.fullmatch('[a-fA-F0-9]{64}', candidates[0]['key']):
        raise ValueError('SOURCE_CONFIG_OR_KEY_INVALID')
    return candidates[0]


def signatures(paths: list[Path]) -> list:
    result = []
    for p in paths:
        try:
            stat = p.stat()
            result.append((stat.st_size, stat.st_mtime_ns))
        except FileNotFoundError:
            result.append(None)
    return result


def copy_stable(source: Path, directory: Path) -> Path:
    """在线源先后校验DB/WAL元信息；复制期间发生写入则丢弃本次副本并重试。"""
    paths = [source, Path(str(source) + '-wal')]
    target = directory / source.name
    for _ in range(12):
        before = signatures(paths)
        if before[0] is None:
            raise ValueError('SOURCE_DATABASE_MISSING')
        for p, signature in zip(paths, before):
            output = directory / p.name
            if signature is not None:
                shutil.copyfile(p, output)
            else:
                output.unlink(missing_ok=True)
        if before == signatures(paths):
            return target
        time.sleep(.3)
    raise ValueError('SOURCE_BUSY_RETRY_WHEN_IDLE')


def derive(password: str, salt: bytes) -> tuple[bytes, bytes]:
    key = hashlib.pbkdf2_hmac('sha1', bytes.fromhex(password), salt, 64000, 32)
    mac = hashlib.pbkdf2_hmac('sha1', key, bytes(b ^ 58 for b in salt), 2, 32)
    return key, mac


def decrypt_page(page: bytes, number: int, key: bytes, mac: bytes) -> bytes:
    if len(page) != PAGE or number < 1:
        raise ValueError('INVALID_ENCRYPTED_PAGE')
    start = 16 if number == 1 else 0
    digest = hmac.new(mac, page[start:-32] + struct.pack('<I', number), 'sha1').digest()
    if not hmac.compare_digest(digest, page[-32:-12]):
        raise ValueError('PAGE_AUTHENTICATION_FAILED')
    plain = AES.new(key, AES.MODE_CBC, page[-48:-32]).decrypt(page[start:-48])
    return (b'SQLite format 3\0' if number == 1 else b'') + plain + page[-48:]


def checksum(data: bytes, endian: str, state=(0, 0)) -> tuple[int, int]:
    words = struct.unpack(endian + str(len(data) // 4) + 'I', data)
    a, b = state
    for i in range(0, len(words), 2):
        a = (a + words[i] + b) & 0xffffffff
        b = (b + words[i + 1] + a) & 0xffffffff
    return a, b


def committed_wal(wal: Path) -> tuple[list[tuple[int, bytes]], int, int]:
    """SQLite WAL salt+滚动校验链验证；只保留最后一次commit的页及其数据库大小。"""
    if not wal.exists() or wal.stat().st_size == 0:
        return [], 0, 0
    with wal.open('rb') as stream:
        header = stream.read(32)
        if len(header) != 32:
            raise ValueError('WAL_HEADER_INCOMPLETE')
        magic, version, size = struct.unpack('>III', header[:12])
        if magic not in (0x377f0682, 0x377f0683) or size != PAGE or version != 3007000:
            raise ValueError('WAL_FORMAT_UNSUPPORTED')
        endian = '<' if magic == 0x377f0682 else '>'
        state = checksum(header[:24], endian)
        if state != struct.unpack('>II', header[24:]):
            raise ValueError('WAL_HEADER_CHECKSUM_FAILED')
        frames, last_commit, pages = [], 0, 0
        while True:
            frame = stream.read(24)
            if not frame:
                break
            payload = stream.read(PAGE)
            if len(frame) != 24 or len(payload) != PAGE:
                break  # 正在追加的尾帧没有完整commit，不属于快照。
            if frame[8:16] != header[16:24]:
                break  # WAL重用后剩余旧帧不属于本次salt。
            following = checksum(frame[:8] + payload, endian, state)
            if following != struct.unpack('>II', frame[16:24]):
                raise ValueError('WAL_FRAME_CHECKSUM_FAILED')
            state = following
            number, commit_size = struct.unpack('>II', frame[:8])
            if number < 1:
                raise ValueError('WAL_PAGE_INVALID')
            frames.append((number, payload))
            if commit_size:
                last_commit, pages = len(frames), commit_size
        return frames[:last_commit], pages, len(frames) - last_commit


def decrypt_database(encrypted: Path, output: Path, password: str) -> dict:
    with encrypted.open('rb') as stream:
        salt = stream.read(16)
    key, mac = derive(password, salt)
    if encrypted.stat().st_size % PAGE:
        raise ValueError('SOURCE_PAGE_ALIGNMENT_INVALID')
    pages = 0
    with encrypted.open('rb') as stream, output.open('xb') as out:
        while page := stream.read(PAGE):
            pages += 1
            # SQLite增长文件时可能出现尚未使用的全零页；最终quick_check仍须通过。
            out.write(page if pages > 1 and not any(page) else decrypt_page(page, pages, key, mac))
    frames, commit_pages, uncommitted = committed_wal(Path(str(encrypted) + '-wal'))
    with output.open('r+b') as out:
        for number, page in frames:
            out.seek((number - 1) * PAGE)
            out.write(decrypt_page(page, number, key, mac))
        if commit_pages:
            out.truncate(commit_pages * PAGE)
    with sqlite3.connect(output.as_uri() + '?mode=ro', uri=True) as database:
        database.execute('PRAGMA query_only=ON')
        if database.execute('PRAGMA quick_check').fetchone()[0] != 'ok':
            raise ValueError('SQLITE_INTEGRITY_FAILED')
    return {'pages': pages, 'committedWalFrames': len(frames), 'uncommittedFramesIgnored': uncommitted}


def merge_snapshot(inputs: list[Path], target: Path) -> dict:
    """只归一化消息和联系人；服务器消息ID优先去重，无ID时使用内容指纹，不制造实时入站任务。"""
    with sqlite3.connect(target) as out:
        out.execute('CREATE TABLE MSG (MsgSvrID INTEGER, IsSender INTEGER, CreateTime INTEGER, '
                    'StrContent TEXT, StrTalker TEXT, Type INTEGER, SubType INTEGER, EvidenceKey TEXT UNIQUE)')
        out.execute('CREATE TABLE Contact (UserName TEXT PRIMARY KEY,Remark TEXT,NickName TEXT,Alias TEXT,VerifyFlag INTEGER,Type INTEGER)')
        duplicates = 0
        for path in inputs:
            with sqlite3.connect(path.as_uri() + '?mode=ro', uri=True) as source:
                source.row_factory = sqlite3.Row
                tables = {r[0] for r in source.execute("SELECT name FROM sqlite_master WHERE type='table'")}
                if 'MSG' in tables:
                    cursor = source.execute('SELECT MsgSvrID,IsSender,CreateTime,StrContent,StrTalker,Type,SubType FROM MSG')
                    for row in cursor:
                        values = tuple(row)
                        sid, sender, ts, body, talker, kind, sub = values
                        identity = [talker, sender, str(sid)] if sid else [talker, sender, ts, kind, sub, body]
                        evidence = hashlib.sha256(json.dumps(identity, ensure_ascii=False).encode()).hexdigest()
                        duplicates += int(out.execute('INSERT OR IGNORE INTO MSG VALUES (?,?,?,?,?,?,?,?)',values + (evidence,)).rowcount == 0)
                if 'Contact' in tables:
                    for row in source.execute('SELECT UserName,Remark,NickName,Alias,VerifyFlag,Type FROM Contact'):
                        out.execute('INSERT OR REPLACE INTO Contact VALUES (?,?,?,?,?,?)',tuple(row))
        out.execute('CREATE INDEX msg_scope_time ON MSG(StrTalker,CreateTime)')
        out.execute('CREATE INDEX msg_time ON MSG(CreateTime)')
        out.commit()
        if out.execute('PRAGMA quick_check').fetchone()[0] != 'ok':
            raise ValueError('MERGED_INTEGRITY_FAILED')
        count, start, end = out.execute('SELECT count(*),min(CreateTime),max(CreateTime) FROM MSG').fetchone()
        return {'messages': count, 'oldestUnixSeconds': start, 'newestUnixSeconds': end, 'duplicatesRemoved': duplicates}


def refresh(connection_config: Path, legacy_config: Path, destination: Path) -> dict:
    config = json.loads(connection_config.read_text(encoding='utf-8'))
    legacy = load_legacy(legacy_config, config['sourceOwnerId'])
    source = Path(legacy['wx_path'])
    paths = sorted(p for p in source.rglob('*.db') if re.fullmatch(r'MSG\d*\.db|MicroMsg\.db', p.name, re.I))
    if not any(p.name.lower() == 'micromsg.db' for p in paths) or not any(p.name.startswith('MSG') for p in paths):
        raise ValueError('SOURCE_TABLE_FILES_MISSING')
    destination.mkdir(exist_ok=False)
    copies = destination/'encrypted'; copies.mkdir()
    decoded = destination/'decoded'; decoded.mkdir()
    evidence = []
    for index, path in enumerate(paths):
        copy = copy_stable(path, copies)
        out = decoded/path.name
        result = decrypt_database(copy, out, legacy['key'])
        evidence.append(dict(file=path.name, **result))
        print(json.dumps({'stage':'snapshot','completed':index+1,'total':len(paths),'walFrames':result['committedWalFrames']}),flush=True)
    target = destination/'merge_all.db'
    result = merge_snapshot(sorted(decoded.glob('*.db')), target)
    # 晋升之前保留旧配置；只有全部数据库校验及合并完成才能切换读取目标。
    connection_config.with_name('history-before-refresh.json').write_text(json.dumps(config),encoding='utf-8')
    config['database'] = str(target)
    temporary = connection_config.with_suffix('.tmp')
    temporary.write_text(json.dumps(config,indent=2),encoding='utf-8')
    os.replace(temporary,connection_config)
    report = {'passed':True,'sourceFiles':evidence,**result,'sourceModified':False,
              'allDatabaseChecks':'passed','oldSnapshotRetained':True,'cloudCalls':0}
    (destination/'refresh-result.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
    return report


if __name__ == '__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--connection-config',type=Path,required=True)
    parser.add_argument('--legacy-config',type=Path,required=True)
    parser.add_argument('--destination',type=Path,required=True)
    args=parser.parse_args()
    try:
        print(json.dumps(refresh(args.connection_config,args.legacy_config,args.destination)))
    except Exception as error:
        # 密钥绝不随异常回显；上层只能看到经过定义的错误代码。
        code=str(error) if isinstance(error,ValueError) and re.fullmatch('[A-Z0-9_]+',str(error)) else type(error).__name__
        print(json.dumps({'passed':False,'error':code}))
        raise SystemExit(1)
