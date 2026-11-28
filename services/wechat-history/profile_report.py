"""为明确选定的联系人生成云端最小数据包，以及本地可读画像。

本模块不发送网络请求。原始画像只用于白名单投影：不复制姓名、账号、原文、
历史日期、稳定别名或证据指纹。数量粗化为区间，百分比按十个百分点取整。
只有经用户授权的 Java 调用入口可以把该包发给 DeepSeek；报告始终待审核。
"""
from __future__ import annotations

import html
import json
from pathlib import Path
import re

from profiles import TOPICS

VERSION = 'minimized-communication-v1'
PERIODS = {'凌晨', '上午', '下午', '晚上'}


def count_band(value: int) -> str:
    """使用固定区间，避免把精确消息数量作为跨服务可关联指纹。"""
    if type(value) is not int or value < 0:
        raise ValueError('INVALID_COUNT')
    if value == 0:
        return '0'
    for lower, upper in ((1, 4), (5, 9), (10, 19), (20, 49), (50, 99),
                         (100, 199), (200, 499), (500, 999), (1000, 1999),
                         (2000, 4999), (5000, 9999), (10000, 19999), (20000, 49999)):
        if lower <= value <= upper:
            return f'{lower}-{upper}'
    return '50000+'


def percent_band(value: float) -> int:
    """只输出十个百分点的整数刻度；这是近似值，不是假装精确的测量。"""
    if not 0 <= value <= 100:
        raise ValueError('INVALID_PERCENT')
    return min(100, int(value / 10 + .5) * 10)


def make_packet(profile: dict, code: str) -> dict:
    """从本地统计白名单重建对象；未知自由文本字段永不透传给模型。

    话题由对方的文本计数。主人发送量只参与互动比例，不被当作对方兴趣。
    每个事实都有本包内的引用编号，编号不能反查源消息或联系人身份。
    """
    if code not in {'A', 'B', 'C'}:
        raise ValueError('INVALID_CODE')
    interaction = profile['interaction']
    facts = []

    def add(kind, value):
        facts.append({'id': f'F{len(facts)+1:02}', 'kind': kind, 'value': value})

    for key in ('totalMessages', 'contactTextMessages', 'activeDays',
                'messagesLast30Days', 'messagesLast90Days'):
        add(key, count_band(interaction[key]))
    if interaction['totalMessages']:
        add('contactMessageSharePercentApprox', percent_band(
            100 * interaction['contactSent'] / interaction['totalMessages']))
    add('twoWay', interaction['twoWay'] is True)
    # 仅接受已经在规则代码里定义的完整句，禁止复制任意观察文字。
    for length in ('短句', '中等长度', '较长文本'):
        fixed = f'已观察到的对方文本以{length}为主；仅描述这段聊天中的表达形式。'
        if fixed in profile.get('communicationObservations', []):
            add('dominantTextLength', length)
    for period in profile.get('contactTextPeriods', []):
        if period.get('period') not in PERIODS:
            raise ValueError('INVALID_PERIOD')
        add('contactTextTimeShareApprox', {
            'period': period['period'], 'percent': percent_band(period['sharePercent'])})
    eligible = profile['topicEvidence']['eligibleContactTexts']
    add('topicEligibleTexts', count_band(eligible))
    for topic in profile.get('topicSignals', []):
        if topic.get('topic') not in TOPICS:
            raise ValueError('INVALID_TOPIC')
        hits = topic['messageHits']
        if hits > eligible or hits < 3 or topic['distinctDays'] < 2:
            raise ValueError('INVALID_TOPIC_EVIDENCE')
        # 主题占比使用粗化的固定范围，避免把少量命中误写成“主要兴趣”。
        rate = hits / eligible if eligible else 0
        share = '<1%' if rate < .01 else '1-5%' if rate <= .05 else '5-20%' if rate <= .2 else '>20%'
        add('topicSignal', {'topic': topic['topic'], 'hits': count_band(hits),
                            'days': count_band(topic['distinctDays']), 'eligibleTextShare': share})
    return {'code': code, 'facts': facts}


