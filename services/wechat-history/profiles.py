"""本地、无网络的联系人沟通画像。输出采用固定词表，不摘录任何聊天原句。

别名由保密随机种子HMAC生成，真实账号/昵称只写入Windows DPAPI加密映射。
所有画像是待审核的历史观察，不进入实时回复或已确认事实。模型和第三方画像接口均不调用。
"""
from __future__ import annotations
import argparse
from collections import Counter
from datetime import datetime, timedelta, timezone
import hashlib
import hmac
import html
import json
import os
from pathlib import Path
import re
import secrets
import sqlite3

ZONE = timezone(timedelta(hours=8))
VERSION = 'local-observation-v1'
SYSTEM = {'filehelper','fmessage','weixin','medianote','floatbottle','newsapp','qqmail','tmessage',
          'qmessage','qqsync','weibo','feedsapp','brandsessionholder','notification_messages',
          'voipapp','helper_entry','mphelper','appbrandcustomerservicemsg','notifymessage'}
# 只发布固定的宽泛主题名；避免从原文截取“喜欢xxx”等自由文本泄露姓名/单位/地址。
TOPICS = {
    '软件与技术': ('代码','编程','java','python','数据库','后端','前端','服务器','接口','开源','软件'),
    '人工智能': ('大模型','人工智能','deepseek','chatgpt','机器学习','agent','模型训练'),
    '学习交流': ('学习','课程','考试','作业','论文','复习','教材'),
    '游戏娱乐': ('游戏','steam','手游','开黑','主机游戏'),
    '运动休闲': ('跑步','篮球','足球','骑行','游泳','健身','羽毛球'),
    '影音阅读': ('电影','音乐','电视剧','小说','读书','动漫'),
    '出行安排': ('旅游','出发','车票','机票','行程'),
    '日常饮食': ('吃饭','午饭','晚饭','早餐','咖啡','奶茶','火锅'),
    '工作协作': ('项目','会议','需求','排期','交付','进度','工作','文档'),
}
SENSITIVE = re.compile(r'https?://|[\w.+-]+@[\w.-]+\.[A-Za-z]{2,}|\d{5,}|wxid_|'
                       r'密码|验证码|身份证|银行卡|住址|家庭地址|手机号码|电话号码|'
                       r'诊断|病历|抑郁|焦虑症|药物|宗教|政治|党派|性取向|工资|薪资|存款|负债|转账|借钱', re.I)
QUOTED = re.compile(r'^\s*(?:>|「|『|“|引用)|引用消息|转发消息|<msg|<xml|撤回了一条|^\s*.*[:：]\s*\n')


def pseudonym(seed: bytes, owner: str, contact: str) -> str:
    return '联系人-' + hmac.new(seed,(owner+'\0'+contact).encode(),'sha256').hexdigest()[:12].upper()


def protected_write(path: Path, value: dict | bytes):
    """DPAPI绑定当前Windows用户；密钥与身份映射不以明文落盘，不可从MCP读取。"""
    if os.name != 'nt':
        raise RuntimeError('PRIVATE_VAULT_REQUIRES_WINDOWS_DPAPI')
    import win32crypt
    raw = value if isinstance(value,bytes) else json.dumps(value,ensure_ascii=False).encode()
    encrypted = win32crypt.CryptProtectData(raw, 'PersonaOS local private identity', None, None, None, 0)
    temporary = path.with_suffix(path.suffix+'.tmp')
    temporary.write_bytes(encrypted)
    os.replace(temporary,path)


def protected_read(path: Path) -> bytes:
    import win32crypt
    return win32crypt.CryptUnprotectData(path.read_bytes(),None,None,None,0)[1]


def read_seed(path: Path) -> bytes:
    if path.exists():
        return protected_read(path)
    seed=secrets.token_bytes(32)
    protected_write(path,seed)
    return seed


