<script setup lang="ts">
import {ref,onMounted} from 'vue'
import {useRoute} from 'vue-router'
import {api,toast} from '../../api/client'
interface Ticket {id:string;status:string;source:string;type:string;result?:string}
const route=useRoute(),dispatch=route.path.endsWith('dispatch'),work=route.path.endsWith('work')
const path=dispatch?'/feedback/unassigned':route.path
const tickets=ref<Ticket[]>([]),loading=ref(true),choice=ref<Record<string,string>>({}),detail=ref<Record<string,string>>({})
async function load(){
 try{tickets.value=await api<Ticket[]>(path)
 for(const t of tickets.value)choice.value[t.id]=dispatch?'1':'暂无法核实'
 }finally{loading.value=false}
}
onMounted(load)
async function action(t:Ticket,op:string){
 const value=op==='resolve'?choice.value[t.id]+' · '+detail.value[t.id]:choice.value[t.id]
 await api('/feedback/'+t.id+'/'+op,{value});await load();toast('已更新反馈状态')
}
</script>
<template>
<div class="row between"><h1>{{route.name}}</h1><button @click="load">刷新</button></div>
<p>{{dispatch?'请按资料归属选择处理部门。':work?'仅展示分派至本部门的反馈。':'查看本人提交的反馈与答复处理进度。'}}</p>
<section v-if="loading">加载中…</section><section v-else-if="!tickets.length">暂无记录</section>
<section v-for="t in tickets" :key="t.id"><div class="row between"><h2>{{t.type}}</h2><span class="status">{{t.status}}</span></div><p>{{t.source}}</p>
<div v-if="dispatch" class="row"><select v-model="choice[t.id]" aria-label="处理部门"><option value="1">教务处</option><option value="2">图书馆</option></select><button class="primary" @click="action(t,'assign')">分派</button></div>
<button v-if="work&&t.status==='待处理'" class="primary" @click="action(t,'start')">开始处理</button>
<form v-if="work&&t.status==='处理中'" @submit.prevent="action(t,'resolve')"><select v-model="choice[t.id]" aria-label="处理结论"><option>暂无法核实</option><option>已修正</option><option>原答复适用</option></select>
<label>处理说明<input v-model="detail[t.id]" required maxlength="200"></label><button class="primary">提交结论</button></form>
<div v-if="t.result" class="cite">{{t.result}}</div></section></template>
