<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { useObservationQuery, queryText, useObservationWindow, correlationLocation } from '../observation-navigation'
import { useQuery } from '@tanstack/vue-query'
import { Workflow, Search } from 'lucide-vue-next'
import { queryTrace, queryTraces, traceWarning, type TraceWindow, type TraceSearch } from '../api/traces'
import Button from '../components/ui/button/Button.vue'
import PendingButton from '../components/PendingButton.vue'
import TraceChart from '../components/TraceChart.vue'
import TraceCoverageNotice from '../components/TraceCoverageNotice.vue'
import TimeRangePicker from '../components/TimeRangePicker.vue'
import HelpTip from '../components/HelpTip.vue'
import StatusBadge from '../components/StatusBadge.vue'

const service = ref(''), instance = ref(''), keyword = ref(''), traceId = ref(''), start = ref(''), end = ref(''), validation = ref('')
const timeWindow = useObservationWindow(start, end)
const submitted = ref<TraceSearch | null>(null), selected = ref<TraceWindow | null>(null)
const matches = useQuery({ queryKey: ['traces', submitted], queryFn: () => queryTraces(submitted.value!), enabled: computed(() => submitted.value !== null) })
const trace = useQuery({ queryKey: ['trace', selected], queryFn: () => queryTrace(selected.value!), enabled: computed(() => selected.value !== null) })
const pending = computed(() => matches.isFetching.value || trace.isFetching.value)

watch(useObservationQuery(), query => {
  traceId.value = queryText(query.traceId); timeWindow.restore(query.start, query.end)
  service.value = queryText(query.service); instance.value = queryText(query.instance)
  validation.value = ''
  if ((query.start || query.end) && !timeWindow.resolve()) {
    submitted.value = null; selected.value = null; validation.value = '时间范围须递增且不超过 24 小时'; return
  }
  submitted.value = !traceId.value && service.value && queryText(query.start) && queryText(query.end)
    ? { service: service.value, instance: instance.value || undefined, start: queryText(query.start), end: queryText(query.end) } : null
  selected.value = traceId.value && queryText(query.start) && queryText(query.end) ? { traceId: traceId.value, start: queryText(query.start), end: queryText(query.end) } : null
}, { immediate: true })

function ensureDefaultWindow() {
  if (start.value && end.value) return
  const now = Date.now()
  const toLocal = (ms: number) => new Date(ms - new Date(ms).getTimezoneOffset() * 60000).toISOString().slice(0, 23)
  start.value = toLocal(now - 3600_000)
  end.value = toLocal(now)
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
  if (!window) {
    validation.value = '时间范围须递增且不超过 24 小时'
    return
  }
  if (traceId.value) {
    submitted.value = null
    const next = { ...window, traceId: traceId.value }
    if (JSON.stringify(selected.value) === JSON.stringify(next)) void trace.refetch()
    else selected.value = next
  } else {
    selected.value = null
    const next = { ...window, service: service.value, instance: instance.value, keyword: keyword.value }
    if (JSON.stringify(submitted.value) === JSON.stringify(next)) void matches.refetch()
    else submitted.value = next
  }
}