def eligible(talker: str, owner: str, contacts: dict) -> bool:
    if not talker or talker==owner or talker.lower() in SYSTEM:
        return False
    if talker.endswith(('@chatroom','@openim')) or talker.startswith(('gh_','weixin','tmessage')):
        return False
    info=contacts.get(talker)
    return info is not None and not info.get('VerifyFlag')


def summarize(database: Path, owner: str, seed: bytes, generated_at: int) -> tuple[dict,dict]:
    """遍历一次已提交快照；正文只在本机循环中参与统计，不返回到调用工具或报告。"""
    connection=sqlite3.connect(database.resolve().as_uri()+'?mode=ro',uri=True)
    connection.row_factory=sqlite3.Row
    connection.execute('PRAGMA query_only=ON')
    connection.execute('PRAGMA trusted_schema=OFF')
    try:
        contacts={r['UserName']:dict(r) for r in connection.execute('SELECT UserName,Remark,NickName,Alias,VerifyFlag FROM Contact')}
        total,oldest,newest=connection.execute('SELECT count(*),min(CreateTime),max(CreateTime) FROM MSG').fetchone()
        stats={}
        excluded=Counter()
        for row in connection.execute('SELECT rowid AS evidence_row,* FROM MSG ORDER BY rowid'):
            talker=row['StrTalker']
            if not eligible(talker,owner,contacts):
                excluded['非个人私聊或无法核实身份']+=1
                continue
            sender=row['IsSender'];ts=row['CreateTime']
            if sender not in (0,1) or not isinstance(ts,int) or ts<=0 or ts>generated_at+300:
                excluded['作者或时间无法核实']+=1
                continue
            if talker not in stats:
                stats[talker]={'sent':0,'received':0,'first':ts,'last':ts,'days':set(),'recent30':0,'recent90':0,
                               'text':0,'incomingText':0,'incomingChars':0,'questions':0,'lengths':Counter(),
                               'incomingPeriods':Counter(),'topics':{k:{'hits':0,'days':set(),'refs':[]} for k in TOPICS},
                               'excludedText':0,'eligibleText':0,'seen':set()}
            s=stats[talker]
            identity=[talker,sender,str(row['MsgSvrID'])] if row['MsgSvrID'] else [talker,sender,ts,row['Type'],row['StrContent']]
            digest=hmac.new(seed,json.dumps(identity,ensure_ascii=False).encode(),'sha256').hexdigest()
            if digest in s['seen']:
                excluded['重复消息']+=1
                continue
            s['seen'].add(digest)
            s['sent' if sender==1 else 'received']+=1
            s['first']=min(s['first'],ts);s['last']=max(s['last'],ts)
            moment=datetime.fromtimestamp(ts,ZONE);day=moment.strftime('%Y-%m-%d')
            s['days'].add(day)
            if ts>=generated_at-30*86400:s['recent30']+=1
            if ts>=generated_at-90*86400:s['recent90']+=1
            if row['Type']!=1:continue
            s['text']+=1
            if sender==1:continue # 主人的话绝不能被统计为对方兴趣或偏好。
            body=row['StrContent'] or ''
            s['incomingText']+=1;s['incomingChars']+=len(body)
            s['lengths']['短句' if len(body)<=20 else '中等长度' if len(body)<=80 else '较长文本']+=1
            s['questions']+=int('?' in body or '？' in body)
            s['incomingPeriods'][('凌晨','上午','下午','晚上')[moment.hour//6]]+=1
            # 仅过滤主题推断，不误报为“已经删除了所有个人信息”。原文始终留在私有快照中。
            if SENSITIVE.search(body) or QUOTED.search(body) or len(body)>2000:
                s['excludedText']+=1
                continue
            s['eligibleText']+=1
            lowered=body.lower()
            for label,words in TOPICS.items():
                matched=any((re.search(r'(?<![a-z])'+re.escape(word)+r'(?![a-z])',lowered) if word.isascii() else word in lowered) for word in words)
                if matched:
                    evidence=s['topics'][label];evidence['hits']+=1;evidence['days'].add(day)
                    if len(evidence['refs'])<5:evidence['refs'].append('证据-'+digest[:16])
        profiles=[];identities={}
        for talker,s in stats.items():
            alias=pseudonym(seed,owner,talker)
            enough=s['incomingText']>=20 and len(s['days'])>=3 and s['sent']>0 and s['received']>0
            observations=[];topics=[];advice=[]
            if enough:
                length,count=s['lengths'].most_common(1)[0]
                if count/s['incomingText']>=.55:
                    observations.append(f'已观察到的对方文本以{length}为主；仅描述这段聊天中的表达形式。')
                    advice.append('先用简短信息表达一个问题，必要时补充上下文。' if length=='短句' else '提供清晰上下文和要点，避免只发无法理解的片段。')
                if s['questions']/s['incomingText']>=.25:
                    observations.append('对方文本中问号较常见；不等于已经确认其沟通偏好。')
                    advice.append('优先回应对方明确提出的问题，再讨论其他事项。')
                for label,e in sorted(s['topics'].items(),key=lambda item:-item[1]['hits']):
                    if e['hits']>=3 and len(e['days'])>=2:
                        topics.append({'topic':label,'messageHits':e['hits'],'distinctDays':len(e['days']),
                                       'confidence':'重复出现的主题线索，待本人确认','evidenceRefs':e['refs']})
            if not observations:observations=['证据不足，暂不归纳沟通习惯。']
            if not advice:advice=['保持礼貌、简洁；需要了解偏好时直接询问，不代替对方作决定。']
            months=lambda ts:datetime.fromtimestamp(ts,ZONE).strftime('%Y-%m')
            period=[{'period':p,'sharePercent':round(n*100/s['incomingText'])} for p,n in s['incomingPeriods'].most_common()] if enough else []
            profiles.append({'alias':alias,'status':'待审核沟通画像' if enough else '证据不足',
                'reviewed':False,'scope':'本次快照的私聊历史；不是完整人格或亲密度评价',
                'interaction':{'totalMessages':s['sent']+s['received'],'ownerSent':s['sent'],'contactSent':s['received'],
                               'textMessages':s['text'],'contactTextMessages':s['incomingText'],'activeDays':len(s['days']),
                               'firstMonth':months(s['first']),'latestMonth':months(s['last']),
                               'messagesLast30Days':s['recent30'],'messagesLast90Days':s['recent90'],
                               'twoWay':s['sent']>0 and s['received']>0},
                'communicationObservations':observations,'contactTextPeriods':period,'topicSignals':topics[:5],
                'replySuggestions':list(dict.fromkeys(advice)),
                'topicEvidence':{'eligibleContactTexts':s['eligibleText'],'excludedSensitiveQuotedOrLongTexts':s['excludedText']},
                'unknown':['真实身份和关系类型不公开','职业、住址、联系方式不归纳','不推断健康、财务、政治、宗教、性取向或心理诊断']})
            identities[alias]={'sourceOwnerId':owner,'contactId':talker,'remark':contacts[talker]['Remark'],
                               'nickname':contacts[talker]['NickName'],'alias':contacts[talker]['Alias']}
        profiles.sort(key=lambda p:(-p['interaction']['totalMessages'],p['alias']))
        result={'schemaVersion':1,'algorithm':VERSION,'generatedAt':datetime.fromtimestamp(generated_at,ZONE).isoformat(),
                'privacy':{'cloudCalls':0,'rawChatIncluded':False,'identityMappingIncluded':False,'pseudonymizedNotAnonymous':True,
                           'note':'仅本地使用。别名和聚合统计仍属个人数据，不保证面对其他资料无法重识别。'},
                'sourceCoverage':{'totalMessages':total,'firstMonth':datetime.fromtimestamp(oldest,ZONE).strftime('%Y-%m') if oldest else None,
                                  'latestMonth':datetime.fromtimestamp(newest,ZONE).strftime('%Y-%m') if newest else None},
                'summary':{'contacts':len(profiles),'enoughEvidence':sum(p['status']=='待审核沟通画像' for p in profiles),
                           'insufficientEvidence':sum(p['status']=='证据不足' for p in profiles),'excludedMessages':dict(excluded)},
                'profiles':profiles}
        return result,identities
    finally:connection.close()


def render_html(result: dict) -> str:
    """自包含离线目录，不加载字体/CDN/分析脚本；页面仅含已脱敏结构。"""
    data=json.dumps(result,ensure_ascii=False).replace('<','\\u003c').replace('&','\\u0026')
    return '''<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'none'; img-src 'none'; base-uri 'none'; form-action 'none'">
<title>本地联系人沟通画像</title><style>
body{margin:0;background:#f6f5f1;color:#24322e;font:16px/1.7 system-ui,sans-serif}main{max-width:1180px;margin:auto;padding:36px 24px}h1{font-size:32px;margin:0}p{margin:8px 0}.note{color:#5d6861;max-width:900px}header{border-bottom:1px solid #cdd4cc;padding-bottom:22px}input,select{font:inherit;padding:10px;border:1px solid #acb8af;border-radius:6px;background:white;max-width:100%;box-sizing:border-box}.filters{display:flex;gap:12px;flex-wrap:wrap;margin:24px 0}.grid{display:grid;grid-template-columns:minmax(240px,330px) 1fr;gap:28px}button{width:100%;text-align:left;background:none;border:0;border-bottom:1px solid #d9ded7;padding:13px 8px;font:inherit;cursor:pointer;color:inherit}button:hover,button.active{background:#e5ebe2}small{display:block;color:#66736b}.detail{background:white;border:1px solid #d9ded7;border-radius:8px;padding:24px;min-width:0}h2{margin:0;font-size:25px}h3{font-size:17px;border-top:1px solid #e1e5df;padding-top:18px}.metrics{display:flex;gap:24px;flex-wrap:wrap;margin-top:18px}.metrics strong{display:block;font-size:24px}.tag{display:inline-block;background:#edf2e9;padding:2px 9px;border-radius:4px;margin:3px}.list{max-height:75vh;overflow:auto}li{margin:7px 0}details{overflow-wrap:anywhere}@media(max-width:700px){.grid{grid-template-columns:1fr}.list{max-height:250px}main{padding:22px 14px}.detail{padding:18px}}
</style><main><header><p>PERSONAOS · 仅本机可见</p><h1>联系人沟通画像</h1><p class="note">使用别名，无姓名、账号或聊天原文。主题是对方发言中的线索，不是已确认兴趣或性格；证据不足时保留未知。此文件仍是私人资料，请勿公开。</p><p id="summary"></p></header>
<div class="filters"><input id="search" aria-label="按别名查找" placeholder="按别名查找"><select id="filter" aria-label="画像范围"><option value="all">全部联系人</option><option value="ready">有足够沟通证据</option><option value="recent">近90天有互动</option><option value="insufficient">证据不足</option></select><span id="count"></span></div>
<div class="grid"><nav id="list" class="list" aria-label="联系人列表"></nav><article id="detail" class="detail"></article></div></main>
<script>const data='''+data+''';const all=data.profiles;const $=id=>document.getElementById(id);const esc=s=>String(s).replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));let selected='';
$('summary').textContent=`${data.summary.contacts} 位有私聊记录的联系人 · ${data.summary.enoughEvidence} 份待审核画像 · 本地规则分析 · 0 次云端调用`;
function show(p){selected=p.alias;document.querySelectorAll('#list button').forEach(b=>b.classList.toggle('active',b.dataset.id===selected));const i=p.interaction;const bullets=a=>'<ul>'+a.map(s=>'<li>'+esc(s)+'</li>').join('')+'</ul>'; $('detail').innerHTML='<h2>'+esc(p.alias)+'</h2><span class="tag">'+esc(p.status)+'</span><p class="note">'+esc(p.scope)+'</p><div class="metrics"><div><strong>'+i.totalMessages+'</strong>消息</div><div><strong>'+i.activeDays+'</strong>互动日</div><div><strong>'+i.messagesLast90Days+'</strong>近90天消息</div></div><p>历史范围：'+i.firstMonth+' 至 '+i.latestMonth+'；主人发送 '+i.ownerSent+'，对方发送 '+i.contactSent+'。'+(i.twoWay?'存在双向交流。':'单向记录，不推断关系。')+'</p><h3>沟通观察</h3>'+bullets(p.communicationObservations)+'<h3>对方发言的常见主题</h3>'+(p.topicSignals.length?p.topicSignals.map(t=>'<p><span class="tag">'+esc(t.topic)+'</span> '+t.messageHits+' 条 / '+t.distinctDays+' 天</p>').join(''):'<p>没有足够的重复证据。</p>')+'<h3>沟通建议（待你确认）</h3>'+bullets(p.replySuggestions)+'<details><summary>证据范围与限制</summary><p>仅使用对方文本；主题分析跳过敏感、引用或超长文本。没有加载语音或图片内容。</p><p>可用主题文本 '+p.topicEvidence.eligibleContactTexts+' 条，排除 '+p.topicEvidence.excludedSensitiveQuotedOrLongTexts+' 条。</p>'+bullets(p.unknown)+'</details>';}
function draw(){let rows=all.filter(p=>p.alias.toLowerCase().includes($('search').value.toLowerCase()));const f=$('filter').value;rows=rows.filter(p=>f==='all'||f==='ready'&&p.status==='待审核沟通画像'||f==='insufficient'&&p.status==='证据不足'||f==='recent'&&p.interaction.messagesLast90Days>0);$('count').textContent=rows.length+' 位';$('list').innerHTML='';rows.forEach(p=>{const b=document.createElement('button');b.dataset.id=p.alias;b.innerHTML=esc(p.alias)+'<small>'+p.interaction.totalMessages+' 条 · '+esc(p.status)+'</small>';b.onclick=()=>show(p);$('list').appendChild(b)});if(rows.length)show(rows.find(p=>p.alias===selected)||rows[0]);else $('detail').textContent='没有符合条件的画像。'}$('search').oninput=draw;$('filter').onchange=draw;draw();</script></html>'''


def build(config_file: Path, output: Path, seed_file: Path) -> dict:
    config=json.loads(config_file.read_text(encoding='utf-8'))
    output.mkdir(exist_ok=False)
    seed=read_seed(seed_file)
    result,identities=summarize(Path(config['database']),config['sourceOwnerId'],seed,int(datetime.now().timestamp()))
    # 输出门禁：只允许预定结构，不出现原始身份；别名映射单独用DPAPI封装。
    encoded=json.dumps(result,ensure_ascii=False)
    if config['sourceOwnerId'] in encoded or any(value['contactId'] in encoded for value in identities.values()):
        raise ValueError('IDENTITY_LEAK_DETECTED')
    (output/'profiles.json').write_text(encoded,encoding='utf-8')
    (output/'index.html').write_text(render_html(result),encoding='utf-8')
    protected_write(output/'identities.dpapi',identities)
    report={'passed':True,**result['summary'],'cloudCalls':0,'rawMessagesInReport':False,
            'identitiesEncrypted':True,'method':VERSION,'output':str(output)}
    (output/'result.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
    return report


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--config',type=Path,required=True)
    parser.add_argument('--output',type=Path,required=True)
    parser.add_argument('--seed-file',type=Path,required=True)
    args=parser.parse_args()
    try:print(json.dumps(build(args.config,args.output,args.seed_file),ensure_ascii=True))
    except Exception as error:
        print(json.dumps({'passed':False,'errorType':type(error).__name__}))
        raise SystemExit(1)
