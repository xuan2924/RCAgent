<script setup lang="ts">
import dayjs from 'dayjs'
import { computed, onScopeDispose, ref, watch } from 'vue'
import { useMutation, useQuery, useQueryClient } from '@tanstack/vue-query'
import { RefreshCw, ShieldCheck } from 'lucide-vue-next'
import {
  remediation,
  type RemediationCreateCommand,
  type RemediationDecision,
  type RemediationRequest,
  type RemediationState,
} from '../api/remediation'
import { useSession, hasRole } from '../stores/session'
import { errorText } from '../api/client'
import Button from './ui/button/Button.vue'
import PendingButton from './PendingButton.vue'
import StatusBadge from './StatusBadge.vue'
import RecoveryVerificationTimeline from './RecoveryVerificationTimeline.vue'
import {
  itemCard, noticeBox, emptyState, checkboxLabel, checkboxInput,
  sectionHeader, sectionTitle, subTitle, bodyText, codeBlock, detailsBox,
  summaryTrigger, fieldInput, fieldLabel,
} from './ui/recipes'
import { formatCompactTime, shortId } from '../utils/format'
import { newRequestId } from '../utils/uuid'

const props = defineProps<{ taskId: string }>()
const session = useSession()
const client = useQueryClient()
const consent = ref(false)
const selectedAction = ref('')
const requestId = ref(newRequestId())
const approvalConsent = ref<Record<string, boolean>>({})
const nowMs = ref(Date.now())

const catalog = useQuery({
  queryKey: ['remediation-catalog', computed(() => props.taskId)],
  queryFn: ({ signal }) => remediation.catalog(props.taskId, signal),
  retry: false,
  refetchOnWindowFocus: false,
})

const requests = useQuery<RemediationRequest[]>({
  queryKey: ['remediation-requests', computed(() => props.taskId)],
  queryFn: ({ signal }) => remediation.list(props.taskId, signal),
  retry: false,
  refetchOnWindowFocus: false,
})

const canOperate = computed(() => hasRole(session.roles, 'OPERATOR'))
const canApprove = computed(() => hasRole(session.roles, 'APPROVER'))
const options = computed(() => catalog.data.value?.actions ?? [])
const service = computed(() => catalog.data.value?.service ?? '')
const canCreate = computed(() => Boolean(catalog.data.value?.eligible && catalog.data.value.configured && canOperate.value))

const hasOpenRequest = computed(() =>
  (requests.data.value ?? []).some(item => item.state === 'PENDING' || item.state === 'APPROVED'),
)
let countdownTimer: ReturnType<typeof setInterval> | undefined
watch(hasOpenRequest, active => {
  if (countdownTimer) { clearInterval(countdownTimer); countdownTimer = undefined }
  if (active) {
    nowMs.value = Date.now()
    countdownTimer = setInterval(() => { nowMs.value = Date.now() }, 1000)
  }
}, { immediate: true })
onScopeDispose(() => { if (countdownTimer) clearInterval(countdownTimer) })

watch(options, values => {
  if (!values.some(option => option.code === selectedAction.value)) selectedAction.value = values[0]?.code ?? ''
}, { immediate: true })

watch(() => [props.taskId, catalog.data.value?.runId, catalog.data.value?.service, selectedAction.value],
  () => { consent.value = false; requestId.value = newRequestId() }, { flush: 'sync' })

const create = useMutation({
  mutationFn: (input: RemediationCreateCommand) => remediation.create(props.taskId, input),
  onSuccess: () => { consent.value = false; requestId.value = newRequestId() },
  onSettled: () => client.invalidateQueries({ queryKey: ['remediation-requests', props.taskId] }),
})

const decide = useMutation({
  mutationFn: (input: { id: string; decision: 'APPROVE' | 'REJECT'; fingerprint: string }) =>
    remediation.decide(props.taskId, input.id, { decision: input.decision, fingerprint: input.fingerprint } satisfies RemediationDecision),
  onSettled: (_data, _error, input) => {
    approvalConsent.value[input.id] = false
    void client.invalidateQueries({ queryKey: ['remediation-requests', props.taskId] })
    void client.invalidateQueries({ queryKey: ['remediation-catalog', props.taskId] })
  },
})

const dispatch = useMutation({
  mutationFn: (id: string) => remediation.dispatch(props.taskId, id),
  onSettled: () => client.invalidateQueries({ queryKey: ['remediation-requests', props.taskId] }),
})

function submit() {
  const code = selectedAction.value
  if (!code || !canCreate.value || !consent.value) return
  create.mutate({ requestId: requestId.value, action: code, parameters: { service: service.value } })
}

