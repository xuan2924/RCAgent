<script setup lang="ts">
import StatusBadge from './StatusBadge.vue'
import { isTaskActive } from '../api/tasks'
import { computed, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { useQuery } from '@tanstack/vue-query'
import {
  CheckCircle2,
  XCircle,
  AlertCircle,
  Clock,
  ChevronRight,
  ChevronDown,
  ExternalLink,
  FileSearch,
  GitBranch,
  Terminal,
  RefreshCw,
  Layers,
} from 'lucide-vue-next'
import { agent } from '../api/agent'
import { streamConnected, useRunEventSynchronization } from '../run-event-synchronization'
import { aggregateTimelineSteps, groupTimelineItems, type TimelineStep } from '../utils/timeline'
import { formatCompactTime, shortId } from '../utils/format'
import Button from './ui/button/Button.vue'
import ReportKnowledgeImport from './ReportKnowledgeImport.vue'
import RecommendationList from './RecommendationList.vue'
import RecoveryPanel from './RecoveryPanel.vue'
import EvidenceChips from './EvidenceChips.vue'
import EvidenceInspectorCard from './EvidenceInspectorCard.vue'
import {
  itemCard,
  noticeBox,
  emptyState,
  sectionTitle,
  subTitle,
  bodyText,
  detailsBox,
  summaryTrigger,
  traceLinkChip,
} from './ui/recipes'

type RunTab = 'timeline' | 'report' | 'subagents'

const props = withDefaults(
  defineProps<{
    taskId: string
    status: string
    taskStart?: string
    taskEnd?: string
    activeTab?: RunTab
    hideTabs?: boolean
    failureTitle?: string | null
    failureDetail?: string | null
    failureHint?: string | null
  }>(),
  {
    hideTabs: false,
    failureTitle: null,
    failureDetail: null,
    failureHint: null,
  },
)

const emit = defineEmits<{
  'update:activeTab': [tab: RunTab]
  'counts': [payload: { steps: number; children: number; hasReport: boolean }]
  'open-readiness': []
}>()

const internalTab = ref<RunTab>('timeline')
const currentTab = computed<RunTab>({
  get: () => props.activeTab ?? internalTab.value,
  set: val => {
    internalTab.value = val
    emit('update:activeTab', val)
  },
})

const selectedRun = ref('')
const selectedStepId = ref('')
const activeEvidenceId = ref('')
const expandedGroups = ref<Set<string>>(new Set())
const active = computed(() => isTaskActive(props.status))

const { events, state, reconnect } = useRunEventSynchronization(() => props.taskId, () => props.status)

// Computed options: a flag read inside a refetchInterval callback is never tracked by vue-query.
const poll = computed(() => (isTaskActive(props.status) && !streamConnected(props.taskId) ? 3000 : false))

const children = useQuery(computed(() => ({
  queryKey: ['child-executions', props.taskId],
  queryFn: () => agent.children(props.taskId),
  refetchInterval: poll.value,
})))

const report = useQuery(computed(() => ({
  queryKey: ['report', props.taskId],
  queryFn: () => agent.report(props.taskId),
  refetchInterval: poll.value,
})))

const evidence = useQuery({
  queryKey: ['run-evidence', () => props.taskId, selectedRun],
  queryFn: () => agent.evidence(props.taskId, selectedRun.value),
  enabled: () => !!selectedRun.value,
})

const steps = computed<TimelineStep[]>(() => aggregateTimelineSteps(events.data.value ?? []))
const timelineItems = computed(() => groupTimelineItems(steps.value))

watch(
  [() => steps.value.length, () => children.data.value?.length ?? 0, () => !!report.data.value?.report],
  ([stepCount, childCount, hasReport]) => {
    emit('counts', { steps: stepCount, children: childCount, hasReport })
  },
  { immediate: true },
)

watch(
  () => props.taskId,
  () => {
    selectedRun.value = ''
    selectedStepId.value = ''
    activeEvidenceId.value = ''
    expandedGroups.value = new Set()
  },
)

watch(
  () => props.status,
  next => {
    if (!isTaskActive(next)) {
      void report.refetch()
      void children.refetch()
    }
  },
)

// Auto-select latest meaningful step (preferring non-empty) or report run
watch(
  [steps, () => report.data.value?.runId],
  ([stepList, reportRunId]) => {
    if (!selectedStepId.value && stepList.length) {
      const target = [...stepList].reverse().find(s => s.evidenceId && s.status === 'done') ?? stepList.at(-1)!
      selectedStepId.value = target.id
      if (!selectedRun.value) selectedRun.value = target.runId
      if (target.evidenceId && !activeEvidenceId.value) activeEvidenceId.value = target.evidenceId
    } else if (!selectedRun.value && reportRunId) {
      selectedRun.value = reportRunId
    }
  },
  { immediate: true },
)

const selectedStep = computed(() => steps.value.find(s => s.id === selectedStepId.value) ?? null)

const evidenceSourceMap = computed(() => {
  const map: Record<string, string> = {}
  for (const item of evidence.data.value ?? []) {
    map[item.id] = item.source
  }
  return map
})

const displayedEvidences = computed(() => {
  const list = evidence.data.value ?? []
  if (!activeEvidenceId.value) return list
  const focused = list.find(e => e.id === activeEvidenceId.value)
  if (!focused) return list
  return [focused, ...list.filter(e => e.id !== activeEvidenceId.value)]
})

function selectStep(step: TimelineStep) {
  selectedStepId.value = step.id
  selectedRun.value = step.runId
  activeEvidenceId.value = step.evidenceId ?? ''
}

function toggleGroup(groupId: string) {
  const next = new Set(expandedGroups.value)
  if (next.has(groupId)) next.delete(groupId)
  else next.add(groupId)
  expandedGroups.value = next
}

function openRunEvidence(runId: string) {
  if (!runId) return
  currentTab.value = 'timeline'
  selectedRun.value = runId
  activeEvidenceId.value = ''
}

function jumpToEvidence(evidenceId: string, runId?: string | null) {
  const targetRun = runId || report.data.value?.runId || selectedRun.value
  if (!targetRun) return
  currentTab.value = 'timeline'
  selectedRun.value = targetRun
  activeEvidenceId.value = evidenceId
  const matchingStep = steps.value.find(s => s.evidenceId === evidenceId)
  if (matchingStep) selectedStepId.value = matchingStep.id
}

function traceLocation(traceId: string) {
  const query: Record<string, string> = { traceId }
  if (props.taskStart) query.start = props.taskStart
  if (props.taskEnd) query.end = props.taskEnd
  return { path: '/traces', query }
}

const childStates = {
  RUNNING: '分析中',
  COMPLETED: '已完成',
  FAILED: '分析失败',
  INTERRUPTED: '已中断',
}

const streamLabels = {
  connecting: '事件流连接中',
  connected: '事件流已连接',
  reconnecting: '连接中断，正在重连；任务状态以服务器为准',
  failed: '事件连接失败；请检查登录状态后重试',
  closed: '已保存记录',
}
</script>
<template>
  <div class="flex-1 flex flex-col min-h-0">
    <div v-if="!hideTabs" class="h-10 px-4 bg-surface border-b border-border flex items-center justify-between shrink-0">
      <nav class="flex items-center gap-5 h-full" aria-label="诊断运行视图">
        <button
          type="button"
          class="h-full flex items-center gap-1.5 text-xs font-medium border-0 border-b-2 bg-transparent cursor-pointer transition-colors"
          :class="currentTab === 'timeline' ? 'border-primary text-primary' : 'border-transparent text-secondary hover:text-foreground'"
          @click="currentTab = 'timeline'"
        >
          <span>调查时间轴</span>
          <span class="px-1.5 py-0 rounded text-[11px] font-mono bg-muted-surface text-secondary">{{ steps.length }}</span>
        </button>
        <button
          type="button"
          class="h-full flex items-center gap-1.5 text-xs font-medium border-0 border-b-2 bg-transparent cursor-pointer transition-colors"
          :class="currentTab === 'report' ? 'border-primary text-primary' : 'border-transparent text-secondary hover:text-foreground'"
          @click="currentTab = 'report'"
        >
          <span>诊断报告</span>
          <span class="px-1.5 py-0 rounded text-[11px] font-mono bg-muted-surface text-secondary">
            {{ report.data.value?.report ? '已发布' : '待生成' }}
          </span>
        </button>
        <button
          type="button"
          class="h-full flex items-center gap-1.5 text-xs font-medium border-0 border-b-2 bg-transparent cursor-pointer transition-colors"
          :class="currentTab === 'subagents' ? 'border-primary text-primary' : 'border-transparent text-secondary hover:text-foreground'"
          @click="currentTab = 'subagents'"
        >
          <span>子智能体</span>
          <span class="px-1.5 py-0 rounded text-[11px] font-mono bg-muted-surface text-secondary">{{ children.data.value?.length ?? 0 }}</span>
        </button>
      </nav>
      <StatusBadge tone="neutral" :dot="false">{{ streamLabels[state] }}</StatusBadge>
    </div>

    <!-- Tab 1: Split-Pane Investigation Cockpit -->
    <section
      v-show="currentTab === 'timeline'"
      class="flex-1 flex flex-col lg:flex-row min-h-0 overflow-hidden"
      aria-label="诊断运行记录"
    >
      <!-- Left Pane: Compact Aggregated Timeline (52%) -->
      <div class="lg:w-[52%] flex-1 border-b lg:border-b-0 lg:border-r border-border bg-surface flex flex-col min-h-0">
        <div class="px-4 py-2 border-b border-border-subtle flex items-center justify-between gap-2 shrink-0 bg-muted/40">
          <div class="flex items-center gap-2 text-xs">
            <span class="font-medium text-foreground">调查轨迹</span>
            <StatusBadge tone="neutral" :dot="false">{{ streamLabels[state] }}</StatusBadge>
          </div>
          <div class="flex items-center gap-2">
            <Button v-if="state === 'failed'" variant="outline" class="h-7 text-xs" @click="reconnect()">
              <RefreshCw :size="12" aria-hidden="true" />重新连接事件流
            </Button>
            <Button
              v-if="report.data.value?.report"
              variant="outline"
              class="h-7 text-xs"
              @click="currentTab = 'report'"
            >
              查看诊断报告
            </Button>
          </div>
        </div>

        <div class="flex-1 overflow-y-auto p-4 space-y-3">
          <div
            v-if="failureTitle"
            role="alert"
            class="p-3 rounded-lg bg-danger-subtle border border-danger-border text-xs flex flex-col gap-1.5"
          >
            <div class="flex items-start justify-between gap-2 flex-wrap">
              <strong class="text-danger text-[13px]">{{ failureTitle }}</strong>
              <code v-if="failureDetail" class="font-mono text-[10px] text-danger/80 bg-surface/90 px-1.5 py-0.5 rounded border border-danger-border shrink-0">
                {{ failureDetail }}
              </code>
            </div>
            <p v-if="failureHint" class="m-0 text-secondary leading-relaxed">{{ failureHint }}</p>
            <div>
              <button
                type="button"
                class="text-xs font-medium text-primary hover:underline bg-transparent border-0 p-0 cursor-pointer"
                @click="emit('open-readiness')"
              >
                前往「观测预检」核对遥测入库 →
              </button>
            </div>
          </div>

          <p class="text-xs text-secondary" v-if="events.isPending.value" role="status">正在读取运行记录…</p>
          <div v-else-if="events.error.value" :class="noticeBox({ tone: 'danger' })" role="alert">
            <span>{{ events.error.value.message }}</span>
            <Button variant="outline" @click="events.refetch()">重试</Button>
          </div>
          <div v-else-if="!steps.length" :class="emptyState">
            <FileSearch :size="24" aria-hidden="true" />
            <p class="m-0 text-xs">{{ active ? '等待 Agent 开始调查…' : '暂无运行记录' }}</p>
          </div>

          <div v-else class="relative pl-3 space-y-1">
            <div class="absolute left-[19px] top-3 bottom-3 w-px bg-border" aria-hidden="true" />

            <template v-for="item in timelineItems" :key="item.kind === 'step' ? item.step.id : item.id">
              <!-- Single Step Item -->
              <button
                v-if="item.kind === 'step'"
                type="button"
                data-slot="timeline-step"
                class="w-full text-left relative flex items-center justify-between gap-3 px-2.5 py-2 rounded-md border transition-colors cursor-pointer group"
                :class="selectedStepId === item.step.id
                  ? 'bg-selected/70 border-primary/40 shadow-[inset_2px_0_0_0_var(--color-primary)]'
                  : 'bg-transparent border-transparent hover:bg-muted'"
                @click="selectStep(item.step)"
              >
                <div class="flex items-center gap-2.5 min-w-0">
                  <div class="relative z-10 w-4 h-4 rounded-full bg-surface flex items-center justify-center shrink-0">
                    <XCircle v-if="item.step.status === 'error'" :size="15" class="text-danger" aria-hidden="true" />
                    <AlertCircle v-else-if="item.step.status === 'empty'" :size="15" class="text-tertiary" aria-hidden="true" />
                    <Clock v-else-if="item.step.status === 'running'" :size="14" class="text-info" aria-hidden="true" />
                    <CheckCircle2 v-else :size="15" class="text-success" aria-hidden="true" />
                  </div>
                  <div class="min-w-0">
                    <div class="flex items-center gap-1.5 flex-wrap">
                      <span class="text-xs font-semibold text-foreground">{{ item.step.title }}</span>
                      <code v-if="item.step.toolName" class="text-[10px] font-mono px-1 py-0 rounded bg-muted text-tertiary border border-border-subtle">
                        {{ item.step.toolName }}
                      </code>
                    </div>
                    <div data-slot="timeline-step-summary" class="text-xs text-secondary truncate mt-0.5">
                      {{ item.step.summary }}
                    </div>
                  </div>
                </div>

                <div class="flex items-center gap-2 shrink-0">
                  <span v-if="item.step.durationLabel" class="text-[11px] font-mono text-tertiary tabular-nums">
                    {{ item.step.durationLabel }}
                  </span>
                  <time :title="item.step.startedAt" class="text-[11px] font-mono text-tertiary tabular-nums">
                    {{ formatCompactTime(item.step.startedAt) }}
                  </time>
                  <ChevronRight
                    :size="14"
                    class="transition-transform"
                    :class="selectedStepId === item.step.id ? 'text-primary translate-x-0.5' : 'text-placeholder group-hover:text-secondary'"
                    aria-hidden="true"
                  />
                </div>
              </button>

              <!-- Collapsed Empty Probe Group -->
              <div v-else class="relative space-y-1">
                <button
                  type="button"
                  data-slot="timeline-empty-group"
                  class="w-full text-left relative flex items-center justify-between gap-3 px-2.5 py-1.5 rounded-md border border-border-subtle bg-muted/50 hover:bg-muted text-secondary transition-colors cursor-pointer"
                  :aria-expanded="expandedGroups.has(item.id)"
                  @click="toggleGroup(item.id)"
                >
                  <div class="flex items-center gap-2.5 min-w-0">
                    <div class="relative z-10 w-4 h-4 rounded-full bg-surface flex items-center justify-center shrink-0">
                      <Layers :size="13" class="text-tertiary" aria-hidden="true" />
                    </div>
                    <span class="text-xs font-medium text-secondary">
                      {{ item.title }} · {{ item.count }} 项未命中
                    </span>
                    <span class="text-[11px] text-tertiary">
                      ({{ expandedGroups.has(item.id) ? '点击收起' : '点击展开' }})
                    </span>
                  </div>
                  <div class="flex items-center gap-2 shrink-0">
                    <time class="text-[11px] font-mono text-tertiary tabular-nums">{{ formatCompactTime(item.startedAt) }}</time>
                    <ChevronDown v-if="expandedGroups.has(item.id)" :size="13" class="text-tertiary" aria-hidden="true" />
                    <ChevronRight v-else :size="13" class="text-tertiary" aria-hidden="true" />
                  </div>
                </button>

                <div v-if="expandedGroups.has(item.id)" class="pl-5 space-y-0.5">
                  <button
                    v-for="subStep in item.steps"
                    :key="subStep.id"
                    type="button"
                    data-slot="timeline-step"
                    class="w-full text-left flex items-center justify-between gap-2 px-2.5 py-1.5 rounded-md border text-xs cursor-pointer transition-colors"
                    :class="selectedStepId === subStep.id ? 'bg-selected/70 border-primary/40' : 'bg-surface border-border-subtle hover:bg-muted/60'"
                    @click="selectStep(subStep)"
                  >
                    <div class="flex items-center gap-2 min-w-0">
                      <span class="font-medium text-foreground">{{ subStep.title }}</span>
                      <code v-if="subStep.toolName" class="text-[10px] font-mono text-tertiary">{{ subStep.toolName }}</code>
                    </div>
                    <span class="font-mono text-[11px] text-tertiary tabular-nums shrink-0">{{ formatCompactTime(subStep.startedAt) }}</span>
                  </button>
                </div>
              </div>
            </template>
          </div>
        </div>

        <RecoveryPanel :task-id="taskId" :status="status" @evidence="openRunEvidence($event)" />
      </div>

      <!-- Right Pane: Evidence Inspector (48%) -->
      <div class="lg:w-[48%] flex-1 bg-muted overflow-y-auto p-4 flex flex-col gap-3 min-h-[280px]">
        <div class="flex items-center justify-between gap-2">
          <div class="flex items-center gap-1.5">
            <Terminal :size="14" class="text-secondary" aria-hidden="true" />
            <h2 class="text-xs font-semibold text-secondary m-0">步骤与证据检视</h2>
          </div>
          <span v-if="selectedRun" class="font-mono text-[11px] text-tertiary" :title="selectedRun">
            run #{{ shortId(selectedRun) }}
          </span>
        </div>

        <div v-if="selectedStep" class="bg-surface border border-border rounded-lg p-3 space-y-2">
          <div class="flex items-center justify-between gap-2 flex-wrap">
            <div class="flex items-center gap-1.5">
              <span class="text-xs font-semibold text-foreground">{{ selectedStep.title }}</span>
              <code v-if="selectedStep.toolName" class="font-mono text-[10px] text-tertiary bg-muted px-1.5 py-0.5 rounded border border-border-subtle">
                {{ selectedStep.toolName }}
              </code>
            </div>
            <time class="text-[11px] font-mono text-tertiary" :title="selectedStep.startedAt">
              {{ formatCompactTime(selectedStep.startedAt) }}
            </time>
          </div>
          <p class="m-0 text-xs text-secondary">{{ selectedStep.summary }}</p>
          <details v-if="selectedStep.rawEvents.length" :class="detailsBox">
            <summary :class="summaryTrigger" class="text-[11px] text-tertiary">原始事件流 ({{ selectedStep.rawEvents.length }})</summary>
            <div class="mt-1 space-y-1">
              <div v-for="raw in selectedStep.rawEvents" :key="raw.id" class="text-[11px] font-mono text-secondary bg-muted px-2 py-1 rounded">
                [{{ raw.type }}] {{ raw.summary }}
              </div>
            </div>
          </details>
        </div>

        <template v-if="selectedRun">
          <p v-if="evidence.isPending.value" class="text-xs text-tertiary" role="status">正在读取运行证据…</p>
          <div v-else-if="evidence.error.value" :class="noticeBox({ tone: 'danger' })" role="alert">
            <span>{{ evidence.error.value.message }}</span>
            <Button variant="outline" @click="evidence.refetch()">重试</Button>
          </div>
          <div v-else-if="!displayedEvidences.length" class="bg-surface border border-border-subtle rounded-lg p-4 text-center text-xs text-tertiary">
            当前运行暂无持久化观测证据
          </div>
          <div v-else class="flex flex-col gap-2.5">
            <EvidenceInspectorCard
              v-for="item in displayedEvidences"
              :key="item.id"
              :item="item"
              :focused="activeEvidenceId === item.id"
              :open="activeEvidenceId === item.id || displayedEvidences.length === 1"
            />
          </div>
        </template>
        <div v-else class="bg-surface border border-dashed border-border rounded-lg p-6 text-center text-xs text-tertiary">
          点击左侧时间轴节点查看对应的工具参数与观测证据
        </div>
      </div>
    </section>

    <!-- Tab 2: Diagnostic Report -->
    <section
      v-show="currentTab === 'report'"
      class="flex-1 overflow-y-auto p-4 lg:p-5"
      aria-label="诊断报告"
    >
      <div class="max-w-5xl mx-auto bg-surface border border-border rounded-lg p-5 space-y-4">
        <div class="flex items-center justify-between gap-3 flex-wrap pb-3 border-b border-border-subtle">
          <h2 :class="sectionTitle">根因诊断报告</h2>
          <StatusBadge
            v-if="report.data.value?.report"
            :tone="report.data.value.report.verdict === 'CANDIDATES' ? 'info' : report.data.value.report.verdict === 'NO_ANOMALY_OBSERVED' ? 'success' : 'warning'"
            :dot="false"
          >
            {{ report.data.value.report.verdict === 'CANDIDATES' ? '候选根因' : report.data.value.report.verdict === 'NO_ANOMALY_OBSERVED' ? '未观测到异常' : '证据不足' }}
          </StatusBadge>
        </div>

        <p :class="bodyText" v-if="report.isPending.value" role="status">正在读取报告…</p>
        <div v-else-if="report.error.value" :class="noticeBox({ tone: 'danger' })" role="alert">
          <span>{{ report.error.value.message }}</span>
          <Button variant="outline" @click="report.refetch()">重试</Button>
        </div>
        <div v-else-if="!report.data.value?.report" :class="emptyState">
          <FileSearch :size="24" aria-hidden="true" />
          <p class="m-0 text-xs">{{ active ? '诊断进行中，完成后将在此发布结构化报告' : '尚无已发布报告' }}</p>
        </div>
        <template v-else>
          <div class="p-3.5 bg-muted border border-border-subtle rounded-md space-y-2">
            <p class="m-0 text-sm font-medium text-foreground leading-relaxed">{{ report.data.value.report.summary }}</p>
            <div class="flex flex-wrap items-center gap-2 pt-1">
              <Button v-if="report.data.value.runId" variant="outline" @click="openRunEvidence(report.data.value.runId)">
                查看报告引用的证据
              </Button>
              <ReportKnowledgeImport v-if="report.data.value.runId" :key="report.data.value.runId" :task-id="taskId" :run-id="report.data.value.runId" />
            </div>
          </div>

          <div>
            <h3 :class="subTitle">受影响服务</h3>
            <div v-if="report.data.value.report.affectedServices.length" class="flex flex-wrap gap-1.5">
              <span
                v-for="svc in report.data.value.report.affectedServices"
                :key="svc"
                class="px-2 py-0.5 rounded bg-muted-surface border border-border font-mono text-xs text-foreground"
              >
                {{ svc }}
              </span>
            </div>
            <p v-else class="text-xs text-tertiary m-0">暂无</p>
          </div>

          <div class="grid grid-cols-1 lg:grid-cols-2 gap-4">
            <div>
              <h3 :class="subTitle">候选原因</h3>
              <p v-if="!report.data.value.report.causes.length" class="text-xs text-tertiary m-0">暂无候选原因</p>
              <ul v-else class="list-none p-0 m-0 flex flex-col gap-2">
                <li v-for="(cause, i) in report.data.value.report.causes" :key="i" :class="itemCard()">
                  <p :class="bodyText">{{ cause.description }}</p>
                  <EvidenceChips
                    :evidence-ids="cause.evidenceIds"
                    :run-id="report.data.value.runId"
                    :sources="evidenceSourceMap"
                    label="依据："
                    @select="jumpToEvidence"
                  />
                </li>
              </ul>
            </div>

            <div>
              <h3 :class="subTitle">疑似故障源</h3>
              <p v-if="!report.data.value.report.suspectedSources?.length" class="text-xs text-tertiary m-0">暂无明确疑似故障源</p>
              <ul v-else class="list-none p-0 m-0 flex flex-col gap-2">
                <li v-for="(source, i) in report.data.value.report.suspectedSources" :key="i" :class="itemCard()">
                  <p :class="bodyText" class="font-mono font-semibold">{{ source.service }}</p>
                  <EvidenceChips
                    :evidence-ids="source.evidenceIds"
                    :run-id="report.data.value.runId"
                    :sources="evidenceSourceMap"
                    label="依据："
                    @select="jumpToEvidence"
                  />
                </li>
              </ul>
            </div>
          </div>

          <div v-if="report.data.value.report.relatedTraces?.length">
            <h3 :class="subTitle">关联调用链</h3>
            <ul class="list-none p-0 m-0 flex flex-col gap-2">
              <li v-for="(trace, i) in report.data.value.report.relatedTraces" :key="i" :class="itemCard()">
                <div class="flex items-center justify-between gap-2 flex-wrap mb-1">
                  <RouterLink
                    :to="traceLocation(trace.traceId)"
                    :class="traceLinkChip"
                    :aria-label="`查看调用链 ${trace.traceId} 瀑布图`"
                  >
                    <GitBranch :size="13" aria-hidden="true" />
                    <span>{{ trace.traceId }}</span>
                    <ExternalLink :size="12" aria-hidden="true" />
                  </RouterLink>
                  <EvidenceChips
                    :evidence-ids="trace.evidenceIds"
                    :run-id="report.data.value.runId"
                    :sources="evidenceSourceMap"
                    label="依据："
                    @select="jumpToEvidence"
                  />
                </div>
              </li>
            </ul>
          </div>

          <div>
            <h3 :class="subTitle">关键观测</h3>
            <p v-if="!report.data.value.report.observations.length" class="text-xs text-tertiary m-0">暂无关键观测</p>
            <ul v-else class="list-none p-0 m-0 flex flex-col gap-2">
              <li v-for="(observation, i) in report.data.value.report.observations" :key="i" :class="itemCard()">
                <p :class="bodyText">{{ observation.description }}</p>
                <EvidenceChips
                  :evidence-ids="observation.evidenceIds"
                  :run-id="report.data.value.runId"
                  :sources="evidenceSourceMap"
                  label="引用："
                  @select="jumpToEvidence"
                />
              </li>
            </ul>
          </div>

          <div v-if="report.data.value.report.missingData.length || report.data.value.report.uncertainties.length">
            <h3 :class="subTitle">观测缺口与不确定性</h3>
            <ul class="text-xs text-secondary pl-4 m-0 space-y-1">
              <li v-for="(item, i) in [...report.data.value.report.missingData, ...report.data.value.report.uncertainties]" :key="i">{{ item }}</li>
            </ul>
          </div>

          <RecommendationList :items="report.data.value.report.recommendations" />
        </template>
      </div>
    </section>

    <!-- Tab 3: Sub-agents -->
    <section
      v-show="currentTab === 'subagents'"
      class="flex-1 overflow-y-auto p-4 lg:p-5"
      aria-label="子角色分析"
    >
      <div class="max-w-5xl mx-auto bg-surface border border-border rounded-lg p-5 space-y-3">
        <div class="flex items-center justify-between gap-2 pb-2 border-b border-border-subtle">
          <h2 :class="sectionTitle">子智能体协同记录</h2>
          <span class="text-xs text-tertiary">共享父运行只读证据账本</span>
        </div>
        <p :class="bodyText" v-if="children.isPending.value" role="status">正在读取子角色记录…</p>
        <div v-else-if="children.error.value" :class="noticeBox({ tone: 'danger' })" role="alert">
          <span>{{ children.error.value.message }}</span>
          <Button variant="outline" @click="children.refetch()">重试</Button>
        </div>
        <div v-else-if="!children.data.value?.length" :class="emptyState">
          <FileSearch :size="24" aria-hidden="true" />
          <p class="m-0 text-xs">暂无子角色委派记录</p>
        </div>
        <div v-else class="space-y-2.5">
          <details v-for="child in children.data.value" :key="child.id" open :class="[itemCard(), detailsBox]">
            <summary :class="[summaryTrigger, 'flex items-center justify-between gap-2 flex-wrap text-xs']">
              <span class="font-semibold text-foreground">{{ child.role }}</span>
              <StatusBadge :status="child.status" :label="childStates[child.status]" />
            </summary>
            <div class="mt-2 space-y-2">
              <p :class="bodyText">{{ child.goal }}</p>
              <div class="flex flex-wrap items-center justify-between gap-2 text-[11px] font-mono text-tertiary">
                <span>child #{{ shortId(child.id) }} · run #{{ shortId(child.runId) }} · {{ formatCompactTime(child.createdAt) }}</span>
                <Button variant="outline" class="h-7 text-xs" @click="openRunEvidence(child.runId)">查看共享证据</Button>
              </div>
              <p v-if="child.failure" :class="noticeBox({ tone: 'danger' })">失败原因：{{ child.failure }}</p>
              <template v-if="child.report">
                <div class="p-3 bg-muted border border-border-subtle rounded-md space-y-2">
                  <div class="text-xs font-semibold text-foreground">子分析摘要</div>
                  <p :class="bodyText">{{ child.report.summary }}</p>
                  <ul v-if="child.report.causes.length" class="list-none p-0 m-0 flex flex-col gap-1.5">
                    <li v-for="(cause, i) in child.report.causes" :key="i">
                      <p :class="bodyText">{{ cause.description }}</p>
                      <EvidenceChips :evidence-ids="cause.evidenceIds" :run-id="child.runId" :sources="evidenceSourceMap" label="依据：" @select="jumpToEvidence" />
                    </li>
                  </ul>
                  <ul v-if="child.report.observations.length" class="list-none p-0 m-0 flex flex-col gap-1.5">
                    <li v-for="(observation, i) in child.report.observations" :key="i">
                      <p :class="bodyText">{{ observation.description }}</p>
                      <EvidenceChips :evidence-ids="observation.evidenceIds" :run-id="child.runId" :sources="evidenceSourceMap" label="依据：" @select="jumpToEvidence" />
                    </li>
                  </ul>
                  <ul v-if="child.report.missingData.length || child.report.uncertainties.length" class="text-xs text-secondary pl-4 m-0">
                    <li v-for="(item, i) in [...child.report.missingData, ...child.report.uncertainties]" :key="i">{{ item }}</li>
                  </ul>
                  <RecommendationList :items="child.report.recommendations" />
                </div>
              </template>
            </div>
          </details>
        </div>
      </div>
    </section>
  </div>
</template>
