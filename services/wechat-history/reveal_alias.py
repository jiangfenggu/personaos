"""由主人在自己的终端查看别名映射。禁止通过MCP或云端代理执行此脚本并回传身份。"""
import argparse
import getpass
import json
from pathlib import Path
import sys

from profiles import protected_read

if __name__ == '__main__':
    if not sys.stdin.isatty() or not sys.stdout.isatty():
        raise SystemExit('仅支持主人交互终端；不允许重定向或通过代理回传真实身份。')
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--vault',type=Path,required=True)
    args=parser.parse_args()
    alias=input('输入需要在本机核对的完整别名：').strip()
    entries=json.loads(protected_read(args.vault))
    entry=entries.get(alias)
    if not entry:raise SystemExit('未找到别名')
    print('以下仅显示在你的本机终端，请勿截图公开或粘贴到模型：')
    for label,key in [('备注','remark'),('昵称','nickname'),('账号','contactId')]:
        print(f'{label}：{entry.get(key) or "未设置"}')
