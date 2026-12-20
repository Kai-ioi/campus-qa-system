<script setup lang="ts">
import {ref,onUnmounted} from 'vue'
import {imageUrl} from '../api/client'
const props=defineProps<{code:string}>()
const dialog=ref<HTMLDialogElement>(),src=ref('')
async function open(){if(!src.value)src.value=await imageUrl(props.code);dialog.value?.showModal()}
onUnmounted(()=>{if(src.value)URL.revokeObjectURL(src.value)})
</script>
<template><button class="plain" @click="open">查看原图 ↗</button>
<dialog ref="dialog" class="image"><div class="row"><b>{{code}} · 项目组提供</b><button @click="dialog?.close()">关闭</button></div><img :src="src||undefined" alt="资料原图"></dialog></template>
