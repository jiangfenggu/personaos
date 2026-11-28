"""隐私画像仅使用合成内容，验证无原文泄漏、归属、范围及证据阈值。"""
import json
import sqlite3
from pathlib import Path

from profiles import summarize,render_html,pseudonym


def test_profiles_exclude_groups_services_sensitive_text_and_owner_interests(tmp_path):
    path=tmp_path/'snapshot.db'
    with sqlite3.connect(path) as db:
        db.execute('CREATE TABLE Contact(UserName,Remark,NickName,Alias,VerifyFlag)')
        db.executemany('INSERT INTO Contact VALUES(?,?,?,?,?)',[
            ('friend-a','真实名字测试','昵称测试','secret-alias',0),('friend-b','另一个','另一个','',0),
            ('room@chatroom','群聊','群','',0),('gh_example','公众号','公众号','',0),('verified','认证','认证','',8)])
        db.execute('CREATE TABLE MSG(MsgSvrID,IsSender,CreateTime,StrContent,StrTalker,Type)')
        rows=[]
        for i in range(25):
            rows.append((i+1,0,1704067200+i*86400,'讨论Java代码','friend-a',1))
            rows.append((i+100,1,1704067201+i*86400,'我爱篮球游戏','friend-a',1))
        rows.extend([(200,0,1704067200,'诊断病历和身份证1234567890软件项目','friend-a',1),
                     (201,0,1704067200,'转发消息：健身','friend-a',1),
                     (202,0,1704067200,'hello little evidence','friend-b',1),
                     (203,0,1704067200,'Java','room@chatroom',1),
                     (204,0,1704067200,'Java','gh_example',1),
                     (205,0,1704067200,'Java','verified',1)])
        db.executemany('INSERT INTO MSG VALUES(?,?,?,?,?,?)',rows)
    result,identities=summarize(path,'private-owner',b'x'*32,1706745600)
    assert result['summary']['contacts']==2
    profile=result['profiles'][0]
    assert profile['topicSignals'][0]['topic']=='软件与技术'
    assert len(profile['topicSignals'])==1 # 主人的游戏/篮球不能成为对方兴趣。
    assert profile['topicEvidence']['excludedSensitiveQuotedOrLongTexts']==2
    assert result['profiles'][1]['status']=='证据不足'
    output=json.dumps(result,ensure_ascii=False)+render_html(result)
    for private in ('friend-a','private-owner','真实名字测试','昵称测试','secret-alias','讨论Java代码','1234567890'):
        assert private not in output
    assert len(identities)==2
    assert 'connect-src \'none\'' in output


def test_alias_is_stable_per_seed_and_owner_but_cannot_collide_across_owners():
    assert pseudonym(b'a'*32,'owner','contact')==pseudonym(b'a'*32,'owner','contact')
    assert pseudonym(b'a'*32,'owner','contact')!=pseudonym(b'a'*32,'other','contact')
    assert pseudonym(b'a'*32,'owner','contact')!=pseudonym(b'b'*32,'owner','contact')