function decideOn(request: RemediationRequest, decision: 'APPROVE' | 'REJECT') {
  if (!request.id || !request.fingerprint || !approvalConsent.value[request.id]) return
  decide.mutate({ id: request.id, decision, fingerprint: request.fingerprint })
}

function isSelf(request: RemediationRequest) {
  return Boolean(session.username) && session.username === request.requestedBy
}

function deadlineLabel(request: RemediationRequest) {
  const target = dayjs(request.deadlineAt ?? '')
  if (!target.isValid()) return '-'
  const diff = Math.ceil((target.valueOf() - nowMs.value) / 1000)
  return diff > 0 ? `剩余 ${diff} 秒` : '已过期'
}

const stateLabels: Record<RemediationState, string> = {
  PENDING: '待审批',
  APPROVED: '已批准待下发',
  REJECTED: '已拒绝',
  EXPIRED: '已过期',
  CONSUMED: '下发中',
  DISPATCHED: '已下发',
  UNCERTAIN: '结果不确定',
  FAILED: '下发失败',
}
const stateTones: Record<RemediationState, 'warning' | 'info' | 'danger' | 'neutral' | 'success'> = {
  PENDING: 'warning',
  APPROVED: 'info',
  REJECTED: 'danger',
  EXPIRED: 'neutral',
  CONSUMED: 'info',
  DISPATCHED: 'success',
  UNCERTAIN: 'danger',
  FAILED: 'danger',
}
function label(request: RemediationRequest) {
  return stateLabels[(request.state ?? '') as RemediationState] ?? request.state ?? '-'
}
function tone(request: RemediationRequest): 'danger' | 'success' | 'warning' | 'info' | 'neutral' | 'default' {
  return stateTones[(request.state ?? '') as RemediationState] ?? 'default'
}
function refresh() {
  void catalog.refetch()
  void requests.refetch()
}
</script>

