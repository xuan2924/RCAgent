<script setup lang="ts">
import { computed, onScopeDispose, ref, watch } from 'vue'
import { useQuery, useMutation, useQueryClient } from '@tanstack/vue-query'
import { RefreshCw, ShieldCheck } from 'lucide-vue-next'
import { remediation, verification, type RemediationAction, type RemediationActionCode, type RemediationConfirmation, type Verification } from '../api/remediation'
import { ApiError } from '../api/client'
import Button from './ui/button/Button.vue'
import PendingButton from './PendingButton.vue'
import StatusBadge from './StatusBadge.vue'
import CriterionResultTable from './CriterionResultTable.vue'
import {
  itemCard, noticeBox, emptyState,
  checkboxLabel, checkboxInput, sectionHeader, sectionTitle, subTitle, itemTitle, bodyText,
  codeBlock, detailsBox, summaryTrigger, fieldInput, fieldLabel,
} from './ui/recipes'
import { formatCompactTime, shortId } from '../utils/format'

const props = defineProps<{ taskId: string }>()
const client = useQueryClient()
const consent = ref(false)
const selectedAction = ref<RemediationActionCode>('RESTORE_MOCK_OUTPUT')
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

watch(() => [props.taskId, catalog.data.value?.runId, catalog.data.value?.source?.epoch, catalog.data.value?.source?.revision, catalog.data.value?.configured, catalog.data.value?.eligible, selectedAction.value],
  () => { consent.value = false; requestId.value = crypto.randomUUID() }, { flush: 'sync' })

watch(() => catalog.data.value?.actions, options => {
  if (options?.length && !options.some(option => option.code === selectedAction.value)) {
    selectedAction.value = options[0]!.code
  }
}, { immediate: true })

const selectedOption = computed(() =>
  catalog.data.value?.actions?.find(option => option.code === selectedAction.value) ?? null,
)

