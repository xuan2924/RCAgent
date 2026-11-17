<script setup lang="ts">
import { computed, onScopeDispose, ref, watch } from 'vue'
import { useQuery, useMutation, useQueryClient } from '@tanstack/vue-query'
import { RefreshCw, ShieldCheck } from 'lucide-vue-next'
import { remediation, verification, type RemediationAction, type RemediationConfirmation, type Verification } from '../api/remediation'
import { ApiError } from '../api/client'
import Button from './ui/button/Button.vue'
import PendingButton from './PendingButton.vue'
import StatusBadge from './StatusBadge.vue'
import CriterionResultTable from './CriterionResultTable.vue'
import {
  panelCard, itemCard, noticeBox, emptyState, formStack,
  checkboxLabel, checkboxInput, sectionHeader, sectionTitle, subTitle, itemTitle, bodyText, helpText,
  codeBlock, detailsBox, summaryTrigger,
} from './ui/recipes'

const props = defineProps<{ taskId: string }>()
const client = useQueryClient()
const consent = ref(false)
const requestId = ref(crypto.randomUUID())
const recheckingActionId = ref<string | null>(null)
const recheckErrorActionId = ref<string | null>(null)
const nowMs = ref(Date.now())

const catalog = useQuery({
  queryKey: ['remediation-catalog', computed(() => props.taskId)],
  queryFn: () => remediation.catalog(props.taskId),
  retry: false,
  refetchOnWindowFocus: false,
})

const actions = useQuery<RemediationAction[]>({
  queryKey: ['remediation-actions', computed(() => props.taskId)],
  queryFn: () => remediation.list(props.taskId),
  refetchInterval: (q): number | false => {
    if (recheckingActionId.value !== null) return 3000
    const actionList = q.state.data ?? []
    const verificationList = client.getQueryData<Verification[]>(['verifications', props.taskId]) ?? []
    const vIds = new Set(verificationList.map(v => v.actionId))
    if (actionList.some(a => a.state === 'EXECUTING' || (a.state === 'APPLIED' && !vIds.has(a.id)))) return 3000
    if (verificationList.some(v => v.state === 'WAITING' || v.state === 'CHECKING')) return 3000
    return false
  },
})

const verifications = useQuery<Verification[]>({
  queryKey: ['verifications', computed(() => props.taskId)],
  queryFn: () => verification.list(props.taskId),
  refetchInterval: (q): number | false => {
    if (recheckingActionId.value !== null) return 3000
    const verificationList = q.state.data ?? []
    if (verificationList.some(v => v.state === 'WAITING' || v.state === 'CHECKING')) return 3000
    const actionList = client.getQueryData<RemediationAction[]>(['remediation-actions', props.taskId]) ?? []
    const vIds = new Set(verificationList.map(v => v.actionId))
    if (actionList.some(a => a.state === 'EXECUTING' || (a.state === 'APPLIED' && !vIds.has(a.id)))) return 3000
    return false
  },
})

const verificationByAction = computed(() => {
  const map = new Map<string, Verification>()
  for (const item of verifications.data.value ?? []) map.set(item.actionId, item)
  return map
})

