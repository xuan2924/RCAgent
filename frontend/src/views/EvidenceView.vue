<script setup lang="ts">
import { isTraceId, traceIdPattern, traceIdMessage } from '../api/trace-id'
import DataTable from '../components/ui/DataTable.vue'
import { computed, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { useQuery } from '@tanstack/vue-query'
import { Network, Search } from 'lucide-vue-next'
import { queryCorrelation, queryTopology, relationLabels, type CorrelationQuery } from '../api/evidence'
import type { MetricKind } from '../api/metrics'
import { traceWarning } from '../api/traces'
import { useObservationQuery, queryText, useObservationWindow } from '../observation-navigation'
import TopologyChart from '../components/TopologyChart.vue'
import SamplingNoticeChip from '../components/SamplingNoticeChip.vue'
import Button from '../components/ui/button/Button.vue'
import PendingButton from '../components/PendingButton.vue'
import TimeRangePicker from '../components/TimeRangePicker.vue'
import StatusBadge from '../components/StatusBadge.vue'
import ServiceDiscoveryBar from '../components/ServiceDiscoveryBar.vue'
import MetricDiscoveryBar from '../components/MetricDiscoveryBar.vue'
import ObservabilityToolbar from '../components/ObservabilityToolbar.vue'
import type { DiscoveredMetric } from '../api/discovery'
import { useMetricDiscovery, useServiceDiscovery } from '../discovery'
import { formatCompactTime, formatCompactWindow, shortId, toLocalDateTimeInput } from '../utils/format'
import { noticeBox, emptyState, fieldInput, detailsBox, summaryTrigger } from '../components/ui/recipes'

type EvidenceTab = 'linked-logs' | 'context-logs' | 'metrics'

const service = ref(''), instance = ref(''), traceId = ref(''), metricName = ref(''), start = ref(''), end = ref(''), validation = ref('')
const timeWindow = useObservationWindow(start, end)
const windowNotice = ref('')
const metricKind = ref<MetricKind>('GAUGE'), submitted = ref<CorrelationQuery | null>(null)
const evidenceTab = ref<EvidenceTab>('linked-logs')

const topologyScope = computed(() => submitted.value ? { service: submitted.value.service, instance: submitted.value.instance, start: submitted.value.start, end: submitted.value.end } : null)
const evidence = useQuery({ queryKey: ['correlation', submitted], queryFn: () => queryCorrelation(submitted.value!), enabled: computed(() => submitted.value !== null) })
const topology = useQuery({ queryKey: ['topology', topologyScope], queryFn: () => queryTopology(topologyScope.value!), enabled: computed(() => topologyScope.value !== null) })

watch(useObservationQuery(), query => {
  validation.value = ''
  windowNotice.value = query.windowRounded === '1' ? '原纳秒窗口已向外对齐至毫秒上下文边界' : ''
  service.value = queryText(query.service); instance.value = queryText(query.instance); traceId.value = queryText(query.traceId)
  metricName.value = queryText(query.metricName); metricKind.value = query.metricKind === 'COUNTER' ? 'COUNTER' : 'GAUGE'
  timeWindow.restore(query.start, query.end)
  if (query.traceId !== undefined && !isTraceId(traceId.value)) { submitted.value = null; validation.value = traceIdMessage; return }
  if (Date.parse(queryText(query.end)) - Date.parse(queryText(query.start)) > 86400000) {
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
  timeWindow.restore(submitted.value.start, submitted.value.end)
  submitted.value = { ...submitted.value, service: target, instance: undefined }
}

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

const linkedLogCount = computed(() => evidence.data.value?.linkedLogs.page?.rows.length ?? 0)
const contextLogCount = computed(() => evidence.data.value?.timeContext.length ?? 0)
const metricSeriesCount = computed(() => evidence.data.value?.metrics.result?.series.length ?? 0)
</script>
<template>
  <div class="flex-1 flex flex-col min-h-0">
    <ObservabilityToolbar title="关联证据与服务拓扑">
      <form class="flex flex-wrap items-center gap-2 flex-1 min-w-0" @submit.prevent="search">
        <input v-model="service" required maxlength="128" aria-label="服务" placeholder="服务名 *" class="w-32" :class="fieldInput" />
        <input v-model="instance" maxlength="128" aria-label="实例（可选）" placeholder="实例" class="w-24" :class="fieldInput" />
        <input v-model="traceId" maxlength="32" :pattern="traceIdPattern" aria-label="Trace ID" placeholder="关联 Trace ID" class="w-40 font-mono" :class="fieldInput" />
        <input v-model="metricName" maxlength="128" aria-label="指标名称" placeholder="关联指标名" class="w-36 font-mono" :class="fieldInput" />
        <select v-model="metricKind" aria-label="指标类型" class="w-24" :class="fieldInput">
          <option value="GAUGE">GAUGE</option>
          <option value="COUNTER">COUNTER</option>
        </select>
        <TimeRangePicker v-model:start="start" v-model:end="end" step="0.001" />
        <PendingButton :pending="evidence.isFetching.value || topology.isFetching.value" reason="正在查询" type="submit">
          <Search :size="13" aria-hidden="true" />查询
        </PendingButton>
      </form>

      <template #subbar>
        <ServiceDiscoveryBar
          class="w-full"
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
          class="w-full"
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
        <p v-if="validation" role="alert" :class="noticeBox({ tone: 'danger' })" class="w-full m-0">{{ validation }}</p>
      </template>
    </ObservabilityToolbar>

    <div class="flex-1 overflow-y-auto flex flex-col">
      <!-- Top Topology Canvas Stage -->
      <section
        class="relative bg-muted [background-image:radial-gradient(var(--color-input-border)_1px,transparent_1px)] [background-size:18px_18px] border-b border-border flex flex-col"
        aria-live="polite"
      >
        <div class="px-4 py-2 bg-surface/90 border-b border-border flex items-center justify-between gap-2 flex-wrap">
          <div class="flex items-center gap-2 text-xs">
            <h2 class="m-0 font-semibold text-foreground">
              依赖拓扑{{ submitted ? ` · ${submitted.service}` : '' }}
            </h2>
            <span v-if="topology.data.value" class="font-mono text-[11px] text-tertiary" :title="`${topology.data.value.start} → ${topology.data.value.end}`">
              {{ formatCompactWindow(topology.data.value.start, topology.data.value.end) }}
            </span>
          </div>
          <SamplingNoticeChip
            v-if="topologyBoundaryDetails.length"
            :label="topology.data.value?.completeness === 'INCOMPLETE' ? '采样/拓扑受限' : '采样边界'"
            :tone="topology.data.value?.completeness === 'INCOMPLETE' ? 'warning' : 'info'"
            :details="topologyBoundaryDetails"
          />
        </div>

        <div v-if="!submitted" class="p-8 flex items-center justify-center">
          <div :class="emptyState" class="bg-surface/90 max-w-md w-full">
            <Network :size="26" aria-hidden="true" />
            <p class="m-0 text-xs">选择上方已发现的服务查看跨服务调用拓扑与关联遥测信号</p>
          </div>
        </div>

        <template v-else>
          <p class="p-4 m-0 text-xs text-secondary" v-if="topology.isFetching.value" role="status">正在计算服务依赖…</p>
          <div v-else-if="topology.error.value" class="p-4" role="alert">
            <div :class="noticeBox({ tone: 'danger' })">
              <span>{{ topology.error.value.message }}</span>
              <Button variant="outline" @click="topology.refetch()">重试拓扑</Button>
            </div>
          </div>
          <template v-else-if="topology.data.value">
            <div v-if="!topology.data.value.nodes.length" class="p-8 flex items-center justify-center">
              <div :class="emptyState" class="bg-surface/90 max-w-md w-full">
                <Network :size="24" aria-hidden="true" />
                <p class="m-0 text-xs">当前窗口暂无可用拓扑观测</p>
              </div>
            </div>
            <div v-else class="flex flex-col">
              <TopologyChart :topology="topology.data.value" :selected-service="submitted.service" @select="inspect" />

              <!-- Clickable Nodes & Edges Strip -->
              <div class="px-4 py-2.5 bg-surface/95 border-t border-border space-y-2">
                <div class="flex flex-wrap items-center gap-1.5">
                  <button
                    v-for="node in topology.data.value.nodes"
                    :key="node.service"
                    type="button"
                    class="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-md border text-xs font-mono cursor-pointer transition-colors"
                    :class="node.service === submitted.service ? 'border-primary bg-selected text-primary font-semibold' : 'border-border bg-surface text-foreground hover:bg-muted'"
                    @click="inspect(node.service)"
                  >
                    <span>{{ node.service }}</span>
                    <span class="text-[11px] text-tertiary">Span {{ node.observedSpans }}</span>
                    <StatusBadge v-if="node.errorSpans > 0" status="ERROR" :label="`ERR ${node.errorSpans}`" />
                  </button>
                </div>

                <div v-if="topology.data.value.edges.length || topology.data.value.issues.length" class="flex flex-wrap gap-2">
                  <details v-for="edge in topology.data.value.edges" :key="`${edge.source}-${edge.target}`" :class="detailsBox" class="text-xs border border-border-subtle rounded px-2.5 py-1 bg-muted/60">
                    <summary :class="summaryTrigger" class="font-mono text-[11px]">
                      {{ edge.source }} → {{ edge.target }} ({{ edge.observedRelations }} 次{{ edge.errorRelations ? `, ERR ${edge.errorRelations}` : '' }})
                    </summary>
                    <ul class="m-0 mt-1 pl-4 space-y-0.5 font-mono text-[11px]">
                      <li v-for="example in edge.examples" :key="`${example.traceId}:${example.spanId}`">
                        <RouterLink
                          class="text-primary hover:underline no-underline"
                          :to="{ path: '/traces', query: { traceId: example.traceId, start: topology.data.value.start, end: topology.data.value.end } }"
                        >
                          {{ shortId(example.traceId) }} · {{ shortId(example.parentSpanId) }} → {{ shortId(example.spanId) }}
                        </RouterLink>
                      </li>
                    </ul>
                  </details>

                  <details v-for="issue in topology.data.value.issues" :key="issue.traceId" :class="detailsBox" class="text-xs border border-warning-border rounded px-2.5 py-1 bg-warning-subtle/40">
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

      <!-- Bottom Linked Signals Section (Tabs instead of vertical waterfall) -->
      <section v-if="submitted" class="flex-1 bg-surface flex flex-col min-h-[260px]" aria-live="polite">
        <div class="h-10 px-4 border-b border-border flex items-center justify-between gap-4 shrink-0">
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
          <span class="text-xs font-mono text-tertiary">{{ submitted.service }}</span>
        </div>

        <div class="p-4 flex-1">
          <p class="m-0 text-xs text-secondary" v-if="evidence.isFetching.value" role="status">正在查询关联观测…</p>
          <div v-else-if="evidence.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">
            <span>{{ evidence.error.value.message }}</span>
            <Button variant="outline" @click="evidence.refetch()">重试</Button>
          </div>
          <template v-else-if="evidence.data.value">
            <!-- Tab 1: Linked Logs -->
            <div v-show="evidenceTab === 'linked-logs'">
              <p v-if="evidence.data.value.linkedLogs.state === 'NOT_REQUESTED'" class="text-xs text-tertiary m-0">
                未指定 Trace ID（请在顶部筛选框填写 Trace ID 以关联同链路日志）
              </p>
              <p v-else-if="!evidence.data.value.linkedLogs.page?.rows.length" class="text-xs text-tertiary m-0">
                未检索到匹配该 Trace ID 的日志
              </p>
              <div v-else class="border border-border rounded-md divide-y divide-border-subtle">
                <div v-for="log in evidence.data.value.linkedLogs.page.rows" :key="`${log.service}:${log.timestamp}:${log.eventId}`" class="px-3 py-2 flex items-start gap-3 text-xs">
                  <time class="font-mono text-[11px] text-tertiary shrink-0" :title="log.timestamp">{{ formatCompactTime(log.timestamp) }}</time>
                  <StatusBadge :status="log.severity" :dot="false" />
                  <span class="font-mono text-foreground break-all">{{ log.message }}</span>
                </div>
              </div>
            </div>

            <!-- Tab 2: Time Context Logs -->
            <div v-show="evidenceTab === 'context-logs'">
              <p v-if="!evidence.data.value.timeContext.length" class="text-xs text-tertiary m-0">当前窗口暂无上下文日志</p>
              <div v-else class="border border-border rounded-md divide-y divide-border-subtle">
                <div v-for="item in evidence.data.value.timeContext" :key="`${item.entry.service}:${item.entry.timestamp}:${item.entry.eventId}`" class="px-3 py-2 flex items-start gap-3 text-xs">
                  <time class="font-mono text-[11px] text-tertiary shrink-0" :title="item.entry.timestamp">{{ formatCompactTime(item.entry.timestamp) }}</time>
                  <StatusBadge :status="item.entry.severity" :dot="false" />
                  <StatusBadge tone="neutral" :dot="false">{{ relationLabels[item.relation] }}</StatusBadge>
                  <span class="font-mono text-foreground break-all">{{ item.entry.message }}</span>
                </div>
              </div>
            </div>

            <!-- Tab 3: Metrics -->
            <div v-show="evidenceTab === 'metrics'" class="space-y-3">
              <p v-if="evidence.data.value.metrics.state === 'NOT_REQUESTED'" class="text-xs text-tertiary m-0">
                未指定关联指标名称（请在顶部筛选框或上方指标栏选择指标）
              </p>
              <p v-else-if="!evidence.data.value.metrics.result?.series.length" class="text-xs text-tertiary m-0">
                当前窗口暂无指标样本
              </p>
              <template v-else>
                <div v-for="(series, index) in evidence.data.value.metrics.result.series" :key="index" class="border border-border rounded-md overflow-hidden">
                  <div class="px-3 py-2 bg-muted/60 border-b border-border flex items-center justify-between gap-2 text-xs">
                    <span class="font-mono font-semibold text-foreground">{{ series.identity.name }} · {{ series.identity.instance || 'default' }}</span>
                    <span class="font-mono text-tertiary">unit={{ series.identity.unit }}</span>
                  </div>
                  <DataTable class="border-0">
                    <table>
                      <thead>
                        <tr>
                          <th>时间</th>
                          <th>数值</th>
                          <th>单位</th>
                        </tr>
                      </thead>
                      <tbody>
                        <tr v-for="(point, pointIndex) in series.points" :key="pointIndex">
                          <td class="font-mono" :title="point.timestamp">{{ formatCompactTime(point.timestamp) }}</td>
                          <td class="font-mono font-semibold">{{ point.value }}</td>
                          <td class="font-mono">{{ series.identity.unit }}</td>
                        </tr>
                      </tbody>
                    </table>
                  </DataTable>
                </div>
              </template>
            </div>
          </template>
        </div>
      </section>
    </div>
  </div>
</template>
