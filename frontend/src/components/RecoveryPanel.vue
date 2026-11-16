<script setup lang="ts">
import { isKnownTaskStatus, statusLabel } from '../api/tasks'
import { useQuery } from '@tanstack/vue-query'
import { agent } from '../api/agent'
import Button from './ui/button/Button.vue'
const props = defineProps<{ taskId: string }>()
const recovery = useQuery({ queryKey: ['recovery', () => props.taskId], queryFn: () => agent.recovery(props.taskId), refetchInterval: 3000 })
const emit = defineEmits<{ evidence: [run: string] }>()
</script>
<template>
  <section class="bg-surface p-[1.15rem_1.25rem] border border-border rounded-panel shadow-card min-w-0 flex flex-col [transition:box-shadow_0.25s_var(--ease-out-expo),border-color_0.25s_var(--ease-out-expo)] max-w-full" aria-label="安全检查点恢复">
    <h2 class="text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]">安全检查点恢复</h2>
    <p class="m-[0_0_0.65rem] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">中断后仅采用最近至多 64 条已完成的只读查询证据，重新开始分析阶段。不恢复旧审批、模型对话或待执行命令。</p>
    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="recovery.isPending.value" role="status">正在读取恢复记录…</p>
    <p v-else-if="recovery.error.value" role="alert" class="m-[0_0_0.5rem] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere">{{ recovery.error.value.message }} <Button variant="outline" @click="recovery.refetch()">重试</Button></p>
    <template v-else-if="recovery.data.value">
      <p v-if="!isKnownTaskStatus(recovery.data.value.status)" role="alert" class="text-warning bg-warning-subtle border border-warning-border rounded-lg p-3">{{ statusLabel(recovery.data.value.status) }}；仅展示历史记录，不授权执行或恢复。</p>
      <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">已执行 {{ recovery.data.value.attempts }} 次，上限 {{ recovery.data.value.maxAttempts }} 次；恢复 {{ recovery.data.value.recoveries }} 次。每次最长 {{ recovery.data.value.attemptTimeoutSeconds }} 秒。</p>
      <p v-if="!recovery.data.value.replaySafe || recovery.data.value.status === 'NEEDS_ATTENTION'" role="alert" class="m-[0.5rem_0] [&:last-child]:mb-0 bg-evidence-subtle text-evidence-text p-[0.6rem_0.9rem] [border:1px_solid_var(--color-evidence-border)] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem]">副作用结果不确定，需管理员核对；不会自动重放，也不能通过恢复绕过确认。</p>
      <p v-if="recovery.data.value.reason" class="m-[0_0_0.65rem] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">中断或终止原因：{{ recovery.data.value.reason }}</p>
      <template v-if="recovery.data.value.adoptedCheckpoint">
        <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">已采用检查点：{{ recovery.data.value.adoptedCheckpoint }}。当前运行保存了重新编号的证据，来源与原查询窗口不变。</p>
        <Button variant="outline" @click="emit('evidence', recovery.data.value.adoptedCheckpoint)">查看检查点原始证据</Button>
      </template>
      <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-else-if="recovery.data.value.sourceRun">待采用安全查询检查点：{{ recovery.data.value.sourceRun }}；尚未确认恢复完成。</p>
      <p v-else class="m-[0_0_0.65rem] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">尚无已采用的安全查询检查点；首次执行或证据保存前中断会重新进入分析。取消、审批中断与次数耗尽不会自动恢复。</p>
    </template>
  </section>
</template>