def privacy_check(text: str, private_terms: list[str]) -> None:
    """发送前和写报告前检查；错误不包含命中的隐私值，避免日志二次泄漏。

    这是白名单投影的补充检查，不宣称正则能完全匿名化任意自然语言。
    """
    if any(term and len(term) >= 2 and term in text for term in private_terms):
        raise ValueError('PRIVATE_IDENTITY_DETECTED')
    if re.search(r'https?://|wxid_|sk-[A-Za-z0-9]{12,}|\b1[3-9]\d{9}\b|[\w.+-]+@[\w.-]+\.[A-Za-z]{2,}', text):
        raise ValueError('PRIVATE_IDENTIFIER_PATTERN')


def validate_analysis(analysis: dict, packet: dict) -> None:
    """拒绝错主体、伪造证据和非预定结构；语义准确性仍需要人工核对。"""
    fields = {'code', 'summary', 'observations', 'hypotheses', 'suggestions', 'questions', 'limitations'}
    if set(analysis) != fields or analysis['code'] != packet['code']:
        raise ValueError('INVALID_ANALYSIS_SCHEMA')
    if not isinstance(analysis['summary'], str) or not 1 <= len(analysis['summary']) <= 600:
        raise ValueError('INVALID_SUMMARY')
    evidence = {fact['id'] for fact in packet['facts']}
    for key in ('observations', 'hypotheses', 'suggestions'):
        rows = analysis[key]
        if not isinstance(rows, list) or not (0 if key == 'hypotheses' else 1) <= len(rows) <= 8:
            raise ValueError('INVALID_ANALYSIS_ROWS')
        for row in rows:
            if (not isinstance(row, dict) or set(row) != {'text', 'evidence'}
                    or not isinstance(row['text'], str) or not 1 <= len(row['text']) <= 800
                    or not isinstance(row['evidence'], list) or not row['evidence']
                    or any(not isinstance(ref, str) or ref not in evidence for ref in row['evidence'])):
                raise ValueError('INVALID_EVIDENCE_REFERENCE')
    for key in ('questions', 'limitations'):
        if (not isinstance(analysis[key], list) or not 1 <= len(analysis[key]) <= 8
                or any(not isinstance(v, str) or not 1 <= len(v) <= 800 for v in analysis[key])):
            raise ValueError('INVALID_ANALYSIS_TEXT')


LABELS = {'totalMessages': '双方累计消息', 'contactTextMessages': '对方文字消息',
          'activeDays': '双方有消息的日期数', 'messagesLast30Days': '近30天双方消息',
          'messagesLast90Days': '近90天双方消息', 'contactMessageSharePercentApprox': '对方消息占比（约%）',
          'twoWay': '双向交流', 'dominantTextLength': '对方文字的主要长度',
          'contactTextTimeShareApprox': '对方文字出现时段（近似占比）',
          'topicEligibleTexts': '参与话题匹配的对方文本数', 'topicSignal': '宽泛话题线索'}


