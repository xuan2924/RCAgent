<script setup lang="ts">
import dayjs from 'dayjs'
import { isTraceId, traceIdPattern, traceIdMessage } from '../../shared/observability/trace-id'
import DataTable from '../../shared/ui/DataTable.vue'
import { computed, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { useQuery } from '@tanstack/vue-query'
import { Network, Search, X, ArrowRight, ChevronRight, ChevronLeft } from 'lucide-vue-next'
import { queryCorrelation, queryTopology, relationLabels, type CorrelationQuery, type ServiceEdge } from './api'
import type { MetricKind } from '../metrics/api'
import { traceWarning } from '../traces/api'
import { useObservationQuery, queryText, useObservationWindow } from '../../shared/observability/observation-navigation'
import TopologyChart from './TopologyChart.vue'
import VirtualList from '../../shared/ui/VirtualList.vue'
import { errorText } from '../../shared/api/client'
import MetricChart from '../metrics/MetricChart.vue'
import SamplingNoticeChip from '../../shared/observability/SamplingNoticeChip.vue'
import Button from '../../shared/ui/button/Button.vue'
import PendingButton from '../../shared/ui/PendingButton.vue'
import TimeRangePicker from '../../shared/observability/TimeRangePicker.vue'
import StatusBadge from '../../shared/ui/StatusBadge.vue'
import ServiceDiscoveryBar from '../../shared/observability/ServiceDiscoveryBar.vue'
import MetricDiscoveryBar from '../metrics/MetricDiscoveryBar.vue'
import ObservabilityToolbar from '../../shared/observability/ObservabilityToolbar.vue'
import MoreFiltersPopover from '../../shared/observability/MoreFiltersPopover.vue'
import type { DiscoveredMetric } from '../../shared/observability/discovery'
import { useMetricDiscovery, useServiceDiscovery } from '../../shared/observability/use-discovery'
import { parseLogPayload } from '../logs/log-parser'
import { computeMetricKpis, formatMetricNumber, type CounterViewMode } from '../metrics/metric-points'
import { formatCompactTime, formatCompactWindow, shortId, toLocalDateTimeInput } from '../../shared/utils/format'
import { noticeBox, emptyState, fieldInput, fieldLabel, detailsBox, summaryTrigger } from '../../shared/ui/recipes'

type EvidenceTab = 'linked-logs' | 'context-logs' | 'metrics'
const SAMPLE_PAGE_SIZE = 20

const service = ref(''), instance = ref(''), traceId = ref(''), metricName = ref(''), start = ref(''), end = ref(''), validation = ref('')
const timeWindow = useObservationWindow(start, end)
const windowNotice = ref('')
const metricKind = ref<MetricKind>('GAUGE'), submitted = ref<CorrelationQuery | null>(null)
const evidenceTab = ref<EvidenceTab>('linked-logs')
const activeNodeFilter = ref<string | null>(null)
const selectedEdge = ref<ServiceEdge | null>(null)
const counterMode = ref<CounterViewMode>('RATE')
const samplePage = ref(1)

const topologyScope = computed(() => submitted.value ? { service: submitted.value.service, instance: submitted.value.instance, start: submitted.value.start, end: submitted.value.end } : null)
const evidence = useQuery({ queryKey: ['correlation', submitted], queryFn: ({ signal }) => queryCorrelation(submitted.value!, signal), enabled: computed(() => submitted.value !== null) })
const topology = useQuery({ queryKey: ['topology', topologyScope], queryFn: ({ signal }) => queryTopology(topologyScope.value!, signal), enabled: computed(() => topologyScope.value !== null) })

const secondaryFilterCount = computed(() =>
  (instance.value.trim() ? 1 : 0) + (traceId.value.trim() ? 1 : 0) + (metricKind.value !== 'GAUGE' ? 1 : 0),
)

watch(useObservationQuery(), query => {
  validation.value = ''
  windowNotice.value = query.windowRounded === '1' ? '原纳秒窗口已向外对齐至毫秒上下文边界' : ''
  service.value = queryText(query.service); instance.value = queryText(query.instance); traceId.value = queryText(query.traceId)
  metricName.value = queryText(query.metricName); metricKind.value = query.metricKind === 'COUNTER' ? 'COUNTER' : 'GAUGE'
  timeWindow.restore(query.start, query.end)
  activeNodeFilter.value = null
  selectedEdge.value = null
  if (query.traceId !== undefined && !isTraceId(traceId.value)) { submitted.value = null; validation.value = traceIdMessage; return }
  if (dayjs(queryText(query.end)).diff(dayjs(queryText(query.start))) > 86400000) {
    submitted.value = null; validation.value = '对齐后的窗口超过 24 小时，请调整范围（未自动截断）'
  } else if (!timeWindow.resolve() && (query.start || query.end)) {
    submitted.value = null; validation.value = '时间范围须递增且不超过 24 小时'
  } else if (service.value && queryText(query.start) && queryText(query.end)) submitted.value = { service: service.value, instance: instance.value, traceId: traceId.value || undefined, metricName: metricName.value || undefined, metricKind: metricKind.value, start: queryText(query.start), end: queryText(query.end) }
  else submitted.value = null
}, { immediate: true })

const discoveryEnabled = computed(() => !validation.value)
const serviceDiscovery = useServiceDiscovery(start, end, discoveryEnabled)
const metricDiscovery = useMetricDiscovery(service, start, end, serviceDiscovery.window, discoveryEnabled)

function ensureDefaultWindow() {
  if (start.value && end.value) return
  const now = Date.now()
  start.value = toLocalDateTimeInput(now - 3600_000, true)
  end.value = toLocalDateTimeInput(now, true)
}

function quickInspect(svc: string, metric = '', kind: MetricKind = 'GAUGE') {
  service.value = svc
  if (metric) {
    metricName.value = metric
    metricKind.value = kind
  }
  ensureDefaultWindow()
  search()
}

function selectDiscoveredMetric(metric: DiscoveredMetric) {
  metricName.value = metric.name
  metricKind.value = metric.kind
  ensureDefaultWindow()
  if (service.value.trim()) search()
}

function search() {
  const window = timeWindow.resolve()
  validation.value = ''
  if (traceId.value && !isTraceId(traceId.value)) { validation.value = traceIdMessage; return }
  if (!window) {
    validation.value = '时间范围须递增且不超过 24 小时'
    return
  }
  activeNodeFilter.value = null
  selectedEdge.value = null
  samplePage.value = 1
  const next: CorrelationQuery = {
    service: service.value,
    instance: instance.value,
    traceId: traceId.value || undefined,
    metricName: metricName.value || undefined,
    metricKind: metricKind.value,
    ...window,
  }
  if (JSON.stringify(next) === JSON.stringify(submitted.value)) { void evidence.refetch(); void topology.refetch() }
  else submitted.value = next
}

function inspect(target: string) {
  if (!submitted.value) return
  validation.value = ''; service.value = target; instance.value = ''
  activeNodeFilter.value = null
  selectedEdge.value = null
  samplePage.value = 1
  timeWindow.restore(submitted.value.start, submitted.value.end)
  submitted.value = { ...submitted.value, service: target, instance: undefined }
}

function onGraphSelectNode(target: string) {
  selectedEdge.value = null
  activeNodeFilter.value = activeNodeFilter.value === target ? null : target
}

function onGraphSelectEdge(edge: ServiceEdge) {
  activeNodeFilter.value = null
  const key = `${edge.source}->${edge.target}`
  const currentKey = selectedEdge.value ? `${selectedEdge.value.source}->${selectedEdge.value.target}` : null
  selectedEdge.value = currentKey === key ? null : edge
}

function clearGraphSelection() {
  activeNodeFilter.value = null
  selectedEdge.value = null
}

const activeEdgeKey = computed(() =>
  selectedEdge.value ? `${selectedEdge.value.source}->${selectedEdge.value.target}` : null,
)

const edgeTraceIdSet = computed(() => {
  if (!selectedEdge.value) return new Set<string>()
  return new Set(selectedEdge.value.examples.map(e => e.traceId))
})

const parsedLinkedLogs = computed(() => {
  const rows = evidence.data.value?.linkedLogs.page?.rows ?? []
  return rows.map(log => ({ log, parsed: parseLogPayload(log) }))
})

const filteredLinkedLogs = computed(() => {
  const list = parsedLinkedLogs.value
  if (activeNodeFilter.value) {
    return list.filter(item => item.log.service === activeNodeFilter.value)
  }
  if (selectedEdge.value) {
    return list.filter(item =>
      item.log.service === selectedEdge.value!.source ||
      item.log.service === selectedEdge.value!.target ||
      (item.log.traceId && edgeTraceIdSet.value.has(item.log.traceId)),
    )
  }
  return list
})

const parsedContextLogs = computed(() => {
  const list = evidence.data.value?.timeContext ?? []
  return list.map(item => ({ ...item, parsed: parseLogPayload(item.entry) }))
})

const filteredContextLogs = computed(() => {
  const list = parsedContextLogs.value
  if (activeNodeFilter.value) {
    return list.filter(item => item.entry.service === activeNodeFilter.value)
  }
  if (selectedEdge.value) {
    return list.filter(item =>
      item.entry.service === selectedEdge.value!.source ||
      item.entry.service === selectedEdge.value!.target ||
      (item.entry.traceId && edgeTraceIdSet.value.has(item.entry.traceId)),
    )
  }
  return list
})

const filteredMetricSeries = computed(() => {
  const list = evidence.data.value?.metrics.result?.series ?? []
  if (activeNodeFilter.value) {
    const matched = list.filter(s => s.identity.service === activeNodeFilter.value)
    return matched.length ? matched : []
  }
  return list
})

const restrictions: Record<string, string> = {
  TRACE_SELECTION_TRUNCATED: '候选 Trace 已截断',
  SPAN_SELECTION_TRUNCATED: 'Span 版本已截断',
  SELECTED_TRACES_MISSING: '部分候选 Trace 未返回观测',
}

const topologyBoundaryDetails = computed(() => {
  const data = topology.data.value
  if (!data) return []
  const items: string[] = []
  if (windowNotice.value) items.push(windowNotice.value)
  if (data.traceCoverage?.notice) items.push(data.traceCoverage.notice)
  if (data.completeness === 'INCOMPLETE') items.push('当前拓扑存在缺失、异常或截断')
  for (const code of data.restrictions ?? []) items.push(restrictions[code] ?? '查询范围受限')
  return items
})

const linkedLogCount = computed(() => filteredLinkedLogs.value.length)
const contextLogCount = computed(() => filteredContextLogs.value.length)
const metricSeriesCount = computed(() => filteredMetricSeries.value.length)
</script>
<template>
  <div class="flex-1 flex flex-col min-w-0">
    <ObservabilityToolbar title="关联证据与服务拓扑">
      <form class="flex flex-wrap items-center gap-2 flex-1 min-w-0" @submit.prevent="search">
        <input v-model="service" required maxlength="128" aria-label="服务" placeholder="服务名 *" class="w-36 shrink-0" :class="fieldInput" />
        <input v-model="metricName" maxlength="128" aria-label="指标名称" placeholder="关联指标名（可选）" class="flex-1 min-w-[150px] max-w-xs font-mono" :class="fieldInput" />
        <TimeRangePicker v-model:start="start" v-model:end="end" step="0.001" />

        <MoreFiltersPopover :active-count="secondaryFilterCount">
          <div class="space-y-2.5">
            <label :class="fieldLabel">
              实例（可选）
              <input v-model="instance" maxlength="128" aria-label="实例（可选）" placeholder="实例过滤" :class="fieldInput" />
            </label>
            <label :class="fieldLabel">
              关联 Trace ID（32 位十六进制）
              <input v-model="traceId" maxlength="32" :pattern="traceIdPattern" aria-label="Trace ID" placeholder="关联同链路日志" class="font-mono" :class="fieldInput" />
            </label>
            <label :class="fieldLabel">
              指标类型
              <select v-model="metricKind" aria-label="指标类型" :class="fieldInput">
                <option value="GAUGE">GAUGE (瞬时)</option>
                <option value="COUNTER">COUNTER (累计)</option>
              </select>
            </label>
          </div>
        </MoreFiltersPopover>

        <PendingButton :pending="evidence.isFetching.value || topology.isFetching.value" reason="正在查询" type="submit">
          <Search :size="13" aria-hidden="true" />查询
        </PendingButton>
      </form>

      <template #subbar>
        <div class="w-full flex flex-wrap items-center gap-x-4 gap-y-1">
          <ServiceDiscoveryBar
            class="flex-1 min-w-[260px]"
            :services="serviceDiscovery.services.value"
            :selected="service"
            :loading="serviceDiscovery.isFetching.value"
            :error="serviceDiscovery.error.value"
            :truncated="serviceDiscovery.truncated.value"
            :window-valid="serviceDiscovery.window.value !== null"
            :using-default-window="serviceDiscovery.usingDefaultWindow.value"
            @select="quickInspect($event)"
            @refresh="serviceDiscovery.refresh()"
          />
          <MetricDiscoveryBar
            v-if="metricDiscovery.validService.value"
            class="flex-1 min-w-[280px]"
            :service="metricDiscovery.validService.value"
            :metrics="metricDiscovery.metrics.value"
            :selected-name="metricName"
            :loading="metricDiscovery.isFetching.value"
            :error="metricDiscovery.error.value"
            :truncated="metricDiscovery.truncated.value"
            :window-valid="metricDiscovery.window.value !== null"
            @select="selectDiscoveredMetric($event)"
            @refresh="metricDiscovery.refresh()"
          />
        </div>
        <p v-if="validation" role="alert" :class="noticeBox({ tone: 'danger' })" class="w-full m-0">{{ validation }}</p>
      </template>
    </ObservabilityToolbar>

    <div class="flex-1 flex flex-col">
      <!-- Top Topology Canvas Stage -->
      <section
        class="relative bg-muted [background-image:radial-gradient(var(--color-input-border)_1px,transparent_1px)] [background-size:18px_18px] border-b border-border flex flex-col"
        aria-live="polite"
      >
        <div class="px-4 py-2 bg-surface/95 backdrop-blur-sm border-b border-border flex items-center justify-between gap-2 flex-wrap z-20">
          <div class="flex items-center gap-2 text-xs flex-wrap">
            <h2 class="m-0 font-semibold text-foreground">
              依赖拓扑{{ submitted ? ` · ${submitted.service}` : '' }}
            </h2>
            <span v-if="topology.data.value" class="font-mono text-[11px] text-tertiary" :title="`${topology.data.value.start} → ${topology.data.value.end}`">
              {{ formatCompactWindow(topology.data.value.start, topology.data.value.end) }}
            </span>

            <div
              v-if="activeNodeFilter"
              class="inline-flex items-center gap-1.5 px-2 py-0.5 rounded bg-selected border border-badge-border text-[11px] text-primary font-medium"
            >
              <span>筛选节点：{{ activeNodeFilter }}</span>
              <button
                v-if="submitted && activeNodeFilter !== submitted.service"
                type="button"
                class="underline bg-transparent border-0 p-0 text-[11px] text-primary cursor-pointer"
                @click="inspect(activeNodeFilter)"
              >
                设为中心视角
              </button>
              <button
                type="button"
                class="text-primary hover:text-foreground bg-transparent border-0 p-0 cursor-pointer"
                aria-label="清除节点筛选"
                @click="clearGraphSelection"
              >
                <X :size="11" aria-hidden="true" />
              </button>
            </div>

            <div
              v-else-if="selectedEdge"
              class="inline-flex items-center gap-1.5 px-2 py-0.5 rounded bg-selected border border-badge-border text-[11px] text-primary font-medium"
            >
              <span>调用边：{{ selectedEdge.source }} → {{ selectedEdge.target }} ({{ selectedEdge.observedRelations }} 次)</span>
              <button
                type="button"
                class="text-primary hover:text-foreground bg-transparent border-0 p-0 cursor-pointer"
                aria-label="清除调用边筛选"
                @click="clearGraphSelection"
              >
                <X :size="11" aria-hidden="true" />
              </button>
            </div>
          </div>

          <SamplingNoticeChip
            v-if="topologyBoundaryDetails.length"
            :label="topology.data.value?.completeness === 'INCOMPLETE' ? '采样/拓扑受限' : '采样边界'"
            :tone="topology.data.value?.completeness === 'INCOMPLETE' ? 'warning' : 'info'"
            :details="topologyBoundaryDetails"
          />
        </div>

        <div v-if="!submitted" class="p-8 flex items-center justify-center">
          <div :class="emptyState" class="bg-surface/95 max-w-md w-full">
            <Network :size="26" aria-hidden="true" />
            <p class="m-0 text-xs">选择上方已发现的服务查看跨服务调用拓扑与关联遥测信号</p>
          </div>
        </div>

        <template v-else>
          <p class="p-4 m-0 text-xs text-secondary" v-if="topology.isFetching.value" role="status">正在计算服务依赖…</p>
          <div v-else-if="errorText(topology.error.value)" class="p-4" role="alert">
            <div :class="noticeBox({ tone: 'danger' })">
              <span>{{ errorText(topology.error.value) }}</span>
              <Button variant="outline" @click="topology.refetch()">重试拓扑</Button>
            </div>
          </div>
          <template v-else-if="topology.data.value">
            <div v-if="!topology.data.value.nodes.length" class="p-8 flex items-center justify-center">
              <div :class="emptyState" class="bg-surface/95 max-w-md w-full">
                <Network :size="24" aria-hidden="true" />
                <p class="m-0 text-xs">当前窗口暂无可用拓扑观测</p>
              </div>
            </div>
            <div v-else class="flex flex-col">
              <TopologyChart
                :topology="topology.data.value"
                :selected-service="submitted.service"
                :active-node-filter="activeNodeFilter"
                :active-edge-key="activeEdgeKey"
                @select="onGraphSelectNode"
                @select-edge="onGraphSelectEdge"
              />

              <!-- Selected Edge Example Traces Bar -->
              <div
                v-if="selectedEdge"
                class="px-4 py-2 bg-selected/40 border-t border-badge-border flex flex-wrap items-center justify-between gap-2 text-xs"
              >
                <div class="flex items-center gap-2 font-mono">
                  <span class="font-semibold text-foreground">{{ selectedEdge.source }}</span>
                  <ArrowRight :size="12" class="text-primary" aria-hidden="true" />
                  <span class="font-semibold text-foreground">{{ selectedEdge.target }}</span>
                  <span class="text-secondary">· {{ selectedEdge.observedRelations }} 次调用</span>
                  <span v-if="selectedEdge.errorRelations > 0" class="text-danger font-semibold">
                    · {{ selectedEdge.errorRelations }} 次异常
                  </span>
                </div>
                <div v-if="selectedEdge.examples.length" class="flex flex-wrap items-center gap-1.5">
                  <span class="text-[11px] text-tertiary">样本 Trace：</span>
                  <RouterLink
                    v-for="example in selectedEdge.examples.slice(0, 4)"
                    :key="`${example.traceId}:${example.spanId}`"
                    class="px-1.5 py-0.5 rounded bg-surface border border-border-subtle font-mono text-[11px] text-primary hover:border-primary no-underline"
                    :to="{ path: '/traces', query: { traceId: example.traceId, start: topology.data.value.start, end: topology.data.value.end } }"
                  >
                    {{ shortId(example.traceId) }}
                  </RouterLink>
                </div>
              </div>

              <!-- Quick Pivot Nodes & Topology Issues Strip -->
              <div class="px-4 py-2 bg-surface/95 border-t border-border flex flex-wrap items-center justify-between gap-2">
                <div class="flex flex-wrap items-center gap-1.5">
                  <span class="text-[11px] text-tertiary mr-1">切换观察中心：</span>
                  <button
                    v-for="node in topology.data.value.nodes"
                    :key="node.service"
                    type="button"
                    class="inline-flex items-center gap-1.5 px-2 py-0.5 rounded border text-xs font-mono cursor-pointer transition-colors"
                    :class="node.service === submitted.service ? 'border-primary bg-selected text-primary font-semibold' : 'border-border bg-surface text-foreground hover:bg-muted'"
                    @click="inspect(node.service)"
                  >
                    <span>{{ node.service }}</span>
                    <span class="text-[11px] text-tertiary">Span {{ node.observedSpans }}</span>
                    <StatusBadge v-if="node.errorSpans > 0" status="ERROR" :label="`ERR ${node.errorSpans}`" />
                  </button>
                </div>

                <div v-if="topology.data.value.issues.length" class="flex flex-wrap gap-1.5">
                  <details v-for="issue in topology.data.value.issues" :key="issue.traceId" :class="detailsBox" class="text-xs border border-warning-border rounded px-2 py-0.5 bg-warning-subtle/40">
                    <summary :class="summaryTrigger" class="font-mono text-[11px] text-warning">
                      链路限制 #{{ shortId(issue.traceId) }}
                    </summary>
                    <ul class="m-0 mt-1 pl-4 text-[11px] text-secondary">
                      <li v-for="warning in issue.warnings" :key="warning">{{ traceWarning(warning) }}</li>
                    </ul>
                  </details>
                </div>
              </div>
            </div>
          </template>
        </template>
      </section>

      <!-- Bottom Linked Signals Section -->
      <section v-if="submitted" class="flex-1 bg-surface flex flex-col min-h-[260px]" aria-live="polite">
        <div class="h-10 px-4 border-b border-border flex items-center justify-between gap-4 shrink-0 bg-surface">
          <nav class="flex items-center gap-5 h-full" aria-label="关联观测分类">
            <button
              type="button"
              class="h-full flex items-center gap-1.5 text-xs font-medium border-0 border-b-2 bg-transparent cursor-pointer"
              :class="evidenceTab === 'linked-logs' ? 'border-primary text-primary' : 'border-transparent text-secondary hover:text-foreground'"
              @click="evidenceTab = 'linked-logs'"
            >
              <span>Trace 关联日志</span>
              <span class="px-1.5 rounded text-[11px] font-mono bg-muted-surface text-secondary">{{ linkedLogCount }}</span>
            </button>
            <button
              type="button"
              class="h-full flex items-center gap-1.5 text-xs font-medium border-0 border-b-2 bg-transparent cursor-pointer"
              :class="evidenceTab === 'context-logs' ? 'border-primary text-primary' : 'border-transparent text-secondary hover:text-foreground'"
              @click="evidenceTab = 'context-logs'"
            >
              <span>时间上下文日志</span>
              <span class="px-1.5 rounded text-[11px] font-mono bg-muted-surface text-secondary">{{ contextLogCount }}</span>
            </button>
            <button
              type="button"
              class="h-full flex items-center gap-1.5 text-xs font-medium border-0 border-b-2 bg-transparent cursor-pointer"
              :class="evidenceTab === 'metrics' ? 'border-primary text-primary' : 'border-transparent text-secondary hover:text-foreground'"
              @click="evidenceTab = 'metrics'"
            >
              <span>关联指标</span>
              <span class="px-1.5 rounded text-[11px] font-mono bg-muted-surface text-secondary">{{ metricSeriesCount }}</span>
            </button>
          </nav>
          <span class="text-xs font-mono text-tertiary">
            {{ activeNodeFilter ? `过滤：${activeNodeFilter}` : (selectedEdge ? `过滤：${selectedEdge.source} → ${selectedEdge.target}` : submitted.service) }}
          </span>
        </div>

        <div class="p-4 flex-1">
          <p class="m-0 text-xs text-secondary" v-if="evidence.isFetching.value" role="status">正在查询关联观测…</p>
          <div v-else-if="errorText(evidence.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })">
            <span>{{ errorText(evidence.error.value) }}</span>
            <Button variant="outline" @click="evidence.refetch()">重试</Button>
          </div>
          <template v-else-if="evidence.data.value">
            <!-- Tab 1: Linked Logs -->
            <div v-if="evidenceTab === 'linked-logs'">
              <p v-if="evidence.data.value.linkedLogs.state === 'NOT_REQUESTED'" class="text-xs text-tertiary m-0">
                未指定 Trace ID（请在顶部「更多筛选」填写 Trace ID 以关联同链路日志）
              </p>
              <div v-else-if="!filteredLinkedLogs.length" class="space-y-2">
                <p class="text-xs text-tertiary m-0">
                  {{ activeNodeFilter ? `当前检索结果中暂无属于 ${activeNodeFilter} 的同链路日志` : '未检索到匹配该 Trace ID 的日志' }}
                </p>
                <Button v-if="activeNodeFilter && activeNodeFilter !== submitted.service" variant="outline" class="h-7 text-xs" @click="inspect(activeNodeFilter)">
                  以 {{ activeNodeFilter }} 为中心重新查询
                </Button>
              </div>
              <VirtualList
                v-else
                :items="filteredLinkedLogs"
                :estimate-size="64"
                :item-key="item => `${item.log.service}:${item.log.timestamp}:${item.log.eventId}`"
                class="max-h-[min(360px,45vh)] border border-border rounded-md"
              >
                <template #default="{ item }">
                <div
                  class="px-3 py-2 flex items-start justify-between gap-3 text-xs hover:bg-muted/50 border-b border-border-subtle last:border-b-0"
                >
                  <div class="flex items-start gap-2.5 min-w-0 flex-1">
                    <time class="font-mono text-[11px] text-tertiary shrink-0 tabular-nums mt-0.5" :title="item.log.timestamp">
                      {{ formatCompactTime(item.log.timestamp) }}
                    </time>
                    <StatusBadge :status="item.log.severity" :dot="false" class="shrink-0" />
                    <span class="font-mono text-[11px] text-secondary shrink-0">{{ item.log.service }}</span>
                    <div class="min-w-0 flex-1">
                      <div class="text-foreground font-medium break-words">{{ item.parsed.displayBody }}</div>
                      <div v-if="item.parsed.highlights.length" class="flex flex-wrap gap-1 mt-1">
                        <span
                          v-for="tag in item.parsed.highlights"
                          :key="tag.key"
                          class="px-1.5 py-0 rounded bg-muted border border-border-subtle font-mono text-[10px] text-secondary"
                        >
                          {{ tag.key }}={{ tag.value }}
                        </span>
                      </div>
                    </div>
                  </div>
                  <RouterLink
                    v-if="item.log.traceId"
                    :to="{ path: '/traces', query: { traceId: item.log.traceId, start: submitted.start, end: submitted.end } }"
                    class="font-mono text-[11px] text-primary hover:underline no-underline shrink-0"
                    :title="item.log.traceId"
                  >
                    Trace {{ shortId(item.log.traceId) }}
                  </RouterLink>
                </div>
                </template>
              </VirtualList>
            </div>

            <!-- Tab 2: Time Context Logs -->
            <div v-if="evidenceTab === 'context-logs'">
              <div v-if="!filteredContextLogs.length" class="space-y-2">
                <p class="text-xs text-tertiary m-0">
                  {{ activeNodeFilter ? `当前关联页中暂无 ${activeNodeFilter} 的上下文日志（当前查询中心为 ${submitted.service}）` : '当前窗口暂无上下文日志' }}
                </p>
                <Button v-if="activeNodeFilter && activeNodeFilter !== submitted.service" variant="outline" class="h-7 text-xs" @click="inspect(activeNodeFilter)">
                  以 {{ activeNodeFilter }} 为中心重新查询
                </Button>
              </div>
              <VirtualList
                v-else
                :items="filteredContextLogs"
                :estimate-size="64"
                :item-key="item => `${item.entry.service}:${item.entry.timestamp}:${item.entry.eventId}`"
                class="max-h-[min(360px,45vh)] border border-border rounded-md"
              >
                <template #default="{ item }">
                <div class="px-3 py-2 flex items-start justify-between gap-3 text-xs hover:bg-muted/50 border-b border-border-subtle last:border-b-0">
                  <div class="flex items-start gap-2.5 min-w-0 flex-1">
                    <time class="font-mono text-[11px] text-tertiary shrink-0 tabular-nums mt-0.5" :title="item.entry.timestamp">
                      {{ formatCompactTime(item.entry.timestamp) }}
                    </time>
                    <StatusBadge :status="item.entry.severity" :dot="false" class="shrink-0" />
                    <div class="min-w-0 flex-1">
                      <div class="text-foreground font-medium break-words">{{ item.parsed.displayBody }}</div>
                      <div v-if="item.parsed.highlights.length" class="flex flex-wrap gap-1 mt-1">
                        <span
                          v-for="tag in item.parsed.highlights"
                          :key="tag.key"
                          class="px-1.5 py-0 rounded bg-muted border border-border-subtle font-mono text-[10px] text-secondary"
                        >
                          {{ tag.key }}={{ tag.value }}
                        </span>
                      </div>
                    </div>
                  </div>
                  <div class="shrink-0 flex items-center gap-1.5">
                    <RouterLink
                      v-if="item.entry.traceId"
                      :to="{ path: '/traces', query: { traceId: item.entry.traceId, start: submitted.start, end: submitted.end } }"
                      class="px-1.5 py-0.5 rounded bg-selected/70 border border-badge-border font-mono text-[11px] text-primary hover:border-primary no-underline"
                      :title="`${relationLabels[item.relation]} · ${item.entry.traceId}`"
                    >
                      Trace {{ shortId(item.entry.traceId) }}
                    </RouterLink>
                    <span
                      v-else
                      class="text-[11px] text-tertiary font-mono"
                      :title="relationLabels[item.relation]"
                    >
                      {{ relationLabels[item.relation] }}
                    </span>
                  </div>
                </div>
                </template>
              </VirtualList>
            </div>

            <!-- Tab 3: Metrics -->
            <div v-if="evidenceTab === 'metrics'" class="space-y-3">
              <p v-if="evidence.data.value.metrics.state === 'NOT_REQUESTED'" class="text-xs text-tertiary m-0">
                未指定关联指标名称（请在顶部筛选框或上方指标栏选择指标）
              </p>
              <p v-else-if="!filteredMetricSeries.length" class="text-xs text-tertiary m-0">
                {{ activeNodeFilter ? `当前未加载 ${activeNodeFilter} 的指标样本` : '当前窗口暂无指标样本' }}
              </p>
              <template v-else>
                <div v-for="(series, index) in filteredMetricSeries" :key="index" class="border border-border rounded-lg overflow-hidden bg-surface p-3 space-y-2.5">
                  <div class="flex items-center justify-between gap-2 flex-wrap text-xs">
                    <div class="flex items-center gap-2 font-mono">
                      <span class="font-semibold text-foreground">{{ series.identity.name }}</span>
                      <span class="text-tertiary">{{ series.identity.instance || 'default' }}</span>
                      <span class="px-1.5 py-0.5 rounded bg-muted border border-border-subtle text-[11px] text-secondary">
                        {{ series.identity.kind }} · {{ series.identity.unit || '-' }}
                      </span>
                    </div>
                    <div
                      v-if="series.identity.kind === 'COUNTER'"
                      class="inline-flex items-center bg-muted-surface border border-border rounded-md p-0.5"
                    >
                      <button
                        v-for="mode in (['RATE', 'DELTA', 'RAW'] as CounterViewMode[])"
                        :key="mode"
                        type="button"
                        class="border-0 bg-transparent text-secondary text-[11px] font-medium px-2 py-0.5 rounded cursor-pointer"
                        :class="{ 'bg-surface! text-primary! font-semibold! shadow-selected-control!': counterMode === mode }"
                        @click="counterMode = mode"
                      >
                        {{ mode === 'RATE' ? '速率/s' : mode === 'DELTA' ? '增量' : '累计值' }}
                      </button>
                    </div>
                  </div>

                  <div class="grid grid-cols-4 gap-2 text-xs">
                    <template v-for="kpi in [computeMetricKpis(series, evidence.data.value.metrics.result!.aggregation, evidence.data.value.metrics.result!.bucketSeconds, series.identity.kind, series.identity.kind === 'COUNTER' ? counterMode : 'RAW')]" :key="index">
                      <div class="px-2.5 py-1.5 rounded bg-muted/60 border border-border-subtle">
                        <span class="text-[10px] text-tertiary block">最新</span>
                        <strong class="font-mono tabular-nums">{{ formatMetricNumber(kpi.latest) }}</strong>
                      </div>
                      <div class="px-2.5 py-1.5 rounded bg-muted/60 border border-border-subtle">
                        <span class="text-[10px] text-tertiary block">均值</span>
                        <strong class="font-mono tabular-nums">{{ formatMetricNumber(kpi.avg) }}</strong>
                      </div>
                      <div class="px-2.5 py-1.5 rounded bg-muted/60 border border-border-subtle">
                        <span class="text-[10px] text-tertiary block">峰值</span>
                        <strong class="font-mono tabular-nums">{{ formatMetricNumber(kpi.max) }}</strong>
                      </div>
                      <div class="px-2.5 py-1.5 rounded bg-muted/60 border border-border-subtle">
                        <span class="text-[10px] text-tertiary block">P95</span>
                        <strong class="font-mono tabular-nums">{{ formatMetricNumber(kpi.p95) }}</strong>
                      </div>
                    </template>
                  </div>

                  <MetricChart
                    class="h-[220px]"
                    :series="series"
                    :aggregation="evidence.data.value.metrics.result!.aggregation"
                    :bucket-seconds="evidence.data.value.metrics.result!.bucketSeconds"
                    :counter-mode="series.identity.kind === 'COUNTER' ? counterMode : 'RAW'"
                  />

                  <details :class="detailsBox" class="border border-border-subtle rounded-md">
                    <summary :class="[summaryTrigger, 'px-3 py-1.5 text-xs bg-muted/40']">
                      采样点明细 ({{ series.points.length }} 条)
                    </summary>
                    <DataTable class="border-t border-b-0">
                      <table>
                        <thead>
                          <tr>
                            <th>时间</th>
                            <th>数值</th>
                            <th>单位</th>
                          </tr>
                        </thead>
                        <tbody>
                          <tr
                            v-for="(point, pointIndex) in series.points.slice((samplePage - 1) * SAMPLE_PAGE_SIZE, samplePage * SAMPLE_PAGE_SIZE)"
                            :key="pointIndex"
                          >
                            <td class="font-mono" :title="point.timestamp">{{ formatCompactTime(point.timestamp) }}</td>
                            <td class="font-mono font-semibold">{{ point.value }}</td>
                            <td class="font-mono">{{ series.identity.unit }}</td>
                          </tr>
                        </tbody>
                      </table>
                    </DataTable>
                    <div
                      v-if="series.points.length > SAMPLE_PAGE_SIZE"
                      class="px-3 py-1.5 border-t border-border-subtle flex items-center justify-between text-xs text-secondary"
                    >
                      <span class="font-mono">第 {{ samplePage }} / {{ Math.ceil(series.points.length / SAMPLE_PAGE_SIZE) }} 页</span>
                      <div class="flex items-center gap-1">
                        <Button variant="outline" class="h-6 px-2" :disabled="samplePage <= 1" @click="samplePage -= 1">
                          <ChevronLeft :size="12" aria-hidden="true" />
                        </Button>
                        <Button
                          variant="outline"
                          class="h-6 px-2"
                          :disabled="samplePage >= Math.ceil(series.points.length / SAMPLE_PAGE_SIZE)"
                          @click="samplePage += 1"
                        >
                          <ChevronRight :size="12" aria-hidden="true" />
                        </Button>
                      </div>
                    </div>
                  </details>
                </div>
              </template>
            </div>
          </template>
        </div>
      </section>
    </div>
  </div>
</template>
