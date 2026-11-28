"""合成聊天测试；不读取开发者自己的微信数据，不调用云端模型。"""
import json
from pathlib import Path
import sqlite3

import pytest
from starlette.testclient import TestClient

from history import HistoryReader


@pytest.fixture
def source(tmp_path):
    database = tmp_path / 'snapshot.db'
    with sqlite3.connect(database) as connection:
        connection.execute('CREATE TABLE MSG (MsgSvrID INTEGER,IsSender INTEGER,CreateTime INTEGER,StrContent TEXT,StrTalker TEXT,Type INTEGER)')
        connection.execute('CREATE TABLE Contact (UserName TEXT,Remark TEXT,NickName TEXT,Alias TEXT)')
        connection.executemany('INSERT INTO Contact VALUES (?,?,?,?)',
                               [('friend', '测试联系人', 'A', ''), ('someone_else', '其他人', 'B', '')])
        connection.executemany('INSERT INTO MSG VALUES (?,?,?,?,?,?)',
                               [(1, 1, 1704067200, 'owner text', 'friend', 1),
                                (2, 0, 1704067201, 'contact text', 'friend', 1),
                                (3, 0, 1704067202, 'private-other', 'someone_else', 1),
                                (4, 0, 1704067203, 'binary-image', 'friend', 3),
                                (5, 0, 1704067204, 'group text', 'room@chatroom', 1)])
    config = tmp_path / 'config.json'
    config.write_text(json.dumps({'database': str(database), 'sourceOwnerId': 'owner', 'allowRawHistory': True}), encoding='utf-8')
    return config, database


def test_database_is_readonly_and_status_has_no_chat_body(source):
    config, database = source
    before = database.read_bytes()
    reader = HistoryReader(config)
    status = reader.status()
    assert status['messageCount'] == 5 and status['readOnly']
    assert 'owner text' not in json.dumps(status)
    with pytest.raises(ValueError, match='数据库查询失败'):
        with reader.connect() as connection:
            connection.execute('DELETE FROM MSG')
    assert before == database.read_bytes()


def test_exact_contact_window_and_cursor_preserve_speaker_and_exclude_other_conversations(source):
    reader = HistoryReader(source[0])
    first = reader.messages('friend', '2024-01-01T00:00:00Z', '2024-01-01T00:01:00Z', limit=1)
    assert first['items'][0]['senderId'] == 'owner'
    second = reader.messages('friend', '2024-01-01T00:00:00Z', '2024-01-01T00:01:00Z', first['nextCursor'])
    assert [r['content'] for r in second['items']] == ['contact text']
    assert second['items'][0]['senderId'] == 'friend' and not second['hasMore']
    assert not reader.messages("friend' OR 1=1 --", '2024-01-01T00:00:00Z', '2024-01-01T00:01:00Z')['items']
    assert not reader.messages('friend', '2024-01-01T00:00:00Z', '2024-01-01T00:00:01Z', keyword='contact')['items']


def test_query_bounds_literal_search_and_groups_are_enforced(source):
    reader = HistoryReader(source[0])
    assert reader.contacts('测试')['items'][0]['contactId'] == 'friend'
    assert not reader.contacts('%')['items']
    with pytest.raises(ValueError): reader.contacts('', 20)
    with pytest.raises(ValueError): reader.contacts('测试', 5000)
    for contact, begin, end in [('room@chatroom','2024-01-01T00:00:00Z','2024-01-02T00:00:00Z'),
                                ('friend','2024-01-01','2024-01-02'),
                                ('friend','2024-01-01T00:00:00Z','2026-01-02T00:00:00Z')]:
        with pytest.raises(ValueError): reader.messages(contact, begin, end)


def test_long_text_is_bounded_with_continuation_and_truncation(source):
    config, database = source
    with sqlite3.connect(database) as connection:
        connection.executemany('INSERT INTO MSG VALUES (?,?,?,?,?,?)',
                               [(i, 0, 1704067201, 'x' * 6000, 'long', 1) for i in range(10, 18)])
    result = HistoryReader(config).messages('long', '2024-01-01T00:00:00Z', '2024-01-02T00:00:00Z')
    assert len(result['items']) == 6 and result['hasMore']
    assert all(item['truncated'] for item in result['items'])
    assert sum(len(item['content']) for item in result['items']) == 24000


def test_http_auth_host_limit_and_mcp_schema(source, tmp_path, monkeypatch):
    import server
    token = tmp_path / 'token'
    token.write_text('test-history-token', encoding='utf-8')
    monkeypatch.setenv('PERSONAOS_WECHAT_HISTORY_CONFIG', str(source[0]))
    monkeypatch.setenv('PERSONAOS_WECHAT_HISTORY_TOKEN_FILE', str(token))
    headers = {'Accept': 'application/json, text/event-stream', 'MCP-Protocol-Version': '2025-03-26'}
    with TestClient(server.app, base_url='http://127.0.0.1:5031') as client:
        payload = {'jsonrpc': '2.0', 'id': 1, 'method': 'tools/list', 'params': {}}
        assert client.post('/mcp', json=payload, headers=headers).status_code == 403
        headers['Authorization'] = 'Bearer test-history-token'
        tools = client.post('/mcp', json=payload, headers=headers).json()['result']['tools']
        assert {t['name'] for t in tools} == {'wechat_history_status','wechat_history_find_contacts','wechat_history_read_text','wechat_history_alias_profiles'}
        assert all(t['annotations']['readOnlyHint'] for t in tools)
        assert client.post('/mcp', json=payload, headers={**headers,'Host':'attacker.example'}).status_code == 421
        assert client.post('/mcp', content=b'x' * 65537, headers=headers).status_code == 413
        result = client.post('/mcp', json={**payload, 'method':'tools/call',
                             'params':{'name':'wechat_history_status','arguments':{}}}, headers=headers).json()
        assert not result['result'].get('isError', False)


def test_raw_queries_fail_closed_and_status_hides_owner(source):
    config, database = source
    config.write_text(json.dumps({'database':str(database),'sourceOwnerId':'private-owner'}),encoding='utf-8')
    reader=HistoryReader(config)
    assert 'private-owner' not in json.dumps(reader.status())
    with pytest.raises(ValueError,match='RAW_HISTORY_DISABLED'):reader.contacts('anything')
    with pytest.raises(ValueError,match='RAW_HISTORY_DISABLED'):
        reader.messages('friend','2024-01-01T00:00:00Z','2024-01-02T00:00:00Z')


def test_alias_profile_read_is_paginated_without_identity_map(source,tmp_path):
    config,database=source
    profiles=tmp_path/'profiles.json'
    profiles.write_text(json.dumps({'profiles':[{'alias':'联系人-A'},{'alias':'联系人-B'}],
                                   'algorithm':'local-v1','privacy':{'rawChatIncluded':False}}),encoding='utf-8')
    config.write_text(json.dumps({'database':str(database),'sourceOwnerId':'private-owner',
                                 'profilesFile':str(profiles)}),encoding='utf-8')
    reader=HistoryReader(config)
    first=reader.profiles(limit=1)
    assert first['hasMore'] and first['total']==2
    assert reader.profiles(alias='联系人-B')['items']==[{'alias':'联系人-B'}]
    assert not reader.profiles(alias='unknown')['items']
    with pytest.raises(ValueError):reader.profiles(limit=1000)
