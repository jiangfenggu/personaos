"""只在本机准备人物/关系画像的对话预览；本模块没有网络调用能力。

与统计版不同，语义分析需要保留双方轮次。这会改变出站数据范围，因此本模块
永远将结果标成 LOCAL_REVIEW_ONLY，不能直接交给已有统计版 Java 入口。
字典和规则只能降低泄漏风险，不能保证识别未登记的第三人姓名或隐含身份。
身份、证据定位与预览载荷分开保存，正文不打印到日志。
"""
from __future__ import annotations

from collections import Counter
from datetime import datetime
import hashlib
import html
import json
from pathlib import Path
import re
import sqlite3
import unicodedata

from profiles import QUOTED, SENSITIVE, ZONE, protected_read, protected_write

CUES = {
    '明确喜好候选': re.compile(r'我(?:很|挺|比较|最|不)?喜欢|我(?:不)?爱|感兴趣|讨厌|不喜欢'),
    '自述性格候选': re.compile(r'我这个人|我性格|我是那种|我比较|我一般|我习惯'),
    '主人评价候选': re.compile(r'我觉得你|我感觉你|你这个人|你总是|你一直|你很|你真|你太|你比较'),
    '相处场景候选': re.compile(r'谢谢|麻烦你|帮我|不好意思|对不起|没关系|开玩笑|别生气|下次一起'),
    '兴趣活动候选': re.compile(r'游戏|篮球|羽毛球|跑步|电影|小说|音乐|旅游|奶茶|宠物|养狗|好吃|真好玩'),
    '关系与边界候选': re.compile(r'同学|同事|朋友|兄弟|认识你|一起住|一起玩|别这样|不舒服|生气|不想聊|不怪你'),
    '关心与回应候选': re.compile(r'辛苦|休息|还好吗|没事吧|怎么了|怎么办|你可以|你试试|别着急'),
}
PLACE_OR_IDENTITY = re.compile(
    r'住在|住哪|家在|老家|地址|位置|定位|搬到|搬去|寄给|快递|收件|路口|门牌|小区|街道|'
    r'地铁|航班|车牌|公司|单位|学校|大学|医院|酒店|宾馆|身份证|护照|生日|出生|'
    r'大道|系办|保卫处|食堂|登记表|\d+(?:号|栋|幢|单元|室)|省|县|镇|村|市区')
PHONE_ACCOUNT = re.compile(r'https?://\S+|www\.\S+|[\w.+-]+@[\w.-]+\.[A-Za-z]{2,}|'
                           r'wxid_[\w-]+|\b\d[\d\s+-]{5,}\d\b|'
                           r'(?:微信|QQ|电话|手机|账号|帐号|学号|工号)\s*[:：]?\s*[A-Za-z0-9_-]+', re.I)
CITY_MENTION = re.compile(r'我(?:现在|目前|已经|还|一直|主要)?(?:住在|定居在|常住在|居住在)')
SENSITIVE_CONTEXT = re.compile(r'看病|生病|癌|艾滋|怀孕|流产|性病|性行为|性生活|自杀|自残|'
                               r'吸毒|毒品|入党|党员|共产党|信教|基督|佛教|穆斯林|'
                               r'股票|炒股|赌博|彩票|网贷|贷款|收入|资产|房产|余额|债务|'
                               r'欠|没钱|有钱|还钱|赚钱|块钱|抖币|多少钱|花呗|借呗|还贷|[0-9]+\s*[kKwW万千]|'
                               r'国家|政治|政府|身份证|姓名|真名|全名|通讯录|出生日期|\d{3,}')


def sanitize(body: str, identity_pattern: re.Pattern | None) -> tuple[str, str | None]:
    """返回预览文本与删减理由，不返回被删除内容。

    引用、超长、身份地点和敏感消息整体排除，避免截断后错误地把第三人话语归给发言者。
    城市/住址单独留在本地核对，预览不向外提供任何实际地名。
    """
    if not isinstance(body, str) or not body.strip():
        return '[空消息]', 'empty'
    body = unicodedata.normalize('NFKC', body)
    if len(body) > 800 or QUOTED.search(body) or '<' in body or '>' in body:
        return '[引用、结构化或过长内容已省略]', 'quoted_or_long'
    if SENSITIVE.search(body) or SENSITIVE_CONTEXT.search(body):
        return '[敏感内容已省略]', 'sensitive'
    if PLACE_OR_IDENTITY.search(body):
        return '[身份或地点相关内容仅供本地核对]', 'identity_or_place'
    redacted = PHONE_ACCOUNT.sub('[联系方式已隐去]', body)
    if identity_pattern:
        redacted = identity_pattern.sub('[人物]', redacted)
    redacted = re.sub(r'(?<![A-Za-z])[A-Za-z0-9_-]{16,}(?![A-Za-z])', '[标识已隐去]', redacted)
    redacted = re.sub(r'\b\d{2,4}[-/.年]\d{1,2}(?:[-/.月]\d{1,2}日?)?', '[日期已隐去]', redacted)
    return redacted.strip(), None


