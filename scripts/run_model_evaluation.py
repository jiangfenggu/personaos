"""Run fixed model cases through the actual Java router; credentials only come from the environment."""
from pathlib import Path
import argparse
import os
import shutil
import subprocess
import sys

ROOT=Path(__file__).resolve().parents[1]

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--dataset',default='evaluations/agent-cases.json')
    parser.add_argument('--output',default='target/evaluation/deepseek.json')
    args=parser.parse_args()
    if not os.getenv('PERSONAOS_AI_DEEPSEEK_API_KEY'):
        raise SystemExit('Set PERSONAOS_AI_DEEPSEEK_API_KEY in this process; no key is read from source files.')
    maven=shutil.which('mvn.cmd') or shutil.which('mvn')
    classpath=ROOT/'target/evaluation-classpath.txt'
    subprocess.run([maven,'-q','test-compile','dependency:build-classpath','-DincludeScope=test',f'-Dmdep.outputFile={classpath}'],cwd=ROOT,check=True)
    java=shutil.which('java')
    cp=os.pathsep.join([str(ROOT/'target/test-classes'),str(ROOT/'target/classes'),classpath.read_text().strip()])
    result=subprocess.run([java,'-cp',cp,'com.personaos.evaluation.LiveModelEvaluation',args.dataset,args.output],cwd=ROOT)
    raise SystemExit(result.returncode)

if __name__=='__main__':main()
