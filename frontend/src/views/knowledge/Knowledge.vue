<script setup lang="ts">
import {ref,onMounted,computed} from 'vue'
import {useRoute} from 'vue-router'
import {api,toast} from '../../api/client'
import Evidence from '../../components/Evidence.vue'
interface Doc {code:string;title:string;version:number;scope_label:string;draft:string;active:boolean;logs:string[]}
const route=useRoute(),list=ref<Doc[]>([]),filter=ref(''),loading=ref(true),modal=ref<HTMLDialogElement>(),selected=ref<Doc>(),note=ref(''),mode=ref('')
const versions=computed(()=>route.path==='/versions')
const shown=computed(()=>list.value.filter(d=>d.title.includes(filter.value.trim())))
onMounted(async()=>{try{list.value=await api<Doc[]>('/documents')}finally{loading.value=false}})
function edit(d:Doc,m:string){selected.value=d;mode.value=m;note.value=m==='draft'?d.draft:'';modal.value?.showModal()}
async function save(d:Doc,action:string){
 if(action==='publish'&&!confirm('确认已核对来源、内容及范围，并在演示系统内发布？'))return
 try{
 list.value=await api<Doc[]>('/documents/'+d.code+'/demo',{action,note:note.value,version:d.version})
 modal.value?.close();toast('演示状态已更新')
 }catch(e){if(action==='fail')toast('模拟发布失败，当前版本与草稿保持原状');else throw e}
}
</script>
<template>
<div class="row between"><h1>{{versions?'版本与日志':'资料管理'}}</h1><button v-if="!versions" @click="edit({} as Doc,'new')">＋ 新增资料</button></div>
<p>仅展示已授权的课程演示资料。版本变动仅在本次服务运行期间有效。</p>
<input class="search" placeholder="按资料标题筛选" aria-label="筛选资料" v-model="filter">
<section v-if="loading">加载中…</section><section v-else-if="!shown.length">暂无匹配的授权资料。</section>
<section v-for="d in shown" :key="d.code">
<div class="row between"><h2>{{d.title}} · v{{d.version}}</h2><span class="status">{{d.active?'已发布':'已停用'}}</span></div>
<p>{{d.code}}　·　{{d.scope_label}}</p>
<template v-if="versions"><p v-for="(l,i) in d.logs" :key="i">{{l}}</p><small>初始版本 v1 · 演示种子</small></template>
<template v-else>
<div class="row"><Evidence v-if="d.code==='DOC-13'" :code="d.code"/><button @click="edit(d,'draft')">{{d.draft?'编辑草稿':'新建修订草稿'}}</button><button v-if="d.active" @click="edit(d,'disable')" class="red">停用</button></div>
<div class="cite" v-if="d.draft"><b>草稿 v{{d.version+1}}</b><p>{{d.draft}}</p><div class="row"><button class="primary" @click="save(d,'publish')">核对并发布</button><button @click="save(d,'fail')">模拟发布失败</button></div></div>
</template></section>
<dialog ref="modal"><form v-if="selected" @submit.prevent="save(selected,mode)">
<h2>{{mode==='new'?'新增资料 · 表单预览':selected.title}}</h2>
<template v-if="mode==='new'"><p>框架预览，正式资料录入在业务开发阶段实现。</p><label v-for="field in ['标题','原发布部门','原文链接','适用范围','关键条目']" :key="field">{{field}}<input disabled placeholder="待接入"></label></template>
<template v-else><label>{{mode==='draft'?'修订说明（仅演示版本切换）':'停用原因'}}<textarea maxlength="180" required v-model="note"></textarea></label>
<button class="primary">{{mode==='draft'?'保存草稿':'确认停用'}}</button></template>
<button type="button" @click="modal?.close()">关闭</button></form></dialog>
</template>
