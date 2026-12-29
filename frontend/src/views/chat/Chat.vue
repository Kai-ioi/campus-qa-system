<script setup lang="ts">
import {computed,ref,onMounted,nextTick} from 'vue'
import {useRoute,useRouter} from 'vue-router'
import {Calendar,Location,Reading,Notebook,Promotion,Plus} from '@element-plus/icons-vue'
import {api,toast} from '../../api/client'
import Evidence from '../../components/Evidence.vue'
import Campus from '../../components/Campus.vue'

interface Citation {documentId:string;title:string;versionId:string;scope:string;publisher:string;locator:string;url:string;demo:boolean}
interface Answer {sessionId:string;questionId:string;answerId:string;kind:string;message:string;citations:Citation[];requiredConditions:string[];officialUrl?:string;retryable:boolean}
interface Message {text:string;answer:Answer}
interface Session {sessionId:string;createdAt:string;expiresAt:string;title:string}
interface Suggestion {recommendationId:string;question:string}
interface Prompt {tag:string;icon:any;q:string;rid:string}

const route=useRoute(),router=useRouter()
const messages=ref<Message[]>([])
const sessions=ref<Session[]>([])
const prompts=ref<Prompt[]>([])
const sid=ref(''),text=ref(''),busy=ref(false),loading=ref(true)
const selected=ref<Answer>(),dialog=ref<HTMLDialogElement>(),reason=ref('BROKEN_LINK')
const note=ref(''),submitting=ref(false)
const labels:Record<string,string>={ANSWER:'有据答复',GUIDE:'查询指引',UNKNOWN:'无法确认',CLARIFY:'需要补充',FAILED:'服务异常',CONFLICT:'资料冲突',ENDED:'追问已结束'}
const last=computed(()=>messages.value.at(-1)?.answer)

onMounted(async()=>{
  try{
    if(route.path==='/history'){
      sessions.value=await api<Session[]>('/sessions')
    }else{
      const tags=['校历安排','校园位置','图书馆服务','教务指引'],icons=[Calendar,Location,Reading,Notebook]
      const recs=await api<Suggestion[]>('/recommendations').catch(()=>[])
      prompts.value=recs.map((r,i)=>({tag:tags[i%tags.length],icon:icons[i%icons.length],q:r.question,rid:r.recommendationId}))
      if(route.query.session){
        sid.value=String(route.query.session)
        const history=await api<{turns:{text:string;answers:Answer[];supplements:string[]}[]}>('/sessions/'+sid.value)
        for(const t of history.turns){
          messages.value.push({text:t.text,answer:t.answers[0]})
          for(let i=1;i<t.answers.length;i++)messages.value.push({text:t.supplements[i-1]||'',answer:t.answers[i]})
        }
      }
    }
  }finally{loading.value=false}
})

async function ask(q:string,rid?:string){
  if(!q.trim()||busy.value)return
  busy.value=true
  try{
    const a=await api<Answer>('/questions',{text:q,sessionId:sid.value||undefined,recommendationId:rid})
    sid.value=a.sessionId
    messages.value.push({text:q,answer:a});text.value=''
    await nextTick();window.scrollTo({top:document.body.scrollHeight,behavior:'smooth'})
  }finally{busy.value=false}
}

async function supplement(qid:string,q:string){
  if(busy.value)return
  busy.value=true
  try{
    const a=await api<Answer>('/questions/'+qid+'/supplements',{text:q})
    sid.value=a.sessionId
    messages.value.push({text:q,answer:a});text.value=''
    await nextTick();window.scrollTo({top:document.body.scrollHeight,behavior:'smooth'})
  }finally{busy.value=false}
}

function send(){
  const q=text.value
  if(!q.trim()||busy.value)return
  const lastAnswer=last.value
  if(lastAnswer && lastAnswer.kind==='CLARIFY')supplement(lastAnswer.questionId,q)
  else ask(q)
}

async function change(a:Answer,action:'cancel'|'retry'){
  if(busy.value)return
  busy.value=true
  try{
    const r=await api<Answer>('/questions/'+a.questionId+'/'+action,{},'POST')
    messages.value.push({text:action==='cancel'?'结束追问':'重新尝试',answer:r})
  }finally{busy.value=false}
}