function select(id: string) {
  if (submitted.value) selected.value = { traceId: id, start: submitted.value.start, end: submitted.value.end }
}
</script>
<template>
  <header>
    <div>
      <div class="flex items-center gap-2">
        <h1>调用链查询</h1>
        <HelpTip text="根据已采集 Span 的父标识重建调用链。图中没有的节点不代表没有发生调用，采样和数据延迟可能影响完整性。" />
      </div>
      <p class="help">按服务检索候选链路或通过 Trace ID 直接重建单次分布式调用瀑布图。</p>
    </div>
  </header>

  <section class="filter-bar" aria-label="调用链筛选工具栏">
    <form @submit.prevent="search">
      <div class="filter-row">
        <label class="filter-field filter-field-sm">
          <span>服务</span>
          <input v-model="service" :required="!traceId" maxlength="128" placeholder="order-service" />
        </label>
        <label class="filter-field filter-field-sm">
          <span>实例（可选）</span>
          <input v-model="instance" maxlength="128" placeholder="全部实例" />
        </label>
        <label class="filter-field">
          <span>操作关键字（可选）</span>
          <input v-model="keyword" maxlength="200" placeholder="例如 POST /orders" />
        </label>
        <label class="filter-field filter-field-lg">
          <span class="flex items-center gap-1">
            Trace ID（可选直查）
            <HelpTip text="Trace ID 为非零、32 位小写十六进制；直接查询时不使用服务、实例和关键字筛选，避免误删跨服务父节点。" />
          </span>
          <input v-model="traceId" class="font-mono" maxlength="32" pattern="(?!0{32}$)[0-9a-f]{32}" placeholder="32 位十六进制 Trace ID" />
        </label>
      </div>
      <div class="filter-row justify-between">
        <TimeRangePicker v-model:start="start" v-model:end="end" step="0.001" />
        <div class="filter-actions">
          <PendingButton :pending="pending" reason="正在读取调用链，请等待查询结束" type="submit">
            <Search :size="14" aria-hidden="true" />查询调用链
          </PendingButton>
        </div>
      </div>
      <p v-if="validation" class="error m-0" role="alert">{{ validation }}</p>
    </form>
  </section>

  <section v-if="submitted" class="panel log-results" aria-live="polite">
    <div class="section-heading">
      <div class="flex items-center gap-2">
        <h2>匹配的 Trace</h2>
        <HelpTip text="数量只统计筛选命中的 Span 标识，不是整条调用链的总数。" />
      </div>
    </div>
    <TraceCoverageNotice v-if="!matches.isFetching.value && !matches.error.value" :coverage="matches.data.value?.traceCoverage" />
    <p v-if="matches.isFetching.value" role="status">正在检索 Trace…</p>
    <div v-else-if="matches.error.value" class="error" role="alert">
      {{ matches.error.value.message }}
      <Button variant="outline" @click="matches.refetch()">重试</Button>
    </div>
    <div v-else-if="!matches.data.value?.traces.length" class="empty">
      <Workflow :size="28" aria-hidden="true" />
      <p>当前窗口暂无匹配链路，可能尚未就绪或未被采样。</p>
      <div class="quick-actions">
        <Button variant="outline" @click="matches.refetch()">刷新</Button>
      </div>
    </div>
    <template v-else>
      <p v-if="matches.data.value.truncated" class="notice">检索结果已截断，请缩小窗口或筛选范围。</p>
      <ul class="task-list">
        <li v-for="match in matches.data.value.traces" :key="match.traceId" class="log-record">
          <div class="section-heading m-0">
            <div class="flex items-center gap-3 flex-wrap">
              <code>{{ match.traceId }}</code>
              <span class="text-xs text-secondary">匹配 Span：{{ match.matchedSpanCount }} · 其中含 ERROR：{{ match.matchedErrorCount }}</span>
            </div>
            <Button variant="outline" @click="select(match.traceId)">查看调用链</Button>
          </div>
        </li>
      </ul>
    </template>
  </section>

  <section v-if="selected" class="panel log-results" aria-live="polite">
    <div class="section-heading">
      <div>
        <div class="flex items-center gap-2">
          <h2>调用链瀑布图</h2>
          <code>{{ selected.traceId }}</code>
          <HelpTip text="横轴为相对最早观测的毫秒偏移；层级只来自可确定的父关系，零耗时可在明细表查看。" />
        </div>
      </div>
    </div>
    <TraceCoverageNotice v-if="!trace.isFetching.value && !trace.error.value" :coverage="trace.data.value?.traceCoverage" />
    <p v-if="trace.isFetching.value" role="status">正在重建调用链…</p>
    <div v-else-if="trace.error.value" class="error" role="alert">
      {{ trace.error.value.message }}
      <Button variant="outline" @click="trace.refetch()">重试</Button>
    </div>
    <div v-else-if="!trace.data.value?.nodes.length" class="empty">
      <Workflow :size="28" aria-hidden="true" />
      <p>该窗口没有可读取的 Span，不能判断服务正常。</p>
      <Button variant="outline" @click="trace.refetch()">刷新</Button>
    </div>
    <template v-else>
      <p class="notice">{{ trace.data.value.completeness === 'INCOMPLETE' ? '存在缺失、截断或异常关系，不能完整重建。' : '已收到的父关系可连接，但完整性仍未确认；可能存在未采集的子 Span。' }}</p>
      <ul v-if="trace.data.value.warnings.length">
        <li v-for="warning in trace.data.value.warnings" :key="warning">{{ traceWarning(warning) }}</li>
      </ul>
      <p v-if="trace.data.value.missingParentIds.length" class="series-labels">缺失的父标识：{{ trace.data.value.missingParentIds.join('、') }}</p>
      <TraceChart :nodes="trace.data.value.nodes" />
      <div class="metric-table trace-table">
        <table>
          <caption>Span 明细（展开操作名称查看原始时间、父标识与属性）</caption>
          <colgroup>
            <col class="trace-name-column" />
            <col class="trace-id-column" />
            <col class="trace-status-column" />
            <col class="trace-number-column" />
            <col class="trace-number-column" />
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
                <details :style="{ marginInlineStart: `calc(var(--spacing-compact) * ${Math.min(node.depth, 12)})` }">
                  <summary class="trace-name">层 {{ node.depth }} · {{ node.span.name }}</summary>
                  <div class="series-labels">
                    <p>{{ node.span.name }}</p>
                    <p>{{ node.span.service }} / {{ node.span.instance }} / {{ node.span.kind }}</p>
                    <p>父 Span：{{ node.span.parentSpanId ?? '无父标识' }}</p>
                    <p>开始：{{ node.span.start }}</p>
                    <p>结束：{{ node.span.end }}</p>
                    <p>状态信息：{{ node.span.statusMessage || '暂无' }}</p>
                    <p>{{ JSON.stringify(node.span.attributes) }}</p>
                    <div class="evidence-links">
                      <RouterLink :to="correlationLocation(node.span, trace.data.value.start, trace.data.value.end)">按此版本查看关联证据与拓扑</RouterLink>
                    </div>
                    <p v-for="warning in node.warnings" :key="warning">{{ traceWarning(warning) }}</p>
                    <details v-if="node.conflictingVariants.length">
                      <summary>查看其他冲突版本（图中仅展示一个观测版本）</summary>
                      <pre class="trace-variants">{{ JSON.stringify(node.conflictingVariants, null, 2) }}</pre>
                    </details>
                  </div>
                </details>
              </td>
              <td><code>{{ node.span.spanId }}</code></td>
              <td><StatusBadge :status="node.span.status" /></td>
              <td>{{ node.offsetMillis }}</td>
              <td>{{ node.durationMillis }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>
  </section>

  <section v-if="!submitted && !selected" class="panel log-results empty">
    <Workflow :size="28" aria-hidden="true" />
    <p>选择服务或 Trace ID 与时间范围，查看实际观测到的调用链。</p>
    <div class="quick-actions">
      <span>试试检索服务调用链：</span>
      <button type="button" class="quick-chip" @click="quickSearchService('order-service')">order-service</button>
      <button type="button" class="quick-chip" @click="quickSearchService('gateway-service')">gateway-service</button>
      <button type="button" class="quick-chip" @click="quickSearchService('payment-service')">payment-service</button>
    </div>
  </section>
</template>
