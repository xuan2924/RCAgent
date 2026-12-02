<script setup lang="ts">
import StatusBadge from './StatusBadge.vue'
import { canDecideTaskApproval } from '../api/tasks'
import { computed, onScopeDispose, ref, watch } from 'vue'
import { ShieldAlert } from 'lucide-vue-next'
import { useQuery, useMutation, useQueryClient } from '@tanstack/vue-query'
import { approvals, type Approval } from '../api/approvals'
import Button from './ui/button/Button.vue'
import PendingButton from './PendingButton.vue'
import {
  itemCard, noticeBox, emptyState,
  sectionHeader, sectionTitle, bodyText, codeBlock, detailsBox, summaryTrigger,
} from './ui/recipes'
import { formatCompactTime, shortId } from '../utils/format'
import { streamConnected } from '../run-event-synchronization'

const props = defineProps<{ taskId: string; status: string }>()
const client = useQueryClient()
const nowMs = ref(Date.now())

const query = useQuery(computed(() => ({
  queryKey: ['approvals', props.taskId],
  queryFn: () => approvals.list(props.taskId),
  refetchInterval: canDecideTaskApproval(props.status) && !streamConnected(props.taskId) ? 2000 : false,
})))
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
  APPROVED: '已批准（待消费）',
  REJECTED: '已拒绝',
  CONSUMED: '授权已消费（结果见时间线）',
  EXPIRED: '已过期',
  INTERRUPTED: '已中断或失效',
}
const tones: Record<Approval['state'], 'warning' | 'info' | 'danger' | 'success' | 'neutral'> = {
  PENDING: 'warning',
  APPROVED: 'info',
  REJECTED: 'danger',
  CONSUMED: 'info',
  EXPIRED: 'neutral',
  INTERRUPTED: 'neutral',
}
</script>
<template>
  <section class="bg-surface border border-border rounded-lg p-4 flex flex-col gap-3" aria-label="任务内审批">
    <div :class="sectionHeader" class="mb-0">
      <div class="flex items-center gap-2">
        <h2 :class="sectionTitle">任务内审批</h2>
        <span class="text-xs text-tertiary">批准仅对当前运行、工具及参数指纹生效</span>
      </div>
      <StatusBadge v-if="sortedApprovals.some(item => item.state === 'PENDING')" tone="warning">
        待确认 {{ sortedApprovals.filter(item => item.state === 'PENDING').length }} 项
      </StatusBadge>
    </div>

    <p :class="bodyText" v-if="query.isPending.value" role="status">正在读取审批…</p>
    <p v-else-if="query.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">
      {{ query.error.value.message }}
      <Button variant="outline" @click="query.refetch()">重试</Button>
    </p>
    <div v-else-if="!sortedApprovals.length" :class="emptyState">
      <ShieldAlert :size="24" aria-hidden="true" />
      <p class="m-0 text-xs">暂无需要人工确认的工具审批请求</p>
    </div>

    <p v-if="decision.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">{{ decision.error.value.message }}</p>

    <div class="flex flex-col gap-2.5">
      <article v-for="item in sortedApprovals" :key="item.id" :class="itemCard({ highlight: item.state === 'PENDING' })">
        <div class="flex items-center justify-between gap-2 flex-wrap mb-1.5">
          <div class="flex items-center gap-2">
            <code class="font-mono text-xs font-semibold text-foreground">{{ item.tool }}</code>
            <span class="font-mono text-[11px] text-tertiary" :title="item.id">#{{ shortId(item.id) }}</span>
          </div>
          <StatusBadge :tone="tones[item.state]" :dot="item.state === 'PENDING'">{{ labels[item.state] }}</StatusBadge>
        </div>

        <p v-if="item.state === 'PENDING'" :class="noticeBox({ tone: 'warning' })">
          审批剩余有效期：{{ remainingText(item.expiresAt) }}（截止 {{ formatCompactTime(item.expiresAt, false) }}）
        </p>

        <pre :class="codeBlock">{{ item.parameters }}</pre>

        <div class="flex flex-wrap items-center justify-between gap-2 text-[11px] text-tertiary mt-1.5">
          <span class="font-mono">
            申请 {{ formatCompactTime(item.requestedAt, false) }} · 审批人 {{ item.decidedBy ?? '-' }}
          </span>
          <details :class="detailsBox">
            <summary :class="summaryTrigger" class="text-[11px]">绑定指纹</summary>
            <div class="mt-1 font-mono text-[11px] text-secondary space-y-0.5">
              <div>runId: {{ item.runId }}</div>
              <div>fingerprint: {{ item.fingerprint }}</div>
              <div>id: {{ item.id }}</div>
            </div>
          </details>
        </div>

        <div v-if="item.state === 'PENDING' && canDecideTaskApproval(status)" class="flex flex-wrap items-center gap-2 mt-2.5 pt-2 border-t border-border-subtle">
          <PendingButton :pending="decision.isPending.value" reason="正在确认审批结果" @click="decision.mutate({ item, approve: true })">批准此操作</PendingButton>
          <Button v-if="!decision.isPending.value" variant="outline" @click="decision.mutate({ item, approve: false })">拒绝此操作</Button>
        </div>
      </article>
    </div>
  </section>
</template>
