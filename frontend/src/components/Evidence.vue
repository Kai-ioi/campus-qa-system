<script setup lang="ts">
import {ref,onUnmounted} from 'vue'
import {imageUrl} from '../api/client'
const props=defineProps<{code:string}>()
const dialog=ref<HTMLDialogElement>(),src=ref(''),failed=ref(false)
async function open(){
  if(!src.value&&!failed.value){
    try{src.value=await imageUrl(props.code)}catch{failed.value=true}
  }
  dialog.value?.showModal()
}
onUnmounted(()=>{if(src.value)URL.revokeObjectURL(src.value)})
</script>
<template><button class="plain" @click="open">查看原图 ↗</button>
<dialog ref="dialog" class="image"><div class="row"><b>{{code}} · 项目组提供</b><button @click="dialog?.close()">关闭</button></div>
<img v-if="!failed" :src="src||undefined" alt="资料原图" @error="failed=true">
<p v-else class="status">原图暂时无法打开，请稍后再试，或核对下方引用中的原文入口。</p>
</dialog></template>
