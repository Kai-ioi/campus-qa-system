<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import { useRoute } from 'vue-router'
import { api, toast } from '../../api/client'
import Evidence from '../../components/Evidence.vue'

interface FactEntry { factId?: string; topic: string; scope?: string; locator?: string; text: string; conditions?: Record<string,string>; scopeIndex?: number; scopeId?: string }
interface ScopeView { scopeId?: string; campus?: string; college?: string; studentType?: string; grade?: string; term?: string; validFrom?: string; validUntil?: string; supersededByScopeIds?: string[] }
interface Draft { title: string; categoryId: string; departmentId: string; publisher: string; summary?: string; sourceUrl?: string; attachmentKey?: string; officialDate?: string; checkedAt?: string; facts: FactEntry[]; scopes: ScopeView[]; demo: boolean }
interface Version { documentId: string; versionId: string; versionNo: number; state: string; document: Draft; lockRev: number; publishedAt?: string; collectedAt?: string }
interface LogEntry { actor: string; action: string; timestamp: string; note: string }

const stateLabel: Record<string,string> = { DRAFT:'草稿', PENDING:'待核实', PUBLISHED:'已发布', DISABLED:'已停用' }
const deptName: Record<string,string> = { '1':'教务处', '2':'图书馆' }
const catName: Record<string,string> = { '1':'教务资料', '2':'图书馆服务' }
const topicOptions = [
  { value:'winter', label:'寒假安排' }, { value:'summer', label:'暑期安排' },
  { value:'calendar', label:'校历' }, { value:'arrival', label:'报到安排' },
  { value:'classes', label:'课程安排' }, { value:'gate', label:'南门位置' },
  { value:'building', label:'教学楼位置' }, { value:'location', label:'位置查询' },
  { value:'library', label:'图书馆介绍' }, { value:'phone', label:'办公电话' },
  { value:'lostFound', label:'失物招领' },
  { value:'deadline', label:'学院办理截止日期' },
  { value:'award', label:'奖助学金' }, { value:'plan', label:'开课计划' },
  { value:'registration', label:'注册安排' }, { value:'card', label:'学生证补办' }
]
function topicName(topic: string): string {
  return topicOptions.find(t => t.value === topic)?.label ?? topic
}
const campusOptions = ['主校区']
const gradeOptions = ['2021级','2022级','2023级','2024级','2025级','2026级']
const termOptions = [
  '2021—2022学年第一学期','2021—2022学年第二学期',
  '2022—2023学年第一学期','2022—2023学年第二学期',
  '2023—2024学年第一学期','2023—2024学年第二学期',
  '2024—2025学年第一学期','2024—2025学年第二学期',
  '2025—2026学年第一学期','2025—2026学年第二学期',
  '2026—2027学年第一学期','2026—2027学年第二学期'
]
function scopeOptions(base: string[], value?: string): string[] {
  const v = (value || '').trim()
  return v && !base.includes(v) ? [...base, v] : base
}

const route = useRoute()
const list = ref<Version[]>([])
const loading = ref(true)
const filter = ref('')
const historyMode = computed(() => route.path === '/versions')

const detail = ref<Version>()
const versions = ref<Version[]>([])
const logs = ref<LogEntry[]>([])
const detailLoading = ref(false)

const form = ref<Draft>(emptyDraft())
const formMode = ref<'create'|'edit'>('create')
const editingVersionId = ref('')
const editingLockRev = ref(0)
const formError = ref('')
const fieldErrors = ref<Record<string,string>>({})
const formDialog = ref<HTMLDialogElement>()

const publishDialog = ref<HTMLDialogElement>()
const publishTarget = ref<Version>()
const publishVerified = ref(true)
const publishReplaceAll = ref(true)

const checkDialog = ref<HTMLDialogElement>()
const checkTarget = ref<Version>()
const checkMode = ref<'disable'|'pending'>('disable')
const checkReason = ref('')

function emptyDraft(): Draft {
  return { title:'', categoryId:'1', departmentId:'1', publisher:'', sourceUrl:'', summary:'',
    facts:[], scopes:[{ campus:'', college:'', studentType:'', grade:'', term:'' }], demo:true }
}

onMounted(load)

async function load() {
  loading.value = true
  try { list.value = await api<Version[]>('/documents') } finally { loading.value = false }
}
const shown = computed(() => list.value.filter(v => (v.document.title||'').includes(filter.value.trim()) || v.documentId.includes(filter.value.trim())))

