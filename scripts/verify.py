#!/usr/bin/env python3
"""Compile and verify against disposable data only. Never runs legacy integration.py."""
import datetime
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import time

ROOT=Path(__file__).resolve().parent.parent
TESTS=['FeaturesTest','FeatureApiTest','OperationsTest','PlanningTest','ReliabilityTest','MeetingUnitTest','UnitSearchTest','EnrollmentPinTest','ExcelClockTest','AutoPdfTest','PresenceTest','InviteCodeTest','HostingTest','HostingHttpTest']
results=[]
def run(name,command,env):
    start=time.monotonic()
    try:
        result=subprocess.run(command,cwd=ROOT,env=env,capture_output=True,text=True,timeout=120)
        detail=(result.stdout+result.stderr).strip()
    except (OSError,subprocess.TimeoutExpired) as error:
        result=subprocess.CompletedProcess(command,1)
        detail=str(error)
    results.append({'name':name,'passed':result.returncode==0,'seconds':round(time.monotonic()-start,3),'detail':detail})
    print(('PASS' if result.returncode==0 else 'FAIL')+' '+name,flush=True)
    if result.returncode: print(detail,file=sys.stderr)
    return result.returncode==0

def main():
    env=os.environ.copy()
    for key in ['RENDER_EXTERNAL_URL','CALENDAR_PUBLIC_ORIGIN','CALENDAR_BOOTSTRAP_NAME','CALENDAR_BOOTSTRAP_PASSWORD']:
        env.pop(key,None)
    env['CALENDAR_ENV']='local'
    (ROOT/'tmp/pdfs').mkdir(parents=True,exist_ok=True)
    (ROOT/'tmp/excel-report').mkdir(parents=True,exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='yunseul-verify-') as temp:
        build=Path(temp)/'classes';build.mkdir()
        sources=sorted((ROOT/'src').glob('*.java'))+sorted((ROOT/'tests').glob('*.java'))
        compiled=run('Java 21 compilation',['javac','--release','21','-encoding','UTF-8','-d',str(build),*map(str,sources)],env)
        for name in TESTS if compiled else []:
            data=Path(temp)/name;data.mkdir();test_env={**env,'CALENDAR_DATA':str(data)}
            if name=='HostingHttpTest':test_env.update(CALENDAR_ENV='production',CALENDAR_PUBLIC_ORIGIN='https://fixture.invalid')
            run(name,['java','-cp',str(build),name],test_env)
        for name in ['drafts.test.cjs','client-reliability.test.cjs','language.test.cjs']:
            run(name,['node',str(ROOT/'tests'/name)],env)
        for source in sorted((ROOT/'public').glob('*.js')):
            run('syntax '+source.name,['node','--check',str(source)],env)
    output=ROOT/'outputs/verification';output.mkdir(parents=True,exist_ok=True)
    report={'at':datetime.datetime.now(datetime.timezone(datetime.timedelta(hours=9))).isoformat(),'scope':'in-memory HTTP clients, disposable filesystem and mocked frontend; no real-device or load-test claim','localOnly':True,'checks':results}
    (output/'latest.json').write_text(json.dumps(report,ensure_ascii=False,indent=2))
    passed=sum(item['passed'] for item in results)
    print(f'{passed}/{len(results)} checks passed. Report: {output / "latest.json"}',flush=True)
    return 0 if passed==len(results) else 1

if __name__=='__main__':sys.exit(main())
