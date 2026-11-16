<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { useQuery } from '@tanstack/vue-query'
import { Network, Search } from 'lucide-vue-next'
import { queryCorrelation, queryTopology, relationLabels, type CorrelationQuery } from '../api/evidence'
import type { MetricKind } from '../api/metrics'
import { traceWarning } from '../api/traces'
import { useObservationQuery, queryText, localInputTime } from '../observation-navigation'
import TopologyChart from '../components/TopologyChart.vue'
import TraceCoverageNotice from '../components/TraceCoverageNotice.vue'
import Button from '../components/ui/button/Button.vue'
import PendingButton from '../components/PendingButton.vue'
import TimeRangePicker from '../components/TimeRangePicker.vue'
import HelpTip from '../components/HelpTip.vue'
import StatusBadge from '../components/StatusBadge.vue'

const service = ref(''), instance = ref(''), traceId = ref(''), metricName = ref(''), start = ref(''), end = ref(''), validation = ref('')
const windowNotice = ref('')
const metricKind = ref<MetricKind>('GAUGE'), submitted = ref<CorrelationQuery | null>(null)
const topologyScope = computed(() => submitted.value ? { service: submitted.value.service, instance: submitted.value.instance, start: submitted.value.start, end: submitted.value.end } : null)
const evidence = useQuery({ queryKey: ['correlation', submitted], queryFn: () => queryCorrelation(submitted.value!), enabled: computed(() => submitted.value !== null) })
const topology = useQuery({ queryKey: ['topology', topologyScope], queryFn: () => queryTopology(topologyScope.value!), enabled: computed(() => topologyScope.value !== null) })

watch(useObservationQuery(), query => {
  validation.value = ''
  windowNotice.value = query.windowRounded === '1' ? '原窗口含纳秒边界，关联窗口已向外对齐至毫秒；这是时间上下文，不是更精确的因果范围。' : ''
  service.value = queryText(query.service); instance.value = queryText(query.instance); traceId.value = queryText(query.traceId)
  metricName.value = queryText(query.metricName); metricKind.value = query.metricKind === 'COUNTER' ? 'COUNTER' : 'GAUGE'
  start.value = localInputTime(query.start); end.value = localInputTime(query.end)
  if (Date.parse(queryText(query.end)) - Date.parse(queryText(query.start)) > 86400000) {
    submitted.value = null; validation.value = '对齐后的窗口超过 24 小时，请调整范围；未自动截去观测。'
  } else if (service.value && queryText(query.start) && queryText(query.end)) submitted.value = { service: service.value, instance: instance.value, traceId: traceId.value || undefined, metricName: metricName.value || undefined, metricKind: metricKind.value, start: queryText(query.start), end: queryText(query.end) }
  else submitted.value = null
}, { immediate: true })

function ensureDefaultWindow() {
  if (start.value && end.value) return
  const now = Date.now()
  const toLocal = (ms: number) => new Date(ms - new Date(ms).getTimezoneOffset() * 60000).toISOString().slice(0, 23)
  start.value = toLocal(now - 3600_000)
  end.value = toLocal(now)
}

function quickInspect(svc: string, metric = '') {
  service.value = svc
  if (metric) metricName.value = metric
  ensureDefaultWindow()
  search()
}

function search() {
  const from = Date.parse(start.value), to = Date.parse(end.value)
  validation.value = ''
  if (!Number.isFinite(from) || !Number.isFinite(to) || to <= from || to - from > 86400000) {
    validation.value = '时间范围须递增且不超过 24 小时'
    return
  }
  const next: CorrelationQuery = {
    service: service.value,
    instance: instance.value,
    traceId: traceId.value || undefined,
    metricName: metricName.value || undefined,
    metricKind: metricKind.value,
    start: new Date(from).toISOString(),
    end: new Date(to).toISOString(),
  }
  if (JSON.stringify(next) === JSON.stringify(submitted.value)) { void evidence.refetch(); void topology.refetch() }
  else submitted.value = next
}

