<script setup lang="ts">
import { queryText, useObservationQuery, useObservationWindow } from '../../shared/observability/observation-navigation'
import DataTable from '../../shared/ui/DataTable.vue'
import { computed, ref, watch } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import { ChartNoAxesCombined, Play, ChevronRight, ChevronLeft, Layers } from 'lucide-vue-next'
import { queryMetrics, type MetricQuery, type MetricKind, type MetricAggregation } from './api'
import { errorText } from '../../shared/api/client'
import Button from '../../shared/ui/button/Button.vue'
import PendingButton from '../../shared/ui/PendingButton.vue'
import MetricChart from './MetricChart.vue'
import TimeRangePicker from '../../shared/observability/TimeRangePicker.vue'
import ServiceDiscoveryBar from '../../shared/observability/ServiceDiscoveryBar.vue'
import MetricDiscoveryBar from './MetricDiscoveryBar.vue'
import ObservabilityToolbar from '../../shared/observability/ObservabilityToolbar.vue'
import MoreFiltersPopover from '../../shared/observability/MoreFiltersPopover.vue'
import SamplingNoticeChip from '../../shared/observability/SamplingNoticeChip.vue'
import type { DiscoveredMetric } from '../../shared/observability/discovery'
import { useMetricDiscovery, useServiceDiscovery } from '../../shared/observability/use-discovery'
import { computeMetricKpis, formatMetricNumber, type CounterViewMode } from './metric-points'
import { formatCompactTime, toLocalDateTimeInput } from '../../shared/utils/format'
import { noticeBox, emptyState, fieldInput, fieldLabel, detailsBox, summaryTrigger } from '../../shared/ui/recipes'

const SAMPLE_PAGE_SIZE = 20

const service = ref(''), domain = ref(''), instance = ref(''), name = ref(''), start = ref(''), end = ref(''), validation = ref('')
const labelKey = ref(''), labelValue = ref('')
const window = useObservationWindow(start, end)
const kind = ref<MetricKind>('GAUGE'), aggregation = ref<MetricAggregation>('RAW'), bucketSeconds = ref(60)
const counterMode = ref<CounterViewMode>('RATE')
const compareMulti = ref(false)
const samplePage = ref(1)
const submitted = ref<MetricQuery | null>(null), selectedIndex = ref(0)

const serviceDiscovery = useServiceDiscovery(start, end)
const metricDiscovery = useMetricDiscovery(service, start, end, serviceDiscovery.window)
const aggregations = computed<MetricAggregation[]>(() => kind.value === 'COUNTER' ? ['RAW', 'LAST'] : ['RAW', 'AVG', 'MIN', 'MAX', 'LAST'])
watch(kind, () => { if (!aggregations.value.includes(aggregation.value)) aggregation.value = 'RAW' })

const query = useQuery({
  queryKey: ['metrics', submitted],
  queryFn: ({ signal }) => queryMetrics(submitted.value!, signal),
  enabled: computed(() => submitted.value !== null),
})

watch(() => query.data.value, () => {
  selectedIndex.value = 0
  samplePage.value = 1
})
watch(selectedIndex, () => { samplePage.value = 1 })

const selected = computed(() => query.data.value?.series[selectedIndex.value])
const isCounterSeries = computed(() => selected.value?.identity.kind === 'COUNTER')
const activeCounterMode = computed<CounterViewMode>(() => (isCounterSeries.value ? counterMode.value : 'RAW'))

const kpis = computed(() => {
  if (!selected.value || !query.data.value) return null
  return computeMetricKpis(
    selected.value,
    query.data.value.aggregation,
    query.data.value.bucketSeconds,
    selected.value.identity.kind,
    activeCounterMode.value,
  )
})

const totalSamplePages = computed(() =>
  selected.value ? Math.max(1, Math.ceil(selected.value.points.length / SAMPLE_PAGE_SIZE)) : 1,
)

const pagedPoints = computed(() => {
  if (!selected.value) return []
  const startIdx = (samplePage.value - 1) * SAMPLE_PAGE_SIZE
  return selected.value.points.slice(startIdx, startIdx + SAMPLE_PAGE_SIZE)
})

