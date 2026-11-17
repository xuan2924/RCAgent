<script setup lang="ts">
import { isTraceId, traceIdPattern, traceIdMessage } from '../api/trace-id'
import { ref, computed, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { useObservationQuery, queryText, useObservationWindow } from '../observation-navigation'
import { useQuery } from '@tanstack/vue-query'
import { FileSearch, Search, Filter, Copy, Check, ChevronLeft, ChevronRight, ExternalLink } from 'lucide-vue-next'
import { queryLogs, type LogEntry, type LogQuery } from '../api/logs'
import Button from '../components/ui/button/Button.vue'
import PendingButton from '../components/PendingButton.vue'
import TimeRangePicker from '../components/TimeRangePicker.vue'
import StatusBadge from '../components/StatusBadge.vue'
import ServiceDiscoveryBar from '../components/ServiceDiscoveryBar.vue'
import ObservabilityToolbar from '../components/ObservabilityToolbar.vue'
import LogHistogram from '../components/LogHistogram.vue'
import SlideDrawer from '../components/SlideDrawer.vue'
import { useServiceDiscovery } from '../discovery'
import { extractStructuredFields, formatCompactTime, shortId, toLocalDateTimeInput, tryParseJson } from '../utils/format'
import { noticeBox, emptyState, fieldInput, codeBlock } from '../components/ui/recipes'

const service = ref(''), instance = ref(''), start = ref(''), end = ref(''), keyword = ref(''), traceId = ref(''), validation = ref('')
const timeWindow = useObservationWindow(start, end)
const submitted = ref<LogQuery | null>(null)
const selectedLog = ref<LogEntry | null>(null)
const copied = ref(false)

const query = useQuery({
  queryKey: ['logs', submitted],
  queryFn: () => queryLogs(submitted.value!),
  enabled: computed(() => submitted.value !== null),
})

function ensureDefaultWindow() {
  if (start.value && end.value) return
  const now = Date.now()
  start.value = toLocalDateTimeInput(now - 3600_000)
  end.value = toLocalDateTimeInput(now)
}

function quickQuery(svc: string, kw = '') {
  service.value = svc
  if (kw) keyword.value = kw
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
  selectedLog.value = null
  const next = {
    service: service.value,
    instance: instance.value,
    ...window,
    keyword: keyword.value,
    traceId: traceId.value || undefined,
    offset: 0,
  }
  if (JSON.stringify(next) === JSON.stringify(submitted.value)) void query.refetch()
  else submitted.value = next
}

function page(offset: number) {
  if (submitted.value) {
    selectedLog.value = null
    submitted.value = { ...submitted.value, offset }
  }
}

watch(useObservationQuery(), scope => {
  submitted.value = null
  selectedLog.value = null
  service.value = queryText(scope.service); instance.value = queryText(scope.instance)
  timeWindow.restore(scope.start, scope.end)
  keyword.value = queryText(scope.keyword); traceId.value = queryText(scope.traceId); validation.value = ''
  if (scope.traceId !== undefined && !isTraceId(traceId.value)) { validation.value = traceIdMessage; return }
  if (!scope.service && !scope.start && !scope.end) return
  if (!/^[a-zA-Z0-9._:-]{1,128}$/.test(service.value)) { validation.value = '证据导航中的服务无效'; return }
  const from = queryText(scope.start), to = queryText(scope.end)
  const lower = Date.parse(from), upper = Date.parse(to)
  if (!Number.isFinite(lower) || !Number.isFinite(upper) || upper <= lower || upper - lower > 86400000) {
    validation.value = '时间范围须递增且不超过 24 小时'; return
  }
  submitted.value = { service: service.value, instance: instance.value, start: from, end: to, keyword: keyword.value, traceId: traceId.value || undefined, offset: 0 }
}, { immediate: true })

const serviceDiscovery = useServiceDiscovery(start, end, computed(() => !validation.value))

const drawerFields = computed(() => {
  if (!selectedLog.value) return []
  const log = selectedLog.value
  const base: [string, string, 'instance' | 'traceId' | 'keyword' | null][] = [
    ['service', log.service, null],
    ['instance', log.instance, 'instance'],
    ['severity', log.severity, null],
    ['timestamp (UTC)', log.timestamp, null],
    ['event_id', log.eventId, null],
    ['trace_id', log.traceId ?? '-', log.traceId ? 'traceId' : null],
    ['span_id', log.spanId ?? '-', null],
  ]
  const parsed = extractStructuredFields(log.message)
  for (const [k, v] of Object.entries(parsed)) {
    base.push([k, v, 'keyword'])
  }
  return base
})

const parsedMessageJson = computed(() => (selectedLog.value ? tryParseJson(selectedLog.value.message) : null))

function applyFilter(type: 'instance' | 'traceId' | 'keyword', value: string) {
  if (type === 'instance') instance.value = value
  else if (type === 'traceId') traceId.value = value
  else keyword.value = value
  ensureDefaultWindow()
  search()
}

async function copyRaw(log: LogEntry) {
  try {
    await navigator.clipboard?.writeText(JSON.stringify(log, null, 2))
    copied.value = true
    setTimeout(() => { copied.value = false }, 1500)
  } catch {
    copied.value = false
  }
}
</script>
<template>
  <div class="flex-1 flex flex-col min-h-0">
    <ObservabilityToolbar title="日志查询">
      <form class="flex flex-wrap items-center gap-2 flex-1 min-w-0" @submit.prevent="search">
        <input
          v-model="service"
          required
          maxlength="128"
          aria-label="服务"
          placeholder="服务名 *"
          class="w-36"
          :class="fieldInput"
        />
        <input
          v-model="instance"
          maxlength="128"
          aria-label="实例（可选）"
          placeholder="实例"
          class="w-28"
          :class="fieldInput"
        />
        <div class="relative flex-1 min-w-[180px]">
          <Search :size="13" class="text-placeholder absolute left-2.5 top-2.5 pointer-events-none" aria-hidden="true" />
          <input
            v-model="keyword"
            maxlength="256"
            aria-label="消息关键字"
            placeholder="关键字过滤..."
            class="pl-7"
            :class="fieldInput"
          />
        </div>
        <input
          v-model="traceId"
          :pattern="traceIdPattern"
          maxlength="32"
          aria-label="Trace ID"
          placeholder="Trace ID (32位)"
          class="w-40 font-mono"
          :class="fieldInput"
        />
        <TimeRangePicker v-model:start="start" v-model:end="end" />
        <PendingButton :pending="query.isFetching.value" reason="正在读取日志" type="submit">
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
          @select="quickQuery($event)"
          @refresh="serviceDiscovery.refresh()"
        />
        <p v-if="validation" role="alert" :class="noticeBox({ tone: 'danger' })" class="w-full m-0">{{ validation }}</p>
      </template>
    </ObservabilityToolbar>

    <section class="flex-1 flex flex-col min-h-0 bg-surface" aria-live="polite">
      <p class="p-4 text-xs text-secondary" v-if="query.isFetching.value" role="status">正在查询日志…</p>
      <div v-else-if="query.error.value" class="p-4">
        <div role="alert" :class="noticeBox({ tone: 'danger' })">
          <span>{{ query.error.value.message }}</span>
          <Button variant="outline" @click="query.refetch()">重试</Button>
        </div>
      </div>
      <div v-else-if="!submitted" class="p-6">
        <div :class="emptyState">
          <FileSearch :size="24" aria-hidden="true" />
          <p class="m-0 text-xs">选择上方服务或输入查询条件检索 ClickHouse 日志</p>
        </div>
      </div>
      <div v-else-if="!query.data.value?.rows.length" class="p-6">
        <div :class="emptyState">
          <FileSearch :size="24" aria-hidden="true" />
          <p class="m-0 text-xs">该窗口暂无日志记录</p>
          <Button variant="outline" @click="query.refetch()">刷新</Button>
        </div>
      </div>
      <template v-else>
        <LogHistogram :rows="query.data.value.rows" />

        <div class="flex-1 overflow-y-auto min-h-0">
          <table class="w-full text-left border-collapse table-fixed">
            <thead class="sticky top-0 z-10 bg-muted border-b border-border text-[11px] font-semibold text-secondary">
              <tr>
                <th class="py-1.5 pl-4 pr-2 w-28">时间</th>
                <th class="py-1.5 px-2 w-20">级别</th>
                <th class="py-1.5 px-2 w-40">服务 / 实例</th>
                <th class="py-1.5 px-2">日志摘要</th>
                <th class="py-1.5 pl-2 pr-4 w-28 text-right">Trace</th>
              </tr>
            </thead>
            <tbody class="divide-y divide-border-subtle text-xs">
              <tr
                v-for="log in query.data.value.rows"
                :key="`${log.service}:${log.timestamp}:${log.eventId}`"
                class="cursor-pointer transition-colors"
                :class="selectedLog?.eventId === log.eventId ? 'bg-selected/60' : 'hover:bg-muted/70'"
                @click="selectedLog = log"
              >
                <td class="py-1.5 pl-4 pr-2 font-mono text-[11px] text-tertiary tabular-nums whitespace-nowrap" :title="log.timestamp">
                  {{ formatCompactTime(log.timestamp) }}
                </td>
                <td class="py-1.5 px-2 whitespace-nowrap">
                  <StatusBadge :status="log.severity" :dot="false" />
                </td>
                <td class="py-1.5 px-2 font-mono text-[11px] text-secondary truncate" :title="`${log.service}:${log.instance}`">
                  <span class="text-foreground font-medium">{{ log.service }}</span><span class="text-tertiary">:{{ log.instance }}</span>
                </td>
                <td class="py-1.5 px-2 text-foreground truncate font-mono text-xs">
                  {{ log.message }}
                </td>
                <td class="py-1.5 pl-2 pr-4 text-right font-mono text-[11px] whitespace-nowrap">
                  <RouterLink
                    v-if="log.traceId"
                    :to="{ path: '/traces', query: { traceId: log.traceId, start: submitted.start, end: submitted.end } }"
                    class="text-primary hover:underline no-underline"
                    :title="log.traceId"
                    @click.stop
                  >
                    {{ shortId(log.traceId) }}
                  </RouterLink>
                  <span v-else class="text-tertiary">未关联</span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>

        <div class="px-4 py-2 border-t border-border bg-muted/60 flex items-center justify-between text-xs text-secondary shrink-0">
          <span class="font-mono">当前页 {{ query.data.value.rows.length }} 条 · 偏移 {{ submitted.offset }}</span>
          <div class="flex items-center gap-1.5">
            <Button v-if="submitted.offset > 0" variant="outline" class="h-7 px-2" @click="page(Math.max(0, submitted.offset - 100))">
              <ChevronLeft :size="13" aria-hidden="true" />上一页
            </Button>
            <Button v-if="query.data.value.nextOffset !== null" variant="outline" class="h-7 px-2" @click="page(query.data.value.nextOffset)">
              下一页<ChevronRight :size="13" aria-hidden="true" />
            </Button>
            <span v-else-if="query.data.value.hasMore" class="text-[11px] text-warning">已达翻页上限，请缩小时间范围</span>
          </div>
        </div>
      </template>
    </section>

    <SlideDrawer
      :open="selectedLog !== null"
      title="日志字段检视"
      :description="selectedLog ? `${selectedLog.service}:${selectedLog.instance} · ${selectedLog.timestamp}` : ''"
      @update:open="!$event && (selectedLog = null)"
    >
      <div v-if="selectedLog" class="space-y-4">
        <div class="flex items-center justify-between gap-2">
          <StatusBadge :status="selectedLog.severity" />
          <RouterLink
            v-if="selectedLog.traceId && submitted"
            :to="{ path: '/traces', query: { traceId: selectedLog.traceId, start: submitted.start, end: submitted.end } }"
            class="inline-flex items-center gap-1 text-xs font-medium text-primary hover:underline no-underline"
          >
            查看调用链瀑布图 <ExternalLink :size="12" aria-hidden="true" />
          </RouterLink>
        </div>

        <div>
          <div class="text-[11px] font-semibold text-tertiary uppercase mb-1">日志正文</div>
          <pre :class="codeBlock">{{ parsedMessageJson ? JSON.stringify(parsedMessageJson, null, 2) : selectedLog.message }}</pre>
        </div>

        <div>
          <div class="text-[11px] font-semibold text-tertiary uppercase mb-1.5">结构化字段（悬停可一键筛选）</div>
          <div class="border border-border rounded-md divide-y divide-border-subtle text-xs font-mono">
            <div
              v-for="[k, v, filterKind] in drawerFields"
              :key="k"
              class="px-2.5 py-1.5 flex items-center justify-between gap-2 hover:bg-muted group"
            >
              <span class="text-tertiary shrink-0">{{ k }}</span>
              <div class="flex items-center gap-1.5 min-w-0">
                <span class="text-foreground truncate" :title="v">{{ v }}</span>
                <button
                  v-if="filterKind"
                  type="button"
                  title="按此字段值筛选"
                  class="opacity-0 group-hover:opacity-100 text-primary p-0.5 bg-transparent border-0 cursor-pointer shrink-0"
                  @click="applyFilter(filterKind, v)"
                >
                  <Filter :size="12" aria-hidden="true" />
                </button>
              </div>
            </div>
          </div>
        </div>

        <div>
          <div class="flex items-center justify-between mb-1">
            <span class="text-[11px] font-semibold text-tertiary uppercase">Raw JSON</span>
            <button
              type="button"
              class="inline-flex items-center gap-1 text-xs text-secondary hover:text-foreground bg-transparent border-0 cursor-pointer"
              @click="copyRaw(selectedLog)"
            >
              <Check v-if="copied" :size="12" class="text-success" aria-hidden="true" />
              <Copy v-else :size="12" aria-hidden="true" />
              {{ copied ? '已复制' : '复制' }}
            </button>
          </div>
          <pre :class="codeBlock">{{ JSON.stringify(selectedLog, null, 2) }}</pre>
        </div>
      </div>
    </SlideDrawer>
  </div>
</template>