function inspect(target: string) {
  if (!submitted.value) return
  validation.value = ''; service.value = target; instance.value = ''
  start.value = localInputTime(submitted.value.start); end.value = localInputTime(submitted.value.end)
  submitted.value = { ...submitted.value, service: target, instance: undefined }
}

const restrictions: Record<string, string> = {
  TRACE_SELECTION_TRUNCATED: '候选 Trace 已截断',
  SPAN_SELECTION_TRUNCATED: 'Span 版本已截断',
  SELECTED_TRACES_MISSING: '部分候选 Trace 未返回观测',
}
</script>
<template>
  <header>
    <div>
      <div class="flex items-center gap-2">
        <h1>关联证据与服务拓扑</h1>
        <HelpTip text="Trace ID 用于标识同一调用链；服务、实例和时间只提供相关上下文，不代表因果。拓扑根据目标服务关联的有限 Trace 重建，不是整个环境的完整依赖图。" />
      </div>
      <p class="help">画布优先展示已观测跨服务依赖拓扑，点击节点沿上下游继续下钻关联日志与指标。</p>
    </div>
  </header>

  <div>
    <div class="canvas-stage">
    <section class="floating-toolbar" aria-label="拓扑与关联调查控制条">
      <p v-if="windowNotice" class="notice mt-0 mb-2">{{ windowNotice }}</p>
      <form @submit.prevent="search">
        <div class="filter-row">
          <label class="filter-field filter-field-sm">
            <span>服务</span>
            <input v-model="service" required maxlength="128" placeholder="order-service" />
          </label>
          <label class="filter-field filter-field-sm">
            <span>实例（可选）</span>
            <input v-model="instance" maxlength="128" placeholder="全部实例" />
          </label>
          <label class="filter-field">
            <span>Trace ID（可选日志关联）</span>
            <input v-model="traceId" class="font-mono" maxlength="32" pattern="(?!0{32}$)[0-9a-f]{32}" placeholder="32 位十六进制" />
          </label>
          <label class="filter-field filter-field-sm">
            <span>指标名称（可选）</span>
            <input v-model="metricName" class="font-mono" maxlength="128" placeholder="pool_active_connections" />
          </label>
          <label class="filter-field filter-field-sm">
            <span>指标类型</span>
            <select v-model="metricKind">
              <option value="GAUGE">GAUGE 瞬时值</option>
              <option value="COUNTER">COUNTER 累计值</option>
            </select>
          </label>
        </div>
        <div class="filter-row justify-between">
          <TimeRangePicker v-model:start="start" v-model:end="end" step="0.001" />
          <div class="filter-actions">
            <PendingButton :pending="evidence.isFetching.value || topology.isFetching.value" reason="正在查询关联证据和拓扑" type="submit">
              <Search :size="14" aria-hidden="true" />查询证据与拓扑
            </PendingButton>
          </div>
        </div>
        <p v-if="validation" role="alert" class="error m-0">{{ validation }}</p>
      </form>
    </section>

    <section v-if="submitted" class="canvas-body" aria-live="polite">
      <div class="canvas-status-bar">
        <div class="section-heading mb-1">
          <div class="flex items-center gap-2">
            <h2>服务上下游 · {{ submitted.service }}</h2>
            <HelpTip text="箭头仅来自无歧义的 Span 父关系，不表示所有调用均已采集。点击节点或下方服务按钮沿上下游排查；切换服务会清除实例筛选。" />
          </div>
          <span v-if="topology.data.value" class="badge badge-neutral">
            已查询窗口：{{ topology.data.value.start }} — {{ topology.data.value.end }}
          </span>
        </div>

        <p v-if="topology.isFetching.value" role="status">正在计算服务依赖…</p>
        <div v-else-if="topology.error.value" class="error" role="alert">
          {{ topology.error.value.message }}
          <Button variant="outline" @click="topology.refetch()">重试拓扑</Button>
        </div>
        <template v-else-if="topology.data.value">
          <TraceCoverageNotice :coverage="topology.data.value.traceCoverage" />
          <p class="notice mb-0">{{ topology.data.value.completeness === 'INCOMPLETE' ? '当前拓扑存在缺失、异常或截断。' : '当前结构来自已观测关系，完整性仍未知。' }}</p>
          <ul v-if="topology.data.value.restrictions.length" class="mt-2 mb-0">
            <li v-for="code in topology.data.value.restrictions" :key="code">{{ restrictions[code] ?? '查询范围受限' }}</li>
          </ul>
          <p class="help sr-only">已查询窗口：{{ topology.data.value.start }} — {{ topology.data.value.end }}</p>
        </template>
      </div>

      <template v-if="!topology.isFetching.value && !topology.error.value && topology.data.value">
        <div v-if="!topology.data.value.nodes.length" class="empty" style="background: rgba(255, 255, 255, 0.85); backdrop-filter: blur(6px)">
          <Network :size="28" aria-hidden="true" />
          <p>暂无可用于计算拓扑的观测，不代表服务没有上下游。</p>
        </div>
        <TopologyChart v-else :topology="topology.data.value" @select="inspect" />

        <div class="canvas-details-bar">
          <ul class="task-list">
            <li v-for="node in topology.data.value.nodes" :key="node.service" class="log-record">
              <div class="section-heading m-0">
                <div>
                  <strong>{{ node.service }}</strong>
                  <StatusBadge :status="node.errorSpans > 0 ? 'ERROR' : 'OK'" :label="`ERROR ${node.errorSpans}`" />
                  <p class="m-0 mt-1 text-xs text-secondary">实例：{{ node.instances.join('、') }} · 观测 Span 标识 {{ node.observedSpans }} · ERROR {{ node.errorSpans }} · 冲突 {{ node.conflictingSpans }}</p>
                </div>
                <Button variant="outline" @click="inspect(node.service)">以此服务继续排查</Button>
              </div>
            </li>
          </ul>
          <p v-if="topology.data.value.nodes.length && !topology.data.value.edges.length" class="help mt-2 mb-0">未获得可确定的跨服务父关系，保留孤立节点，不补造边。</p>
          <details v-for="edge in topology.data.value.edges" :key="JSON.stringify([edge.source, edge.target])" class="log-record">
            <summary>{{ edge.source }} → {{ edge.target }} · 观测关系 {{ edge.observedRelations }} · 子 Span ERROR {{ edge.errorRelations }}</summary>
            <p class="help">计数仅针对返回的父关系，不是请求总量或真实错误率。</p>
            <p v-if="edge.examplesTruncated" class="notice">仅展示部分证据示例。</p>
            <ul>
              <li v-for="example in edge.examples" :key="`${example.traceId}:${example.spanId}`">
                <RouterLink :to="{ path: '/traces', query: { traceId: example.traceId, start: topology.data.value.start, end: topology.data.value.end } }">
                  {{ example.traceId }} · {{ example.parentSpanId }} → {{ example.spanId }}
                </RouterLink>
              </li>
            </ul>
          </details>
          <details v-for="issue in topology.data.value.issues" :key="issue.traceId" class="log-record">
            <summary>链路限制：{{ issue.traceId }}</summary>
            <ul>
              <li v-for="warning in issue.warnings" :key="warning">{{ traceWarning(warning) }}</li>
            </ul>
            <p>当前结果未包含的父标识：{{ issue.missingParentIds.join('、') || '无已识别的缺失父标识' }}</p>
          </details>
        </div>
      </template>
    </section>

    <section v-if="!submitted" class="canvas-body">
      <div class="empty" style="background: rgba(255, 255, 255, 0.85); backdrop-filter: blur(6px)">
        <Network :size="32" aria-hidden="true" />
        <p>在左上方悬浮控制条选择调查范围，或从调用链中的 Span 打开关联证据与服务拓扑。</p>
        <div class="quick-actions">
          <span>试试加载服务拓扑：</span>
          <button type="button" class="quick-chip" @click="quickInspect('order-service', 'pool_active_connections')">order-service</button>
          <button type="button" class="quick-chip" @click="quickInspect('gateway-service')">gateway-service</button>
        </div>
      </div>
    </section>
  </div>

  <section v-if="submitted" class="panel log-results" aria-live="polite">
    <div class="section-heading">
      <div class="flex items-center gap-2">
        <h2>关联观测 · {{ submitted.service }}</h2>
        <HelpTip text="独立查询并非同一采集快照；同一 Trace 的日志也不能单独证明故障因果。" />
      </div>
      <span v-if="evidence.data.value" class="badge badge-neutral">
        已查询窗口：{{ evidence.data.value.start }} — {{ evidence.data.value.end }}
      </span>
    </div>

    <p v-if="evidence.isFetching.value" role="status">正在查询日志与指标…</p>
    <div v-else-if="evidence.error.value" class="error" role="alert">
      {{ evidence.error.value.message }}
      <Button variant="outline" @click="evidence.refetch()">重试证据</Button>
    </div>
    <template v-else-if="evidence.data.value">
      <p class="help sr-only">已查询窗口：{{ evidence.data.value.start }} — {{ evidence.data.value.end }}</p>
      <h3>Trace ID 关联日志</h3>
      <p v-if="evidence.data.value.linkedLogs.state === 'NOT_REQUESTED'" class="help">未指定 Trace ID，不建立确定的标识关联。</p>
      <p v-else-if="!evidence.data.value.linkedLogs.page?.rows.length" class="help">当前未获取到匹配 Trace ID 的日志，不代表没有异常。</p>
      <template v-else>
        <p v-if="evidence.data.value.linkedLogs.page.hasMore" class="notice">关联日志已截断，请缩小窗口。</p>
        <article v-for="log in evidence.data.value.linkedLogs.page.rows" :key="JSON.stringify([log.service, log.timestamp, log.eventId])" class="log-record">
          <div class="flex items-center gap-2">
            <time>{{ log.timestamp }}</time>
            <StatusBadge :status="log.severity" />
            <span class="text-xs text-secondary">同一 Trace ID</span>
          </div>
          <pre class="evidence-message">{{ log.message }}</pre>
        </article>
      </template>

      <details class="log-record">
        <summary>时间上下文日志（非确定调用关系）</summary>
        <p v-if="evidence.data.value.contextTruncated" class="notice">时间上下文已截断，不能据此断言其他日志不存在。</p>
        <p v-if="!evidence.data.value.timeContext.length" class="help">当前窗口暂无上下文日志。</p>
        <article v-for="item in evidence.data.value.timeContext" :key="JSON.stringify([item.entry.service, item.entry.timestamp, item.entry.eventId])" class="log-record">
          <span class="badge">{{ relationLabels[item.relation] }}</span>
          <p>{{ item.entry.timestamp }} · {{ item.entry.severity }} · {{ item.entry.traceId ?? '无 Trace ID' }}</p>
          <pre class="evidence-message">{{ item.entry.message }}</pre>
        </article>
      </details>

      <h3>指标：仅服务 / 实例 / 时间相关</h3>
      <p v-if="evidence.data.value.metrics.state === 'NOT_REQUESTED'" class="help">未请求指标；填写指标名称后查询，不将未请求显示为无样本。</p>
      <p v-else-if="!evidence.data.value.metrics.result?.series.length" class="help">当前未获取到指标样本，不能判断恢复正常。</p>
      <template v-else>
        <p v-if="evidence.data.value.metrics.result.truncated" class="notice">指标结果已截断。</p>
        <details v-for="(series, index) in evidence.data.value.metrics.result.series" :key="index" class="log-record">
          <summary>{{ series.identity.name }} / {{ series.identity.instance }} / {{ series.identity.unit }}</summary>
          <p class="series-labels">{{ JSON.stringify(series.identity.labels) }}</p>
          <div class="metric-table">
            <table>
              <caption>真实样本，未补零</caption>
              <thead>
                <tr>
                  <th>时间</th>
                  <th>数值</th>
                  <th>单位</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(point, pointIndex) in series.points" :key="pointIndex">
                  <td>{{ point.timestamp }}</td>
                  <td>{{ point.value }}</td>
                  <td>{{ series.identity.unit }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </details>
      </template>
    </template>
  </section>
  </div>
</template>
