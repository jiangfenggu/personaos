"""Exercise actual MinIO/S3 storage in an isolated container, with upload, publish, denial and restore checks."""
from __future__ import annotations
import hashlib
import io
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import time
import uuid
import urllib.request

ROOT=Path(__file__).resolve().parents[1]
sys.path.insert(0,str(ROOT/'services/media'))
from storage import AssetStorage
from renderer import generate_video,publish_content,ffmpeg_binary

def main():
    output=ROOT/'target/storage';output.mkdir(parents=True,exist_ok=True)
    # A failed rerun must not leave an earlier success report looking current.
    (output/'result.json').unlink(missing_ok=True)
    image=os.getenv('PERSONAOS_MINIO_TEST_IMAGE','personaos-minio:2025-10-15')
    name='personaos-s3-test-'+uuid.uuid4().hex[:10]
    access='test-'+uuid.uuid4().hex[:12];secret=uuid.uuid4().hex+uuid.uuid4().hex
    import boto3
    from botocore.exceptions import ClientError
    try:
        subprocess.run(['docker','run','-d','--name',name,'-e','MINIO_ROOT_USER='+access,'-e','MINIO_ROOT_PASSWORD='+secret,'-p','127.0.0.1::9000',image,'server','/data'],check=True,stdout=subprocess.DEVNULL)
        port=subprocess.check_output(['docker','port',name,'9000'],text=True).strip().rsplit(':',1)[1]
        endpoint='http://127.0.0.1:'+port
        for _ in range(100):
            try:
                with urllib.request.urlopen(endpoint+'/minio/health/ready',timeout=2) as response:
                    if response.status==200:break
            except Exception:time.sleep(.2)
        else:raise RuntimeError('MinIO did not become ready')
        os.environ.update({'PERSONAOS_STORAGE_MODE':'s3','PERSONAOS_S3_ENDPOINT':endpoint,'PERSONAOS_S3_BUCKET':'personaos-test','PERSONAOS_S3_ACCESS_KEY':access,'PERSONAOS_S3_SECRET_KEY':secret,'AWS_EC2_METADATA_DISABLED':'true'})
        with tempfile.TemporaryDirectory(prefix='personaos-assets-') as directory:
            storage=AssetStorage(directory);storage.s3.create_bucket(Bucket=storage.bucket)
            uri=generate_video(27,'S3真实存储验收','任务完成后保存真实文件，下载时核对摘要。',storage)
            asset=uri.removeprefix('asset://');manifest=storage.manifest(asset)
            with storage.s3.get_object(Bucket=storage.bucket,Key=asset+'.mp4')['Body'] as body:data=body.read()
            assert hashlib.sha256(data).hexdigest()==manifest['sha256']
            assert generate_video(27,'S3真实存储验收','任务完成后保存真实文件，下载时核对摘要。',storage)==uri
            assert publish_content(27,'local-library',uri,storage)=='library://'+asset
            storage.s3.head_object(Bucket=storage.bucket,Key=asset+'.published.json')
            unauthenticated=boto3.client('s3',endpoint_url=endpoint,aws_access_key_id='wrong',aws_secret_access_key='wrong',region_name='us-east-1')
            try:unauthenticated.get_object(Bucket=storage.bucket,Key=asset+'.mp4')
            except ClientError as denied:assert denied.response['ResponseMetadata']['HTTPStatusCode'] in {400,403}
            else:raise AssertionError('Incorrect S3 credential read private asset')
            # Restore the complete asset (video, manifest and publication marker) into
            # a distinct bucket. A playable video alone does not restore the library.
            storage.s3.create_bucket(Bucket='personaos-restored')
            for extension in ('mp4','json','published.json'):
                key=asset+'.'+extension
                source=storage.s3.get_object(Bucket=storage.bucket,Key=key)
                with source['Body'] as body:payload=body.read()
                storage.s3.put_object(Bucket='personaos-restored',Key=key,Body=payload,ContentType=source['ContentType'])
            with storage.s3.get_object(Bucket='personaos-restored',Key=asset+'.mp4')['Body'] as body:restored=body.read()
            assert hashlib.sha256(restored).hexdigest()==manifest['sha256']
            with storage.s3.get_object(Bucket='personaos-restored',Key=asset+'.json')['Body'] as body:
                assert json.loads(body.read())==manifest
            with storage.s3.get_object(Bucket='personaos-restored',Key=asset+'.published.json')['Body'] as body:
                assert json.loads(body.read())=={'assetId':asset,'contentPieceId':27,'target':'local-library'}
            (output/'result.json').write_text(json.dumps({'passed':True,'backend':'real MinIO S3','image':image,'checks':['render/upload','manifest readable','idempotent asset','publish object','wrong credential denied','download checksum','complete asset restored into another bucket'],'bytes':len(data)},indent=2),encoding='utf8')
            print('PASS: real S3 upload, publish, authorization, checksum and isolated restore')
    finally:
        subprocess.run(['docker','rm','-f',name],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)

if __name__=='__main__':main()