def render_reports(packet: dict, results: list[dict], destination: Path) -> None:
    """仅呈现通过校验的模型结果；HTML转义全部内容，不引用外部脚本或资源。"""
    indexed = {p['code']: p for p in packet['profiles']}
    lines = ['# 所选联系人的脱敏沟通画像', '',
             '联系人按所选顺序使用临时代号排列。以下为 DeepSeek 对粗化统计的解读，均待本人核对。', '',
             '数据来自本机历史快照。模型未接收姓名、账号、聊天原文、稳定别名或身份对应表。', '',
             '这不是心理测评。主题是关键词线索，不代表喜好、职业或性格；消息量也不代表关系亲密程度。', '',
             '方法：本地统计白名单投影 → PersonaOS AiRouterService → DeepSeek → 本地结构与隐私校验。', '']
    if any(result.get('reviewNotes') for result in results):
        lines.extend(['模型初稿经过本地校订，修正统计口径和无依据的趋势判断；原始响应与校订说明另行保留。', ''])
    sections = []
    for result in results:
        analysis = result['analysis']
        code = analysis['code']
        validate_analysis(analysis, indexed[code])
        lines.extend([f'## 联系人 {code}', '', analysis['summary'], ''])
        for key, title in [('observations', '可以观察到什么'), ('hypotheses', '待验证的解释'),
                           ('suggestions', '可以尝试的沟通方式'), ('questions', '适合直接确认的问题'),
                           ('limitations', '不能据此判断什么')]:
            lines.extend([f'### {title}', ''])
            rows = analysis[key]
            for row in rows:
                text = row if isinstance(row, str) else row['text'] + '（依据：' + '、'.join(row['evidence']) + '）'
                lines.append('- ' + text)
            if not rows:
                lines.append('- 证据不足，保留未知。')
            lines.append('')
        lines.extend(['### 发给模型的全部证据', '', '| 编号 | 指标 | 粗化后的值 |', '| --- | --- | --- |'])
        for fact in indexed[code]['facts']:
            value = json.dumps(fact['value'], ensure_ascii=False) if not isinstance(fact['value'], str) else fact['value']
            lines.append(f"| {fact['id']} | {LABELS[fact['kind']]} | {value} |")
        usage = lambda key: result[key] if result.get(key) is not None else '未知'
        lines.extend(['', f"实际模型：{result['model']}；路由：{result['route']}；输入用量：{usage('inputTokens')}；输出用量：{usage('outputTokens')}。", ''])
        if result.get('reviewNotes'):
            lines.extend(['### 本地校订说明', ''])
            lines.extend('- ' + note for note in result['reviewNotes'])
            lines.append('')
    lines.extend(['## 使用边界', '',
                  '这些资料仍是私人数据，请仅在本机使用。代号化和统计粗化降低识别风险，不构成完全匿名的保证。', '',
                  '报告没有写入正式画像、确认记忆或自动回复流程。需要了解对方偏好时，直接询问比模型推断更可靠。', ''])
    markdown = '\n'.join(lines)
    destination.joinpath('report.md').write_text(markdown, encoding='utf-8')
    # 无JS、无远程字体、无网络请求；简单的逐行渲染避免引入Markdown原始HTML注入。
    table_open = False
    for line in lines:
        if table_open and not line.startswith('| '):
            sections.append('</tbody></table></div>')
            table_open = False
        escaped = html.escape(line)
        if line.startswith('### '): sections.append('<h3>' + html.escape(line[4:]) + '</h3>')
        elif line.startswith('## '): sections.append('<h2>' + html.escape(line[3:]) + '</h2>')
        elif line.startswith('# '): sections.append('<h1>' + html.escape(line[2:]) + '</h1>')
        elif line.startswith('- '): sections.append('<p class="item">• ' + html.escape(line[2:]) + '</p>')
        elif line.startswith('| '):
            cells = [cell.strip() for cell in line.strip('|').split('|')]
            if all(cell == '---' for cell in cells):
                continue
            if not table_open:
                sections.append('<div class="table"><table><thead><tr>' + ''.join('<th>'+html.escape(c)+'</th>' for c in cells) + '</tr></thead><tbody>')
                table_open = True
            else:
                sections.append('<tr>' + ''.join('<td>'+html.escape(c)+'</td>' for c in cells) + '</tr>')
        elif line: sections.append('<p>' + escaped + '</p>')
    document = '''<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; connect-src 'none'; base-uri 'none'; form-action 'none'">
<title>所选联系人的脱敏沟通画像</title><style>body{margin:0;background:#f5f4ee;color:#22322c;font:16px/1.8 system-ui,sans-serif}main{max-width:900px;margin:auto;padding:36px 24px}h1{font-size:30px}h2{margin-top:52px;border-top:2px solid #a5b2a9;padding-top:24px}h3{margin-top:28px;font-size:19px}p{overflow-wrap:anywhere}.item{padding-left:16px}.table{overflow:auto}table{border-collapse:collapse;width:100%;font-size:14px}td,th{border-bottom:1px solid #d5ded4;text-align:left;padding:9px;overflow-wrap:anywhere}th{background:#e9ede5}@media(max-width:600px){main{padding:20px 16px}h1{font-size:26px}td,th{padding:5px}}</style><main>'''
    destination.joinpath('index.html').write_text(document + '\n'.join(sections) + '</main></html>', encoding='utf-8')
