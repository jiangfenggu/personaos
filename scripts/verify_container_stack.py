"""Start built application/frontend/media images with isolated PostgreSQL and verify their real contracts.

All names/credentials are generated for this run. Existing Docker services are not
changed. The message gateway and model are labelled local fixtures; no real message
is sent. Services communicate through a private Docker network and shared asset volume.
"""
from __future__ import annotations
import json
import hashlib
import os
from pathlib import Path
import subprocess
import threading
import time
import uuid
import http.server
import urllib.request
import urllib.error
import argparse
import verify_local_stack as lab

ROOT=Path(__file__).resolve().parents[1]

def docker(*args,output=False):
    return subprocess.check_output(['docker',*args],text=True).strip() if output else subprocess.run(['docker',*args],check=True,stdout=subprocess.DEVNULL)

def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--storage',choices=['filesystem','s3'],default='filesystem');options=parser.parse_args()
    prefix='personaos-container-'+uuid.uuid4().hex[:8];network=prefix+'-net';volume=prefix+'-assets';containers=[]
    out=ROOT/('target/container-stack-s3' if options.storage=='s3' else 'target/container-stack');out.mkdir(parents=True,exist_ok=True)
    (out/'result.json').unlink(missing_ok=True)
    fixture=http.server.ThreadingHTTPServer(('0.0.0.0',0),lab.Fixture);fixture.daemon_threads=True
    threading.Thread(target=fixture.serve_forever,daemon=True).start()
    fixture_url=f'http://host.docker.internal:{fixture.server_port}'
    def start(suffix,image,arguments,env=None,alias=None):
        name=prefix+'-'+suffix;cmd=['run','-d','--name',name,'--network',network]
        if alias:cmd+=['--network-alias',alias]
        for key,value in (env or {}).items():cmd+=['-e',f'{key}={value}']
        cmd+=arguments+[image]
        docker(*cmd);containers.append(name);return name
    try:
        docker('network','create',network);docker('volume','create',volume)
        database=start('db','postgres:16-alpine',[],{'POSTGRES_PASSWORD':'isolated-test','POSTGRES_DB':'persona_os'},'postgres')
        lab.wait_for(lambda:subprocess.run(['docker','exec',database,'pg_isready','-U','postgres'],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL).returncode==0,'container database')
        storage_env={}
        if options.storage=='s3':
            import boto3
            access='test-'+uuid.uuid4().hex[:12];secret=uuid.uuid4().hex+uuid.uuid4().hex
            store=start('minio','personaos-minio:2025-10-15',['-p','127.0.0.1::9000'],{'MINIO_ROOT_USER':access,'MINIO_ROOT_PASSWORD':secret},'minio')
            storage_port=docker('port',store,'9000',output=True).rsplit(':',1)[1]
            endpoint='http://127.0.0.1:'+storage_port
            def storage_ready():
                with urllib.request.urlopen(endpoint+'/minio/health/ready',timeout=2) as response:
                    return response.status==200
            lab.wait_for(storage_ready,'S3 readiness')
            client=boto3.client('s3',endpoint_url=endpoint,aws_access_key_id=access,aws_secret_access_key=secret,region_name='us-east-1')
            client.create_bucket(Bucket='personaos-assets')
            storage_env={'PERSONAOS_STORAGE_MODE':'s3','PERSONAOS_ASSETS_MODE':'s3','PERSONAOS_S3_ENDPOINT':'http://minio:9000','PERSONAOS_S3_BUCKET':'personaos-assets','PERSONAOS_S3_ACCESS_KEY':access,'PERSONAOS_S3_SECRET_KEY':secret}
        media=start('media','personaos-media:verification',['-v',volume+':/data/assets','--read-only','--tmpfs','/tmp:size=64m,mode=1777','--cap-drop','ALL','--security-opt','no-new-privileges:true','--memory','768m','--cpus','2','--pids-limit','80'],{'PERSONAOS_MEDIA_TOKEN':lab.MEDIA,**storage_env},'media')
        env={'TZ':'Asia/Shanghai','SPRING_PROFILES_ACTIVE':'prod','PERSONAOS_SERVER_ADDRESS':'0.0.0.0','SPRING_DATASOURCE_URL':'jdbc:postgresql://postgres:5432/persona_os',
             'SPRING_DATASOURCE_USERNAME':'postgres','SPRING_DATASOURCE_PASSWORD':'isolated-test','SPRING_DATA_REDIS_HOST':'127.0.0.1','SPRING_DATA_REDIS_PORT':'6390','SPRING_DATA_REDIS_TIMEOUT':'100ms',
             'PERSONAOS_ADMIN_TOKEN':lab.ADMIN,'PERSONAOS_MCP_APPROVAL_TOKEN':lab.APPROVAL,'PERSONAOS_WECHAT_INBOUND_TOKEN':lab.INGRESS,'PERSONAOS_OWNER_WECHAT_ID':'fixture-owner',
             'PERSONAOS_AI_ACTIVE':'openai','PERSONAOS_AI_OPENAI_BASE_URL':fixture_url+'/v1','PERSONAOS_AI_OPENAI_API_KEY':'fixture-only','PERSONAOS_AI_GATEWAY_POOL_ENABLED':'false',
             'PERSONAOS_WECHAT_GATEWAY_URL':fixture_url,'PERSONAOS_NEWS_RSS_URL':fixture_url+'/news','PERSONAOS_RUNTIME_WORKER_ENABLED':'false','PERSONAOS_RUNTIME_DISPATCHER_SCAN_INTERVAL_MS':'500',
             'PERSONAOS_MCP_ENABLED':'true','PERSONAOS_MCP_PRIMARY_ENABLED':'true','PERSONAOS_MCP_PRIMARY_BASE_URL':'http://media:7830/mcp',
             'PERSONAOS_MCP_PRIMARY_TRANSPORT':'streamable-http','PERSONAOS_MCP_PRIMARY_AUTHORIZATION':'Bearer '+lab.MEDIA,'PERSONAOS_ASSETS_ROOT':'/app/data/assets'}
        env.update(storage_env)
        backend=start('backend','personaos-backend:verification',['-p','127.0.0.1::7824','-v',volume+':/app/data/assets','--add-host','host.docker.internal:host-gateway'],env,'backend')
        port=docker('port',backend,'7824',output=True).rsplit(':',1)[1];base='http://127.0.0.1:'+port
        lab.Fixture.backend=base;lab.wait_for(lambda:lab.request(base,'/api/health/readiness'),'container backend',150)
        frontend=start('frontend','personaos-frontend:verification',['-p','127.0.0.1::8080'])
        frontend_port=docker('port',frontend,'8080',output=True).rsplit(':',1)[1]
        proxy='http://127.0.0.1:'+frontend_port
        lab.wait_for(lambda:lab.request(proxy,'/api/health/readiness'),'frontend reverse proxy')
        with urllib.request.urlopen(proxy+'/',timeout=10) as response:assert b'<html' in response.read()
        research=lab.request(proxy,'/api/research/pipeline',{}, {'Idempotency-Key':'container-research'})
        lab.wait_for(lambda:lab.request(proxy,f"/api/tasks/{research['taskId']}")['status']=='DONE','container research')
        content=lab.request(proxy,'/api/content/produce',{'topic':'容器媒体验收'},{'Idempotency-Key':'container-content'})
        for tool in ['content_generate_video','content_publish']:
            pending=lab.wait_for(lambda:next((p for p in lab.request(proxy,'/api/mcp/pending',headers={'X-PersonaOS-Approval-Token':lab.APPROVAL}) if p['taskId']==content['taskId'] and p['toolName']==tool),None),'container '+tool)
            result=lab.request(proxy,'/api/mcp/approve',{'id':pending['id']},{'X-PersonaOS-Approval-Token':lab.APPROVAL});assert result['success'],result
        lab.wait_for(lambda:lab.request(proxy,f"/api/tasks/{content['taskId']}")['status']=='DONE','container content')
        lab.request(proxy,'/api/assets/synchronize',{});asset=lab.request(proxy,'/api/assets')[0]
        video=lab.request(proxy,f"/api/assets/{asset['id']}/content");assert len(video)==asset['size_bytes']
        assert hashlib.sha256(video).hexdigest()==asset['sha256']
        # The browser download route must stay protected even behind Nginx.
        try:
            with urllib.request.urlopen(proxy+f"/api/assets/{asset['id']}/content",timeout=10):
                raise AssertionError('Unauthenticated asset download was allowed')
        except urllib.error.HTTPError as denied:
            assert denied.code in {401,403},denied.code
        security=json.loads(docker('inspect',media,output=True))[0];assert security['HostConfig']['ReadonlyRootfs'] and security['Config']['User']=='10001:10001'
        result={'passed':True,'checks':['frontend reverse proxy','backend Flyway/health','research through fixture model','separate media approvals','real container MP4','asset ownership','download checksum','unauthenticated download denied','nonroot read-only media'],'storage':options.storage,'model':'fixture','messageGateway':'fixture'}
        (out/'result.json').write_text(json.dumps(result,indent=2),encoding='utf8');print('PASS: built container stack, real media and frontend proxy')
    finally:
        for name in reversed(containers):
            with (out/(name+'.log')).open('wb') as log:subprocess.run(['docker','logs',name],stdout=log,stderr=subprocess.STDOUT)
            subprocess.run(['docker','rm','-f',name],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
        subprocess.run(['docker','volume','rm',volume],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
        subprocess.run(['docker','network','rm',network],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
        fixture.shutdown();fixture.server_close()

if __name__=='__main__':main()
