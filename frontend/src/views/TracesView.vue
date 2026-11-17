<script setup lang="ts">
import { isTraceId, traceIdPattern, traceIdMessage } from '../api/trace-id'
import DataTable from '../components/ui/DataTable.vue'
import { computed, inject, ref, watch } from 'vue'
import { RouterLink, routeLocationKey, routerKey } from 'vue-router'
import { useObservationQuery, queryText, useObservationWindow, correlationLocation } from '../observation-navigation'
import { useQuery } from '@tanstack/vue-query'
import { Workflow, Search } from 'lucide-vue-next'
import { queryTrace, queryTraces, traceWarning, type TraceWindow, type TraceSearch } from '../api/traces'
import Button from '../components/ui/button/Button.vue'
import PendingButton from '../components/PendingButton.vue'
import TraceChart from '../components/TraceChart.vue'
import SamplingNoticeChip from '../components/SamplingNoticeChip.vue'
import TimeRangePicker from '../components/TimeRangePicker.vue'
import StatusBadge from '../components/StatusBadge.vue'
import ServiceDiscoveryBar from '../components/ServiceDiscoveryBar.vue'
import ObservabilityToolbar from '../components/ObservabilityToolbar.vue'
import { useServiceDiscovery } from '../discovery'
import { formatCompactTime, shortId, toLocalDateTimeInput } from '../utils/format'
import { noticeBox, emptyState, fieldInput, codeBlock, detailsBox, summaryTrigger, inlineLink } from '../components/ui/recipes'

const router = inject(routerKey, null)
const route = inject(routeLocationKey, null)
const service = ref(''), instance = ref(''), keyword = ref(''), traceId = ref(''), start = ref(''), end = ref(''), validation = ref('')
const hasDirectTraceId = computed(() => traceId.value.trim().length > 0)
const timeWindow = useObservationWindow(start, end)
const submitted = ref<TraceSearch | null>(null), selected = ref<TraceWindow | null>(null)
const matches = useQuery({ queryKey: ['traces', submitted], queryFn: () => queryTraces(submitted.value!), enabled: computed(() => submitted.value !== null) })
const trace = useQuery({ queryKey: ['trace', selected], queryFn: () => queryTrace(selected.value!), enabled: computed(() => selected.value !== null) })
const pending = computed(() => matches.isFetching.value || trace.isFetching.value)
let lastSyncedTraceQuery: TraceWindow | null = null
let lastSyncedServiceQuery: TraceSearch | null = null

watch(useObservationQuery(), query => {
  const qTraceId = queryText(query.traceId)
  const qStart = queryText(query.start)
  const qEnd = queryText(query.end)
  if (
    lastSyncedTraceQuery &&
    qTraceId === lastSyncedTraceQuery.traceId &&
    qStart === lastSyncedTraceQuery.start &&
    qEnd === lastSyncedTraceQuery.end
  ) {
    lastSyncedTraceQuery = null
    return
  }
  const qService = queryText(query.service)
  const qInstance = queryText(query.instance)
  const qKeyword = queryText(query.keyword)
  if (
    lastSyncedServiceQuery &&
    !qTraceId &&
    qService === lastSyncedServiceQuery.service &&
    qInstance === (lastSyncedServiceQuery.instance ?? '') &&
    qKeyword === (lastSyncedServiceQuery.keyword ?? '') &&
    qStart === lastSyncedServiceQuery.start &&
    qEnd === lastSyncedServiceQuery.end
  ) {
    lastSyncedServiceQuery = null
    return
  }
  traceId.value = qTraceId; timeWindow.restore(query.start, query.end)
  service.value = qService; instance.value = qInstance; keyword.value = qKeyword
  validation.value = ''
  if (query.traceId !== undefined && !isTraceId(traceId.value)) { submitted.value = null; selected.value = null; validation.value = traceIdMessage; return }
  if ((query.start || query.end) && !timeWindow.resolve()) {
    submitted.value = null; selected.value = null; validation.value = '时间范围须递增且不超过 24 小时'; return
  }
  submitted.value = !traceId.value && service.value && qStart && qEnd
    ? { service: service.value, instance: instance.value || undefined, keyword: keyword.value || undefined, start: qStart, end: qEnd } : null
  selected.value = traceId.value && qStart && qEnd ? { traceId: traceId.value, start: qStart, end: qEnd } : null
}, { immediate: true })

const serviceDiscovery = useServiceDiscovery(start, end, computed(() => !validation.value))

function ensureDefaultWindow() {
  if (start.value && end.value) return
  const now = Date.now()
  start.value = toLocalDateTimeInput(now - 3600_000, true)
  end.value = toLocalDateTimeInput(now, true)
}

