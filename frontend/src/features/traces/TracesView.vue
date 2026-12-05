<script setup lang="ts">
import { isTraceId, traceIdPattern, traceIdMessage } from '../../shared/observability/trace-id'
import { computed, inject, ref, watch } from 'vue'
import { routeLocationKey, routerKey } from 'vue-router'
import { useObservationQuery, queryText, useObservationWindow } from '../../shared/observability/observation-navigation'
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { Workflow, Search, Copy, Check, X } from 'lucide-vue-next'
import { queryTrace, queryTraces, traceWarning, type TraceWindow, type TraceSearch, type TraceView } from './api'
import Button from '../../shared/ui/button/Button.vue'
import PendingButton from '../../shared/ui/PendingButton.vue'
import TraceWaterfall from './TraceWaterfall.vue'
import VirtualList from '../../shared/ui/VirtualList.vue'
import { errorText } from '../../shared/api/client'
import SamplingNoticeChip from '../../shared/observability/SamplingNoticeChip.vue'
import TimeRangePicker from '../../shared/observability/TimeRangePicker.vue'
import StatusBadge from '../../shared/ui/StatusBadge.vue'
import ServiceDiscoveryBar from '../../shared/observability/ServiceDiscoveryBar.vue'
import ObservabilityToolbar from '../../shared/observability/ObservabilityToolbar.vue'
import MoreFiltersPopover from '../../shared/observability/MoreFiltersPopover.vue'
import { useServiceDiscovery } from '../../shared/observability/use-discovery'
import { enrichTraceMatches } from './trace-parser'
import { formatCompactTime, shortId, toLocalDateTimeInput } from '../../shared/utils/format'
import { noticeBox, emptyState, fieldInput, fieldLabel } from '../../shared/ui/recipes'

const router = inject(routerKey, null)
const route = inject(routeLocationKey, null)
const queryClient = useQueryClient()

const service = ref(''), domain = ref(''), instance = ref(''), keyword = ref(''), traceId = ref(''), start = ref(''), end = ref(''), validation = ref('')
const copiedTraceId = ref<string | null>(null)
const hasDirectTraceId = computed(() => traceId.value.trim().length > 0)
const timeWindow = useObservationWindow(start, end)
const submitted = ref<TraceSearch | null>(null), selected = ref<TraceWindow | null>(null)
const matches = useQuery({ queryKey: ['traces', submitted], queryFn: ({ signal }) => queryTraces(submitted.value!, signal), enabled: computed(() => submitted.value !== null) })
const trace = useQuery({ queryKey: ['trace', selected], queryFn: ({ signal }) => queryTrace(selected.value!, signal), enabled: computed(() => selected.value !== null) })
const pending = computed(() => matches.isFetching.value || trace.isFetching.value)

let lastSyncedTraceQuery: TraceWindow | null = null
let lastSyncedServiceQuery: TraceSearch | null = null

const secondaryFilterCount = computed(() => (instance.value.trim() ? 1 : 0) + (traceId.value.trim() ? 1 : 0))

const enrichedMatches = computed(() => {
  const list = matches.data.value?.traces ?? []
  if (!list.length) return []
  const cached = new Map<string, TraceView | undefined>()
  if (selected.value && trace.data.value) {
    cached.set(selected.value.traceId, trace.data.value)
  }
  for (const m of list) {
    if (cached.has(m.traceId)) continue
    if (submitted.value) {
      const hit = queryClient.getQueryData<TraceView>(['trace', { traceId: m.traceId, start: submitted.value.start, end: submitted.value.end }])
      if (hit) cached.set(m.traceId, hit)
    }
  }
  return enrichTraceMatches(list, cached)
})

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
    const next: TraceSearch = { ...window, service: service.value, domain: domain.value.trim() || undefined, instance: instance.value, keyword: keyword.value }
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

