"""语义预览只用合成对话，验证作者归属、删减和时间断档。"""
import re

from semantic_preview import sanitize, select_windows


def test_redaction_replaces_known_names_and_drops_address_and_sensitive_turns():
    pattern = re.compile('测试主人|测试联系人|合成第三人')
    text, reason = sanitize('测试主人，我喜欢篮球，合成第三人也喜欢。', pattern)
    assert reason is None
    assert text == '[人物],我喜欢篮球,[人物]也喜欢。'
    assert sanitize('我住在某小区三栋', pattern)[1] == 'identity_or_place'
    assert sanitize('去合成大道15号办理', pattern)[1] == 'identity_or_place'
    assert sanitize('验证码123456', pattern)[1] == 'sensitive'
    assert sanitize('> 我喜欢音乐', pattern)[1] == 'quoted_or_long'
    assert sanitize('发给我的电话:13812345678', pattern)[1] == 'sensitive'


def test_sampling_keeps_directions_and_does_not_bridge_long_gaps():
    rows = [{'sender': i % 2, 'time': i*60, 'body': '普通合成消息'} for i in range(32)]
    rows[10]['body'] = '我喜欢篮球'
    rows[15]['body'] = '我觉得你做事很认真'
    rows[16]['body'] = '我觉得你做事很认真'  # 对方说的，不应标为主人观点
    for row in rows[20:]:
        row['time'] += 7200
    windows = select_windows(rows)
    assert any(reason == '明确喜好候选' and a <= 10 < b for a, b, reason in windows)
    assert all(not (a < 20 < b) for a, b, _ in windows)
    assert all(b-a <= 8 for a, b, _ in windows)
    assert len(windows) <= 32


def test_empty_history_does_not_invent_evidence():
    assert select_windows([]) == []
    assert sanitize('', None) == ('[空消息]', 'empty')