function quickSearchService(svc: string) {
  traceId.value = ''
  service.value = svc
  ensureDefaultWindow()
  search()
}

function search() {
  const window = timeWindow.resolve()
  validation.value = ''
  if (traceId.value && !isTraceId(traceId.value)) { validation.value = traceIdMessage; return }
  if (!window) {
    validation.value = '时间范围须递增且不超过 24 小时'
    return
  }
  if (traceId.value) {
    submitted.value = null
    const next = { ...window, traceId: traceId.value }
    if (JSON.stringify(selected.value) === JSON.stringify(next)) void trace.refetch()
    else selected.value = next
    if (router) {
      const sameQuery =
        queryText(route?.query.traceId) === next.traceId &&
        queryText(route?.query.start) === next.start &&
        queryText(route?.query.end) === next.end &&
        !route?.query.service
      if (!sameQuery) {
        lastSyncedTraceQuery = next
        void router.replace({ query: { traceId: next.traceId, start: next.start, end: next.end } })
      }
    }
  } else {
    selected.value = null
    const next: TraceSearch = { ...window, service: service.value, instance: instance.value, keyword: keyword.value }
    if (JSON.stringify(submitted.value) === JSON.stringify(next)) void matches.refetch()
    else submitted.value = next
    if (router) {
      const nextSearchQuery = {
        service: next.service,
        instance: next.instance || undefined,
        keyword: next.keyword || undefined,
        start: next.start,
        end: next.end,
      }
      const sameQuery =
        !route?.query.traceId &&
        queryText(route?.query.service) === next.service &&
        queryText(route?.query.instance) === (next.instance ?? '') &&
        queryText(route?.query.keyword) === (next.keyword ?? '') &&
        queryText(route?.query.start) === next.start &&
        queryText(route?.query.end) === next.end
      if (!sameQuery) {
        lastSyncedServiceQuery = next
        void router.replace({ query: nextSearchQuery })
      }
    }
  }
}

function select(id: string) {
  if (!submitted.value) return
  const next: TraceWindow = { traceId: id, start: submitted.value.start, end: submitted.value.end }
  selected.value = next
  if (router) {
    lastSyncedTraceQuery = next
    void router.replace({
      query: {
        traceId: next.traceId,
        start: next.start,
        end: next.end,
      },
    })
  }
}

const matchBoundaryDetails = computed(() => {
  const data = matches.data.value
  if (!data) return []
  const items: string[] = []
  if (data.traceCoverage?.notice) items.push(data.traceCoverage.notice)
  if (data.truncated) items.push('检索结果已截断，请缩小窗口或筛选范围')
  return items
})

