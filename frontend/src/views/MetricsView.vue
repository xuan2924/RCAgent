<script setup lang="ts">
import DataTable from '../components/ui/DataTable.vue'
import { computed, ref, watch } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import { ChartNoAxesCombined, Play, ChevronRight } from 'lucide-vue-next'
import { queryMetrics, type MetricQuery, type MetricKind, type MetricAggregation } from '../api/metrics'
import Button from '../components/ui/button/Button.vue'
import PendingButton from '../components/PendingButton.vue'
import MetricChart from '../components/MetricChart.vue'
import TimeRangePicker from '../components/TimeRangePicker.vue'
import ServiceDiscoveryBar from '../components/ServiceDiscoveryBar.vue'
import MetricDiscoveryBar from '../components/MetricDiscoveryBar.vue'
import ObservabilityToolbar from '../components/ObservabilityToolbar.vue'
import SamplingNoticeChip from '../components/SamplingNoticeChip.vue'
import type { DiscoveredMetric } from '../api/discovery'
import { useMetricDiscovery, useServiceDiscovery } from '../discovery'
import { formatCompactTime, toLocalDateTimeInput } from '../utils/format'
import { noticeBox, emptyState, fieldInput, detailsBox, summaryTrigger } from '../components/ui/recipes'

const service = ref(''), instance = ref(''), name = ref(''), start = ref(''), end = ref(''), validation = ref('')
const kind = ref<MetricKind>('GAUGE'), aggregation = ref<MetricAggregation>('RAW'), bucketSeconds = ref(60)
const submitted = ref<MetricQuery | null>(null), selectedIndex = ref(0)
const serviceDiscovery = useServiceDiscovery(start, end)
const metricDiscovery = useMetricDiscovery(service, start, end, serviceDiscovery.window)
const aggregations = computed<MetricAggregation[]>(() => kind.value === 'COUNTER' ? ['RAW', 'LAST'] : ['RAW', 'AVG', 'MIN', 'MAX', 'LAST'])
watch(kind, () => { if (!aggregations.value.includes(aggregation.value)) aggregation.value = 'RAW' })
const query = useQuery({
  queryKey: ['metrics', submitted],
  queryFn: () => queryMetrics(submitted.value!),
  enabled: computed(() => submitted.value !== null),
})
watch(() => query.data.value, () => { selectedIndex.value = 0 })
const selected = computed(() => query.data.value?.series[selectedIndex.value])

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
  const from = Date.parse(start.value), to = Date.parse(end.value)
  validation.value = ''
  if (!Number.isFinite(from) || !Number.isFinite(to) || to <= from || to - from > 86400000 || !Number.isInteger(bucketSeconds.value) || bucketSeconds.value < 1 || bucketSeconds.value > 3600) {
    validation.value = '时间范围须递增且不超过 24 小时，桶宽为 1–3600 秒'
    return
  }
  const next: MetricQuery = {
    service: service.value,
    name: name.value,
    kind: kind.value,
    instance: instance.value,
    start: new Date(from).toISOString(),
    end: new Date(to).toISOString(),
    aggregation: aggregation.value,
    bucketSeconds: bucketSeconds.value,
  }
  if (JSON.stringify(next) === JSON.stringify(submitted.value)) void query.refetch()
  else submitted.value = next
}

