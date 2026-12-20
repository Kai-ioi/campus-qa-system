import { ref } from 'vue'
export interface User { userId:string; username:string; roles:string[]; departmentIds:string[]; demo:boolean }
export const user=ref<User>()
export const notice=ref('')
let token='',timer=0
export function toast(text:string) {
  notice.value=text
  clearTimeout(timer)
  timer=window.setTimeout(()=>notice.value='',3600)
}
export function logout(){token=''; user.value=undefined;location.hash='/login'}
async function call(path:string,body?:unknown,method=body?'POST':'GET'){
  const response=await fetch('/api/v1'+path,{
    method,headers:{'Content-Type':'application/json','X-Request-Id':crypto.randomUUID(),
      ...(token?{Authorization:'Bearer '+token}:{})},
    body:body?JSON.stringify(body):undefined
  }).catch(()=>{throw Error('无法连接服务，请检查后端是否启动')})
  if(!response.ok){
    if(response.status===401&&token)logout()
    const error=await response.json().catch(()=>null)
    throw Error(error?.message||'操作失败，请重试')
  }
  return response
}
export async function api<T=void>(path:string,body?:unknown,method?:string):Promise<T>{
  const text=await (await call(path,body,method)).text()
  return text?JSON.parse(text):undefined as T
}
export async function login(username:string,password:string){
  const res=await api<{accessToken:string,user:User}>('/auth/login',{username,password})
  token=res.accessToken;user.value=res.user
}
export async function imageUrl(id:string){return URL.createObjectURL(await (await call('/evidence/'+id)).blob())}
export const roles:Record<string,string>={STUDENT:'学生',MAINTAINER:'资料维护员',COORDINATOR:'反馈协调员',ADMIN:'系统管理员'}
