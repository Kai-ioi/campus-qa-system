<script setup lang="ts">
import {ref} from 'vue'
import {useRouter} from 'vue-router'
import {login} from '../api/client'
import Logo from '../components/Logo.vue'
import Campus from '../components/Campus.vue'
const router=useRouter()
const accounts=[['student01','本科生'],['student02','硕士生'],['student03','博士生'],['academic01','教务处'],['library01','图书馆'],['coordinator01','反馈协调'],['admin01','管理员']]
const username=ref('student01'),password=ref(''),busy=ref(false),error=ref('')
async function enter(){
 busy.value=true;error.value=''
 try{await login(username.value.trim(),password.value);await router.replace('/chat')}
 catch(e){error.value=(e as Error).message}
 finally{busy.value=false}
}
</script>
<template><div class="login">
<div class="intro"><Logo/><div><div class="eyebrow">宁波大学　 /　 风华路校区</div><h1>校园事务，<br>随问随查。</h1><p>查校历、找楼宇、核对通知原文</p></div><Campus/></div>
<form @submit.prevent="enter" class="signin"><span class="badge">课程演示 · 仅本机</span><h1>登录校园问答</h1>
<p>选择一个演示身份，体验相应功能。</p>
<div class="chips"><button v-for="a in accounts" :key="a[0]" type="button" :class="{selected:username===a[0]}" @click="username=a[0];error=''">{{a[1]}}</button></div>
<label>账号<input autocomplete="username" v-model="username" required></label>
<label>密码<input autocomplete="current-password" type="password" v-model="password" required placeholder="输入演示密码"></label>
<small>初始演示密码　<b>CampusDemo26!</b>　请勿使用真实校园密码。</small>
<p class="red" role="alert" v-if="error">{{error}}</p>
<button class="primary wide" :disabled="busy">{{busy?'正在登录…':'进入系统　→'}}</button>
</form></div></template>
