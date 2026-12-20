<script setup lang="ts">
import {computed,ref,onMounted,nextTick} from 'vue'
import {useRoute,useRouter} from 'vue-router'
import {Calendar,Location,Reading,Notebook,Promotion,Plus} from '@element-plus/icons-vue'
import {api,toast} from '../../api/client'
import Evidence from '../../components/Evidence.vue'
import Campus from '../../components/Campus.vue'
interface Turn {id:string;sessionId:string;question:string;message:string;kind:string;code:string;version:number}
const route=useRoute(),router=useRouter()
const history=ref<Turn[]>([]),sid=ref(String(route.query.session||'')),text=ref(''),busy=ref(false),loading=ref(true)
const selected=ref<Turn>(),dialog=ref<HTMLDialogElement>(),reason=ref('原文打不开')
const turns=computed(()=>history.value.filter(t=>t.sessionId===sid.value))
const sessions=computed(()=>history.value.filter(t=>t.sessionId===t.id).reverse())
const last=computed(()=>turns.value.at(-1))
const prompts=[
 {tag:'校历安排',icon:Calendar,q:'什么时候放寒假？'},
 {tag:'校园位置',icon:Location,q:'主校区南门在哪里？'},
 {tag:'图书馆服务',icon:Reading,q:'图书馆的书可以借多久？'},
 {tag:'教务指引',icon:Notebook,q:'我的成绩出来了吗？'}]
const labels:Record<string,string>={ANSWER:'有据答复',GUIDE:'查询指引',UNKNOWN:'无法确认',CLARIFY:'需要补充'}
onMounted(async()=>{try{history.value=await api<Turn[]>('/questions/demo')}finally{loading.value=false}})
async function ask(q:string){
 if(!q.trim()||busy.value)return
 busy.value=true
 try{
  const t=await api<Turn>('/questions/demo',{text:q,sessionId:sid.value||undefined,parentId:last.value?.kind==='CLARIFY'?last.value.id:undefined})
  sid.value=t.sessionId;history.value.push(t);text.value=''
  await nextTick();window.scrollTo({top:document.body.scrollHeight,behavior:'smooth'})
 }finally{busy.value=false}
}
function report(t:Turn){selected.value=t;dialog.value?.showModal()}
async function submit(){
 await api('/feedback',{answerId:selected.value!.id,type:reason.value})
 dialog.value?.close();toast('已提交，可在“我的反馈”查看')
}
async function remove(id:string){
 if(!confirm('删除后将无法访问这条会话及其关联反馈，继续吗？'))return
 await api('/questions/demo/'+id,undefined,'DELETE')
 history.value=history.value.filter(t=>t.sessionId!==id);toast('会话已删除')
}
</script>
<template>
<p v-if="loading">正在加载会话…</p>
<template v-else-if="route.path==='/history'">
<div class="row between"><h1>历史会话</h1><button class="primary" @click="router.push('/chat')"><Plus/>新会话</button></div>
<p>仅显示本人会话。当前为内存演示，重启服务将清空。</p>
<section v-for="s in sessions" :key="s.id" class="row between"><b>{{s.question}}</b><div class="row"><button @click="router.push({path:'/chat',query:{session:s.id}})">继续咨询</button><button class="red" @click="remove(s.id)">删除</button></div></section>
<section v-if="!sessions.length">暂无记录，去校园问答发起一次咨询吧。</section>
</template>
<template v-else>
<template v-if="!turns.length">
<div class="hero"><Campus/><div><span class="eyebrow">宁波大学 · 主校区</span><h1>今天想了解什么？</h1><p>查校历，找楼宇，核对办事依据。</p></div></div>
<div class="row between sub"><h2>常见问题</h2><small>点击发起咨询</small></div>
<div class="grid"><button class="prompt" v-for="p in prompts" :key="p.tag" @click="ask(p.q)"><span class="row"><component :is="p.icon"/>{{p.tag}}</span>{{p.q}} <i>↗</i></button></div>
</template>
<template v-else>
<div class="row between"><h2>本次咨询</h2><button @click="sid='';text=''"><Plus/>新会话</button></div>
<div v-for="t in turns" :key="t.id">
<div class="bubble">{{t.question}}</div>
<section><span class="status">{{labels[t.kind]}}</span><div class="answer">{{t.message}}</div>
<div class="cite" v-if="t.code"><b>{{t.code==='DOC-12'?'主校区校园地图':'2026—2027 学年校历'}} · v{{t.version}}</b><br><small>项目组提供 · {{t.code==='DOC-12'?'地图南侧':'2027 年寒假条目'}}</small><br><Evidence :code="t.code"/></div>
<template v-if="t.kind==='CLARIFY'"><div v-if="last?.id===t.id" class="row"><button @click="ask('2026—2027 学年')">2026—2027 学年</button><button class="plain" @click="sid=''">结束本次咨询</button></div></template>
<button v-else class="plain" @click="report(t)">反馈此答复</button></section></div>
</template>
<form class="composer" @submit.prevent="ask(text)"><input aria-label="问题" maxlength="400" v-model="text" placeholder="输入你想了解的校园事务…" required><button class="primary" :disabled="busy"><Promotion/>{{busy?'发送中':'发送'}}</button></form>
<small>固定问答样例 · 未调用外部模型。请勿输入密码、证件等个人信息。</small>
<dialog ref="dialog"><form @submit.prevent="submit"><h2>反馈此答复</h2><p>{{selected?.message}}</p>
<label>反馈原因<select v-model="reason"><option>原文打不开</option><option>答案不准确</option><option>没解决问题</option></select></label>
<div class="row"><button class="primary">提交反馈</button><button type="button" @click="dialog?.close()">取消</button></div></form></dialog>
</template></template>
