"""Loopback acceptance check for the packaged demo. Uses an isolated H2 database."""
from pathlib import Path
import json, os, re, socket, subprocess, sys, time, uuid, tempfile, urllib.request, urllib.error
from contextlib import contextmanager
from acceptance import check_questions, check_versions

http = urllib.request.build_opener(urllib.request.ProxyHandler({}))

def check(ok, label):
    if not ok:
        raise RuntimeError(label)
    print('PASS',label,flush=True)

@contextmanager
def serve(jar, cwd, log):
    with socket.socket() as s:
        s.bind(('127.0.0.1',0))
        port=s.getsockname()[1]
    base='http://127.0.0.1:'+str(port)
    env={k:v for k,v in os.environ.items() if not k.upper().startswith(('SPRING_','DB_','JWT_','DEMO_','SERVER_','MODEL_'))}
    env['PORT']=str(port)
    with open(log,'wb') as out:
        proc=subprocess.Popen(['java','-jar',str(jar.resolve()),'--server.address=127.0.0.1'],
            cwd=cwd,env=env,stdout=out,stderr=subprocess.STDOUT)
        try:
            for _ in range(140):
                if proc.poll() is not None: raise RuntimeError('Startup failed: '+str(log))
                try:
                    with http.open(base+'/api/v1/health',timeout=2) as resp:
                        if json.load(resp)['status']=='UP':break
                except OSError:pass
                time.sleep(.5)
            else:raise RuntimeError('Timeout: '+str(log))
            yield base
        finally:
            if proc.poll() is None:
                proc.terminate()
                try:proc.wait(12)
                except subprocess.TimeoutExpired:
                    proc.kill()
                    proc.wait()