async function openDetail(v: Version) {
  detailLoading.value = true
  try {
    detail.value = v
    versions.value = await api<Version[]>(`/documents/${v.documentId}/versions`)
    logs.value = await api<LogEntry[]>(`/documents/${v.documentId}/logs`)
  } finally { detailLoading.value = false }
}
function back() { detail.value = undefined }

function openCreate() { form.value = emptyDraft(); formMode.value = 'create'; editingVersionId.value = ''; editingLockRev.value = 0; formError.value = ''; fieldErrors.value = {}; formDialog.value?.showModal() }
function openEdit(v: Version) {
  form.value = { title:v.document.title, categoryId:v.document.categoryId, departmentId:v.document.departmentId,
    publisher:v.document.publisher, summary:v.document.summary||'', sourceUrl:v.document.sourceUrl||'',
    attachmentKey:v.document.attachmentKey||'', officialDate:v.document.officialDate||'', checkedAt:v.document.checkedAt||'',
    facts:(v.document.facts||[]).map(f => ({ ...f, scopeIndex:Math.max(0, v.document.scopes.findIndex(s => s.scopeId===f.scopeId)) })),
    scopes:(v.document.scopes||[]).map(s => ({ ...s })),
    demo:v.document.demo }
  formMode.value = 'edit'; editingVersionId.value = v.versionId; editingLockRev.value = v.lockRev; formError.value = ''; fieldErrors.value = {}; formDialog.value?.showModal()
}
function addFact() { form.value.facts.push({ topic:'', text:'', scopeIndex:0 }) }
function removeFact(i: number) { form.value.facts.splice(i, 1) }
function addScope() { form.value.scopes.push({ campus:'', college:'', studentType:'', grade:'', term:'' }) }
function removeScope(i: number) {
  if (form.value.facts.some(f => f.scopeIndex===i)) { toast('请先移走或删除该范围的条目'); return }
  form.value.scopes.splice(i, 1)
  for(const f of form.value.facts) if(f.scopeIndex!=null && f.scopeIndex>i) f.scopeIndex--
}

function validateForm(): boolean {
  fieldErrors.value = {}
  const f = form.value
  if (!f.title.trim()) fieldErrors.value['field-title'] = '请填写资料标题'
  if (!f.publisher.trim()) fieldErrors.value['field-publisher'] = '请填写原发布部门'
  const url = (f.sourceUrl || '').trim()
  const attachment = formMode.value==='edit' && /^DOC-1[23]$/.test(f.attachmentKey||'') && url==='/api/v1/evidence/'+f.attachmentKey
  if (url && !attachment && !/^https?:\/\/[^\s]+$/.test(url)) fieldErrors.value['field-sourceUrl'] = '原文链接格式不正确，请填写以 http:// 或 https:// 开头的完整地址'
  for (let i = 0; i < f.facts.length; i++) {
    const fact = f.facts[i]
    if (!fact.topic.trim()) fieldErrors.value[`fact-${i}-topic`] = `关键条目 ${i + 1} 缺少主题`
    if (!fact.text.trim()) fieldErrors.value[`fact-${i}-text`] = `关键条目 ${i + 1} 缺少条目文本`
  }
  return Object.keys(fieldErrors.value).length === 0
}
function focusFirstError() {
  const id = Object.keys(fieldErrors.value)[0]
  if (!id) return
  const el = document.getElementById(id)
  if (el) { el.scrollIntoView({ behavior: 'smooth', block: 'center' }); (el as HTMLElement).focus() }
}

async function submitForm() {
  formError.value = ''
  if (!validateForm()) { focusFirstError(); return }
  try {
    let saved: Version
    if (formMode.value === 'create') {
      saved = await api<Version>('/documents', form.value)
    } else {
      saved = await api<Version>(`/versions/${editingVersionId.value}`, { lockRev: editingLockRev.value, draft: form.value }, 'PUT')
    }
    formDialog.value?.close()
    await load()
    if (detail.value) await openDetail(saved)
    toast(formMode.value === 'create' ? '已创建草稿' : '草稿已保存')
  } catch (e) {
    formError.value = (e as Error).message || '保存失败，请重试'
  }
}