function newSession(){sid.value='';messages.value=[];text.value=''}
function report(a:Answer){selected.value=a;note.value='';reason.value='BROKEN_LINK';dialog.value?.showModal()}
async function submit(){
  if(submitting.value)return
  submitting.value=true
  try {
    await api('/feedback',{answerId:selected.value!.answerId,type:reason.value,note:note.value.trim()||undefined})
    dialog.value?.close();toast('已提交，可在“我的反馈”查看')
  }finally{submitting.value=false}
}
async function remove(id:string){
  if(!confirm('删除后将无法访问这条会话及其关联反馈，继续吗？'))return
  await api('/sessions/'+id,undefined,'DELETE')
  sessions.value=sessions.value.filter(s=>s.sessionId!==id);toast('会话已删除')
}
</script>
<template>
<p v-if="loading">正在加载会话…</p>
<template v-else-if="route.path==='/history'">
<div class="row between"><h1>历史会话</h1><button class="primary" @click="router.push('/chat')"><Plus/>新会话</button></div>
<p>仅显示本人会话，自创建起保存 30 天。</p>
<section v-for="s in sessions" :key="s.sessionId" class="row between"><b>{{s.title}}</b><div class="row"><button @click="router.push({path:'/chat',query:{session:s.sessionId}})">继续咨询</button><button class="red" @click="remove(s.sessionId)">删除</button></div></section>
<section v-if="!sessions.length">暂无记录，去校园问答发起一次咨询吧。</section>
</template>
<template v-else>
<template v-if="!messages.length">
<div class="hero"><Campus/><div><span class="eyebrow">宁波大学 · 主校区</span><h1>今天想了解什么？</h1><p>查校历，找楼宇，核对办事依据。</p></div></div>
<div class="row between sub"><h2>常见问题</h2><small>点击发起咨询</small></div>
<div class="grid"><button class="prompt" v-for="p in prompts" :key="p.rid" @click="ask(p.q,p.rid)"><span class="row"><component :is="p.icon"/>{{p.tag}}</span>{{p.q}} <i>↗</i></button></div>
</template>
<template v-else>
<div class="row between"><h2>本次咨询</h2><button @click="newSession"><Plus/>新会话</button></div>
<div v-for="m in messages" :key="m.answer.answerId">
<div class="bubble">{{m.text}}</div>
<section><span class="status">{{labels[m.answer.kind]}}</span><div class="answer">{{m.answer.message}}</div>
<div v-for="c in m.answer.citations" :key="c.documentId+c.versionId" class="cite">
<b>{{c.title}} · {{c.versionId}}</b><br>
<small>{{c.demo?'课程样例 · ':''}}{{c.publisher}} · {{c.locator}} · {{c.scope}}</small><br>
<Evidence v-if="c.url.startsWith('/api/v1/evidence/')" :code="c.documentId"/>
<a v-else-if="c.url.startsWith('https://')" :href="c.url" target="_blank" rel="noopener noreferrer">{{c.documentId.startsWith('AC04-')?'查看测试场景':'查看外部原文'}} ↗</a>
</div>
<div v-if="m.answer.kind==='CLARIFY' && last?.answerId===m.answer.answerId" class="row">
<button v-if="m.answer.requiredConditions.includes('academicYear')" @click="supplement(m.answer.questionId,'2026—2027 学年')">2026—2027 学年</button>
<button class="plain" @click="change(m.answer,'cancel')">结束本次追问</button></div>
<button v-else-if="m.answer.kind==='FAILED' && last?.answerId===m.answer.answerId" @click="change(m.answer,'retry')">重新尝试</button>
<button v-else-if="!['CLARIFY','ENDED'].includes(m.answer.kind)" class="plain" @click="report(m.answer)">反馈此答复</button></section></div>
</template>
<form class="composer" @submit.prevent="send()"><input aria-label="问题" maxlength="400" v-model="text" placeholder="输入你想了解的校园事务…" required><button class="primary" :disabled="busy"><Promotion/>{{busy?'发送中':'发送'}}</button></form>
<small>课程资料仅供演示，实际安排请核对原文。请勿输入密码、证件等个人信息。</small>
<dialog ref="dialog"><form @submit.prevent="submit"><h2>反馈此答复</h2><p>{{selected?.message}}</p>
<label>反馈原因<select v-model="reason"><option value="BROKEN_LINK">原文打不开</option><option value="INACCURATE">答案不准确</option><option value="UNRESOLVED">没解决问题</option></select></label>
<label>补充说明（选填）<textarea v-model="note" maxlength="500" placeholder="请勿填写个人信息。同一答复的同类反馈仅保留首次提交。"></textarea></label>
<div class="row"><button class="primary" :disabled="submitting">提交反馈</button><button type="button" @click="dialog?.close()">取消</button></div></form></dialog>
</template></template>
