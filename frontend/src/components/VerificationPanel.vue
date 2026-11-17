<script setup lang="ts">
import { computed, onScopeDispose, ref, watch } from 'vue'
import { useMutation, useQuery, useQueryClient } from '@tanstack/vue-query'
import { RefreshCw } from 'lucide-vue-next'
import { verification, type Verification } from '../api/remediation'
import { ApiError } from '../api/client'
import Button from './ui/button/Button.vue'
import StatusBadge from './StatusBadge.vue'
import CriterionResultTable from './CriterionResultTable.vue'
import {
  panelCard, itemCard, noticeBox, sectionHeader, sectionTitle, itemTitle, bodyText, helpText,
  codeBlock, detailsBox, summaryTrigger,
} from './ui/recipes'

const props = defineProps<{ taskId: string }>()
const client = useQueryClient()
const recheckingActionId = ref<string | null>(null)
const recheckErrorActionId = ref<string | null>(null)
const nowMs = ref(Date.now())

const checks = useQuery<Verification[]>({
  queryKey: ['verifications', () => props.taskId],
  queryFn: () => verification.list(props.taskId),
  refetchInterval: (q): number | false => {
    if (recheckingActionId.value !== null) return 3000
    return (q.state.data ?? []).some(c => c.state === 'WAITING' || c.state === 'CHECKING') ? 5000 : false
  },
})

const hasWaitingCountdown = computed(() =>
  (checks.data.value ?? []).some(v => v.state === 'WAITING' && Number.isFinite(Date.parse(v.evaluateAfter)) && Date.parse(v.evaluateAfter) > nowMs.value),
)

let countdownTimer: ReturnType<typeof setInterval> | undefined
watch(hasWaitingCountdown, active => {
  if (countdownTimer) { clearInterval(countdownTimer); countdownTimer = undefined }
  if (active) {
    nowMs.value = Date.now()
    countdownTimer = setInterval(() => { nowMs.value = Date.now() }, 1000)
  }
}, { immediate: true })
onScopeDispose(() => { if (countdownTimer) clearInterval(countdownTimer) })

const recheck = useMutation({
  mutationFn: (actionId: string) => {
    recheckingActionId.value = actionId
    recheckErrorActionId.value = null
    return verification.recheck(props.taskId, actionId)
  },
  onSuccess: data => {
    client.setQueryData(['verifications', props.taskId], data)
  },
  onError: (_err, actionId) => {
    recheckErrorActionId.value = actionId
  },
  onSettled: () => {
    recheckingActionId.value = null
  },
})

function formatRecheckError(err: Error) {
  if (err instanceof ApiError && err.status === 409) {
    return `校验尚不可重查（409 冲突）：${err.message}`
  }
  return err.message
}

const verdicts: Record<NonNullable<Verification['verdict']>, string> = {
  SIMULATED_RECOVERED: '模拟恢复成功',
  NOT_RECOVERED: '未恢复',
  INSUFFICIENT_DATA: '数据不足',
}
const states: Record<Verification['state'], string> = {
  WAITING: '等待观察窗口与入库宽限期',
  CHECKING: '正在查询观测',
  COMPLETE: '校验已完成',
}
function checkTone(check: Verification): 'success' | 'danger' | 'warning' | 'info' {
  if (check.verdict === 'SIMULATED_RECOVERED') return 'success'
  if (check.verdict === 'NOT_RECOVERED') return 'danger'
  if (check.verdict === 'INSUFFICIENT_DATA') return 'warning'
  return check.state === 'CHECKING' ? 'info' : 'warning'
}
</script>
<template>
  <section :class="panelCard" aria-label="模拟恢复校验">
    <div :class="sectionHeader">
      <h2 :class="sectionTitle">模拟恢复校验</h2>
      <Button variant="outline" @click="checks.refetch()">刷新校验</Button>
    </div>
    <p :class="helpText">查询正常采集通道的指标，核对源版本、请求增量、错误比例与连接池压力。动作执行成功不等于恢复成功；模拟结果不证明真实环境修复。</p>
    <p :class="bodyText" v-if="checks.isPending.value" role="status">正在读取校验记录…</p>
    <p v-else-if="checks.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">{{ checks.error.value.message }} <Button variant="outline" @click="checks.refetch()">重试</Button></p>
    <p v-else-if="!checks.data.value?.length" :class="noticeBox({ tone: 'evidence' })">暂无恢复校验。确定执行成功的模拟动作会自动登记观察窗口；不确定动作不会被当作已恢复。</p>
    <article v-for="check in checks.data.value ?? []" :key="check.actionId" :class="itemCard()">
      <div :class="sectionHeader">
        <h3 :class="itemTitle" class="m-0">{{ check.verdict ? verdicts[check.verdict] : states[check.state] }}</h3>
        <StatusBadge :tone="checkTone(check)" :dot="false">{{ check.state }}</StatusBadge>
      </div>
      <p :class="helpText">动作 {{ check.actionId }} · 源 {{ check.sourceEpoch }} / {{ check.revision }}</p>
      <p :class="bodyText">观测范围 [{{ check.start }}, {{ check.end }})</p>
      <p :class="helpText">最早查询时间：{{ check.evaluateAfter }}；完成：{{ check.checkedAt ?? '暂无' }}</p>
      <p :class="bodyText" v-if="check.reason">依据：{{ check.reason }}</p>
      <CriterionResultTable :criteria="check.criterionResults ?? []" />
      <div class="flex flex-wrap items-center justify-between gap-2 my-2">
        <p :class="helpText" class="m-0">按原观察窗口只读重查 ClickHouse 指标，不调用写操作也不修改 mock-orders 状态。</p>
        <Button
          variant="outline"
          :disabled="recheckingActionId === check.actionId || check.state === 'CHECKING'"
          @click="recheck.mutate(check.actionId)"
        >
          <RefreshCw :size="14" aria-hidden="true" />
          只读重查此窗口
        </Button>
      </div>
      <p v-if="recheck.error.value && recheckErrorActionId === check.actionId" role="alert" :class="noticeBox({ tone: 'danger' })">
        {{ formatRecheckError(recheck.error.value) }}
      </p>
      <details :class="detailsBox"><summary :class="summaryTrigger">本次判定条件</summary><pre :class="codeBlock">{{ check.criteria }}</pre></details>
      <details :class="detailsBox" v-if="check.observations"><summary :class="summaryTrigger">查询观测值（不是预设结论）</summary><pre :class="codeBlock">{{ check.observations }}</pre></details>
    </article>
  </section>
</template>