const secondaryFilterCount = computed(() => {
  let count = 0
  if (instance.value.trim()) count += 1
  if (kind.value !== 'GAUGE') count += 1
  if (aggregation.value !== 'RAW') count += 1
  if (bucketSeconds.value !== 60) count += 1
  return count
})

function ensureDefaultWindow() {
  if (start.value && end.value) return
  const now = Date.now()
  start.value = toLocalDateTimeInput(now - 3600_000)
  end.value = toLocalDateTimeInput(now)
}

function selectDiscoveredService(svc: string) {
  service.value = svc
  ensureDefaultWindow()
  if (name.value.trim()) search()
}

function selectDiscoveredMetric(metric: DiscoveredMetric) {
  name.value = metric.name
  kind.value = metric.kind
  if (metric.kind === 'COUNTER' && aggregation.value !== 'RAW' && aggregation.value !== 'LAST') {
    aggregation.value = 'RAW'
  }
  ensureDefaultWindow()
  search()
}

function search() {
  const range = window.resolve()
  validation.value = ''
  if (!!labelKey.value !== !!labelValue.value || (labelKey.value && !/^[a-zA-Z0-9._:-]{1,128}$/.test(labelKey.value)) || labelValue.value.length > 256) { validation.value = '标签名和值须成对填写且在允许范围内'; return }
  if (!range || !Number.isInteger(bucketSeconds.value) || bucketSeconds.value < 1 || bucketSeconds.value > 3600) {
    validation.value = '时间范围须递增且不超过 24 小时，桶宽为 1–3600 秒'
    return
  }
  const next: MetricQuery = {
    service: service.value,
    domain: domain.value.trim() || undefined,
    name: name.value,
    kind: kind.value,
    instance: instance.value,
    ...range,
    labelKey: labelKey.value || undefined, labelValue: labelValue.value || undefined,
    aggregation: aggregation.value,
    bucketSeconds: bucketSeconds.value,
  }
  if (JSON.stringify(next) === JSON.stringify(submitted.value)) void query.refetch()
  else submitted.value = next
}

watch(useObservationQuery(), route => {
  submitted.value = null
  service.value = queryText(route.service); name.value = queryText(route.metricName); instance.value = queryText(route.instance)
  labelKey.value = queryText(route.labelKey); labelValue.value = queryText(route.labelValue)
  window.restore(route.start, route.end)
  if (!service.value || !name.value) return
  if (route.metricKind !== 'GAUGE' && route.metricKind !== 'COUNTER') { validation.value = '指标类型无效'; return }
  kind.value = route.metricKind; search()
}, { immediate: true })

function seriesLabel(s: NonNullable<typeof selected.value>, idx: number): string {
  const labels = Object.entries(s.identity.labels)
    .slice(0, 3)
    .map(([k, v]) => `${k}=${v}`)
    .join(', ')
  return `#${idx + 1} ${s.identity.instance || 'default'} (${s.identity.unit})${labels ? ` · ${labels}` : ''}`
}