function seriesLabel(s: NonNullable<typeof selected.value>, idx: number): string {
  const labels = Object.entries(s.identity.labels)
    .slice(0, 3)
    .map(([k, v]) => `${k}=${v}`)
    .join(', ')
  return `#${idx + 1} ${s.identity.instance || 'default'} (${s.identity.unit})${labels ? ` · ${labels}` : ''}`
}
</script>
<template>
  <div class="flex-1 flex flex-col min-h-0">
    <ObservabilityToolbar title="指标查询">
      <form class="flex flex-wrap items-center gap-2 flex-1 min-w-0" @submit.prevent="search">
        <input v-model="service" required maxlength="128" aria-label="服务" placeholder="服务名 *" class="w-32" :class="fieldInput" />
        <input v-model="instance" maxlength="128" aria-label="实例（可选）" placeholder="实例" class="w-24" :class="fieldInput" />
        <input v-model="name" required maxlength="128" aria-label="指标名称" placeholder="指标名 *" class="w-44 font-mono" :class="fieldInput" />
        <select v-model="kind" aria-label="指标类型" class="w-28" :class="fieldInput">
          <option value="GAUGE">GAUGE</option>
          <option value="COUNTER">COUNTER</option>
        </select>
        <select v-model="aggregation" aria-label="聚合方式" class="w-24" :class="fieldInput">
          <option v-for="choice in aggregations" :key="choice" :value="choice">{{ choice }}</option>
        </select>
        <input
          v-model.number="bucketSeconds"
          required
          type="number"
          min="1"
          max="3600"
          aria-label="桶宽（秒）"
          title="聚合桶宽（秒）"
          class="w-20 font-mono"
          :class="fieldInput"
        />
        <TimeRangePicker v-model:start="start" v-model:end="end" />
        <PendingButton :pending="query.isFetching.value" reason="正在读取指标" type="submit">
          <Play :size="12" aria-hidden="true" />查询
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
          @select="selectDiscoveredService($event)"
          @refresh="serviceDiscovery.refresh()"
        />
        <MetricDiscoveryBar
          class="w-full"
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
        <p v-if="validation" role="alert" :class="noticeBox({ tone: 'danger' })" class="w-full m-0">{{ validation }}</p>
      </template>
    </ObservabilityToolbar>

    <section class="flex-1 overflow-y-auto p-4 bg-surface space-y-3" aria-live="polite">
      <p class="text-xs text-secondary" v-if="query.isFetching.value" role="status">正在查询指标…</p>
      <div v-else-if="query.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">
        <span>{{ query.error.value.message }}</span>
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
        <div class="flex flex-wrap items-center justify-between gap-3 pb-2 border-b border-border-subtle">
          <div class="flex flex-wrap items-center gap-1.5">
            <span class="px-2 py-0.5 rounded bg-muted-surface border border-border-subtle font-mono text-xs text-foreground">
              service={{ selected.identity.service }}
            </span>
            <span class="px-2 py-0.5 rounded bg-muted-surface border border-border-subtle font-mono text-xs text-secondary">
              instance={{ selected.identity.instance || 'default' }}
            </span>
            <span class="px-2 py-0.5 rounded bg-muted-surface border border-border-subtle font-mono text-xs text-secondary">
              type={{ selected.identity.kind }}
            </span>
            <span class="px-2 py-0.5 rounded bg-muted-surface border border-border-subtle font-mono text-xs text-secondary">
              unit={{ selected.identity.unit }}
            </span>
            <span
              v-for="(val, key) in selected.identity.labels"
              :key="String(key)"
              class="px-2 py-0.5 rounded bg-selected/60 border border-badge-border font-mono text-xs text-primary"
            >
              {{ key }}={{ val }}
            </span>
          </div>

          <div class="flex items-center gap-2">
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

        <MetricChart
          class="h-[clamp(20rem,48vh,30rem)]"
          :series="selected"
          :aggregation="query.data.value.aggregation"
          :bucket-seconds="query.data.value.bucketSeconds"
        />

        <details :class="detailsBox" class="border border-border rounded-lg bg-surface">
          <summary :class="[summaryTrigger, 'px-3 py-2 text-xs font-medium flex items-center gap-1.5 bg-muted/60']">
            <ChevronRight :size="14" aria-hidden="true" />
            <span>原始样本表 ({{ selected.points.length }} 条 · 单位 {{ selected.identity.unit }})</span>
          </summary>
          <DataTable class="border-t border-b-0">
            <table>
              <caption>当前序列样本（单位：{{ selected.identity.unit }}）</caption>
              <thead>
                <tr>
                  <th>时间</th>
                  <th>数值</th>
                  <th>样本数</th>
                  <th>窗口边界</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(point, index) in selected.points" :key="`${point.timestamp}-${index}`">
                  <td class="font-mono" :title="point.timestamp">{{ formatCompactTime(point.timestamp) }}</td>
                  <td class="font-mono font-semibold">{{ point.value }}</td>
                  <td class="font-mono">{{ point.sampleCount }}</td>
                  <td>{{ point.partial ? '边缘桶' : '窗口内' }}</td>
                </tr>
              </tbody>
            </table>
          </DataTable>
        </details>
      </template>
    </section>
  </div>
</template>