const hasWaitingCountdown = computed(() =>
  (verifications.data.value ?? []).some(v => v.state === 'WAITING' && Number.isFinite(Date.parse(v.evaluateAfter)) && Date.parse(v.evaluateAfter) > nowMs.value),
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

watch(() => [props.taskId, catalog.data.value?.runId, catalog.data.value?.source?.epoch, catalog.data.value?.source?.revision, catalog.data.value?.configured, catalog.data.value?.eligible],
  () => { consent.value = false; requestId.value = crypto.randomUUID() }, { flush: 'sync' })

const blocked = computed(() => actions.data.value?.some(action => action.sourceEpoch === catalog.data.value?.source?.epoch && action.expectedRevision === catalog.data.value?.source?.revision && ['EXECUTING', 'UNCERTAIN'].includes(action.state)))
const ready = computed(() => catalog.data.value?.eligible && catalog.data.value.configured && catalog.data.value.source?.phase === 'POOL_TIMEOUT' && !blocked.value && !actions.error.value && !actions.isPending.value)

const restore = useMutation({
  mutationFn: (input: RemediationConfirmation) => remediation.restore(props.taskId, input),
  onSuccess: result => {
    if (result.state === 'REJECTED') requestId.value = crypto.randomUUID()
    void catalog.refetch()
    void verifications.refetch()
  },
  onSettled: () => {
    consent.value = false
    void client.invalidateQueries({ queryKey: ['remediation-actions', props.taskId] })
    void client.invalidateQueries({ queryKey: ['verifications', props.taskId] })
  },
})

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

function confirm() {
  const value = catalog.data.value
  if (!value?.runId || !value.source) return
  restore.mutate({ requestId: requestId.value, runId: value.runId, sourceEpoch: value.source.epoch, expectedRevision: value.source.revision, confirmed: consent.value })
}

function refreshAll() {
  void catalog.refetch()
  void actions.refetch()
  void verifications.refetch()
}

function countdownLabel(evaluateAfter: string) {
  const target = Date.parse(evaluateAfter)
  if (!Number.isFinite(target)) return ''
  const diffSec = Math.ceil((target - nowMs.value) / 1000)
  return diffSec > 0 ? `距离最早可查询还剩 ${diffSec} 秒` : '已到最早查询时间，等待调度或可尝试只读重查'
}

function formatRecheckError(err: Error) {
  if (err instanceof ApiError && err.status === 409) {
    return `校验尚不可重查（409 冲突）：${err.message}`
  }
  return err.message
}

const timelineEntries = computed(() => {
  const seen = new Set<string>()
  const entries: { action: RemediationAction | null; check: Verification | null; key: string }[] = []
  for (const action of actions.data.value ?? []) {
    seen.add(action.id)
    entries.push({ action, check: verificationByAction.value.get(action.id) ?? null, key: action.id })
  }
  for (const check of verifications.data.value ?? []) {
    if (!seen.has(check.actionId)) {
      entries.push({ action: null, check, key: check.actionId })
    }
  }
  return entries
})

const actionLabels: Record<RemediationAction['state'], string> = {
  EXECUTING: '模拟动作执行中',
  APPLIED: '模拟动作已执行（未校验恢复）',
  REJECTED: '模拟源明确拒绝',
  UNCERTAIN: '结果不确定，须人工核对，不自动重放',
}
const actionTones: Record<RemediationAction['state'], 'info' | 'warning' | 'danger'> = {
  EXECUTING: 'info',
  APPLIED: 'warning',
  REJECTED: 'danger',
  UNCERTAIN: 'danger',
}
const verdicts: Record<NonNullable<Verification['verdict']>, string> = {
  SIMULATED_RECOVERED: '模拟恢复成功',
  NOT_RECOVERED: '未恢复',
  INSUFFICIENT_DATA: '数据不足',
}
const checkStates: Record<Verification['state'], string> = {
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
  <section :class="panelCard" aria-label="模拟恢复与校验时间线">
    <div :class="sectionHeader">
      <h2 :class="sectionTitle">人工确认模拟恢复与校验时间线</h2>
      <Button variant="outline" @click="refreshAll()">刷新条件与动作记录</Button>
    </div>
    <p :class="helpText">只允许预定义动作：将 mock-orders 场景恢复为后续正常数据输出。动作执行成功 ≠ 观测已恢复；模拟恢复校验仅根据后续观测判断模拟场景是否恢复，不证明真实环境修复。</p>
    <p :class="helpText">前置条件：已发布的 Mock 任务报告、当前源实例与阶段版本匹配、阶段为 POOL_TIMEOUT。回滚：不操作真实资源。</p>

    <p :class="bodyText" v-if="catalog.isPending.value" role="status">正在读取模拟动作条件…</p>
    <p v-else-if="catalog.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">{{ catalog.error.value.message }}</p>
    <template v-else-if="catalog.data.value">
      <p :class="bodyText">{{ catalog.data.value.note }}</p>
      <p v-if="!catalog.data.value.configured" :class="noticeBox({ tone: 'evidence' })">模拟控制未配置；部署端设置专用地址与控制凭证后才可使用，页面不回显凭证。</p>
      <p v-else-if="!catalog.data.value.eligible" :class="noticeBox({ tone: 'evidence' })">此任务不符合模拟动作条件；不向真实服务开放此操作。</p>
      <p :class="bodyText" v-if="catalog.data.value.source">源 {{ catalog.data.value.source.epoch }} / 版本 {{ catalog.data.value.source.revision }} · 阶段 {{ catalog.data.value.source.phase }} · 目标 {{ catalog.data.value.target }}</p>
      <p v-if="catalog.data.value.source?.phase === 'NORMAL'" :class="noticeBox({ tone: 'evidence' })">源已输出正常模拟阶段，无需重复执行。这不代表观测恢复已验证。</p>
      <p :class="noticeBox({ tone: 'warning' })" v-if="blocked" role="alert">同一源版本有执行中或不确定动作，请核对下方记录；不会创建重复动作。</p>
      <form :class="formStack" @submit.prevent="confirm">
        <label :class="checkboxLabel"><input :class="checkboxInput" v-model="consent" type="checkbox" />我已核对目标、阶段版本和风险，确认仅恢复模拟数据输出</label>
        <PendingButton type="submit" :pending="restore.isPending.value || !consent || !ready" reason="须满足模拟阶段条件并显式确认；执行中或不确定动作不可重放">确认恢复模拟输出</PendingButton>
      </form>
    </template>
    <p v-if="restore.error.value" role="alert" :class="noticeBox({ tone: 'danger' })" class="mt-2">{{ restore.error.value.message }}。请求可能已持久化，请先刷新记录；相同请求标识不会再次执行。</p>

    <div class="mt-4 pt-3 border-t border-border-subtle">
      <h3 :class="subTitle">恢复与校验时间线</h3>
      <p :class="helpText">按动作关联串联：确认动作 → 模拟回执 → 观察窗口 → 逐项指标判定与只读重查。仅显示最近 50 条动作记录。</p>

      <p :class="bodyText" v-if="actions.isPending.value || verifications.isPending.value" role="status">正在读取执行与校验记录…</p>
      <p v-else-if="actions.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">{{ actions.error.value.message }}</p>
      <p v-else-if="verifications.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">{{ verifications.error.value.message }}</p>
      <div v-else-if="!timelineEntries.length" :class="emptyState">
        <ShieldCheck aria-hidden="true" />
        <p :class="bodyText">尚无模拟修复动作与恢复校验；不会自动执行报告建议。确定执行成功的模拟动作会自动登记观察窗口。</p>
      </div>

      <ol v-else class="list-none p-0 m-0 flex flex-col gap-3">
        <li v-for="entry in timelineEntries" :key="entry.key" :class="itemCard()">
          <template v-if="entry.action">
            <div :class="sectionHeader">
              <div class="flex items-center gap-2 flex-wrap">
                <span class="text-[0.725rem] font-semibold uppercase tracking-wide text-tertiary">1. 动作确认</span>
                <h4 :class="itemTitle" class="m-0">{{ actionLabels[entry.action.state] }}</h4>
              </div>
              <StatusBadge :tone="actionTones[entry.action.state]" :dot="false">{{ entry.action.state }}</StatusBadge>
            </div>
            <p :class="bodyText">目标 {{ entry.action.target }} · 确认人 {{ entry.action.actor }} · {{ entry.action.confirmedAt }}</p>
            <p :class="helpText">请求 {{ entry.action.id }} · 报告运行 {{ entry.action.runId }} · 源 {{ entry.action.sourceEpoch }} / {{ entry.action.expectedRevision }}</p>
            <p v-if="entry.action.failure" :class="noticeBox({ tone: 'danger' })">原因：{{ entry.action.failure }}</p>

            <div class="mt-2 pt-2 border-t border-border-subtle">
              <span class="text-[0.725rem] font-semibold uppercase tracking-wide text-tertiary">2. 模拟回执</span>
              <details v-if="entry.action.receipt" :class="[detailsBox, 'mt-1']">
                <summary :class="summaryTrigger">原动作回执（不是恢复校验）</summary>
                <pre :class="codeBlock">{{ entry.action.receipt }}</pre>
              </details>
              <p v-else :class="helpText" class="mt-1">暂无模拟回执（仅动作状态，不代表服务已恢复）。</p>
            </div>
          </template>

          <div class="mt-2 pt-2 border-t border-border-subtle">
            <div :class="sectionHeader">
              <span class="text-[0.725rem] font-semibold uppercase tracking-wide text-tertiary">3. 观察窗口与恢复校验</span>
              <StatusBadge v-if="entry.check" :tone="checkTone(entry.check)" :dot="false">
                {{ entry.check.verdict ? verdicts[entry.check.verdict] : checkStates[entry.check.state] }}
              </StatusBadge>
            </div>

            <template v-if="entry.check">
              <p :class="bodyText">动作 {{ entry.check.actionId }} · 源 {{ entry.check.sourceEpoch }} / {{ entry.check.revision }} · 观测范围 [{{ entry.check.start }}, {{ entry.check.end }})</p>
              <p :class="helpText">最早查询时间：{{ entry.check.evaluateAfter }}；完成：{{ entry.check.checkedAt ?? '暂无' }}</p>
              <p v-if="entry.check.state === 'WAITING'" :class="noticeBox({ tone: 'info' })">
                {{ countdownLabel(entry.check.evaluateAfter) }}
              </p>
              <p v-if="entry.check.reason" :class="bodyText" class="mt-1">校验依据：{{ entry.check.reason }}</p>

              <div class="mt-2">
                <span class="text-[0.725rem] font-semibold uppercase tracking-wide text-tertiary">4. 逐项指标准则对比</span>
                <CriterionResultTable :criteria="entry.check.criterionResults ?? []" />
              </div>

              <div class="flex flex-wrap items-center justify-between gap-2 mt-2">
                <p :class="helpText" class="m-0">按原观察窗口只读重查 ClickHouse 指标，不调用写操作也不修改 mock-orders 状态。</p>
                <Button
                  variant="outline"
                  :disabled="recheckingActionId === entry.check.actionId || entry.check.state === 'CHECKING'"
                  @click="recheck.mutate(entry.check.actionId)"
                >
                  <RefreshCw :size="14" aria-hidden="true" />
                  只读重查此窗口
                </Button>
              </div>
              <p v-if="recheck.error.value && recheckErrorActionId === entry.check.actionId" role="alert" :class="noticeBox({ tone: 'danger' })" class="mt-2">
                {{ formatRecheckError(recheck.error.value) }}
              </p>

              <details :class="[detailsBox, 'mt-2']">
                <summary :class="summaryTrigger">本次判定条件</summary>
                <pre :class="codeBlock">{{ entry.check.criteria }}</pre>
              </details>
              <details v-if="entry.check.observations" :class="[detailsBox, 'mt-1']">
                <summary :class="summaryTrigger">查询观测值（不是预设结论）</summary>
                <pre :class="codeBlock">{{ entry.check.observations }}</pre>
              </details>
            </template>

            <p v-else-if="entry.action?.state === 'APPLIED'" :class="noticeBox({ tone: 'evidence' })">
              模拟动作已执行，正在等待登记观察窗口（模拟动作已执行 ≠ 观测已恢复）。
            </p>
            <p v-else :class="helpText">未生成恢复校验窗口；不确定或被拒绝动作不会被当作已恢复。</p>
          </div>
        </li>
      </ol>
    </div>
  </section>
</template>