def verify(base,restart):
    def api(path,token='',data=None,status=200,method=None,raw=False):
        headers={'Content-Type':'application/json','X-Request-Id':uuid.uuid4().hex}
        if token:headers['Authorization']='Bearer '+token
        q=urllib.request.Request(base+('/api/v1/'+path if not path.startswith('/') else path),
            data=None if data is None else json.dumps(data).encode(),headers=headers,method=method)
        try:res=http.open(q,timeout=10)
        except urllib.error.HTTPError as e:res=e
        with res:
            body=res.read()
            if status!=res.status:raise RuntimeError(f'{path}: expected {status}, got {res.status}')
        if raw:return body
        if body and status<400:return json.loads(body)
    def login(n):return api('auth/login',data={'username':n,'password':'CampusDemo26!'})['accessToken']
    if restart:
        info=api('system/status',login('admin01'))
        check(info['users']==7 and info['events']>7 and info['grants']==6,'H2 restart, accounts and audit')
        check(len(api('sessions',login('student01')))==1,'session persistence across restart')
        return
    index=api('/',raw=True).decode()
    assets=re.findall(r'["\'](/assets/[^"\']+)["\']',index)
    check(any(x.endswith('.js') for x in assets) and any(x.endswith('.css') for x in assets) and
          all(api(a,raw=True) for a in assets),'static JS and CSS')
    api('auth/me',status=401)
    api('auth/login',data={'username':'student01','password':'wrong'},status=401)
    names=['student01','student02','student03','academic01','library01','coordinator01','admin01']
    tokens=list(map(login,names))
    check([api('auth/me',t)['username'] for t in tokens]==names,'credentials and all seven identities')
    a,b,_,dep,lib,coord,admin=tokens
    api('documents',a,status=403)
    api('documents',admin,status=403)
    api('feedback/work',coord,status=403)
    dep_docs=[d['documentId'] for d in api('documents',dep)]
    lib_docs=[d['documentId'] for d in api('documents',lib)]
    check('DOC-13' in dep_docs and 'DOC-03' not in dep_docs and lib_docs==['DOC-03'],'role and department boundaries')
    q=api('questions',a,{'text':'什么时候放寒假？'})
    follow={'text':'2026—2027 学年'}
    api('questions/'+q['questionId']+'/supplements',b,follow,404)
    ans=api('questions/'+q['questionId']+'/supplements',a,follow)
    check(q['kind']=='CLARIFY' and ans['citations'][0]['documentId']=='DOC-13' and '1 月 18 日' in ans['message']
          and ans['sessionId']==q['sessionId'],'calendar clarification and owner isolation')
    check(all(api('evidence/'+code,a,raw=True).startswith(b'\xff\xd8') for code in ['DOC-12','DOC-13']),'two JPEG attachments')
    check(api('questions',b,{'text':'主校区南门在哪里'})['citations'][0]['documentId']=='DOC-12','campus map citation')
    draft={'title':'失物招领服务指引','categoryId':'1','departmentId':'1','publisher':'教务处',
           'sourceUrl':'https://www.nbu.edu.cn/test.htm','demo':True,
           'facts':[{'topic':'lostFound','locator':'首行','scope':'课程演示','text':'捡到物品可到后勤服务大厅登记。'}],
           'scopes':[{'campus':'','college':'','studentType':'','grade':'','term':''}]}
    api('documents',lib,draft,403)
    created=api('documents',dep,draft)
    vid=created['versionId']
    lost={'text':'捡到物品去哪登记？'}
    check(api('questions',b,lost)['kind']=='UNKNOWN','unpublished draft excluded from answers')
    api('versions/'+vid+'/publish',dep,{'lockRev':0,'replacements':[],'verified':False},400)
    check(api('questions',b,lost)['kind']=='UNKNOWN','failed publication excluded from answers')
    api('versions/'+vid+'/publish',dep,{'lockRev':0,'replacements':[],'verified':True})
    check(api('versions/'+vid,dep)['state']=='PUBLISHED','create, verify and publish draft')
    found=api('questions',b,lost)
    check(found['kind']=='ANSWER' and '后勤服务大厅' in found['message'] and
          found['citations'][0]['documentId']==created['documentId'] and found['citations'][0]['demo'] and
          api('questions',b,{'text':'教务处办公电话在哪查？'})['citations'][0]['documentId']=='DOC-07',
          'published lost-and-found fact and independent phone citation')
    def submit(t):return api('feedback',a,{'answerId':t['answerId'],'type':'UNRESOLVED'})
    ft=submit(ans)
    check(ft['state']=='ASSIGNED' and api('feedback/work',dep)[0]['feedbackId']==ft['feedbackId'] and
          not api('feedback/work',lib),'automatic assignment')
    ft2=submit(api('questions',a,{'text':'借阅期限'}))
    check(ft2['state']=='UNASSIGNED' and api('feedback/unassigned',coord)[0]['feedbackId']==ft2['feedbackId'],'assignment queue')
    ref='feedback/'+ft2['feedbackId']
    api(ref+'/assign',coord,{'departmentId':'2','lockRev':0})
    api(ref+'/start',dep,{'lockRev':1},403)
    api(ref+'/start',lib,{'lockRev':1})
    api(ref+'/resolve',lib,{'lockRev':2,'conclusion':'UNVERIFIED','explanation':'暂无法核实'})
    api(ref+'/resolve',lib,{'lockRev':3,'conclusion':'UNVERIFIED','explanation':'重复处理'},409)
    check(api('feedback/mine',a)[0]['state']=='RESOLVED' and not api('feedback/mine',b),'manual assignment, resolution and replay protection')
    uri='sessions/'+q['sessionId']
    api(uri,b,status=404,method='DELETE')
    api(uri,a,status=204,method='DELETE')
    check(not api('feedback/work',dep) and len(api('feedback/mine',a))==1 and
          api('versions/'+vid,dep)['state']=='PUBLISHED',
          'deletion hides linked feedback, independent revision retained')
    check_questions(api, b, check)
    check_versions(api, b, dep, lib, check)

if __name__=='__main__':
    jar=Path(sys.argv[1]).resolve()
    with tempfile.TemporaryDirectory(prefix='smoke-',dir=Path.cwd()) as folder:
        for i in range(2):
            with serve(jar,folder,Path.cwd()/f'start-{i+1}.log') as url:
                verify(url,i==1)