async function openPublish(v: Version) {
  if (v.versionNo > 1) versions.value = await api<Version[]>('/documents/'+v.documentId+'/versions')
  publishTarget.value = v
  publishVerified.value = false
  publishReplaceAll.value = v.versionNo > 1
  publishDialog.value?.showModal()
}
async function submitPublish() {
  const t = publishTarget.value!
  try {
    const published = await api<Version>(`/versions/${t.versionId}/publish`,
      { lockRev: t.lockRev, replacements: buildReplacements(t), verified: publishVerified.value })
    toast('已发布'); publishDialog.value?.close(); await load()
    if (detail.value) await openDetail(published)
  } catch (e) {
    toast((e as Error).message || '发布失败，请重试')
  }
}
function buildReplacements(target: Version): { oldScopeId: string; newScopeId: string }[] {
  if (!publishReplaceAll.value) return []
  const prev = versions.value.find(v => v.documentId === target.documentId && v.versionNo < target.versionNo && v.state!=='DRAFT')
  if (!prev) throw Error('未找到可替代的旧版本，请刷新或取消替代')
  const old = prev.document.scopes || [], neu = target.document.scopes || []
  const out: { oldScopeId: string; newScopeId: string }[] = []
  const key = (s:ScopeView) => JSON.stringify([s.campus,s.college,s.studentType,s.grade,s.term].map(v => v?.trim()||''))
  for (const s of old) {
    const next = neu.find(n => key(n)===key(s))
    if (s.scopeId && next?.scopeId) out.push({ oldScopeId:s.scopeId, newScopeId:next.scopeId })
  }
  if (!out.length) throw Error('未匹配到相同范围，请核对范围或取消替代')
  return out
}

async function revise(v: Version) {
  if (!confirm('依据当前版本另建一个修订草稿？')) return
  try {
    const created = await api<Version>(`/versions/${v.versionId}/revise`, { lockRev: v.lockRev })
    toast('已另建修订草稿'); await load()
    await openDetail(created)
  } catch (e) {
    toast((e as Error).message || '另建修订草稿失败，请重试')
  }
}
function openCheck(v: Version, mode: 'disable'|'pending') { checkTarget.value = v; checkMode.value = mode; checkReason.value = ''; checkDialog.value?.showModal() }
async function submitCheck() {
  const t = checkTarget.value!
  if (!checkReason.value.trim()) { toast('请填写原因'); return }
  try {
    const updated = await api<Version>(`/versions/${t.versionId}/${checkMode.value}`, { lockRev: t.lockRev, reason: checkReason.value })
    toast(checkMode.value === 'disable' ? '已停用' : '已标记待核实'); checkDialog.value?.close(); await load()
    if (detail.value) await openDetail(updated)
  } catch (e) {
    toast((e as Error).message || '操作失败，请重试')
  }
}

function fmt(ts?: string) { return ts ? new Date(ts).toLocaleString('zh-CN', { hour12: false }) : '—' }
</script>

<template>
<div class="row between"><h1>{{ historyMode ? '版本与日志' : '资料管理' }}</h1>
<button v-if="!historyMode" class="primary" @click="openCreate">＋ 新增资料</button></div>
<p v-if="!historyMode">仅展示授权范围内的资料。草稿与待核实版本不会用于答复，发布后学生可检索到。</p>

<!-- 资料详情 -->
<template v-if="detail">
<div class="row between"><button class="plain" @click="back">← 返回列表</button><span class="status">{{ stateLabel[detail.state] }}</span></div>
<section>
  <div class="row between"><h2>{{ detail.document.title }} · v{{ detail.versionNo }}</h2>
    <span v-if="detail.document.demo" class="badge">课程演示</span></div>
  <p>{{ detail.documentId }}　·　{{ deptName[detail.document.departmentId] }} / {{ catName[detail.document.categoryId] }}　·　{{ detail.document.publisher }}</p>
  <p v-if="detail.document.summary">{{ detail.document.summary }}</p>
  <div class="row">
    <a v-if="detail.document.sourceUrl?.startsWith('https://')" :href="detail.document.sourceUrl" target="_blank" rel="noopener noreferrer">原文链接 ↗</a>
    <Evidence v-if="detail.document.sourceUrl?.startsWith('/api/v1/evidence/')" :code="detail.documentId"/>
  </div>
</section>

<h3>关键条目</h3>
<section v-if="!detail.document.facts?.length">暂无条目</section>
<section v-for="(f,i) in detail.document.facts" :key="i" class="cite">
  <b>{{ topicName(f.topic) }}</b> <small v-if="f.locator">· {{ f.locator }}</small><p>{{ f.text }}</p>
</section>

<h3>适用范围</h3>
<section v-if="!detail.document.scopes?.length">未设置范围</section>
<section v-for="(s,i) in detail.document.scopes" :key="i">
  <p>校区 {{ s.campus||'不限' }} · 学院 {{ s.college||'不限' }} · 对象 {{ s.studentType||'不限' }} · 年级 {{ s.grade||'不限' }} · 学期 {{ s.term||'不限' }}</p>
