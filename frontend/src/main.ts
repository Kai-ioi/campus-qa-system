import {createApp} from 'vue'
import {createRouter,createWebHashHistory} from 'vue-router'
import App from './App.vue'
import {user,toast} from './api/client'
import './style.css'
import Login from './views/Login.vue'
import Chat from './views/chat/Chat.vue'
import Knowledge from './views/knowledge/Knowledge.vue'
import Feedback from './views/feedback/Feedback.vue'
import Status from './views/system/Status.vue'

export const menus=[
 {path:'/chat',name:'校园问答',role:'STUDENT',component:Chat},
 {path:'/history',name:'历史会话',role:'STUDENT',component:Chat},
 {path:'/feedback/mine',name:'我的反馈',role:'STUDENT',component:Feedback},
 {path:'/knowledge',name:'资料管理',role:'MAINTAINER',component:Knowledge},
 {path:'/versions',name:'版本与日志',role:'MAINTAINER',component:Knowledge},
 {path:'/feedback/work',name:'反馈处理',role:'MAINTAINER',component:Feedback},
 {path:'/feedback/dispatch',name:'待分派反馈',role:'COORDINATOR',component:Feedback},
 {path:'/system',name:'运行概览',role:'ADMIN',component:Status}
]
const router=createRouter({history:createWebHashHistory(),routes:[
 {path:'/login',component:Login},...menus.map(m=>({...m,meta:{role:m.role}})),
 {path:'/:pathMatch(.*)*',redirect:'/login'}
]})
router.beforeEach(to=>{
  const u=user.value
  if(!u)return to.path==='/login'?true:'/login'
  if(!u.roles.includes(String(to.meta.role))){
    const home=menus.find(m=>u.roles.includes(m.role))
    if(home)return home.path
    return false
  }
})
const app=createApp(App)
app.config.errorHandler=(err)=>toast(err instanceof Error?err.message:'加载失败，请重试')
app.provide('menus',menus)
app.use(router).mount('#app')
