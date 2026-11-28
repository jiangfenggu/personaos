"""云端数据最小化契约：任何原始正文/身份字段都不能通过白名单投影。"""
import json
import pytest

from profile_report import count_band, make_packet, privacy_check, render_reports, validate_analysis


def sample():
    return {'alias': 'PRIVATE_ALIAS', 'name': 'PRIVATE_NAME', 'raw': 'PRIVATE_CHAT',
            'interaction': {'totalMessages': 101, 'contactTextMessages': 61, 'activeDays': 12,
                            'messagesLast30Days': 5, 'messagesLast90Days': 18, 'contactSent': 65,
                            'twoWay': True, 'firstMonth': 'PRIVATE_DATE'},
            'communicationObservations': ['PRIVATE_TEXT', '已观察到的对方文本以短句为主；仅描述这段聊天中的表达形式。'],
            'contactTextPeriods': [{'period': '晚上', 'sharePercent': 65}],
            'topicEvidence': {'eligibleContactTexts': 60},
            'topicSignals': [{'topic': '工作协作', 'messageHits': 3, 'distinctDays': 2, 'evidenceRefs': ['PRIVATE_REF']}]}


def test_outbound_packet_omits_identity_free_text_dates_and_stable_references():
    packet = make_packet(sample(), 'A')
    encoded = json.dumps(packet, ensure_ascii=False)
    assert 'PRIVATE' not in encoded
    assert packet['facts'][0]['value'] == '100-199'
    assert packet['facts'][-1]['value']['eligibleTextShare'] == '1-5%'
    assert count_band(0) == '0'
    assert count_band(50000) == '50000+'
    for value in (-1, True, '123'):
        with pytest.raises(ValueError): count_band(value)


def test_unknown_topic_and_identity_fail_closed():
    profile = sample()
    profile['topicSignals'][0]['topic'] = 'PRIVATE_PERSON'
    with pytest.raises(ValueError, match='INVALID_TOPIC'): make_packet(profile, 'A')
    with pytest.raises(ValueError, match='PRIVATE_IDENTITY'): privacy_check('hello PRIVATE_NAME', ['PRIVATE_NAME'])
    with pytest.raises(ValueError, match='PRIVATE_IDENTIFIER'): privacy_check('wxid_test', [])


def test_model_cannot_switch_subject_or_invent_evidence():
    packet = make_packet(sample(), 'A')
    result = {'code': 'A', 'summary': '仅有互动记录',
              'observations': [{'text': '存在双向互动', 'evidence': ['F07']}],
              'hypotheses': [], 'suggestions': [{'text': '直接确认偏好', 'evidence': ['F07']}],
              'questions': ['这种沟通方式是否合适？'], 'limitations': ['不能推断人格']}
    validate_analysis(result, packet)
    result['observations'][0]['evidence'] = ['F99']
    with pytest.raises(ValueError, match='INVALID_EVIDENCE'): validate_analysis(result, packet)
    result['observations'][0]['evidence'] = ['F07']
    result['code'] = 'B'
    with pytest.raises(ValueError, match='INVALID_ANALYSIS_SCHEMA'): validate_analysis(result, packet)


def test_offline_report_escapes_model_markup_and_preserves_unknown_usage(tmp_path):
    packet = make_packet(sample(), 'A')
    analysis = {'code': 'A', 'summary': '<script>synthetic()</script>',
                'observations': [{'text': '双向往来', 'evidence': ['F07']}], 'hypotheses': [],
                'suggestions': [{'text': '直接确认', 'evidence': ['F07']}],
                'questions': ['是否方便？'], 'limitations': ['仅有统计']}
    render_reports({'profiles': [packet]}, [{'analysis': analysis, 'model': 'synthetic',
                    'route': 'TEST', 'inputTokens': None, 'outputTokens': None}], tmp_path)
    output = (tmp_path / 'index.html').read_text(encoding='utf-8')
    assert '<script>' not in output
    assert '&lt;script&gt;' in output
    assert '输入用量：未知' in output
    assert "connect-src 'none'" in output
    assert output.count('<table>') == output.count('</table>') == 1