</section>

<div class="row">
  <button v-if="detail.state==='DRAFT'" @click="openEdit(detail)">编辑草稿</button>
  <button v-if="detail.state==='DRAFT'||detail.state==='PENDING'" class="primary" @click="openPublish(detail)">核对并发布</button>
  <button v-if="detail.state==='PUBLISHED'||detail.state==='DISABLED'" @click="revise(detail)">另建修订草稿</button>
  <button v-if="detail.state==='PUBLISHED'" @click="openCheck(detail,'pending')">登记待核实</button>
  <button v-if="detail.state==='PUBLISHED'" class="red" @click="openCheck(detail,'disable')">停用</button>
</div>

<h3>历史版本</h3>
<section v-if="detailLoading">加载中…</section>
<section v-else-if="!versions.length">暂无记录</section>
<section v-for="v in versions" :key="v.versionId" class="row between">
  <b>v{{ v.versionNo }} · {{ stateLabel[v.state] }}</b>
  <small>{{ v.publishedAt ? '发布于 ' + fmt(v.publishedAt) : '收录于 ' + fmt(v.collectedAt) }}</small>
</section>

<h3>维护日志</h3>
<section v-if="detailLoading">加载中…</section>
<section v-else-if="!logs.length">暂无记录</section>
<section v-for="(l,i) in logs" :key="i" class="cite"><b>{{ l.actor||'系统' }}</b> · {{ l.action }} · <small>{{ fmt(l.timestamp) }}</small><p v-if="l.note">{{ l.note }}</p></section>
</template>

<!-- 资料列表 -->
<template v-else>
<input class="search" placeholder="按标题或编号筛选" aria-label="筛选资料" v-model="filter">
<section v-if="loading">加载中…</section>
<section v-else-if="!shown.length">暂无匹配的授权资料。</section>
<div v-for="v in shown" :key="v.versionId" class="doc">
  <div class="row between"><h2>{{ v.document.title }} · v{{ v.versionNo }}</h2><span class="status">{{ stateLabel[v.state] }}</span></div>
  <p>{{ v.documentId }}　·　{{ deptName[v.document.departmentId] }} / {{ catName[v.document.categoryId] }}　·　{{ v.document.publisher }}</p>
  <div class="row">
    <button class="plain" @click="openDetail(v)">版本与日志</button>
    <template v-if="!historyMode">
      <button v-if="v.state==='DRAFT'" @click="openEdit(v)">编辑草稿</button>
      <button v-if="v.state==='DRAFT'||v.state==='PENDING'" class="primary" @click="openPublish(v)">核对并发布</button>
      <button v-if="v.state==='PUBLISHED'||v.state==='DISABLED'" @click="revise(v)">另建修订草稿</button>
      <button v-if="v.state==='PUBLISHED'" @click="openCheck(v,'pending')">登记待核实</button>
      <button v-if="v.state==='PUBLISHED'" class="red" @click="openCheck(v,'disable')">停用</button>
    </template>
  </div>
</div>
</template>

<dialog ref="formDialog"><form v-if="form" @submit.prevent="submitForm" novalidate>
<h2>{{ formMode==='create' ? '新增资料' : '编辑草稿' }}</h2>
<p class="form-hint">带 <span class="req">*</span> 的字段为必填项</p>
<p v-if="formError" class="form-error" role="alert">{{ formError }}</p>
<label>标题<span class="req">*</span><input id="field-title" v-model="form.title" required maxlength="200" :aria-invalid="!!fieldErrors['field-title']"></label>
<p v-if="fieldErrors['field-title']" class="form-error">{{ fieldErrors['field-title'] }}</p>
<label>原发布部门<span class="req">*</span><input id="field-publisher" v-model="form.publisher" required maxlength="120" :aria-invalid="!!fieldErrors['field-publisher']"></label>
<p v-if="fieldErrors['field-publisher']" class="form-error">{{ fieldErrors['field-publisher'] }}</p>
<div class="row">
<label>所属部门<span class="req">*</span><select v-model="form.departmentId"><option value="1">教务处</option><option value="2">图书馆</option></select></label>
<label>资料分类<span class="req">*</span><select v-model="form.categoryId"><option value="1">教务资料</option><option value="2">图书馆服务</option></select></label>
</div>
<small>当前版本仅支持教务处与图书馆两个部门及其对应资料分类，跨部门操作将被拒绝。</small>
<label>原文链接<input id="field-sourceUrl" v-model="form.sourceUrl" placeholder="https://…" :aria-invalid="!!fieldErrors['field-sourceUrl']"></label>
<small>问答引用支持宁波大学官网及其子站的 HTTPS 地址，校历和地图可保留原附件路径。</small>
<p v-if="fieldErrors['field-sourceUrl']" class="form-error">{{ fieldErrors['field-sourceUrl'] }}</p>
<label>摘要<textarea v-model="form.summary" maxlength="500"></textarea></label>
<label class="row"><input type="checkbox" v-model="form.demo"> 课程演示资料（学生端显示演示标识）</label>

