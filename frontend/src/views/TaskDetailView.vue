<script setup lang="ts">
import { canCancelTask, canDecideTaskApproval, isTaskActive, statusLabel, tasks } from '../api/tasks'
import { approvals } from '../api/approvals'
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { useQuery, useMutation, useQueryClient } from '@tanstack/vue-query'
import Button from '../components/ui/button/Button.vue'
import PendingButton from '../components/PendingButton.vue'
import DataReadinessPanel from '../components/DataReadinessPanel.vue'
import AgentRunPanel from '../components/AgentRunPanel.vue'
import ApprovalPanel from '../components/ApprovalPanel.vue'
import RemediationPanel from '../components/RemediationPanel.vue'
import WorkspacePanel from '../components/WorkspacePanel.vue'
import StatusBadge from '../components/StatusBadge.vue'
import {
  panelCard, noticeBox, sectionHeader, sectionTitle, bodyText, helpText,
  kvGrid, kvTile, kvLabel, kvValue, inlineLink,
} from '../components/ui/recipes'

const route = useRoute()
const id = computed(() => String(route.params.id))
const client = useQueryClient()

const query = useQuery({
  queryKey: ['task', id],
  queryFn: () => tasks.get(id.value),
  refetchInterval: q => {
    const status = q.state.data?.status ?? ''
    return status && isTaskActive(status) ? 3000 : false
  },
})

const taskStatus = computed(() => query.data.value?.status ?? '')

const approvalsQuery = useQuery({
  queryKey: ['approvals', id],
  queryFn: () => approvals.list(id.value),
  enabled: () => !!query.data.value,
  refetchInterval: () => (canDecideTaskApproval(taskStatus.value) ? 2000 : false),
})

const hasPendingApproval = computed(() =>
  taskStatus.value === 'WAITING_APPROVAL'
  || (approvalsQuery.data.value?.some(item => item.state === 'PENDING') ?? false),
)

const failureGuide = computed(() => {
  const status = taskStatus.value
  if (status === 'FAILED') {
    return {
      title: '诊断任务执行失败（不代表业务服务健康）',
      nextSteps: '建议下一步：1) 展开下方「运行过程审计与原始证据」查看中断位置与安全检查点；2) 使用「观测可见性」核对目标窗口的日志与指标是否已入库；3) 调整故障时间窗或服务参数后返回诊断工作台重新发起调查。',
    }
  }
  if (status === 'NEEDS_ATTENTION') {
    return {
      title: '任务需人工核对（存在不确定副作用，不自动重放）',
      nextSteps: '建议下一步：请核对「运行过程审计」与「隔离诊断工作区」中的操作记录，确认实际影响后再决定是否重新发起诊断。',
    }
  }
  if (status === 'CANCELLED') {
    return {
      title: '任务已取消（不代表业务服务健康）',
      nextSteps: '建议下一步：如需继续调查，请返回诊断工作台创建新的诊断任务。',
    }
  }
  return null
})

