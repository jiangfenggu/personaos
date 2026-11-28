"""用合成加密页验证HMAC和WAL提交边界，不使用真实微信密钥。"""
import hashlib
import hmac
from pathlib import Path
import sqlite3
import struct

import pytest
from Cryptodome.Cipher import AES

from refresh_snapshot import derive, decrypt_page, committed_wal, checksum, merge_snapshot


def page(number, key, mac, text=b'x'):
    start=16 if number==1 else 0
    iv=b'i'*16
    body=(text*((4096-start-48)//len(text)+1))[:4096-start-48]
    encrypted=AES.new(key,AES.MODE_CBC,iv).encrypt(body)+iv
    digest=hmac.new(mac,encrypted+struct.pack('<I',number),'sha1').digest()
    return (b's'*16 if number==1 else b'')+encrypted+digest+b'\0'*12,body


def test_correct_key_decrypts_but_modified_page_and_wrong_page_number_fail():
    key,mac=derive('11'*32,b's'*16)
    encrypted,body=page(1,key,mac)
    assert decrypt_page(encrypted,1,key,mac)[16:-48]==body
    bad=bytearray(encrypted);bad[50]^=1
    with pytest.raises(ValueError,match='AUTHENTICATION'):decrypt_page(bytes(bad),1,key,mac)
    with pytest.raises(ValueError,match='AUTHENTICATION'):decrypt_page(encrypted,2,key,mac)


def test_wal_uses_only_committed_frames_and_rejects_corrupt_chain(tmp_path):
    header=struct.pack('>IIIIII',0x377f0682,3007000,4096,1,10,11)
    state=checksum(header,'<');header+=struct.pack('>II',*state)
    raw=bytearray(header)
    for number,commit in [(2,0),(3,3),(2,0)]:
        payload=b'x'*4096
        prefix=struct.pack('>IIII',number,commit,10,11)
        state=checksum(prefix[:8]+payload,'<',state)
        raw+=prefix+struct.pack('>II',*state)+payload
    path=tmp_path/'test-wal';path.write_bytes(raw)
    frames,pages,ignored=committed_wal(path)
    assert [n for n,_ in frames]==[2,3] and pages==3 and ignored==1
    raw[60]^=1;path.write_bytes(raw)
    with pytest.raises(ValueError,match='CHECKSUM'):committed_wal(path)


def test_message_dedup_preserves_different_contacts_and_directions(tmp_path):
    paths=[]
    for i in range(2):
        p=tmp_path/f'{i}.db';paths.append(p)
        with sqlite3.connect(p) as db:
            db.execute('CREATE TABLE MSG(MsgSvrID,IsSender,CreateTime,StrContent,StrTalker,Type,SubType)')
            db.executemany('INSERT INTO MSG VALUES(?,?,?,?,?,?,?)',[(1,0,100,'one','a',1,0),(1,1,100,'one','a',1,0),(1,0,100,'one','b',1,0),(0,0,101,'no-id','a',1,0)])
    result=merge_snapshot(paths,tmp_path/'merge.db')
    assert result['messages']==4 and result['duplicatesRemoved']==4
