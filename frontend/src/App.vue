<script setup lang="ts">
import {computed,inject} from 'vue'
import {user,logout,roles,notice} from './api/client'
import {ChatDotRound,Clock,Message,FolderOpened,SwitchButton,Operation} from '@element-plus/icons-vue'
import Logo from './components/Logo.vue'
const links=inject<{name:string,role:string,path:string}[]>('menus')!
const visible=computed(()=>links.filter(x=>user.value?.roles.includes(x.role)))
const icons:Record<string,any>={'/chat':ChatDotRound,'/history':Clock,'/knowledge':FolderOpened,'/versions':Clock,'/system':Operation}
</script>
<template>
<div v-if="user" class="shell">
<aside><Logo/><small>风华路校区</small>
<nav><router-link v-for="m in visible" :key="m.path" :to="m.path"><component :is="icons[m.path]||Message"/>{{m.name}}</router-link></nav>
<div class="bottom"><span>课程演示 · v0.1.0</span><p>业务样例在服务重启后重置</p></div>
</aside>
<div class="stage"><header><b>{{$route.name}}</b><div class="row"><span class="badge">演示环境</span><span>{{user.username}} · {{roles[user.roles[0]]}}</span><button class="plain" @click="logout"><SwitchButton/>退出</button></div></header>
<main><router-view :key="$route.fullPath"/></main></div>
</div>
<router-view v-else/>
<div v-if="notice" class="notice" role="status">{{notice}}</div>
</template>