const cancel = useMutation({
  mutationFn: () => tasks.cancel(id.value),
  onSuccess: async () => {
    await client.invalidateQueries({ queryKey: ['task', id.value] })
    await client.invalidateQueries({ queryKey: ['tasks'] })
  },
})
</script>
<template>
  <RouterLink
    to="/tasks"
    :class="[inlineLink, 'text-secondary text-[0.78125rem] bg-surface border border-border rounded-full p-[0.25rem_0.75rem] mb-[0.85rem] shadow-subtle hover:border-input-border hover:-translate-x-[2px]']"
  >← 返回诊断工作台</RouterLink>
  <header class="m-[0_0_1rem] pb-[0.85rem] [border-bottom:1px_solid_var(--color-border-subtle)] flex items-start justify-between gap-4 flex-wrap">
    <h1 class="text-[1.375rem] font-bold tracking-[-0.025em] leading-[1.25] text-foreground m-[0_0_0.25rem]">诊断详情</h1>
    <p :class="[helpText, 'mb-0 text-[0.8125rem]']">任务状态与报告分别展示，不将未执行、取消或失败任务解释为无异常。</p>
  </header>
  <p :class="bodyText" v-if="query.isPending.value" role="status">正在读取任务…</p>
  <p v-else-if="query.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">
    {{ query.error.value.message }}
    <Button variant="outline" @click="query.refetch()">重试</Button>
  </p>
  <div v-else-if="query.data.value" class="grid grid-cols-[repeat(12,minmax(0,1fr))] [&>:not([class*=col-span-])]:col-span-12 gap-4 items-stretch">
    <section :class="[panelCard, 'col-span-12']">
      <div :class="sectionHeader">
        <h2 :class="sectionTitle">{{ query.data.value.service }}</h2>
        <StatusBadge :status="query.data.value.status" :label="statusLabel(query.data.value.status)" />
      </div>
      <dl :class="kvGrid">
        <div :class="kvTile"><dt :class="kvLabel">任务 ID</dt><dd :class="kvValue">{{ query.data.value.id }}</dd></div>
        <div :class="kvTile"><dt :class="kvLabel">现象</dt><dd :class="kvValue">{{ query.data.value.symptom }}</dd></div>
        <div :class="kvTile"><dt :class="kvLabel">故障窗口 (UTC)</dt><dd :class="kvValue">{{ query.data.value.start }} 至 {{ query.data.value.end }}</dd></div>
        <div :class="kvTile"><dt :class="kvLabel">创建人</dt><dd :class="kvValue">{{ query.data.value.createdBy }}</dd></div>
      </dl>

      <div v-if="failureGuide" :class="noticeBox({ tone: 'danger' })" class="flex-col items-start mb-2" role="alert">
        <strong>{{ failureGuide.title }}</strong>
        <span v-if="query.data.value.failure">原因详情：{{ query.data.value.failure }}</span>
        <span class="text-foreground/90 font-normal">{{ failureGuide.nextSteps }}</span>
      </div>
      <p v-else-if="query.data.value.failure" role="alert" :class="noticeBox({ tone: 'danger' })">{{ query.data.value.failure }}</p>

      <p v-if="cancel.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">{{ cancel.error.value.message }}</p>
      <PendingButton v-if="canCancelTask(query.data.value.status)" :pending="cancel.isPending.value" reason="正在确认取消结果，请等待" @click="cancel.mutate()">取消任务</PendingButton>
      <div v-if="query.data.value.status === 'QUEUED'" :class="noticeBox({ tone: 'evidence' })">此任务尚未执行，目前没有诊断结论或证据报告。</div>
    </section>

    <template v-if="hasPendingApproval">
      <div class="col-span-12" role="status">
        <p :class="noticeBox({ tone: 'warning' })">当前有待人工审批的操作，请核对下方工具参数、指纹与剩余有效期后尽快决策。</p>
      </div>
      <ApprovalPanel
        :key="`approval-top-${query.data.value.id}`"
        class="col-span-12"
        :task-id="query.data.value.id"
        :status="query.data.value.status"
      />
    </template>

    <AgentRunPanel
      :key="query.data.value.id"
      :task-id="query.data.value.id"
      :status="query.data.value.status"
      :task-start="query.data.value.start"
      :task-end="query.data.value.end"
    />

    <RemediationPanel
      v-if="query.data.value.status === 'COMPLETED'"
      :key="`remediation-${query.data.value.id}`"
      class="col-span-12"
      :task-id="query.data.value.id"
    />

    <ApprovalPanel
      v-if="!hasPendingApproval"
      :key="`approval-${query.data.value.id}`"
      class="col-span-12"
      :task-id="query.data.value.id"
      :status="query.data.value.status"
    />

    <WorkspacePanel
      :key="`workspace-${query.data.value.id}`"
      class="col-span-12"
      :task-id="query.data.value.id"
      :status="query.data.value.status"
    />

    <DataReadinessPanel
      v-if="!query.isPending.value"
      :key="`readiness-${query.data.value.id}`"
      class="col-span-12"
      :task-id="query.data.value.id"
    />
  </div>
</template>
