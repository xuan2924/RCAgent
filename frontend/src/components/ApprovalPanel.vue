<script setup lang="ts">
import StatusBadge from './StatusBadge.vue'
import { canDecideTaskApproval } from '../api/tasks'
import { computed, onScopeDispose, ref, watch } from 'vue'
import { FileSearch } from 'lucide-vue-next'
import { useQuery, useMutation, useQueryClient } from '@tanstack/vue-query'
import { approvals, type Approval } from '../api/approvals'
import Button from './ui/button/Button.vue'
import PendingButton from './PendingButton.vue'
import {
  panelCard, itemCard, noticeBox, emptyState,
  sectionHeader, sectionTitle, subTitle, bodyText, helpText, codeBlock, detailsBox, summaryTrigger,
} from './ui/recipes'

const props = defineProps<{ taskId: string; status: string }>()
const client = useQueryClient()
const nowMs = ref(Date.now())

const query = useQuery({
  queryKey: ['approvals', () => props.taskId],
  queryFn: () => approvals.list(props.taskId),
  refetchInterval: () => (canDecideTaskApproval(props.status) ? 2000 : false),
})
watch(() => props.status, () => { void query.refetch() })

const decision = useMutation({
  mutationFn: ({ item, approve }: { item: Approval; approve: boolean }) => approvals.decide(props.taskId, item.id, item.fingerprint, approve),
  onSettled: () => { void query.refetch(); void client.invalidateQueries({ queryKey: ['task', props.taskId] }) },
})

const sortedApprovals = computed(() => {
  const list = [...(query.data.value ?? [])]
  return list.sort((a, b) => (a.state === 'PENDING' ? -1 : 0) - (b.state === 'PENDING' ? -1 : 0))
})

const hasPendingCountdown = computed(() =>
  (query.data.value ?? []).some(item => item.state === 'PENDING' && Number.isFinite(Date.parse(item.expiresAt)) && Date.parse(item.expiresAt) > nowMs.value),
)

let timer: ReturnType<typeof setInterval> | undefined
watch(hasPendingCountdown, active => {
  if (timer) { clearInterval(timer); timer = undefined }
  if (active) {
    nowMs.value = Date.now()
    timer = setInterval(() => { nowMs.value = Date.now() }, 1000)
  }
}, { immediate: true })
onScopeDispose(() => { if (timer) clearInterval(timer) })

function remainingText(expiresAt: string) {
  const target = Date.parse(expiresAt)
  if (!Number.isFinite(target)) return '有效期以服务端为准'
  const diffSec = Math.ceil((target - nowMs.value) / 1000)
  if (diffSec <= 0) return '已过截止时间，等待服务端更新状态'
  const mins = Math.floor(diffSec / 60)
  const secs = diffSec % 60
  return mins > 0 ? `剩余 ${mins} 分 ${secs} 秒` : `剩余 ${secs} 秒`
}

const labels: Record<Approval['state'], string> = {
  PENDING: '待人工确认',
  APPROVED: '已批准，尚未消费授权',
  REJECTED: '已拒绝',
  CONSUMED: '一次性授权已消费，不代表执行成功',
  EXPIRED: '已过期，不可执行',
  INTERRUPTED: '任务取消、中断或租约失效',
}
const tones: Record<Approval['state'], 'warning' | 'info' | 'danger' | 'success' | 'neutral'> = {
  PENDING: 'warning',
  APPROVED: 'info',
  REJECTED: 'danger',
  CONSUMED: 'success',
  EXPIRED: 'neutral',
  INTERRUPTED: 'neutral',
}
</script>
<template>
  <section :class="panelCard" aria-label="任务内审批">
    <div :class="sectionHeader">
      <h2 :class="sectionTitle">任务内审批</h2>
      <StatusBadge v-if="sortedApprovals.some(item => item.state === 'PENDING')" tone="warning">
        待确认 {{ sortedApprovals.filter(item => item.state === 'PENDING').length }} 项
      </StatusBadge>
    </div>
    <p :class="helpText">批准只对当前运行、工具和参数指纹有效。请核对脱敏参数；批准不能突破隔离边界，也不代表操作已成功。</p>
    <p :class="bodyText" v-if="query.isPending.value" role="status">正在读取审批…</p>
    <p v-else-if="query.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">{{ query.error.value.message }} <Button variant="outline" @click="query.refetch()">重试</Button></p>
    <div v-else-if="!sortedApprovals.length" :class="emptyState"><FileSearch aria-hidden="true" /><p :class="bodyText">暂无审批申请。模型不能自行批准操作。</p></div>
    <p v-if="decision.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">{{ decision.error.value.message }}</p>
    <p v-if="query.data.value?.length === 256" :class="helpText">仅展示最近 256 条，较早的审计记录仍保存在服务端。</p>
    <article v-for="item in sortedApprovals" :key="item.id" :class="itemCard({ highlight: item.state === 'PENDING' })">
      <div :class="sectionHeader">
        <h3 :class="subTitle" class="m-0">{{ item.tool }}</h3>
        <StatusBadge :tone="tones[item.state]" :dot="item.state === 'PENDING'">{{ labels[item.state] }}</StatusBadge>
      </div>
      <p v-if="item.state === 'PENDING'" :class="noticeBox({ tone: 'warning' })">
        审批剩余有效期：{{ remainingText(item.expiresAt) }}（截止 {{ item.expiresAt }}）
      </p>
      <pre :class="codeBlock">{{ item.parameters }}</pre>
      <details :class="detailsBox">
        <summary :class="summaryTrigger">查看绑定信息</summary>
        <p :class="bodyText">父运行：{{ item.runId }}</p>
        <p :class="bodyText">参数指纹：{{ item.fingerprint }}</p>
        <p :class="bodyText">申请：{{ item.id }}</p>
      </details>
      <p :class="helpText">申请时间：{{ item.requestedAt }} · 截止时间：{{ item.expiresAt }}</p>
      <p :class="helpText">审批人：{{ item.decidedBy ?? '暂无' }} · 决策时间：{{ item.decidedAt ?? '暂无' }}</p>
      <div v-if="item.state === 'PENDING' && canDecideTaskApproval(status)" class="flex flex-wrap items-center gap-[0.6rem] mt-[0.85rem]">
        <PendingButton :pending="decision.isPending.value" reason="正在等待服务端确认审批结果" @click="decision.mutate({ item, approve: true })">批准此操作</PendingButton>
        <Button v-if="!decision.isPending.value" variant="outline" @click="decision.mutate({ item, approve: false })">拒绝此操作</Button>
      </div>
    </article>
  </section>
</template>