def mask_entities(text: str) -> str:
    """可选的本地词性识别补充规则：屏蔽人名、地名和机构名候选。

    jieba没有网络请求。词性识别可能误删普通词，也可能漏掉昵称，因此不作为完全匿名的证明。
    这一步只用于用户授权的直接分析预览；不修改原始快照。
    """
    import jieba
    import jieba.posseg
    jieba.setLogLevel(40)
    return ''.join('[实体]' if item.flag.startswith(('nr', 'ns', 'nt')) else item.word
                   for item in jieba.posseg.cut(text))


def select_windows(rows: list[dict], limit: int = 32) -> list[tuple[int, int, str]]:
    """时间分层样本与定向证据各占一部分，不把关键词命中当作已证实事实。

    每个片段保留中心消息附近双方轮次；超过30分钟的断档不拼成连续对话。
    选样覆盖历史与近期，仍会遗漏语音、图片和抽样外的反例，须在报告中声明。
    """
    if not rows:
        return []
    anchors = []
    for i in range(min(8, len(rows))):
        anchors.append((round(i * (len(rows)-1) / max(1, min(8, len(rows))-1)), '时间分层样本'))
    for label, pattern in CUES.items():
        candidates = [i for i, r in enumerate(rows) if pattern.search(r['body'])
                      and (label != '主人评价候选' or r['sender'] == 1)
                      and (label not in ('明确喜好候选', '自述性格候选') or r['sender'] == 0)]
        if candidates:
            positions = sorted({0, len(candidates)//2, len(candidates)-1})
            anchors.extend((candidates[i], label) for i in positions)
    windows = []
    covered = set()
    for index, label in anchors:
        if index in covered and label == '时间分层样本':
            continue
        start = index
        end = index + 1
        while start > max(0, index-3) and rows[start]['time']-rows[start-1]['time'] <= 1800:
            start -= 1
        while end < min(len(rows), index+5) and rows[end]['time']-rows[end-1]['time'] <= 1800:
            end += 1
        covered.update(range(start, end))
        windows.append((start, end, label))
        if len(windows) >= limit:
            break
    return sorted(windows)


def prepare(config_path: Path, selection_path: Path, destination: Path) -> dict:
    """读取授权私聊快照并写入新的私有目录；只返回无身份的覆盖统计。

    预览HTML禁止联网且不含身份映射；候选载荷与消息定位使用DPAPI。
    当前没有任何将此预览送给DeepSeek的命令，统计版入口也不接受此schema。
    """
    config = json.loads(config_path.read_text(encoding='utf-8'))
    selections = json.loads(protected_read(selection_path))['selections']
    if len(selections) != 3 or {s['label'] for s in selections} != {'A', 'B', 'C'}:
        raise ValueError('INVALID_SELECTION')
    destination.mkdir(exist_ok=False)
    db = sqlite3.connect(Path(config['database']).resolve().as_uri()+'?mode=ro', uri=True)
    db.execute('PRAGMA query_only=ON')
    db.execute('PRAGMA trusted_schema=OFF')
    try:
        terms = {config['sourceOwnerId']}
        for contact in db.execute('SELECT UserName,Remark,NickName,Alias FROM Contact'):
            terms.update(unicodedata.normalize('NFKC', v.strip()) for v in contact if isinstance(v, str) and len(v.strip()) >= 2)
        # 选中的姓名同时从加密选择记录读取，防止联系人表后来改变导致漏掉已知姓名。
        for selected in selections:
            terms.update(unicodedata.normalize('NFKC', v.strip()) for v in selected['identity'].values()
                         if isinstance(v, str) and len(v.strip()) >= 2)
        pattern = re.compile('|'.join(re.escape(v) for v in sorted(terms, key=lambda v: (-len(v), v))), re.I)
        packet = {'schema': 'semantic-preview-v1', 'status': 'LOCAL_REVIEW_ONLY', 'profiles': []}
        vault = {}
        coverage = []
        for selected in selections:
            code = selected['label']
            rows = []
            seen = set()
            duplicates = 0
            local_city_candidates = 0
            for row in db.execute('SELECT rowid, MsgSvrID, IsSender, CreateTime, StrContent FROM MSG '
                                  'WHERE StrTalker=? AND Type=1 ORDER BY CreateTime,rowid', (selected['contactId'],)):
                rid, mid, sender, timestamp, body = row
                if sender not in (0, 1) or not isinstance(timestamp, int) or timestamp <= 0:
                    continue
                identity = (sender, str(mid)) if mid else (sender, timestamp, body)
                if identity in seen:
                    duplicates += 1
                    continue
                seen.add(identity)
                if sender == 0 and isinstance(body, str) and CITY_MENTION.search(body):
                    local_city_candidates += 1
                rows.append({'row': rid, 'sender': sender, 'time': timestamp, 'body': body or ''})
            windows = []
            excluded = Counter()
            for start, end, reason in select_windows(rows):
                turns = []
                for row in rows[start:end]:
                    text, blocked = sanitize(row['body'], pattern)
                    if blocked:
                        excluded[blocked] += 1
                    else:
                        text = mask_entities(text)
                    ref = f'{code}-E{row["row"]}'
                    # 真正对外版本须换成不可反查行号的临时编号；此处只是本地预览。
                    opaque = hashlib.sha256(ref.encode()).hexdigest()[:12]
                    turns.append({'ref': opaque, 'speaker': '主人' if row['sender'] else f'联系人{code}', 'text': text})
                    vault[opaque] = {'contactId': selected['contactId'], 'rowId': row['row'], 'time': row['time']}
                windows.append({'selectionReason': reason, 'turns': turns})
            packet['profiles'].append({'code': code, 'windows': windows})
            coverage.append({'code': code, 'availableTextMessages': len(rows), 'windows': len(windows),
                             'previewTurns': sum(len(w['turns']) for w in windows),
                             'removedTurnsByReason': dict(excluded), 'duplicatesRemoved': duplicates,
                             'explicitResidenceCandidateCountLocalOnly': local_city_candidates})
        # 只扫描源文本投影，避免把通讯录中与JSON字段同名的昵称误判为身份外泄。
        # 固定占位符不来自原文；扫描时移除它们，防止联系人恰好名为“人物”。
        for profile in packet['profiles']:
            for window in profile['windows']:
                for turn in window['turns']:
                    visible = re.sub(r'\[[^\]]+\]', '', turn['text'])
                    if any(term in visible for term in terms if len(term) >= 3):
                        raise ValueError('KNOWN_IDENTITY_REMAINS')
        protected_write(destination/'preview.dpapi', packet)
        protected_write(destination/'evidence.dpapi', vault)
        chunks = ['<h1>人物与关系画像：本地对话预览</h1>',
                  '<p>仅供你在本机审核，目前没有发送到云端。此页含脱敏后的语义内容，仍是私人资料。</p>',
                  '<p>A、B、C按选择顺序排列。按时间和候选线索抽样，不能代表全部历史；关键词只是选样依据。</p>',
                  '<p>已处理通讯录身份、联系方式、地点及部分敏感内容。规则不能保证识别未登记姓名和隐含身份；请先检查。</p>',
                  '<p>住址相关消息不展示；居住信息仅考虑对方明确说过的城市，待本地核对，不能由“去过某地”推断。</p>']
        for profile in packet['profiles']:
            chunks.append('<h2>联系人 '+profile['code']+'</h2>')
            for number, window in enumerate(profile['windows'], 1):
                chunks.append('<details><summary>片段 '+str(number)+' · '+html.escape(window['selectionReason'])+'</summary>')
                for turn in window['turns']:
                    chunks.append('<p><b>'+html.escape(turn['speaker'])+'</b>：'+html.escape(turn['text'])+'</p>')
                chunks.append('</details>')
        page = '''<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; connect-src 'none'; base-uri 'none'; form-action 'none'">
<title>本地对话脱敏预览</title><style>body{font:16px/1.8 system-ui,sans-serif;background:#f5f4ee;color:#23372d;margin:0}main{max-width:900px;margin:auto;padding:24px}details{padding:10px;border-bottom:1px solid #bbc9bc}summary{cursor:pointer}p{white-space:pre-wrap;overflow-wrap:anywhere}h2{margin-top:36px}</style><main>'''+''.join(chunks)+'</main></html>'
        (destination/'preview.html').write_text(page, encoding='utf-8')
        report = {'status': 'LOCAL_REVIEW_ONLY', 'cloudCalls': 0, 'coverage': coverage,
                  'identityMappingExported': False, 'notGuaranteedAnonymous': True,
                  'purpose': '人物特征、明确偏好、关系互动、主人回复风格和主人观点；地点留在本地'}
        (destination/'coverage.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
        return report
    finally:
        db.close()
