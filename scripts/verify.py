"""Clean package build. Run with Python 3.10+ from any directory."""
from pathlib import Path
import json,os,sys,subprocess,shutil,hashlib,datetime,uuid,zipfile
from xml.etree import ElementTree as ET

root=Path(__file__).resolve().parents[1]
# Tests use local fixtures and a loopback stub, even on a developer machine configured for a live model.
for key in list(os.environ):
    if key.upper().startswith('MODEL_'):
        del os.environ[key]
job=root/'.work'/('verify-'+uuid.uuid4().hex[:7])
src=job/'project'
src.mkdir(parents=True)
print(job,flush=True)
for name in ['backend/src','frontend/src','scripts','附件']:
    shutil.copytree(root/name,src/name,ignore=shutil.ignore_patterns('__pycache__','*.log','*.pyc','.env'))
for name in ['frontend/index.html','frontend/package.json','frontend/package-lock.json','frontend/tsconfig.json',
             'frontend/vite.config.ts','backend/pom.xml']:
    shutil.copy2(root/name,src/name)
(src/'docs/design').mkdir(parents=True)
shutil.copy2(root/'docs/design/测试问法.csv',src/'docs/design')

def run(args,wd,log):
    print('Running '+log,flush=True)
    with (job/log).open('wb') as output:
        subprocess.run(args,cwd=wd,stdout=output,stderr=subprocess.STDOUT,check=True,timeout=480)

npm=shutil.which('npm')
mvn=shutil.which('mvn')
offline='--offline' in sys.argv
if offline:
    os.environ['npm_config_cache']=str(root/'.work/npm')
    os.environ['npm_config_offline']='true'
    os.environ['npm_config_update_notifier']='false'
run([npm,'ci','--no-audit','--no-fund']+(['--offline','--cache',str(root/'.work/npm')] if offline else []),src/'frontend','install.log')
run([npm,'run','build'],src/'frontend','frontend.log')
run([mvn,'-B','-ntp']+(['-o','-Dmaven.repo.local='+str(root/'.work/m2')] if offline else [])+['package'],src/'backend','backend.log')
target=src/'backend/target'
totals={k:sum(int(ET.parse(p).getroot().get(k,'0')) for p in (target/'surefire-reports').glob('TEST-*.xml'))
        for k in ('tests','errors','failures','skipped')}
if totals['tests']<4 or any(totals[k] for k in ['errors','failures','skipped']):raise RuntimeError(totals)
print('Backend:', totals, flush=True)
jar=target/'campus-qa-0.1.0.jar'
with zipfile.ZipFile(jar) as z:
    if z.testzip() or 'BOOT-INF/classes/static/index.html' not in z.namelist():raise RuntimeError('JAR verification failed')
run([sys.executable,str(src/'scripts/smoke.py'),str(jar)],job,'smoke.log')
report={'version':'0.1.0','time':datetime.datetime.now().astimezone().isoformat(),
        'tests':totals,'sha256':hashlib.sha256(jar.read_bytes()).hexdigest(),
        'smoke':(job/'smoke.log').read_text().splitlines()}
(job/'verification.json').write_text(json.dumps(report,indent=2),'utf8')
print(*report['smoke'],sep='\n',flush=True)
print('PASS',job,flush=True)
