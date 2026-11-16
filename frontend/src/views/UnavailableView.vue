<script setup lang="ts">
import { useRouter } from 'vue-router'
import Button from '../components/ui/button/Button.vue'
const router = useRouter()
</script>
<template><section class="bg-surface p-[1.15rem_1.25rem] border border-border rounded-panel shadow-card min-w-0 flex flex-col [transition:box-shadow_0.25s_var(--ease-out-expo),border-color_0.25s_var(--ease-out-expo)]"><h1 class="text-[1.375rem] font-bold tracking-[-0.025em] leading-[1.25] text-foreground m-[0_0_0.25rem]">暂时无法连接服务</h1><p class="m-[0_0_0.65rem] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden" role="alert">网络或后端服务异常，尚未确定登录状态。请检查连接后重试。</p><Button @click="router.replace('/tasks')">重新连接</Button></section></template>
