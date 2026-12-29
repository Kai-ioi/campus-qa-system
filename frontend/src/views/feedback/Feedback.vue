<script setup lang="ts">
import {ref,onMounted} from 'vue'
import {useRoute} from 'vue-router'
import {api,toast} from '../../api/client'

interface Ticket {
  feedbackId:string;state:string;type:string;createdAt?:string;note?:string;lockRev:number;
  sourceHints?:string[];conclusion?:string;explanation?:string;answerExcerpt?:string;
  evidence?:{documentId:string;versionId:string;title:string}[];revisionVersionId?:string;
}
interface Revision {documentId:string;versionId:string;versionNo:number;state:string}
const revisions=ref<Revision[]>([]),chosen=ref<Record<string,string>>({})
function available(t:Ticket){
  return revisions.value.filter(v=>v.state==='PUBLISHED' && t.evidence?.some(c=>c.documentId===v.documentId && c.versionId!=='v'+v.versionNo))
}
const route=useRoute()
const dispatch=route.path.endsWith('dispatch'), work=route.path.endsWith('work')
const path=dispatch?'/feedback/unassigned':route.path
const tickets=ref<Ticket[]>([]),loading=ref(true)
const dept=ref<Record<string,string>>({}),conclusion=ref<Record<string,string>>({}),detail=ref<Record<string,string>>({})
const stateLabels:Record<string,string>={UNASSIGNED:'待分派',ASSIGNED:'待处理',WORKING:'处理中',RESOLVED:'已处理'}
const typeLabels:Record<string,string>={INACCURATE:'答案不准确',BROKEN_LINK:'原文打不开',UNRESOLVED:'没解决问题'}
const resultLabels:Record<string,string>={FIXED:'已修正',APPLICABLE:'原答复适用',UNVERIFIED:'暂无法核实'}

async function load(){
  try{
    tickets.value=await api<Ticket[]>(path)
    if(work && tickets.value.some(t=>t.state==='WORKING' && t.evidence?.length)) revisions.value=await api<Revision[]>('/documents')
    for(const t of tickets.value){dept.value[t.feedbackId]='1';conclusion.value[t.feedbackId]='FIXED';chosen.value[t.feedbackId]=''}
  }finally{loading.value=false}
}
onMounted(load)
async function assign(t:Ticket){
  await api('/feedback/'+t.feedbackId+'/assign',{departmentId:dept.value[t.feedbackId],lockRev:t.lockRev})
  await load();toast('已分派')
}
async function start(t:Ticket){
  await api('/feedback/'+t.feedbackId+'/start',{lockRev:t.lockRev})
  await load();toast('已开始处理')
}
async function resolve(t:Ticket){
  const result=conclusion.value[t.feedbackId]
  await api('/feedback/'+t.feedbackId+'/resolve',{lockRev:t.lockRev,conclusion:result,explanation:detail.value[t.feedbackId],
    revisionVersionId:result==='FIXED' ? chosen.value[t.feedbackId]||undefined : undefined})
  await load();toast('已提交结论')
}
</script>
<template>
<div class="row between"><h1>{{route.name}}</h1><button @click="load">刷新</button></div>
<p>{{dispatch?'无引用或归属不明的反馈在此待分派。':work?'仅展示分派至本部门的反馈。':'查看本人提交的反馈与处理进度。'}}</p>
<section v-if="loading">加载中…</section><section v-else-if="!tickets.length">暂无记录</section>
<section v-for="t in tickets" :key="t.feedbackId">
  <div class="row between"><h2>{{typeLabels[t.type]}}</h2><span class="status">{{stateLabels[t.state]}}</span></div>
  <p v-if="dispatch" class="muted">{{(t.sourceHints||[]).join(' · ')}}</p>
  <p v-else-if="t.answerExcerpt" class="muted">答复片段：{{t.answerExcerpt}}</p>
  <p v-if="work && t.note">反馈说明：{{t.note}}</p>
  <p v-for="c in t.evidence" :key="c.documentId+c.versionId">原引用 · {{c.title}}（{{c.documentId}} {{c.versionId}}）</p>
  <div v-if="dispatch" class="row">
    <select v-model="dept[t.feedbackId]" aria-label="处理部门"><option value="1">教务处</option><option value="2">图书馆</option></select>
    <button class="primary" @click="assign(t)">分派</button>
  </div>
  <button v-if="work&&t.state==='ASSIGNED'" class="primary" @click="start(t)">开始处理</button>
  <form v-if="work&&t.state==='WORKING'" @submit.prevent="resolve(t)">
    <select v-model="conclusion[t.feedbackId]" aria-label="处理结论"><option value="FIXED">已修正</option><option value="APPLICABLE">原答复适用</option><option value="UNVERIFIED">暂无法核实</option></select>
    <label>处理说明<input v-model="detail[t.feedbackId]" required maxlength="200"></label>
    <label v-if="conclusion[t.feedbackId]==='FIXED' && available(t).length">关联修订版本<select v-model="chosen[t.feedbackId]"><option value="">不关联</option><option v-for="v in available(t)" :key="v.versionId" :value="v.versionId">{{v.documentId}} · v{{v.versionNo}}</option></select></label>
    <button class="primary">提交结论</button>
  </form>
  <div v-if="t.conclusion" class="cite">{{resultLabels[t.conclusion]}}<template v-if="t.explanation"> · {{t.explanation}}</template></div>
  <small v-if="t.revisionVersionId">关联修订记录编号 {{t.revisionVersionId}}</small>
</section></template>