const traceBoundaryDetails = computed(() => {
  const data = trace.data.value
  if (!data) return []
  const items: string[] = []
  if (data.traceCoverage?.notice) items.push(data.traceCoverage.notice)
  if (data.completeness === 'INCOMPLETE') items.push('链路存在缺失、截断或异常父关系')
  for (const w of data.warnings ?? []) items.push(traceWarning(w))
  if (data.missingParentIds?.length) items.push(`缺失父 Span ID：${data.missingParentIds.join('、')}`)
  return items
})
</script>
<template>
  <div class="flex-1 flex flex-col min-h-0">
    <ObservabilityToolbar title="调用链查询">
      <form class="flex flex-wrap items-center gap-2 flex-1 min-w-0" @submit.prevent="search">
        <input
          v-model="service"
          :required="!hasDirectTraceId"
          :disabled="hasDirectTraceId"
          maxlength="128"
          aria-label="服务"
          placeholder="服务名 *"
          class="w-32"
          :class="fieldInput"
        />
        <input
          v-model="instance"
          :disabled="hasDirectTraceId"
          maxlength="128"
          aria-label="实例（可选）"
          placeholder="实例"
          class="w-24"
          :class="fieldInput"
        />
        <input
          v-model="keyword"
          :disabled="hasDirectTraceId"
          maxlength="200"
          aria-label="操作关键字（可选）"
          placeholder="操作名 e.g. POST /orders"
          class="flex-1 min-w-[160px]"
          :class="fieldInput"
        />
        <input
          v-model.trim="traceId"
          maxlength="32"
          :pattern="traceIdPattern"
          aria-label="Trace ID"
          placeholder="直查 Trace ID (32位)"
          class="w-48 font-mono"
          :class="fieldInput"
        />
        <TimeRangePicker v-model:start="start" v-model:end="end" step="0.001" />
        <PendingButton :pending="pending" reason="正在读取调用链" type="submit">
          <Search :size="13" aria-hidden="true" />查询
        </PendingButton>
      </form>

      <template #subbar>
        <ServiceDiscoveryBar
          class="w-full"
          :services="serviceDiscovery.services.value"
          :selected="!hasDirectTraceId ? service : ''"
          :loading="serviceDiscovery.isFetching.value"
          :error="serviceDiscovery.error.value"
          :truncated="serviceDiscovery.truncated.value"
          :window-valid="serviceDiscovery.window.value !== null"
          :using-default-window="serviceDiscovery.usingDefaultWindow.value"
          @select="quickSearchService($event)"
          @refresh="serviceDiscovery.refresh()"
        />
        <p v-if="hasDirectTraceId" class="m-0 text-[11px] text-info font-medium" role="status">
          已启用 Trace ID 直查模式：查询将忽略服务、实例与操作关键字筛选
        </p>
        <p v-if="validation" role="alert" :class="noticeBox({ tone: 'danger' })" class="w-full m-0">{{ validation }}</p>
      </template>
    </ObservabilityToolbar>

    <div class="flex-1 overflow-y-auto p-4 bg-surface space-y-4">
      <!-- Candidate Traces List -->
      <section v-if="submitted" class="border border-border rounded-lg overflow-hidden" aria-live="polite">
        <div class="px-3.5 py-2 bg-muted/60 border-b border-border flex items-center justify-between gap-2">
          <div class="flex items-center gap-2">
            <h2 class="m-0 text-xs font-semibold text-foreground">匹配的 Trace</h2>
            <span v-if="matches.data.value?.traces.length" class="text-[11px] font-mono text-tertiary">
              {{ matches.data.value.traces.length }} 条
            </span>
          </div>
          <SamplingNoticeChip v-if="matchBoundaryDetails.length" label="采样边界" :details="matchBoundaryDetails" />
        </div>

        <p class="p-3 m-0 text-xs text-secondary" v-if="matches.isFetching.value" role="status">正在检索 Trace…</p>
        <div v-else-if="matches.error.value" class="p-3" role="alert">
          <div :class="noticeBox({ tone: 'danger' })">
            <span>{{ matches.error.value.message }}</span>
            <Button variant="outline" @click="matches.refetch()">重试</Button>
          </div>
        </div>
        <div v-else-if="!matches.data.value?.traces.length" class="p-4">
          <div :class="emptyState">
            <Workflow :size="22" aria-hidden="true" />
            <p class="m-0 text-xs">当前窗口暂无匹配链路</p>
            <Button variant="outline" @click="matches.refetch()">刷新</Button>
          </div>
        </div>
        <div v-else class="divide-y divide-border-subtle">
          <div
            v-for="match in matches.data.value.traces"
            :key="match.traceId"
            class="px-3.5 py-2 flex items-center justify-between gap-3 flex-wrap transition-colors"
            :class="selected?.traceId === match.traceId ? 'bg-selected/50' : 'hover:bg-muted/60'"
          >
            <div class="flex items-center gap-3 flex-wrap text-xs">
              <code class="font-mono font-medium text-foreground">{{ match.traceId }}</code>
              <span class="font-mono text-secondary">命中 Span {{ match.matchedSpanCount }}</span>
              <StatusBadge v-if="match.matchedErrorCount > 0" status="ERROR" :label="`ERROR ${match.matchedErrorCount}`" />
              <span class="font-mono text-[11px] text-tertiary">
                {{ formatCompactTime(match.firstSeen) }} → {{ formatCompactTime(match.lastSeen) }}
              </span>
            </div>
            <Button variant="outline" class="h-7 text-xs" @click="select(match.traceId)">查看调用链</Button>
          </div>
        </div>
      </section>

      <!-- Trace Waterfall + Span Detail -->
      <section v-if="selected" class="border border-border rounded-lg overflow-hidden" aria-live="polite">
        <div class="px-3.5 py-2 bg-muted/60 border-b border-border flex items-center justify-between gap-2 flex-wrap">
          <div class="flex items-center gap-2">
            <h2 class="m-0 text-xs font-semibold text-foreground">调用链瀑布图</h2>
            <code class="font-mono text-xs text-primary bg-selected px-1.5 py-0.5 rounded">{{ selected.traceId }}</code>
          </div>
          <SamplingNoticeChip
            v-if="traceBoundaryDetails.length"
            :label="trace.data.value?.completeness === 'INCOMPLETE' ? '链路不完整' : '采样边界'"
            :tone="trace.data.value?.completeness === 'INCOMPLETE' ? 'warning' : 'info'"
            :details="traceBoundaryDetails"
          />
        </div>

        <p class="p-3 m-0 text-xs text-secondary" v-if="trace.isFetching.value" role="status">正在重建调用链…</p>
        <div v-else-if="trace.error.value" class="p-3" role="alert">
          <div :class="noticeBox({ tone: 'danger' })">
            <span>{{ trace.error.value.message }}</span>
            <Button variant="outline" @click="trace.refetch()">重试</Button>
          </div>
        </div>
        <div v-else-if="!trace.data.value?.nodes.length" class="p-4">
          <div :class="emptyState">
            <Workflow :size="22" aria-hidden="true" />
            <p class="m-0 text-xs">当前窗口未检索到该 Trace 的 Span</p>
            <Button variant="outline" @click="trace.refetch()">刷新</Button>
          </div>
        </div>
        <div v-else class="p-3 space-y-3">
          <TraceChart :nodes="trace.data.value.nodes" />
          <DataTable kind="trace" class="border border-border rounded-md [&_th:first-child]:w-[42%]">
            <table>
              <caption>Span 明细（展开节点查看属性与关联拓扑）</caption>
              <colgroup>
                <col />
                <col class="w-[var(--trace-id-width)]" />
                <col class="w-[var(--trace-status-width)]" />
                <col class="w-[var(--trace-number-width)]" />
                <col class="w-[var(--trace-number-width)]" />
              </colgroup>
              <thead>
                <tr>
                  <th>层级 / 操作</th>
                  <th>Span ID</th>
                  <th>状态</th>
                  <th>偏移 ms</th>
                  <th>耗时 ms</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="node in trace.data.value.nodes" :key="node.span.spanId">
                  <td>
                    <details
                      :class="detailsBox"
                      :style="{ marginInlineStart: `calc(var(--spacing-compact) * ${Math.min(node.depth, 12)})` }"
                    >
                      <summary :class="[summaryTrigger, 'truncate font-medium text-xs']">
                        L{{ node.depth }} · {{ node.span.service }} · {{ node.span.name }}
                      </summary>
                      <div class="mt-1.5 p-2.5 bg-muted border border-border-subtle rounded text-xs space-y-1">
                        <div class="font-mono text-[11px] text-secondary">
                          {{ node.span.service }} / {{ node.span.instance }} / {{ node.span.kind }} · parent: {{ node.span.parentSpanId ?? 'root' }}
                        </div>
                        <div class="font-mono text-[11px] text-tertiary">
                          {{ node.span.start }} → {{ node.span.end }}
                        </div>
                        <div v-if="node.span.statusMessage" class="text-danger font-mono text-[11px]">
                          {{ node.span.statusMessage }}
                        </div>
                        <div v-if="Object.keys(node.span.attributes).length" class="font-mono text-[11px] text-secondary break-all">
                          {{ JSON.stringify(node.span.attributes) }}
                        </div>
                        <div v-for="warning in node.warnings" :key="warning" class="text-warning text-[11px]">
                          {{ traceWarning(warning) }}
                        </div>
                        <div class="pt-1">
                          <RouterLink
                            :class="inlineLink"
                            class="text-xs"
                            :to="correlationLocation(node.span, trace.data.value.start, trace.data.value.end)"
                          >
                            按此版本查看关联证据与拓扑 →
                          </RouterLink>
                        </div>
                        <details v-if="node.conflictingVariants.length" :class="detailsBox" class="pt-1">
                          <summary :class="summaryTrigger" class="text-[11px]">冲突版本 ({{ node.conflictingVariants.length }})</summary>
                          <pre :class="codeBlock">{{ JSON.stringify(node.conflictingVariants, null, 2) }}</pre>
                        </details>
                      </div>
                    </details>
                  </td>
                  <td>
                    <code class="font-mono text-[11px] text-secondary" :title="node.span.spanId">{{ shortId(node.span.spanId, 12) }}</code>
                  </td>
                  <td><StatusBadge :status="node.span.status" /></td>
                  <td class="font-mono">{{ node.offsetMillis }}</td>
                  <td class="font-mono font-semibold">{{ node.durationMillis }}</td>
                </tr>
              </tbody>
            </table>
          </DataTable>
        </div>
      </section>

      <div v-if="!submitted && !selected" :class="emptyState" class="my-4">
        <Workflow :size="24" aria-hidden="true" />
        <p class="m-0 text-xs">选择上方服务或输入 Trace ID 查看分布式调用瀑布图</p>
      </div>
    </div>
  </div>
</template>
