<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import { ChartNoAxesCombined, Play } from 'lucide-vue-next'
import { queryMetrics, type MetricQuery, type MetricKind, type MetricAggregation } from '../api/metrics'
import Button from '../components/ui/button/Button.vue'
import PendingButton from '../components/PendingButton.vue'
import MetricChart from '../components/MetricChart.vue'
import TimeRangePicker from '../components/TimeRangePicker.vue'
import HelpTip from '../components/HelpTip.vue'

const service = ref(''), instance = ref(''), name = ref(''), start = ref(''), end = ref(''), validation = ref('')
const kind = ref<MetricKind>('GAUGE'), aggregation = ref<MetricAggregation>('RAW'), bucketSeconds = ref(60)
const submitted = ref<MetricQuery | null>(null), selectedIndex = ref(0)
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
  const toLocal = (ms: number) => new Date(ms - new Date(ms).getTimezoneOffset() * 60000).toISOString().slice(0, 16)
  start.value = toLocal(now - 3600_000)
  end.value = toLocal(now)
}

function applyPresetMetric(metricName: string, svc = 'order-service', metricKind: MetricKind = 'GAUGE') {
  name.value = metricName
  if (!service.value) service.value = svc
  kind.value = metricKind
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
</script>
<template>
  <header>
    <div>
      <div class="flex items-center gap-2">
        <h1>指标查询</h1>
        <HelpTip text="按服务和实例读取真实样本。不同单位和标签保持独立；无样本不等于零，也不代表恢复正常。累计计数仅支持原始值或桶内末值，不计算假定速率。" />
      </div>
      <p class="help">使用 Query Builder 组合服务、指标序列与聚合窗口，检视真实观测趋势。</p>
    </div>
  </header>

  <section class="query-builder" aria-label="指标查询构建器">
    <form @submit.prevent="search">
      <div class="query-formula-row">
        <label class="query-pill">
          <span class="query-pill-key">服务</span>
          <input v-model="service" required maxlength="128" placeholder="order-service" aria-label="服务" />
        </label>

        <label class="query-pill">
          <span class="query-pill-key">实例</span>
          <input v-model="instance" maxlength="128" placeholder="全部 (可选)" aria-label="实例（可选）" />
        </label>

        <label class="query-pill -order-1">
          <span class="query-pill-key">指标</span>
          <input v-model="name" class="font-mono" style="min-width: 195px" required maxlength="128" placeholder="pool_active_connections" aria-label="指标名称" />
        </label>

        <label class="query-pill">
          <span class="query-pill-key">类型</span>
          <select v-model="kind" aria-label="指标类型">
            <option value="GAUGE">GAUGE 瞬时值</option>
            <option value="COUNTER">COUNTER 累计计数</option>
          </select>
        </label>

        <label class="query-pill">
          <span class="query-pill-key">聚合</span>
          <select v-model="aggregation" aria-label="聚合方式">
            <option v-for="choice in aggregations" :key="choice" :value="choice">{{ choice }}</option>
          </select>
        </label>
      </div>

      <div class="query-formula-row justify-between">
        <div class="flex items-center gap-2 flex-wrap">
          <TimeRangePicker v-model:start="start" v-model:end="end" />
          <label class="query-pill">
            <span class="query-pill-key">桶宽 (s)</span>
            <input v-model.number="bucketSeconds" required type="number" min="1" max="3600" style="width: 72px !important; min-width: 64px" aria-label="桶宽（秒）" />
          </label>
          <HelpTip text="RAW 返回原始观测，不使用桶宽。AVG/MIN/MAX/LAST 仅聚合窗口内样本，空桶不补零；默认最多 500 点。" />
        </div>

        <div class="filter-actions">
          <PendingButton :pending="query.isFetching.value" reason="正在读取指标，请等待查询结束" type="submit">
            <Play :size="13" aria-hidden="true" />查询指标
          </PendingButton>
        </div>
      </div>

      <p v-if="validation" class="error m-0" role="alert">{{ validation }}</p>
    </form>
  </section>

  <section class="panel log-results" aria-live="polite">
    <div class="section-heading">
      <div class="flex items-center gap-2">
        <h2>样本与趋势</h2>
        <HelpTip text="连线只连接观测点，不能证明中间时段有数据；聚合结果中的缺失桶断开显示。" />
      </div>
      <div v-if="query.data.value?.series.length" class="flex items-center gap-2">
        <label class="query-pill m-0">
          <span class="query-pill-key">当前序列</span>
          <select v-model.number="selectedIndex" aria-label="当前序列">
            <option v-for="(series, index) in query.data.value.series" :key="index" :value="index">
              {{ series.identity.instance }} / {{ series.identity.unit }} / {{ JSON.stringify(series.identity.labels) }}
            </option>
          </select>
        </label>
      </div>
    </div>

    <p v-if="query.isFetching.value" role="status">正在查询指标…</p>
    <div v-else-if="query.error.value" class="error" role="alert">
      {{ query.error.value.message }}
      <Button variant="outline" @click="query.refetch()">重试</Button>
    </div>
    <div v-else-if="!submitted" class="empty">
      <ChartNoAxesCombined :size="28" aria-hidden="true" />
      <p>选择指标与时间范围，查看已接入的时间序列。</p>
      <div class="quick-actions">
        <span>试试常用指标公式：</span>
        <button type="button" class="quick-chip" @click="applyPresetMetric('pool_active_connections', 'order-service', 'GAUGE')">pool_active_connections</button>
        <button type="button" class="quick-chip" @click="applyPresetMetric('pool_pending_requests', 'order-service', 'GAUGE')">pool_pending_requests</button>
        <button type="button" class="quick-chip" @click="applyPresetMetric('http_server_errors_total', 'gateway-service', 'COUNTER')">http_server_errors_total</button>
      </div>
    </div>
    <div v-else-if="!selected" class="empty">
      <ChartNoAxesCombined :size="28" aria-hidden="true" />
      <p>该窗口暂无指标样本，不能判断是否正常。</p>
      <div class="quick-actions">
        <button type="button" class="quick-chip" @click="applyPresetMetric('pool_active_connections', 'order-service', 'GAUGE')">pool_active_connections</button>
        <Button variant="outline" @click="query.refetch()">刷新</Button>
      </div>
    </div>
    <template v-else-if="query.data.value">
      <p v-if="query.data.value.truncated" class="notice" role="status">结果已截断，请缩小时间范围或增加桶宽；未展示部分不能当作缺失数据。</p>
      <details>
        <summary class="text-xs">查看完整序列标签</summary>
        <p class="series-labels">{{ JSON.stringify(selected.identity.labels) }}</p>
      </details>
      <MetricChart class="metric-chart-lg" :series="selected" :aggregation="query.data.value.aggregation" :bucket-seconds="query.data.value.bucketSeconds" />
      <div class="metric-table">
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
              <td>{{ new Date(point.timestamp).toLocaleString() }}</td>
              <td>{{ point.value }}</td>
              <td>{{ point.sampleCount }}</td>
              <td>{{ point.partial ? '边缘桶' : '窗口内' }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>
  </section>
</template>
