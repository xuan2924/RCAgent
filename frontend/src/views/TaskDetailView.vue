<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { useQuery, useMutation, useQueryClient } from '@tanstack/vue-query'
import { tasks, statusLabel } from '../api/tasks'
import Button from '../components/ui/button/Button.vue'
import PendingButton from '../components/PendingButton.vue'
import DataReadinessPanel from '../components/DataReadinessPanel.vue'
import AgentRunPanel from '../components/AgentRunPanel.vue'
import ApprovalPanel from '../components/ApprovalPanel.vue'
import RemediationPanel from '../components/RemediationPanel.vue'
import VerificationPanel from '../components/VerificationPanel.vue'
import WorkspacePanel from '../components/WorkspacePanel.vue'
import StatusBadge from '../components/StatusBadge.vue'
const route = useRoute(), id = computed(() => String(route.params.id))
const client = useQueryClient()
const query = useQuery({ queryKey: ['task', id], queryFn: () => tasks.get(id.value), refetchInterval: 3000 })
const cancel = useMutation({ mutationFn: () => tasks.cancel(id.value), onSuccess: async () => {
  await client.invalidateQueries({ queryKey: ['task', id.value] })
  await client.invalidateQueries({ queryKey: ['tasks'] })
}})
</script>
<template>
  <RouterLink to="/tasks" class="text-secondary [text-decoration:none] font-medium [transition:all_0.2s_var(--ease-out-expo)] [&:hover]:text-foreground [&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary inline-flex items-center gap-[0.35rem] text-[0.78125rem] bg-surface border border-border rounded-full p-[0.25rem_0.75rem] mb-[0.85rem] shadow-subtle [&:hover]:border-input-border [&:hover]:[transform:translateX(-2px)]">← 返回诊断工作台</RouterLink>
  <header class="m-[0_0_1rem] pb-[0.85rem] [border-bottom:1px_solid_var(--color-border-subtle)] flex items-start justify-between gap-4 flex-wrap">
    <h1 class="text-[1.375rem] font-bold tracking-[-0.025em] leading-[1.25] text-foreground m-[0_0_0.25rem]">诊断详情</h1>
    <p class="m-[0_0_0.65rem] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">任务状态与报告分别展示，不将未执行任务解释为无异常。</p>
  </header>
  <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="query.isPending.value" role="status">正在读取任务…</p>
  <p v-else-if="query.error.value" role="alert" class="m-[0_0_0.5rem] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere">{{ query.error.value.message }} <Button variant="outline" @click="query.refetch()">重试</Button></p>
  <div v-else-if="query.data.value" class="grid grid-cols-[repeat(12,minmax(0,1fr))] [&>:not([class*=col-span-])]:col-span-12 gap-4 items-stretch">
    <section class="bg-surface p-[1.15rem_1.25rem] border border-border rounded-panel shadow-card min-w-0 flex flex-col [transition:box-shadow_0.25s_var(--ease-out-expo),border-color_0.25s_var(--ease-out-expo)] max-w-full col-span-12">
      <div class="flex items-center justify-between gap-3 mb-[0.65rem] flex-wrap [&_h2]:m-0 [&_h3]:m-0">
        <h2 class="text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]">{{ query.data.value.service }}</h2>
        <StatusBadge :status="query.data.value.status" :label="statusLabel(query.data.value.status)" />
      </div>
      <dl class="grid grid-cols-[repeat(auto-fit,minmax(200px,1fr))] gap-3 m-[0.85rem_0]">
        <div class="p-[0.65rem_0.85rem] bg-muted border border-border-subtle rounded-lg flex flex-col gap-[0.2rem]"><dt class="text-tertiary text-[0.725rem] font-semibold uppercase tracking-[0.03em]">任务 ID</dt><dd class="m-0 text-[0.8125rem] font-medium text-foreground wrap-anywhere whitespace-pre-wrap">{{ query.data.value.id }}</dd></div>
        <div class="p-[0.65rem_0.85rem] bg-muted border border-border-subtle rounded-lg flex flex-col gap-[0.2rem]"><dt class="text-tertiary text-[0.725rem] font-semibold uppercase tracking-[0.03em]">现象</dt><dd class="m-0 text-[0.8125rem] font-medium text-foreground wrap-anywhere whitespace-pre-wrap">{{ query.data.value.symptom }}</dd></div>
        <div class="p-[0.65rem_0.85rem] bg-muted border border-border-subtle rounded-lg flex flex-col gap-[0.2rem]"><dt class="text-tertiary text-[0.725rem] font-semibold uppercase tracking-[0.03em]">故障窗口 (UTC)</dt><dd class="m-0 text-[0.8125rem] font-medium text-foreground wrap-anywhere whitespace-pre-wrap">{{ query.data.value.start }} 至 {{ query.data.value.end }}</dd></div>
        <div class="p-[0.65rem_0.85rem] bg-muted border border-border-subtle rounded-lg flex flex-col gap-[0.2rem]"><dt class="text-tertiary text-[0.725rem] font-semibold uppercase tracking-[0.03em]">创建人</dt><dd class="m-0 text-[0.8125rem] font-medium text-foreground wrap-anywhere whitespace-pre-wrap">{{ query.data.value.createdBy }}</dd></div>
      </dl>
      <p v-if="query.data.value.failure" role="alert" class="m-[0_0_0.5rem] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere">{{ query.data.value.failure }}</p>
      <p v-if="cancel.error.value" role="alert" class="m-[0_0_0.5rem] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere">{{ cancel.error.value.message }}</p>
      <PendingButton v-if="['QUEUED','RUNNING','WAITING_APPROVAL'].includes(query.data.value.status)" :pending="cancel.isPending.value" reason="正在确认取消结果，请等待" @click="cancel.mutate()">取消任务</PendingButton>
      <div v-if="query.data.value.status === 'QUEUED'" class="bg-evidence-subtle text-evidence-text p-[0.6rem_0.9rem] [border:1px_solid_var(--color-evidence-border)] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem] leading-[1.5] m-[0.5rem_0]">此任务尚未执行，目前没有诊断结论或证据报告。</div>
    </section>
    <WorkspacePanel v-if="query.data.value && !query.error.value" :key="`workspace-${query.data.value.id}`" class="col-span-6 max-[1100px]:col-span-12" :task-id="query.data.value.id" :status="query.data.value.status" />
    <ApprovalPanel v-if="query.data.value && !query.error.value" :key="`approval-${query.data.value.id}`" class="col-span-6 max-[1100px]:col-span-12" :task-id="query.data.value.id" :status="query.data.value.status" />
    <AgentRunPanel class="col-span-12" v-if="query.data.value && !query.error.value" :key="query.data.value.id" :task-id="query.data.value.id" :status="query.data.value.status" />
    <RemediationPanel v-if="query.data.value?.status === 'COMPLETED' && !query.error.value" :key="`remediation-${query.data.value.id}`" class="col-span-6 max-[1100px]:col-span-12" :task-id="query.data.value.id" />
    <VerificationPanel v-if="query.data.value?.status === 'COMPLETED' && !query.error.value" :key="`verification-${query.data.value.id}`" class="col-span-6 max-[1100px]:col-span-12" :task-id="query.data.value.id" />
    <DataReadinessPanel v-if="query.data.value && !query.error.value && !query.isPending.value" :key="query.data.value.id" class="col-span-12" :task-id="query.data.value.id" />
  </div>
</template>