<template>
  <section class="bg-surface border border-border rounded-lg p-4 flex flex-col gap-3" aria-label="处突审批台">
    <div :class="sectionHeader" class="mb-0">
      <div>
        <h2 :class="sectionTitle">处突审批台</h2>
        <p class="m-0 mt-0.5 text-xs text-tertiary">
          双人审批：OPERATOR 发起申请，APPROVER 核对 SHA-256 指纹后决定；审批通过后由 ActionDispatcher 向外部系统下发一次。回执只代表动作被接收，不代表故障已恢复。
        </p>
      </div>
      <Button variant="outline" @click="refresh()">
        <RefreshCw :size="13" aria-hidden="true" />刷新
      </Button>
    </div>

    <p :class="bodyText" v-if="catalog.isPending.value" role="status">正在读取处突审批条件…</p>
    <p v-else-if="errorText(catalog.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })">{{ errorText(catalog.error.value) }}</p>
    <div v-else-if="catalog.data.value" class="p-3 bg-muted border border-border-subtle rounded-md flex flex-col gap-2">
      <p v-if="!catalog.data.value.eligible" :class="noticeBox({ tone: 'neutral' })">仅已发布报告的任务可发起处突申请</p>
      <p v-else-if="!catalog.data.value.configured" :class="noticeBox({ tone: 'neutral' })">未配置动作下发端点（ActionDispatcher）</p>
      <p v-else-if="!canOperate" :class="noticeBox({ tone: 'neutral' })">当前账号无 OPERATOR 权限，可查看申请与下发状态</p>

      <form v-if="canCreate" class="flex flex-col gap-2 pt-1" aria-label="发起处突申请" @submit.prevent="submit">
        <label :class="fieldLabel" for="remediation-action-select">选择预定义处突动作（目标服务：{{ service }}）</label>
        <select id="remediation-action-select" v-model="selectedAction" :class="fieldInput">
          <option v-for="option in options" :key="option.code" :value="option.code">
            {{ option.label }} ({{ option.code }})
          </option>
        </select>
        <p v-if="options.find(option => option.code === selectedAction)?.description" class="m-0 text-[11px] text-tertiary">
          {{ options.find(option => option.code === selectedAction)?.description }}
        </p>
        <div class="flex flex-wrap items-center justify-between gap-2">
          <label :class="checkboxLabel">
            <input :class="checkboxInput" v-model="consent" type="checkbox" />确认发起针对 {{ service }} 的处突申请
          </label>
          <PendingButton type="submit" :pending="create.isPending.value || !consent || !selectedAction" reason="需选择动作并勾选确认">
            发起处突申请
          </PendingButton>
        </div>
      </form>
    </div>
    <p v-if="errorText(create.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })">{{ errorText(create.error.value) }}</p>

    <div class="pt-2 border-t border-border-subtle">
      <h3 :class="subTitle" class="mt-0">申请与下发记录</h3>
      <p :class="bodyText" v-if="requests.isPending.value" role="status">正在读取处突申请…</p>
      <p v-else-if="errorText(requests.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })">{{ errorText(requests.error.value) }}</p>
      <div v-else-if="!(requests.data.value ?? []).length" :class="emptyState">
        <ShieldCheck :size="24" aria-hidden="true" />
        <p class="m-0 text-xs">暂无处突申请</p>
      </div>

      <ol v-else class="list-none p-0 m-0 flex flex-col gap-3">
        <li v-for="request in requests.data.value" :key="request.id" :class="itemCard()">
          <div class="flex items-center justify-between gap-2 flex-wrap mb-1">
            <div class="flex items-center gap-2">
              <h4 class="m-0 text-xs font-semibold text-foreground">{{ request.action }}</h4>
              <StatusBadge :tone="tone(request)" :dot="false">{{ label(request) }} · {{ request.state }}</StatusBadge>
            </div>
            <span class="text-[11px] font-mono text-tertiary">#{{ shortId(request.id) }}</span>
          </div>
          <p class="text-xs font-mono text-tertiary m-0 mb-1.5">
            {{ (request.parameters as { service?: string })?.service ?? service }} · 申请人 {{ request.requestedBy }} · 审批人 {{ request.decidedBy || '-' }} · 截止 {{ formatCompactTime(request.deadlineAt ?? '') }}（{{ deadlineLabel(request) }}）
          </p>

          <div class="flex flex-col gap-1">
            <span class="text-[11px] font-mono text-tertiary">动作参数</span>
            <pre :class="codeBlock">{{ JSON.stringify(request.parameters ?? {}, null, 2) }}</pre>
            <span class="text-[11px] font-mono text-tertiary">SHA-256 指纹（审批绑定）</span>
            <code class="font-mono text-[11px] wrap-anywhere text-foreground bg-muted border border-border-subtle rounded px-2 py-1">{{ request.fingerprint }}</code>
          </div>

          <p v-if="request.failure" :class="noticeBox({ tone: 'danger' })">{{ request.failure }}</p>
          <p v-if="request.state === 'UNCERTAIN'" :class="noticeBox({ tone: 'warning' })">
            下发结果不确定，保留状态供人工核对，系统不会自动重放。
          </p>

          <details v-if="request.receipt" :class="detailsBox" class="mt-1.5 pt-1.5 border-t border-border-subtle">
            <summary :class="summaryTrigger" class="text-xs">外部系统回执</summary>
            <pre :class="codeBlock">{{ request.receipt }}</pre>
          </details>

          <RecoveryVerificationTimeline
            v-if="request.state === 'DISPATCHED' && request.id"
            :task-id="taskId"
            :request-id="request.id"
          />

          <div v-if="request.state === 'APPROVED' && canApprove" class="flex items-center justify-end gap-2 mt-2">
            <PendingButton :pending="dispatch.isPending.value" reason="正在下发" @click="dispatch.mutate(request.id ?? '')">
              立即下发
            </PendingButton>
          </div>

          <div v-else-if="request.state === 'PENDING' && canApprove" class="mt-2 pt-2 border-t border-border-subtle">
            <p v-if="isSelf(request)" :class="noticeBox({ tone: 'warning' })">审批人不能是申请人本人，请由另一位 APPROVER 审批。</p>
            <template v-else>
              <label :class="checkboxLabel">
                <input :class="checkboxInput" v-model="approvalConsent[request.id ?? '']" type="checkbox" />
                我确认按上述 SHA-256 指纹审批，审批后动作参数不可更改
              </label>
              <div class="flex items-center justify-end gap-2 mt-2">
                <Button variant="outline" :disabled="!approvalConsent[request.id ?? ''] || decide.isPending.value" @click="decideOn(request, 'REJECT')">拒绝申请</Button>
                <PendingButton :pending="!approvalConsent[request.id ?? ''] || decide.isPending.value" reason="需核对指纹并勾选确认" @click="decideOn(request, 'APPROVE')">
                  审批通过
                </PendingButton>
              </div>
            </template>
          </div>
        </li>
      </ol>
      <p v-if="errorText(decide.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })">{{ errorText(decide.error.value) }}</p>
      <p v-if="errorText(dispatch.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })">{{ errorText(dispatch.error.value) }}</p>
    </div>
  </section>
</template>
