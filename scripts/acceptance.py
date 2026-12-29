"""Recheck the course fixtures on the isolated, packaged application used by smoke.py."""
import csv
from pathlib import Path
from time import perf_counter


def check_questions(api, student, check):
    with (Path(__file__).resolve().parents[1]/'docs/design/测试问法.csv').open(encoding='utf-8-sig', newline='') as f:
        questions = {row['编号']: row['测试输入或上下文'] for row in csv.DictReader(f)}

    def ask(number, **kwargs):
        return api('questions', student, {'text': questions[f'Q{number:02}'], **kwargs})

    def matches(answer, code, *keywords):
        refs = answer['citations']
        return (answer['kind'] == 'ANSWER' and len(refs) == 1 and refs[0]['documentId'] == code
                and all(refs[0].get(k) for k in ('title', 'versionId', 'scope', 'publisher', 'url', 'locator'))
                and all(word in answer['message'] for word in keywords))

    # Q12 checks the office-directory entry. No phone number is stored in this fixture.
    expected = [
        ('DOC-13', '2027 年 1 月 18 日', '2 月 19 日'), ('DOC-13', '2027 年 1 月 18 日'),
        ('DOC-13', '2 月 19 日'), ('DOC-13', '第二学期', '2027 年 2 月 22 日'),
        ('DOC-13', '老生', '2026 年 9 月 7 日'), ('DOC-13', '本科新生', '2026 年 8 月 28 日'),
        ('DOC-12', '南侧', '宁波大学南大门'), ('DOC-12', '图下方', '南大门'),
        ('DOC-02', '第二学期', '本科', '11 月 3 日 10:00'), ('DOC-10', '第一学期', '在学硕士'),
        ('DOC-03', '图书馆介绍'), ('DOC-07', '办公电话'),
        ('DOC-06', '人文与传媒学院', '2025—2026', '本科'), ('DOC-08', '2026 年', '硕士生'),
    ]
    for number, keywords in enumerate(expected, 1):
        check(matches(ask(number), *keywords), f'Q{number:02} fact and source {keywords[0]}')

    for number, field, text, code, word in [(15, 'academicYear', '2026—2027 学年', 'DOC-13', '1 月 18 日'),
                                           (17, 'zone', '北区', 'AC04-NORTH', '北区')]:
        first = ask(number)
        check(first['kind'] == 'CLARIFY' and first['requiredConditions'] == [field], f'Q{number} clarification')
        answer = api('questions/'+first['questionId']+'/supplements', student, {'text': text})
        check(answer['sessionId'] == first['sessionId'] and matches(answer, code, word), f'Q{number+1} continuation')
    award = ask(19)
    check(award['kind'] == 'CLARIFY' and set(award['requiredConditions']) == {'level','assessmentYear'}, 'Q19 award conditions')
    check(matches(ask(20), 'DOC-08', '硕士生'), 'Q20 explicit target audience')
    shift = api('questions', student, {'text': '硕士奖学金怎么申请', 'sessionId': answer['sessionId']})
    check(shift['kind'] == 'CLARIFY' and shift['requiredConditions'] == ['assessmentYear'], 'Q21 topic switch')
    for number in range(22, 30):
        reply = ask(number)
        expected_text = ('资料不足' if number < 24 else '暂不能确认' if number < 26 else
                         '未接入实时' if number < 29 else '超出主校区')
        codes = [c['documentId'] for c in reply['citations']]
        check(reply['kind'] == 'GUIDE' and expected_text in reply['message'] and
              codes == (['DOC-05'] if number in (24,25) else []), f'Q{number} guidance and boundaries')

    # A loopback HTTP baseline only. Page rendering and live model latency are separate measurements.
    durations = []
    for _ in range(30):
        start = perf_counter()
        result = ask(1)
        durations.append((perf_counter() - start) * 1000)
        if not matches(result, *expected[0]):
            raise RuntimeError('AC-18 sample failed')
    print(f'HTTP Q01 n=30 concurrency=1 model=off failures=0 p95_ms={sorted(durations)[28]:.1f}', flush=True)