<h3>关键条目</h3>
<div v-for="(f,i) in form.facts" :key="i" class="cite">
  <div class="row"><label>主题<span class="req">*</span><select :id="`fact-${i}-topic`" v-model="f.topic"><option value="" disabled>请选择主题</option><option v-for="t in topicOptions" :key="t.value" :value="t.value">{{ t.label }}</option></select></label><button type="button" class="red" @click="removeFact(i)">删除</button></div>
  <p v-if="fieldErrors[`fact-${i}-topic`]" class="form-error">{{ fieldErrors[`fact-${i}-topic`] }}</p>
  <label>条目文本<span class="req">*</span><textarea :id="`fact-${i}-text`" v-model="f.text" required></textarea></label>
  <p v-if="fieldErrors[`fact-${i}-text`]" class="form-error">{{ fieldErrors[`fact-${i}-text`] }}</p>
  <label>原文位置<input v-model="f.locator" placeholder="如 校历右下方"></label>
  <label v-if="form.scopes.length>1">适用范围<select v-model="f.scopeIndex"><option v-for="(s,j) in form.scopes" :key="j" :value="j">范围 {{j+1}} {{s.college}} {{s.studentType}} {{s.term}}</option></select></label>
</div>
<button type="button" @click="addFact">＋ 添加入口</button>

<h3>适用范围</h3>
<div v-for="(s,i) in form.scopes" :key="i" class="cite">
  <b>范围 {{i+1}}</b>
  <div class="row"><label>校区<select v-model="s.campus"><option value="">不限</option><option v-for="c in scopeOptions(campusOptions, s.campus)" :key="c" :value="c">{{ c }}</option></select></label><label>学院<input v-model="s.college"></label><button type="button" class="red" @click="removeScope(i)">删除</button></div>
  <div class="row"><label>对象<input v-model="s.studentType"></label><label>年级<select v-model="s.grade"><option value="">不限</option><option v-for="g in scopeOptions(gradeOptions, s.grade)" :key="g" :value="g">{{ g }}</option></select></label><label>学期<select v-model="s.term"><option value="">不限</option><option v-for="t in scopeOptions(termOptions, s.term)" :key="t" :value="t">{{ t }}</option></select></label></div>
</div>
<button type="button" @click="addScope">＋ 添加范围</button>

<div class="row"><button class="primary">保存草稿</button><button type="button" @click="formDialog?.close()">关闭</button></div>
</form></dialog>

<dialog ref="publishDialog"><form v-if="publishTarget" @submit.prevent="submitPublish">
<h2>核对并发布 · v{{ publishTarget.versionNo }}</h2>
<p>发布前请核对来源、条目与适用范围。发布后学生可按适用范围检索到该版本。</p>
<label class="row"><input type="checkbox" v-model="publishVerified"> 我已核对来源与内容</label>
<label v-if="publishTarget.versionNo>1" class="row"><input type="checkbox" v-model="publishReplaceAll"> 替代上一版中相同的适用范围，保留其余范围</label>
<div class="row"><button class="primary" :disabled="!publishVerified">确认发布</button><button type="button" @click="publishDialog?.close()">关闭</button></div>
</form></dialog>

<dialog ref="checkDialog"><form v-if="checkTarget" @submit.prevent="submitCheck">
<h2>{{ checkMode==='disable' ? '停用资料' : '登记待核实' }} · v{{ checkTarget.versionNo }}</h2>
<label>{{ checkMode==='disable' ? '停用原因' : '原因（如来源失效）' }}<textarea v-model="checkReason" required maxlength="200"></textarea></label>
<div class="row"><button class="primary">{{ checkMode==='disable' ? '确认停用' : '确认登记' }}</button><button type="button" @click="checkDialog?.close()">关闭</button></div>
</form></dialog>
</template>

<style scoped>
.req { color: #d9534f; }
.form-hint { color: #666; font-size: 13px; }
.form-error { color: #b3261e; background: #fdecea; padding: 8px 10px; border-radius: 6px; }
</style>