const counterModeOptions: { value: CounterViewMode; label: string }[] = [
  { value: 'RATE', label: '速率 (/s)' },
  { value: 'DELTA', label: '增量 Delta' },
  { value: 'RAW', label: '累计 Raw' },
]
</script>
<template>
  <div class="flex-1 flex flex-col min-w-0">
    <ObservabilityToolbar title="指标查询">
      <form class="flex flex-wrap items-center gap-2 flex-1 min-w-0" @submit.prevent="search">
        <input v-model="service" required maxlength="128" aria-label="服务" placeholder="服务名 *" class="w-36 shrink-0" :class="fieldInput" />
        <input v-model="domain" maxlength="64" aria-label="业务域（可选）" placeholder="业务域" class="w-28 shrink-0" :class="fieldInput" />
        <input v-model="name" required maxlength="128" aria-label="指标名称" placeholder="指标名 *" class="flex-1 min-w-[160px] max-w-xs font-mono" :class="fieldInput" />
        <label :class="fieldLabel">标签名<input v-model="labelKey" aria-label="标签名" maxlength="128" :class="fieldInput" /></label>
        <label :class="fieldLabel">标签值<input v-model="labelValue" aria-label="标签值" maxlength="256" :class="fieldInput" /></label>
        <Button v-if="labelKey || labelValue" type="button" variant="outline" @click="labelKey = ''; labelValue = ''">清空标签</Button>
        <TimeRangePicker v-model:start="start" v-model:end="end" />

        <MoreFiltersPopover :active-count="secondaryFilterCount">
          <div class="space-y-2.5">
            <label :class="fieldLabel">
              实例（可选）
              <input v-model="instance" maxlength="128" aria-label="实例（可选）" placeholder="留空查询全部实例" :class="fieldInput" />
            </label>
            <div class="grid grid-cols-2 gap-2">
              <label :class="fieldLabel">
                指标类型
                <select v-model="kind" aria-label="指标类型" :class="fieldInput">
                  <option value="GAUGE">GAUGE (瞬时)</option>
                  <option value="COUNTER">COUNTER (累计)</option>
                </select>
              </label>
              <label :class="fieldLabel">
                聚合方式
                <select v-model="aggregation" aria-label="聚合方式" :class="fieldInput">
                  <option v-for="choice in aggregations" :key="choice" :value="choice">{{ choice }}</option>
                </select>
              </label>
            </div>
            <label :class="fieldLabel">
              聚合步长 / 桶宽（秒）
              <input
                v-model.number="bucketSeconds"
                required
                type="number"
                min="1"
                max="3600"
                step="0.001"
                aria-label="桶宽（秒）"
                class="font-mono"
                :class="fieldInput"
              />
            </label>
          </div>
        </MoreFiltersPopover>

        <PendingButton :pending="query.isFetching.value" reason="正在读取指标" type="submit">
          <Play :size="12" aria-hidden="true" />查询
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
            @select="selectDiscoveredService($event)"
            @refresh="serviceDiscovery.refresh()"
          />
          <MetricDiscoveryBar
            v-if="metricDiscovery.validService.value"
            class="flex-1 min-w-[300px]"
            :service="metricDiscovery.validService.value"
            :metrics="metricDiscovery.metrics.value"
            :selected-name="name"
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

    <section class="flex-1 p-4 bg-surface space-y-3" aria-live="polite">
      <p v-if="query.data.value?.resolution?.aliased" data-testid="service-resolution" :class="noticeBox({ tone: 'info' })" class="m-0">
        输入服务 <span class="font-mono">{{ query.data.value.resolution.input }}</span> 已解析为规范服务 <span class="font-mono font-medium">{{ query.data.value.resolution.service }}</span>
        <template v-if="query.data.value.resolution.domain">（业务域 {{ query.data.value.resolution.domain }}）</template>
      </p>
      <p class="text-xs text-secondary" v-if="query.isFetching.value" role="status">正在查询指标…</p>
      <div v-else-if="errorText(query.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })">
        <span>{{ errorText(query.error.value) }}</span>
        <Button variant="outline" @click="query.refetch()">重试</Button>
      </div>
      <div v-else-if="!submitted" :class="emptyState">
        <ChartNoAxesCombined :size="24" aria-hidden="true" />
        <p class="m-0 text-xs">选择上方服务与指标，或输入指标名称查看时序趋势</p>
      </div>
      <div v-else-if="!selected" :class="emptyState">
        <ChartNoAxesCombined :size="24" aria-hidden="true" />
        <p class="m-0 text-xs">该窗口暂无指标样本</p>
        <Button variant="outline" @click="query.refetch()">刷新</Button>
      </div>

      <template v-else-if="query.data.value">
        <!-- Context & View Controls Row -->
        <div class="flex flex-wrap items-center justify-between gap-3 pb-2.5 border-b border-border-subtle">
          <div class="flex flex-wrap items-center gap-1.5">
            <span class="px-2 py-0.5 rounded bg-muted-surface border border-border-subtle font-mono text-xs text-foreground font-medium">
              {{ selected.identity.name }}
            </span>
            <span class="px-2 py-0.5 rounded bg-muted border border-border-subtle font-mono text-xs text-secondary">
              {{ selected.identity.service }} / {{ selected.identity.instance || 'default' }}
            </span>
            <span class="px-2 py-0.5 rounded bg-muted border border-border-subtle font-mono text-xs text-secondary">
              {{ selected.identity.kind }} · {{ kpis?.effectiveUnit || selected.identity.unit || '-' }}
            </span>
            <span
              v-for="(val, key) in selected.identity.labels"
              :key="String(key)"
              class="px-2 py-0.5 rounded bg-selected/60 border border-badge-border font-mono text-xs text-primary"
            >
              {{ key }}={{ val }}
            </span>
          </div>

          <div class="flex flex-wrap items-center gap-2">
            <!-- Counter View Mode Switcher -->
            <div
              v-if="isCounterSeries"
              class="inline-flex items-center bg-muted-surface border border-border rounded-md p-0.5 h-8"
              role="group"
              aria-label="Counter 指标视图模式"
            >
              <button
                v-for="opt in counterModeOptions"
                :key="opt.value"
                type="button"
                class="border-0 bg-transparent text-secondary text-xs font-medium px-2 h-6.5 rounded cursor-pointer transition-colors hover:text-foreground"
                :class="{ 'bg-surface! text-primary! font-semibold! shadow-selected-control!': counterMode === opt.value }"
                @click="counterMode = opt.value"
              >
                {{ opt.label }}
              </button>
            </div>

            <button
              v-if="query.data.value.series.length > 1"
              type="button"
              class="inline-flex items-center gap-1 h-8 px-2.5 rounded-md border text-xs font-medium cursor-pointer transition-colors"
              :class="compareMulti ? 'border-primary bg-selected text-primary' : 'border-border bg-surface text-secondary hover:text-foreground'"
              @click="compareMulti = !compareMulti"
            >
              <Layers :size="13" aria-hidden="true" />
              {{ compareMulti ? '多序列叠加中' : '多序列对比' }}
            </button>

            <SamplingNoticeChip
              v-if="query.data.value.truncated"
              label="样本已截断"
              :details="['当前返回点数已达上限，请缩小时间窗口或增大桶宽以查看完整趋势。']"
            />

            <select
              v-if="query.data.value.series.length > 1"
              v-model.number="selectedIndex"
              aria-label="当前序列"
              class="w-auto min-w-[200px]"
              :class="fieldInput"
            >
              <option v-for="(series, index) in query.data.value.series" :key="index" :value="index">
                {{ seriesLabel(series, index) }}
              </option>
            </select>
          </div>
        </div>

        <!-- 5-Card KPI Summary Strip -->
        <div v-if="kpis" class="grid grid-cols-2 sm:grid-cols-5 gap-2.5">
          <div class="px-3 py-2 bg-muted/60 border border-border-subtle rounded-lg">
            <div class="text-[11px] text-tertiary">最新值 (Latest)</div>
            <div class="mt-0.5 text-base font-semibold font-mono tabular-nums text-foreground">
              {{ formatMetricNumber(kpis.latest) }}
              <span v-if="kpis.effectiveUnit" class="text-[11px] font-normal text-tertiary ml-0.5">{{ kpis.effectiveUnit }}</span>
            </div>
          </div>
          <div class="px-3 py-2 bg-muted/60 border border-border-subtle rounded-lg">
            <div class="text-[11px] text-tertiary">平均值 (Avg)</div>
            <div class="mt-0.5 text-base font-semibold font-mono tabular-nums text-foreground">
              {{ formatMetricNumber(kpis.avg) }}
            </div>
          </div>
          <div class="px-3 py-2 bg-muted/60 border border-border-subtle rounded-lg">
            <div class="text-[11px] text-tertiary">最大值 (Max)</div>
            <div class="mt-0.5 text-base font-semibold font-mono tabular-nums text-foreground">
              {{ formatMetricNumber(kpis.max) }}
            </div>
          </div>
          <div class="px-3 py-2 bg-muted/60 border border-border-subtle rounded-lg">
            <div class="text-[11px] text-tertiary">P95 分位</div>
            <div class="mt-0.5 text-base font-semibold font-mono tabular-nums text-foreground">
              {{ formatMetricNumber(kpis.p95) }}
            </div>
          </div>
          <div class="px-3 py-2 bg-muted/60 border border-border-subtle rounded-lg">
            <div class="text-[11px] text-tertiary">
              {{ isCounterSeries && activeCounterMode === 'DELTA' ? '窗口累计增量' : '区间变化趋势' }}
            </div>
            <div
              class="mt-0.5 text-base font-semibold font-mono tabular-nums"
              :class="kpis.delta !== null && kpis.delta > 0 ? 'text-primary' : 'text-foreground'"
            >
              <template v-if="kpis.delta !== null">
                {{ kpis.delta > 0 && activeCounterMode !== 'DELTA' ? '+' : '' }}{{ formatMetricNumber(kpis.delta) }}
                <span v-if="kpis.deltaPct !== null" class="text-[11px] font-normal text-tertiary ml-0.5">
                  ({{ kpis.deltaPct > 0 ? '+' : '' }}{{ Math.round(kpis.deltaPct) }}%)
                </span>
              </template>
              <template v-else>-</template>
            </div>
          </div>
        </div>

        <p v-if="kpis && kpis.resetCount > 0" :class="noticeBox({ tone: 'info' })" class="m-0">
          检测到 {{ kpis.resetCount }} 次计数器归零重置（Counter Reset），已在速率/增量曲线中断开重置区间。
        </p>

        <MetricChart
          class="h-[clamp(20rem,46vh,29rem)]"
          :series="selected"
          :aggregation="query.data.value.aggregation"
          :bucket-seconds="query.data.value.bucketSeconds"
          :counter-mode="activeCounterMode"
          :compare-series="compareMulti ? query.data.value.series : undefined"
        />

        <!-- Collapsible Paginated Raw Samples Drawer -->
        <details :class="detailsBox" class="border border-border rounded-lg bg-surface">
          <summary :class="[summaryTrigger, 'px-3 py-2 text-xs font-medium flex items-center justify-between gap-2 bg-muted/60']">
            <span class="inline-flex items-center gap-1.5">
              <ChevronRight :size="14" aria-hidden="true" />
              <span>查看原始采样点 ({{ selected.points.length }} 条 · 单位 {{ selected.identity.unit }})</span>
            </span>
            <span class="text-[11px] font-mono text-tertiary">默认折叠 · 每页 {{ SAMPLE_PAGE_SIZE }} 条</span>
          </summary>
          <DataTable class="border-t border-b-0">
            <table>
              <caption>当前序列样本（单位：{{ selected.identity.unit }}）</caption>
              <thead>
                <tr>
                  <th>时间</th>
                  <th>原始数值</th>
                  <th>样本数</th>
                  <th>窗口边界</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(point, index) in pagedPoints" :key="`${point.timestamp}-${index}`">
                  <td class="font-mono" :title="point.timestamp">{{ formatCompactTime(point.timestamp) }}</td>
                  <td class="font-mono font-semibold">{{ point.value }}</td>
                  <td class="font-mono">{{ point.sampleCount }}</td>
                  <td>{{ point.partial ? '边缘桶' : '窗口内' }}</td>
                </tr>
              </tbody>
            </table>
          </DataTable>
          <div
            v-if="totalSamplePages > 1"
            class="px-3 py-2 border-t border-border-subtle bg-muted/40 flex items-center justify-between text-xs text-secondary"
          >
            <span class="font-mono tabular-nums">第 {{ samplePage }} / {{ totalSamplePages }} 页 · 共 {{ selected.points.length }} 条</span>
            <div class="flex items-center gap-1.5">
              <Button variant="outline" class="h-7 px-2" :disabled="samplePage <= 1" @click="samplePage -= 1">
                <ChevronLeft :size="13" aria-hidden="true" />上一页
              </Button>
              <Button variant="outline" class="h-7 px-2" :disabled="samplePage >= totalSamplePages" @click="samplePage += 1">
                下一页<ChevronRight :size="13" aria-hidden="true" />
              </Button>
            </div>
          </div>
        </details>
      </template>
    </section>
  </div>
</template>