def check_versions(api, student, academic, library, check):
    def winter():
        return api('questions', student, {'text': '2026—2027 学年寒假哪天开始？'})

    def action(v, name, status=200, **args):
        return api('versions/'+v['versionId']+'/'+name, academic, {'lockRev':v['lockRev'], **args}, status)

    original = winter()
    v1 = next(v for v in api('documents', academic) if v['documentId']=='DOC-13')
    other = api('documents', academic, {
        'title':'课程演示冲突校历', 'publisher':'课程组', 'demo':True, 'categoryId':'1', 'departmentId':'1',
        'sourceUrl':'https://www.nbu.edu.cn/xl.htm', 'scopes':[{}],
        'facts':[{'topic':'winter', 'locator':'模拟条目', 'text':'模拟寒假从 1 月 20 日开始。',
                  'conditions':{'academicYear':'2026-2027'}}]})
    conflict = action(other, 'publish', verified=True, replacements=[])
    result = winter()
    check(result['kind']=='CONFLICT' and len(result['citations'])==2 and
          all(s in result['message'] for s in ('1 月 18 日','1 月 20 日')), 'Q30 conflict with both sources')
    action(conflict, 'disable', reason='结束冲突测试')

    ticket = api('feedback', student, {'answerId':original['answerId'],'type':'BROKEN_LINK'})
    ref = 'feedback/'+ticket['feedbackId']
    work = api(ref+'/start', academic, {'lockRev':0})
    draft = action(v1, 'revise')
    doc = draft['document']
    next(f for f in doc['facts'] if f['topic']=='winter')['text'] = '课程演示修订，寒假从 1 月 20 日开始。'
    saved = api('versions/'+draft['versionId'], academic, {'lockRev':draft['lockRev'],'draft':doc}, method='PUT')
    replacements = [{'oldScopeId':v1['document']['scopes'][0]['scopeId'],
                     'newScopeId':saved['document']['scopes'][0]['scopeId']}]
    action(saved, 'publish', 400, verified=False, replacements=replacements)
    before = winter()
    check(before['citations'][0]['versionId']=='v1' and '1 月 18 日' in before['message'], 'Q31 v1 after failed publication')
    v2 = action(saved, 'publish', verified=True, replacements=replacements)
    resolution = {'lockRev':work['lockRev'], 'conclusion':'FIXED', 'explanation':'课程修订测试'}
    unrelated = api('documents', library)[0]['versionId']
    api(ref+'/resolve', academic, {**resolution,'revisionVersionId':unrelated}, 400)
    api(ref+'/resolve', academic, {**resolution,'revisionVersionId':v2['versionId']})
    after = winter()
    history = api('sessions/'+original['sessionId'], student)['turns'][0]['answers'][0]
    check(work['evidence'][0]['versionId']=='v1' and history['citations']==original['citations'] and
          api('feedback/mine', student)[0]['revisionVersionId']==v2['versionId'] and
          after['citations'][0]['versionId']=='v2' and '1 月 20 日' in after['message'],
          'AC-28 original citation and authorized published revision')
    action(v2, 'disable', reason='测试停用')
    check(winter()['kind']=='UNKNOWN', 'Q32 disabled v2 does not restore v1')
    api('sessions/'+original['sessionId'], student, status=204, method='DELETE')
    check(not api('feedback/mine', student) and not api('feedback/work', academic) and
          any(row['action']=='REVISE' for row in api('documents/DOC-13/logs', academic)),
          'AC-32 deletion retains independent revision log')

    # Two scopes on v1, only the first scope superseded on v2. Conditions come from the form.
    notice = api('documents', academic, {
        'title':'课程演示学院通知','publisher':'课程组','demo':True,'categoryId':'1','departmentId':'1',
        'sourceUrl':'https://www.nbu.edu.cn/', 'scopes':[{'college':'甲学院'}, {'college':'乙学院'}],
        'facts':[{'topic':'deadline','locator':'演示条目','text':text,'scopeIndex':i}
                 for i,text in enumerate(('模拟甲学院截止 3 月 1 日','模拟乙学院截止 3 月 15 日'))]})
    old = action(notice, 'publish', verified=True, replacements=[])
    previous = api('questions',student,{'text':'甲学院截止日期？'})
    draft = action(old, 'revise')
    doc = draft['document']
    doc['scopes'] = doc['scopes'][:1]
    doc['facts'] = doc['facts'][:1]
    doc['facts'][0]['text'] = '模拟甲学院截止 3 月 5 日'
    revised = api('versions/'+draft['versionId'],academic,{'lockRev':draft['lockRev'],'draft':doc},method='PUT')
    action(revised, 'publish', verified=True, replacements=[{
        'oldScopeId':old['document']['scopes'][0]['scopeId'], 'newScopeId':revised['document']['scopes'][0]['scopeId']}])
    for college, day, version in [('甲学院','3 月 5 日','v2'), ('乙学院','3 月 15 日','v1')]:
        reply = api('questions',student,{'text':college+'截止日期？'})
        check(reply['kind']=='ANSWER' and day in reply['message'] and reply['citations'][0]['versionId']==version
              and reply['citations'][0]['scope']==college, 'Q33/Q34 scoped deadline '+version)
    saved = api('sessions/'+previous['sessionId'],student)['turns'][0]['answers'][0]
    check(saved['citations'][0]['versionId']=='v1' and '3 月 1 日' in saved['message'], 'AC-26 preserved earlier scope')