const blocked = computed(() => actions.data.value?.some(action => action.sourceEpoch === catalog.data.value?.source?.epoch && action.expectedRevision === catalog.data.value?.source?.revision && ['EXECUTING', 'UNCERTAIN'].includes(action.state)))
const ready = computed(() => catalog.data.value?.eligible && catalog.data.value.configured && catalog.data.value.source?.phase !== undefined && catalog.data.value.source.phase !== 'NORMAL' && !blocked.value && !actions.error.value && !actions.isPending.value)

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
  const payload: RemediationConfirmation = {
    requestId: requestId.value,
    runId: value.runId,
    sourceEpoch: value.source.epoch,
    expectedRevision: value.source.revision,
    confirmed: consent.value,
  }
  if (value.actions?.length) payload.action = selectedAction.value
  restore.mutate(payload)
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
  return diffSec > 0 ? `距离最早可查询还剩 ${diffSec} 秒` : '已到查询时间，可尝试只读重查'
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
  APPLIED: '模拟动作已执行',
  REJECTED: '模拟源拒绝',
  UNCERTAIN: '状态不确定，已锁定重放',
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
  WAITING: '等待观察窗口',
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
  <section class="bg-surface border border-border rounded-lg p-4 flex flex-col gap-3" aria-label="模拟恢复与校验时间线">
    <div :class="sectionHeader" class="mb-0">
      <div>
        <h2 :class="sectionTitle">模拟恢复与校验</h2>
        <p class="m-0 mt-0.5 text-xs text-tertiary">将 mock-orders 从模拟异常阶段恢复至 NORMAL，并在观察窗口结束后核查 ClickHouse 指标。</p>
      </div>
      <Button variant="outline" @click="refreshAll()">
        <RefreshCw :size="13" aria-hidden="true" />刷新
      </Button>
    </div>

    <p :class="bodyText" v-if="catalog.isPending.value" role="status">正在读取恢复条件…</p>
    <p v-else-if="catalog.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">{{ catalog.error.value.message }}</p>
    <div v-else-if="catalog.data.value" class="p-3 bg-muted border border-border-subtle rounded-md flex flex-col gap-2">
      <div class="flex flex-wrap items-center justify-between gap-2 text-xs">
        <span class="text-secondary">{{ catalog.data.value.note }}</span>
        <span v-if="catalog.data.value.source" class="font-mono text-[11px] text-foreground">
          {{ catalog.data.value.target }} · {{ catalog.data.value.source.phase }} (rev {{ catalog.data.value.source.revision }})
        </span>
      </div>
      <p v-if="!catalog.data.value.configured" :class="noticeBox({ tone: 'neutral' })">未配置模拟控制地址与凭证</p>
      <p v-else-if="!catalog.data.value.eligible" :class="noticeBox({ tone: 'neutral' })">当前任务不符合模拟恢复触发条件</p>
      <p v-else-if="catalog.data.value.source?.phase === 'NORMAL'" :class="noticeBox({ tone: 'info' })">mock-orders 已处于 NORMAL 阶段</p>
      <p v-if="blocked" :class="noticeBox({ tone: 'warning' })" role="alert">当前版本存在未决或不确定动作，已锁定重复触发</p>

      <form class="flex flex-col gap-2 pt-1" @submit.prevent="confirm">
        <div v-if="catalog.data.value.actions?.length" class="flex flex-col gap-1">
          <label :class="fieldLabel" for="remediation-action-select">选择预定义模拟预案（动作 APPLIED 不代表已恢复，选错预案将在观察窗判为 NOT_RECOVERED）</label>
          <select id="remediation-action-select" v-model="selectedAction" :class="fieldInput">
            <option v-for="opt in catalog.data.value.actions" :key="opt.code" :value="opt.code">
              {{ opt.label }} ({{ opt.code }})
            </option>
          </select>
          <p v-if="selectedOption" class="m-0 text-[11px] text-tertiary">{{ selectedOption.description }}</p>
        </div>
        <div class="flex flex-wrap items-center justify-between gap-2">
          <label :class="checkboxLabel">
            <input :class="checkboxInput" v-model="consent" type="checkbox" />确认对 mock-orders 执行所选模拟预案
          </label>
          <PendingButton type="submit" :pending="restore.isPending.value || !consent || !ready" reason="需处于非 NORMAL 模拟阶段并勾选确认">
            确认执行模拟预案
          </PendingButton>
        </div>
      </form>
    </div>
    <p v-if="restore.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">{{ restore.error.value.message }}</p>

    <div class="pt-2 border-t border-border-subtle">
      <h3 :class="subTitle" class="mt-0">动作与校验时间线</h3>

      <p :class="bodyText" v-if="actions.isPending.value || verifications.isPending.value" role="status">正在读取记录…</p>
      <p v-else-if="actions.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">{{ actions.error.value.message }}</p>
      <p v-else-if="verifications.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">{{ verifications.error.value.message }}</p>
      <div v-else-if="!timelineEntries.length" :class="emptyState">
        <ShieldCheck :size="24" aria-hidden="true" />
        <p class="m-0 text-xs">暂无模拟恢复与校验记录</p>
      </div>

      <ol v-else class="list-none p-0 m-0 flex flex-col gap-3">
        <li v-for="entry in timelineEntries" :key="entry.key" :class="itemCard()">
          <template v-if="entry.action">
            <div class="flex items-center justify-between gap-2 flex-wrap mb-1">
              <div class="flex items-center gap-2">
                <span class="text-[11px] font-mono text-tertiary">1. 动作确认</span>
                <h4 :class="itemTitle" class="m-0">{{ actionLabels[entry.action.state] }}</h4>
              </div>
              <StatusBadge :tone="actionTones[entry.action.state]" :dot="false">{{ entry.action.state }}</StatusBadge>
            </div>
            <p class="text-xs font-mono text-tertiary m-0 mb-1.5">
              {{ entry.action.action }} · {{ entry.action.target }} · {{ entry.action.actor }} · {{ formatCompactTime(entry.action.confirmedAt) }} · #{{ shortId(entry.action.id) }}
            </p>
            <p v-if="entry.action.failure" :class="noticeBox({ tone: 'danger' })">{{ entry.action.failure }}</p>

            <details v-if="entry.action.receipt" :class="[detailsBox, 'mt-1.5 pt-1.5 border-t border-border-subtle']">
              <summary :class="summaryTrigger" class="text-xs">2. 模拟回执</summary>
              <pre :class="codeBlock">{{ entry.action.receipt }}</pre>
            </details>
          </template>

          <div class="mt-2 pt-2 border-t border-border-subtle">
            <div class="flex items-center justify-between gap-2 flex-wrap mb-1.5">
              <span class="text-[11px] font-mono text-tertiary">3. 观察窗口与指标校验</span>
              <StatusBadge v-if="entry.check" :tone="checkTone(entry.check)" :dot="false">
                {{ entry.check.verdict ? verdicts[entry.check.verdict] : checkStates[entry.check.state] }}
              </StatusBadge>
            </div>

            <template v-if="entry.check">
              <p class="text-xs font-mono text-secondary m-0 mb-1">
                窗口 [{{ formatCompactTime(entry.check.start, false) }}, {{ formatCompactTime(entry.check.end, false) }}) · rev {{ entry.check.revision }}
              </p>
              <p v-if="entry.check.state === 'WAITING'" :class="noticeBox({ tone: 'info' })">
                {{ countdownLabel(entry.check.evaluateAfter) }}
              </p>
              <p v-if="entry.check.reason" class="text-xs text-foreground my-1.5">{{ entry.check.reason }}</p>

              <div class="mt-2">
                <span class="text-[11px] font-mono text-tertiary">4. 逐项指标准则对比</span>
                <CriterionResultTable :criteria="entry.check.criterionResults ?? []" />
              </div>

              <div class="flex items-center justify-end gap-2 mt-2">
                <Button
                  variant="outline"
                  :disabled="recheckingActionId === entry.check.actionId || entry.check.state === 'CHECKING'"
                  @click="recheck.mutate(entry.check.actionId)"
                >
                  <RefreshCw :size="13" aria-hidden="true" />只读重查此窗口
                </Button>
              </div>
              <p v-if="recheck.error.value && recheckErrorActionId === entry.check.actionId" role="alert" :class="noticeBox({ tone: 'danger' })" class="mt-2">
                {{ formatRecheckError(recheck.error.value) }}
              </p>

              <div class="flex flex-wrap gap-3 mt-1.5">
                <details :class="detailsBox" class="flex-1 min-w-[200px]">
                  <summary :class="summaryTrigger" class="text-xs">判定条件</summary>
                  <pre :class="codeBlock">{{ entry.check.criteria }}</pre>
                </details>
                <details v-if="entry.check.observations" :class="detailsBox" class="flex-1 min-w-[200px]">
                  <summary :class="summaryTrigger" class="text-xs">观测样本快照</summary>
                  <pre :class="codeBlock">{{ entry.check.observations }}</pre>
                </details>
              </div>
            </template>

            <p v-else-if="entry.action?.state === 'APPLIED'" :class="noticeBox({ tone: 'info' })">
              等待登记观察窗口
            </p>
            <p v-else class="text-xs text-tertiary m-0">未生成观察窗口</p>
          </div>
        </li>
      </ol>
    </div>
  </section>
</template>