async function copyTraceId(id: string) {
  try {
    await navigator.clipboard?.writeText(id)
    copiedTraceId.value = id
    setTimeout(() => {
      if (copiedTraceId.value === id) copiedTraceId.value = null
    }, 1400)
  } catch {
    copiedTraceId.value = null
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
  <div class="flex-1 flex flex-col min-w-0">
    <ObservabilityToolbar title="调用链查询">
      <form class="flex flex-wrap items-center gap-2 flex-1 min-w-0" @submit.prevent="search">
        <input
          v-model="service"
          :required="!hasDirectTraceId"
          :disabled="hasDirectTraceId"
          maxlength="128"
          aria-label="服务"
          placeholder="服务名 *"
          class="w-36 shrink-0"
          :class="fieldInput"
        />
        <input
          v-model="domain"
          :disabled="hasDirectTraceId"
          maxlength="64"
          aria-label="业务域（可选）"
          placeholder="业务域"
          class="w-28 shrink-0"
          :class="fieldInput"
        />
        <input
          v-model="keyword"
          :disabled="hasDirectTraceId"
          maxlength="200"
          aria-label="操作关键字（可选）"
          placeholder="操作名 e.g. POST /orders"
          class="flex-1 min-w-[160px] max-w-xs"
          :class="fieldInput"
        />
        <TimeRangePicker v-model:start="start" v-model:end="end" step="0.001" />

        <MoreFiltersPopover :active-count="secondaryFilterCount">
          <div class="space-y-2.5">
            <label :class="fieldLabel">
              实例（可选）
              <input
                v-model="instance"
                :disabled="hasDirectTraceId"
                maxlength="128"
                aria-label="实例（可选）"
                placeholder="实例过滤"
                :class="fieldInput"
              />
            </label>
            <label :class="fieldLabel">
              Trace ID 直查（32 位十六进制）
              <input
                v-model.trim="traceId"
                maxlength="32"
                :pattern="traceIdPattern"
                aria-label="Trace ID"
                placeholder="输入后将直接按 Trace ID 查询"
                class="font-mono"
                :class="fieldInput"
              />
            </label>
          </div>
        </MoreFiltersPopover>

        <PendingButton :pending="pending" reason="正在读取调用链" type="submit">
          <Search :size="13" aria-hidden="true" />查询
        </PendingButton>
      </form>

      <template #subbar>
        <ServiceDiscoveryBar
          class="flex-1 min-w-[260px]"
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
        <div
          v-if="hasDirectTraceId"
          class="inline-flex items-center gap-1.5 px-2 py-0.5 rounded bg-info-subtle border border-info-border text-[11px] text-info font-medium shrink-0"
          role="status"
        >
          <span>已启用 Trace ID 直查模式（忽略服务与关键字）</span>
          <button
            type="button"
            class="text-info hover:text-foreground bg-transparent border-0 p-0 cursor-pointer"
            aria-label="清除 Trace ID"
            @click="traceId = ''"
          >
            <X :size="12" aria-hidden="true" />
          </button>
        </div>
        <p v-if="validation" role="alert" :class="noticeBox({ tone: 'danger' })" class="w-full m-0">{{ validation }}</p>
      </template>
    </ObservabilityToolbar>

    <div class="flex-1 p-4 bg-surface space-y-4">
      <p v-if="matches.data.value?.resolution?.aliased" data-testid="service-resolution" :class="noticeBox({ tone: 'info' })" class="m-0">
        输入服务 <span class="font-mono">{{ matches.data.value.resolution.input }}</span> 已解析为规范服务 <span class="font-mono font-medium">{{ matches.data.value.resolution.service }}</span>
        <template v-if="matches.data.value.resolution.domain">（业务域 {{ matches.data.value.resolution.domain }}）</template>
      </p>
      <!-- Candidate Traces List -->
      <section v-if="submitted" class="border border-border rounded-lg overflow-hidden" aria-live="polite">
        <div class="px-3.5 py-2 bg-muted/60 border-b border-border flex items-center justify-between gap-2">
          <div class="flex items-center gap-2">
            <h2 class="m-0 text-xs font-semibold text-foreground">匹配的 Trace</h2>
            <span v-if="enrichedMatches.length" class="text-[11px] font-mono text-tertiary">
              {{ enrichedMatches.length }} 条
            </span>
          </div>
          <SamplingNoticeChip v-if="matchBoundaryDetails.length" label="采样边界提示" tone="info" :details="matchBoundaryDetails" />
        </div>

        <p class="p-3 m-0 text-xs text-secondary" v-if="matches.isFetching.value" role="status">正在检索 Trace…</p>
        <div v-else-if="errorText(matches.error.value)" class="p-3" role="alert">
          <div :class="noticeBox({ tone: 'danger' })">
            <span>{{ errorText(matches.error.value) }}</span>
            <Button variant="outline" @click="matches.refetch()">重试</Button>
          </div>
        </div>
        <div v-else-if="!enrichedMatches.length" class="p-4">
          <div :class="emptyState">
            <Workflow :size="22" aria-hidden="true" />
            <p class="m-0 text-xs">当前窗口暂无匹配链路</p>
            <Button variant="outline" @click="matches.refetch()">刷新</Button>
          </div>
        </div>
        <VirtualList
          v-else
          :items="enrichedMatches"
          :estimate-size="78"
          :item-key="match => match.traceId"
          class="max-h-[min(420px,55vh)]"
        >
          <template #default="{ item: match }">
          <div
            class="px-3.5 py-2.5 flex items-center justify-between gap-4 flex-wrap cursor-pointer transition-colors border-b border-border-subtle"
            :class="selected?.traceId === match.traceId ? 'bg-selected/60' : 'hover:bg-muted/60'"
            @click="select(match.traceId)"
          >
            <!-- Left: Status + Service/Root Operation + Span Count -->
            <div class="flex items-center gap-2.5 min-w-[240px] flex-1">
              <span
                class="inline-flex items-center gap-1 px-1.5 py-0.5 rounded-full text-[10px] font-mono font-semibold shrink-0"
                :class="match.status === 'ERROR' ? 'bg-danger-subtle text-danger border border-danger-border' : 'bg-muted text-secondary border border-border-subtle'"
              >
                <span class="size-1.5 rounded-full bg-current" aria-hidden="true" />
                {{ match.statusLabel }}
              </span>
              <div class="min-w-0">
                <div class="flex items-center gap-1.5 flex-wrap text-xs">
                  <strong class="font-mono text-foreground">
                    {{ match.rootService || submitted.service }}
                  </strong>
                  <span v-if="match.rootOperation" class="font-mono text-secondary truncate">
                    · {{ match.rootOperation }}
                  </span>
                  <span v-else-if="submitted.keyword" class="font-mono text-secondary truncate">
                    · {{ submitted.keyword }}
                  </span>
                  <span v-else class="text-[11px] text-tertiary">· 展开查看入口操作</span>
                </div>
                <div class="flex items-center gap-2 mt-0.5 text-[11px] text-tertiary font-mono">
                  <span>{{ match.matchedSpanCount }} spans</span>
                  <span v-if="match.matchedErrorCount > 0" class="text-danger font-medium">
                    · {{ match.matchedErrorCount }} errors
                  </span>
                  <span :title="match.firstSeen">· {{ formatCompactTime(match.firstSeen) }}</span>
                </div>
              </div>
            </div>

            <!-- Middle: Duration & Relative Bar -->
            <div class="flex items-center gap-2.5 w-44 shrink-0">
              <div class="flex-1 h-1.5 bg-muted-surface rounded-full overflow-hidden">
                <div
                  class="h-full rounded-full"
                  :class="match.status === 'ERROR' ? 'bg-danger' : 'bg-primary'"
                  :style="{ width: `${match.relativePct}%` }"
                />
              </div>
              <span class="font-mono text-xs font-semibold text-foreground tabular-nums w-14 text-right">
                {{ match.durationLabel }}
              </span>
            </div>

            <!-- Right: Trace ID Copy + Action -->
            <div class="flex items-center gap-2 shrink-0">
              <div class="inline-flex items-center gap-1 px-2 py-0.5 rounded bg-muted border border-border-subtle font-mono text-[11px] text-secondary" :title="match.traceId">
                <span>{{ shortId(match.traceId, 10) }}</span>
                <button
                  type="button"
                  class="text-tertiary hover:text-foreground bg-transparent border-0 p-0 cursor-pointer"
                  aria-label="复制 Trace ID"
                  @click.stop="copyTraceId(match.traceId)"
                >
                  <Check v-if="copiedTraceId === match.traceId" :size="11" class="text-success" aria-hidden="true" />
                  <Copy v-else :size="11" aria-hidden="true" />
                </button>
              </div>
              <Button variant="outline" class="h-7 text-xs" @click.stop="select(match.traceId)">查看调用链</Button>
            </div>
          </div>
          </template>
        </VirtualList>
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
            :label="trace.data.value?.completeness === 'INCOMPLETE' ? '链路不完整' : '采样边界提示'"
            :tone="trace.data.value?.completeness === 'INCOMPLETE' ? 'warning' : 'info'"
            :details="traceBoundaryDetails"
          />
        </div>

        <p class="p-3 m-0 text-xs text-secondary" v-if="trace.isFetching.value" role="status">正在重建调用链…</p>
        <div v-else-if="errorText(trace.error.value)" class="p-3" role="alert">
          <div :class="noticeBox({ tone: 'danger' })">
            <span>{{ errorText(trace.error.value) }}</span>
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
        <div v-else class="p-3">
          <TraceWaterfall :trace="trace.data.value" />
        </div>
      </section>

      <div v-if="!submitted && !selected" :class="emptyState" class="my-4">
        <Workflow :size="24" aria-hidden="true" />
        <p class="m-0 text-xs">选择上方服务或展开「更多筛选」输入 Trace ID 查看分布式调用瀑布图</p>
      </div>
    </div>
  </div>
</template>
