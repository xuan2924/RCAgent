<script setup lang="ts">
import { useRouter } from 'vue-router'
import Button from '../components/ui/button/Button.vue'
const router = useRouter()
</script>
<template><section class="panel"><h1>暂时无法连接服务</h1><p class="help" role="alert">网络或后端服务异常，尚未确定登录状态。请检查连接后重试。</p><Button @click="router.replace('/tasks')">重新连接</Button></section></template>
