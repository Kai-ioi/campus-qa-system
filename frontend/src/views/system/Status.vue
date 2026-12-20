<script setup lang="ts">
import {onMounted,ref} from 'vue'
import {api} from '../../api/client'
const data=ref<{users:number;grants:number;events:number}>()
onMounted(async()=>{data.value=await api('/system/status')})
</script>
<template><h1>运行概览</h1><p>管理员仅查看系统统计。业务内容按独立的部门授权访问。</p>
<div class="grid" v-if="data"><section v-for="[name,n] in [['启用账号',data.users],['有效授权条目',data.grants],['审计事件',data.events]]" :key="name"><p>{{name}}</p><h1>{{n}}</h1></section></div>
<section>本机演示 · Spring Boot / H2 / Flyway<br>文档与问答为样例数据，未连接学校业务系统。</section></template>
