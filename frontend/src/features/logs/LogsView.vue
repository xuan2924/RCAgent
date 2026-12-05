<script setup lang="ts">
import dayjs from 'dayjs'
import { isTraceId, traceIdPattern, traceIdMessage } from '../../shared/observability/trace-id'
import { errorText } from '../../shared/api/client'
import { ref, computed, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { useObservationQuery, queryText, useObservationWindow } from '../../shared/observability/observation-navigation'
import { useQuery } from '@tanstack/vue-query'
import { FileSearch, Search, Filter, Copy, Check, ChevronLeft, ChevronRight, ExternalLink, ChevronDown } from 'lucide-vue-next'
import { queryLogs, type LogView, type LogQuery } from './api'
import Button from '../../shared/ui/button/Button.vue'
import PendingButton from '../../shared/ui/PendingButton.vue'
import TimeRangePicker from '../../shared/observability/TimeRangePicker.vue'
import StatusBadge from '../../shared/ui/StatusBadge.vue'
import ServiceDiscoveryBar from '../../shared/observability/ServiceDiscoveryBar.vue'
import ObservabilityToolbar from '../../shared/observability/ObservabilityToolbar.vue'
import MoreFiltersPopover from '../../shared/observability/MoreFiltersPopover.vue'
import LogHistogram from './LogHistogram.vue'
import SlideDrawer from '../../shared/ui/SlideDrawer.vue'
import JsonTreeViewer from '../../shared/ui/JsonTreeViewer.vue'
import VirtualList from '../../shared/ui/VirtualList.vue'
import { useServiceDiscovery } from '../../shared/observability/use-discovery'
import { formatCompactTime, shortId, toLocalDateTimeInput } from '../../shared/utils/format'
import { parseLogPayload, type ParsedLogPayload } from './log-parser'
import { noticeBox, emptyState, fieldInput, fieldLabel } from '../../shared/ui/recipes'

type DrawerTab = 'structured' | 'raw'

const service = ref(''), domain = ref(''), instance = ref(''), start = ref(''), end = ref(''), keyword = ref(''), traceId = ref(''), validation = ref('')
const severity = ref('')
const severities = ['TRACE', 'DEBUG', 'INFO', 'WARN', 'ERROR', 'FATAL']
const timeWindow = useObservationWindow(start, end)
const submitted = ref<LogQuery | null>(null)
const selectedLog = ref<LogView | null>(null)
const drawerTab = ref<DrawerTab>('structured')
const showEmptyProtocol = ref(false)
const copiedKey = ref<string | null>(null)

const query = useQuery({
  queryKey: ['logs', submitted],
  queryFn: ({ signal }) => queryLogs(submitted.value!, signal),
  enabled: computed(() => submitted.value !== null),
})

const secondaryFilterCount = computed(() => (instance.value.trim() ? 1 : 0) + (traceId.value.trim() ? 1 : 0))

const parsedRows = computed<{ log: LogView; parsed: ParsedLogPayload }[]>(() =>
  (query.data.value?.rows ?? []).map(log => ({
    log,
    parsed: parseLogPayload(log),
  })),
)

const selectedParsed = computed(() => (selectedLog.value ? parseLogPayload(selectedLog.value) : null))

const visibleProtocolFields = computed(() => {
  if (!selectedParsed.value) return []
  return showEmptyProtocol.value
    ? selectedParsed.value.protocolFields
    : selectedParsed.value.protocolFields.filter(f => !f.isNoiseEmpty)
})

const hiddenNoiseCount = computed(() =>
  selectedParsed.value ? selectedParsed.value.protocolFields.filter(f => f.isNoiseEmpty).length : 0,
)

const drawerRawDocument = computed(() => selectedLog.value)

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
    domain: domain.value.trim() || undefined,
    instance: instance.value,
    ...window,
    keyword: keyword.value,
    severity: severity.value || undefined,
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

function openDrawer(log: LogView) {
  selectedLog.value = log
  drawerTab.value = 'structured'
  showEmptyProtocol.value = false
}

watch(useObservationQuery(), scope => {
  submitted.value = null
  selectedLog.value = null
  service.value = queryText(scope.service); instance.value = queryText(scope.instance)
  timeWindow.restore(scope.start, scope.end)
  keyword.value = queryText(scope.keyword); traceId.value = queryText(scope.traceId); validation.value = ''
  severity.value = queryText(scope.severity).toUpperCase()
  if (scope.severity !== undefined && !severities.includes(severity.value)) { validation.value = '证据导航中的日志级别无效'; severity.value = ''; return }
  if (scope.traceId !== undefined && !isTraceId(traceId.value)) { validation.value = traceIdMessage; return }
  if (!scope.service && !scope.start && !scope.end) return
  if (!/^[a-zA-Z0-9._:-]{1,128}$/.test(service.value)) { validation.value = '证据导航中的服务无效'; return }
  const from = queryText(scope.start), to = queryText(scope.end)
  const lower = dayjs(from), upper = dayjs(to)
  if (!lower.isValid() || !upper.isValid() || !upper.isAfter(lower) || upper.diff(lower) > 86400000) {
    validation.value = '时间范围须递增且不超过 24 小时'; return
  }
  submitted.value = { service: service.value, instance: instance.value, start: from, end: to, severity: severity.value || undefined, keyword: keyword.value, traceId: traceId.value || undefined, offset: 0 }
}, { immediate: true })

const serviceDiscovery = useServiceDiscovery(start, end, computed(() => !validation.value))

function applyFilter(type: 'instance' | 'traceId' | 'keyword', value: string) {
  if (type === 'instance') instance.value = value
  else if (type === 'traceId') traceId.value = value
  else keyword.value = value
  ensureDefaultWindow()
  search()
}

async function copyField(key: string, value: string) {
  try {
    await navigator.clipboard?.writeText(value)
    copiedKey.value = key
    setTimeout(() => {
      if (copiedKey.value === key) copiedKey.value = null
    }, 1400)
  } catch {
    copiedKey.value = null
  }
}
</script>
<template>
  <div class="flex-1 flex flex-col min-w-0">
    <ObservabilityToolbar title="日志查询">
      <form class="flex flex-wrap items-center gap-2 flex-1 min-w-0" @submit.prevent="search">
        <input
          v-model="service"
          required
          maxlength="128"
          aria-label="服务"
          placeholder="服务名 *"
          class="w-36 shrink-0"
          :class="fieldInput"
        />
        <input
          v-model="domain"
          maxlength="64"
          aria-label="业务域（可选）"
          placeholder="业务域"
          class="w-28 shrink-0"
          :class="fieldInput"
        />
        <div class="relative flex-1 min-w-[160px] max-w-md">
          <Search :size="13" class="text-placeholder absolute left-2.5 top-2.5 pointer-events-none" aria-hidden="true" />
          <input
            v-model="keyword"
            maxlength="256"
            aria-label="消息关键字"
            placeholder="检索日志正文或属性关键字..."
            class="pl-7"
            :class="fieldInput"
          />
        </div>
        <label :class="fieldLabel">日志级别
          <select v-model="severity" aria-label="日志级别" :class="fieldInput">
            <option value="">全部级别</option>
            <option v-for="level in severities" :key="level" :value="level">{{ level }}</option>
          </select>
        </label>
        <TimeRangePicker v-model:start="start" v-model:end="end" />

        <MoreFiltersPopover :active-count="secondaryFilterCount">
          <div class="space-y-2.5">
            <label :class="fieldLabel">
              实例（可选）
              <input
                v-model="instance"
                maxlength="128"
                aria-label="实例（可选）"
                placeholder="例如 gateway-1"
                :class="fieldInput"
              />
            </label>
            <label :class="fieldLabel">
              Trace ID（32 位十六进制）
              <input
                v-model="traceId"
                :pattern="traceIdPattern"
                maxlength="32"
                aria-label="Trace ID"
                placeholder="例如 4bf92f3577b34da6a3ce929d0e0e4736"
                class="font-mono"
                :class="fieldInput"
              />
            </label>
          </div>
        </MoreFiltersPopover>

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

    <section class="flex-1 flex flex-col bg-surface min-h-0" aria-live="polite">
      <p v-if="query.data.value?.resolution?.aliased" data-testid="service-resolution" :class="noticeBox({ tone: 'info' })" class="m-3 mb-0">
        输入服务 <span class="font-mono">{{ query.data.value.resolution.input }}</span> 已解析为规范服务 <span class="font-mono font-medium">{{ query.data.value.resolution.service }}</span>
        <template v-if="query.data.value.resolution.domain">（业务域 {{ query.data.value.resolution.domain }}）</template>
      </p>
      <p class="p-4 text-xs text-secondary" v-if="query.isFetching.value" role="status">正在查询日志…</p>
      <div v-else-if="errorText(query.error.value)" class="p-4">
        <div role="alert" :class="noticeBox({ tone: 'danger' })">
          <span>{{ errorText(query.error.value) }}</span>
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

        <div class="flex-1 min-h-0 flex flex-col" role="table" aria-label="日志查询结果">
          <div role="row" class="grid grid-cols-[7rem_5rem_11rem_minmax(0,1fr)_7rem] bg-muted border-b border-border text-[11px] font-semibold text-secondary shrink-0">
            <div role="columnheader" class="py-2 pl-4 pr-2">时间</div>
            <div role="columnheader" class="py-2 px-2">级别</div>
            <div role="columnheader" class="py-2 px-2">服务 / 实例</div>
            <div role="columnheader" class="py-2 px-2">日志正文与关键属性</div>
            <div role="columnheader" class="py-2 pl-2 pr-4 text-right">Trace</div>
          </div>
          <VirtualList
            :items="parsedRows"
            :estimate-size="64"
            :item-key="item => `${item.log.service}:${item.log.timestamp}:${item.log.eventId}`"
            class="flex-1 min-h-[240px] text-xs"
            role="rowgroup"
          >
            <template #default="{ item }">
              <div
                role="row"
                data-slot="log-row"
                class="grid grid-cols-[7rem_5rem_11rem_minmax(0,1fr)_7rem] cursor-pointer transition-colors align-top border-b border-border-subtle"
                :class="selectedLog?.eventId === item.log.eventId ? 'bg-selected/60' : 'hover:bg-muted/70'"
                @click="openDrawer(item.log)"
              >
                <div role="cell" class="py-2 pl-4 pr-2 font-mono text-[11px] text-tertiary tabular-nums whitespace-nowrap" :title="item.log.timestamp">
                  {{ formatCompactTime(item.log.timestamp) }}
                </div>
                <div role="cell" class="py-2 px-2 whitespace-nowrap">
                  <StatusBadge :status="item.log.severity" :dot="false" />
                </div>
                <div role="cell" class="py-2 px-2 font-mono text-[11px] text-secondary truncate" :title="`${item.log.service}:${item.log.instance}`">
                  <span class="text-foreground font-medium">{{ item.log.service }}</span><span class="text-tertiary">:{{ item.log.instance }}</span>
                </div>
                <div role="cell" class="py-2 px-2 min-w-0">
                  <div class="text-xs text-foreground truncate font-medium" :title="item.parsed.displayBody">
                    {{ item.parsed.displayBody }}
                  </div>
                  <div v-if="item.parsed.highlights.length" class="flex flex-wrap items-center gap-1 mt-1">
                    <span
                      v-for="tag in item.parsed.highlights"
                      :key="tag.key"
                      class="inline-flex items-center px-1.5 py-0 rounded bg-muted border border-border-subtle font-mono text-[10px] text-secondary"
                    >
                      {{ tag.key }}={{ tag.value }}
                    </span>
                  </div>
                </div>
                <div role="cell" class="py-2 pl-2 pr-4 text-right font-mono text-[11px] whitespace-nowrap">
                  <RouterLink
                    v-if="item.log.traceId"
                    :to="{ path: '/traces', query: { traceId: item.log.traceId, start: submitted.start, end: submitted.end } }"
                    class="inline-flex items-center gap-1 text-primary hover:underline no-underline"
                    :title="item.log.traceId"
                    @click.stop
                  >
                    {{ shortId(item.log.traceId) }}
                  </RouterLink>
                  <span v-else class="text-tertiary">未关联</span>
                </div>
              </div>
            </template>
          </VirtualList>
        </div>

        <div class="px-4 py-2 border-t border-border bg-muted/60 flex items-center justify-between text-xs text-secondary shrink-0 mt-auto">
          <span class="font-mono tabular-nums">当前页 {{ query.data.value.rows.length }} 条 · 偏移 {{ submitted.offset }}</span>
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
      width-class="w-[min(540px,95vw)]"
      @update:open="!$event && (selectedLog = null)"
    >
      <div v-if="selectedLog && selectedParsed" class="space-y-4">
        <!-- Drawer Top Meta + Tabs -->
        <div class="flex items-center justify-between gap-2 flex-wrap border-b border-border-subtle pb-2.5">
          <div class="inline-flex items-center bg-muted-surface border border-border rounded-md p-0.5 text-xs" role="tablist" aria-label="日志检视视图">
            <button
              type="button"
              role="tab"
              :aria-selected="drawerTab === 'structured'"
              class="px-2.5 py-1 rounded border-0 bg-transparent text-secondary font-medium cursor-pointer transition-colors"
              :class="{ 'bg-surface! text-primary! font-semibold! shadow-selected-control!': drawerTab === 'structured' }"
              @click="drawerTab = 'structured'"
            >
              结构化视图
            </button>
            <button
              type="button"
              role="tab"
              :aria-selected="drawerTab === 'raw'"
              class="px-2.5 py-1 rounded border-0 bg-transparent text-secondary font-medium cursor-pointer transition-colors"
              :class="{ 'bg-surface! text-primary! font-semibold! shadow-selected-control!': drawerTab === 'raw' }"
              @click="drawerTab = 'raw'"
            >
              原始 JSON
            </button>
          </div>

          <div class="flex items-center gap-2">
            <StatusBadge :status="selectedLog.severity" />
            <RouterLink
              v-if="selectedLog.traceId && submitted"
              :to="{ path: '/traces', query: { traceId: selectedLog.traceId, start: submitted.start, end: submitted.end } }"
              class="inline-flex items-center gap-1 text-xs font-medium text-primary hover:underline no-underline"
            >
              调用链瀑布图 <ExternalLink :size="12" aria-hidden="true" />
            </RouterLink>
          </div>
        </div>

        <!-- Tab 1: Structured View -->
        <div v-if="drawerTab === 'structured'" class="space-y-4">
          <div class="rounded-lg border border-border-subtle bg-muted/60 p-3 space-y-1.5">
            <div class="flex items-center justify-between gap-2">
              <span class="text-[11px] font-semibold text-tertiary">日志正文</span>
              <button
                type="button"
                class="inline-flex items-center gap-1 text-[11px] text-secondary hover:text-foreground bg-transparent border-0 p-0 cursor-pointer"
                @click="copyField('body', selectedParsed.displayBody)"
              >
                <Check v-if="copiedKey === 'body'" :size="11" class="text-success" aria-hidden="true" />
                <Copy v-else :size="11" aria-hidden="true" />
                {{ copiedKey === 'body' ? '已复制' : '复制正文' }}
              </button>
            </div>
            <pre class="m-0 font-mono text-xs text-foreground whitespace-pre-wrap break-all leading-relaxed">{{ selectedParsed.displayBody }}</pre>
          </div>

          <!-- Core Identity Fields -->
          <div>
            <div class="text-[11px] font-semibold text-tertiary mb-1.5">核心身份属性</div>
            <div class="border border-border rounded-md divide-y divide-border-subtle text-xs font-mono">
              <div
                v-for="field in selectedParsed.identityFields"
                :key="field.key"
                class="px-2.5 py-1.5 flex items-center justify-between gap-2 hover:bg-muted group"
              >
                <span class="text-tertiary shrink-0">{{ field.key }}</span>
                <div class="flex items-center gap-1.5 min-w-0">
                  <span class="text-foreground truncate" :title="field.value">{{ field.value }}</span>
                  <button
                    v-if="field.value !== '-'"
                    type="button"
                    title="复制值"
                    class="opacity-0 group-hover:opacity-100 text-tertiary hover:text-foreground p-0.5 bg-transparent border-0 cursor-pointer shrink-0"
                    @click="copyField(field.key, field.value)"
                  >
                    <Check v-if="copiedKey === field.key" :size="11" class="text-success" aria-hidden="true" />
                    <Copy v-else :size="11" aria-hidden="true" />
                  </button>
                  <button
                    v-if="field.filterKind"
                    type="button"
                    title="按此字段筛选"
                    class="opacity-0 group-hover:opacity-100 text-primary p-0.5 bg-transparent border-0 cursor-pointer shrink-0"
                    @click="applyFilter(field.filterKind, field.value)"
                  >
                    <Filter :size="12" aria-hidden="true" />
                  </button>
                </div>
              </div>
            </div>
          </div>

          <!-- Business Attributes -->
          <div v-if="selectedParsed.attributeFields.length">
            <div class="text-[11px] font-semibold text-tertiary mb-1.5">业务 Attributes</div>
            <div class="border border-border rounded-md divide-y divide-border-subtle text-xs font-mono">
              <div
                v-for="field in selectedParsed.attributeFields"
                :key="field.key"
                class="px-2.5 py-1.5 flex items-center justify-between gap-2 hover:bg-muted group"
              >
                <span class="text-tertiary shrink-0">{{ field.key }}</span>
                <div class="flex items-center gap-1.5 min-w-0">
                  <span class="text-foreground truncate" :title="field.value">{{ field.value }}</span>
                  <button
                    type="button"
                    title="复制值"
                    class="opacity-0 group-hover:opacity-100 text-tertiary hover:text-foreground p-0.5 bg-transparent border-0 cursor-pointer shrink-0"
                    @click="copyField(`attr-${field.key}`, field.value)"
                  >
                    <Check v-if="copiedKey === `attr-${field.key}`" :size="11" class="text-success" aria-hidden="true" />
                    <Copy v-else :size="11" aria-hidden="true" />
                  </button>
                  <button
                    v-if="field.filterKind"
                    type="button"
                    title="按此值加入关键字筛选"
                    class="opacity-0 group-hover:opacity-100 text-primary p-0.5 bg-transparent border-0 cursor-pointer shrink-0"
                    @click="applyFilter(field.filterKind, field.value)"
                  >
                    <Filter :size="12" aria-hidden="true" />
                  </button>
                </div>
              </div>
            </div>
          </div>

          <!-- OTel Protocol Metadata -->
          <div v-if="selectedParsed.protocolFields.length">
            <div class="flex items-center justify-between gap-2 mb-1.5">
              <span class="text-[11px] font-semibold text-tertiary">协议元信息</span>
              <button
                v-if="hiddenNoiseCount > 0"
                type="button"
                class="inline-flex items-center gap-1 text-[11px] text-secondary hover:text-primary bg-transparent border-0 p-0 cursor-pointer"
                @click="showEmptyProtocol = !showEmptyProtocol"
              >
                <ChevronDown :size="11" :class="showEmptyProtocol ? 'rotate-180' : ''" class="transition-transform" aria-hidden="true" />
                {{ showEmptyProtocol ? '收起空字段' : `显示 ${hiddenNoiseCount} 个空字段` }}
              </button>
            </div>
            <div v-if="visibleProtocolFields.length" class="border border-border-subtle rounded-md divide-y divide-border-subtle text-xs font-mono">
              <div
                v-for="field in visibleProtocolFields"
                :key="field.key"
                class="px-2.5 py-1 flex items-center justify-between gap-2"
              >
                <span class="text-tertiary shrink-0">{{ field.key }}</span>
                <span class="text-secondary truncate" :title="field.value">{{ field.value || '""' }}</span>
              </div>
            </div>
            <p v-else class="m-0 text-xs text-tertiary">协议空字段已自动折叠</p>
          </div>
        </div>

        <!-- Tab 2: Pretty Unescaped JSON Tree -->
        <div v-else>
          <JsonTreeViewer :data="drawerRawDocument" :default-expand-depth="3" />
        </div>
      </div>
    </SlideDrawer>
  </div>
</template>
