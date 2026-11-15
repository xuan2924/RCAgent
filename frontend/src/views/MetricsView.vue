<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import { ChartNoAxesCombined } from 'lucide-vue-next'
import { queryMetrics, type MetricQuery, type MetricKind, type MetricAggregation } from '../api/metrics'
import Button from '../components/ui/button/Button.vue'
import PendingButton from '../components/PendingButton.vue'
import MetricChart from '../components/MetricChart.vue'
const service = ref(''), instance = ref(''), name = ref(''), start = ref(''), end = ref(''), validation = ref('')
const kind = ref<MetricKind>('GAUGE'), aggregation = ref<MetricAggregation>('RAW'), bucketSeconds = ref(60)
const submitted = ref<MetricQuery | null>(null), selectedIndex = ref(0)
const aggregations = computed<MetricAggregation[]>(() => kind.value === 'COUNTER' ? ['RAW', 'LAST'] : ['RAW', 'AVG', 'MIN', 'MAX', 'LAST'])
watch(kind, () => { if (!aggregations.value.includes(aggregation.value)) aggregation.value = 'RAW' })
const query = useQuery({ queryKey: ['metrics', submitted], queryFn: () => queryMetrics(submitted.value!), enabled: computed(() => submitted.value !== null) })
watch(() => query.data.value, () => { selectedIndex.value = 0 })
const selected = computed(() => query.data.value?.series[selectedIndex.value])
function search() {
  const from = Date.parse(start.value), to = Date.parse(end.value)
  validation.value = ''
  if (!Number.isFinite(from) || !Number.isFinite(to) || to <= from || to - from > 86400000 || !Number.isInteger(bucketSeconds.value) || bucketSeconds.value < 1 || bucketSeconds.value > 3600) {
    validation.value = '时间范围须递增且不超过 24 小时，桶宽为 1–3600 秒'; return
  }
  const next: MetricQuery = { service: service.value, name: name.value, kind: kind.value, instance: instance.value, start: new Date(from).toISOString(), end: new Date(to).toISOString(), aggregation: aggregation.value, bucketSeconds: bucketSeconds.value }
  if (JSON.stringify(next) === JSON.stringify(submitted.value)) void query.refetch()
  else submitted.value = next
}
</script>
<template>
  <header><h1>指标查询</h1><p class="help">按服务和实例读取真实样本。不同单位和标签保持独立；无样本不等于零，也不代表恢复正常。</p></header>
  <section class="panel">
    <h2>选择时间序列</h2><p class="help">时间按本地时区输入，保存为 UTC。累计计数仅支持原始值或桶内末值，不计算假定速率。</p>
    <form @submit.prevent="search">
      <div class="time-range"><label>服务<input v-model="service" required maxlength="128" /></label><label>实例（可选）<input v-model="instance" maxlength="128" /></label></div>
      <div class="time-range"><label>指标名称<input v-model="name" required maxlength="128" placeholder="例如 pool_active_connections" /></label><label>指标类型<select v-model="kind"><option value="GAUGE">GAUGE 瞬时值</option><option value="COUNTER">COUNTER 累计计数</option></select></label></div>
      <div class="time-range"><label>开始时间<input v-model="start" required type="datetime-local" /></label><label>结束时间<input v-model="end" required type="datetime-local" /></label></div>
      <div class="time-range"><label>聚合方式<select v-model="aggregation"><option v-for="choice in aggregations" :key="choice" :value="choice">{{ choice }}</option></select></label><label>桶宽（秒）<input v-model.number="bucketSeconds" required type="number" min="1" max="3600" /></label></div>
      <p class="help">RAW 返回原始观测，不使用桶宽。AVG/MIN/MAX/LAST 仅聚合窗口内样本，空桶不补零；默认最多 500 点。</p>
      <p v-if="validation" class="error" role="alert">{{ validation }}</p>
      <PendingButton :pending="query.isFetching.value" reason="正在读取指标，请等待查询结束">查询指标</PendingButton>
    </form>
  </section>
  <section class="panel log-results" aria-live="polite">
    <h2>样本与趋势</h2><p class="help">连线只连接观测点，不能证明中间时段有数据；聚合结果中的缺失桶断开显示。</p>
    <p v-if="query.isFetching.value" role="status">正在查询指标…</p>
    <div v-else-if="query.error.value" class="error" role="alert">{{ query.error.value.message }} <Button variant="outline" @click="query.refetch()">重试</Button></div>
    <div v-else-if="!submitted" class="empty"><ChartNoAxesCombined :size="32" /><p>选择指标与时间范围，查看已接入的时间序列。</p></div>
    <div v-else-if="!selected" class="empty"><ChartNoAxesCombined :size="32" /><p>该窗口暂无指标样本，不能判断是否正常。</p><Button variant="outline" @click="query.refetch()">刷新</Button></div>
    <template v-else-if="query.data.value">
      <p v-if="query.data.value.truncated" class="notice" role="status">结果已截断，请缩小时间范围或增加桶宽；未展示部分不能当作缺失数据。</p>
      <label>当前序列<select v-model.number="selectedIndex"><option v-for="(series, index) in query.data.value.series" :key="index" :value="index">{{ series.identity.instance }} / {{ series.identity.unit }} / {{ JSON.stringify(series.identity.labels) }}</option></select></label>
      <details><summary>查看完整序列标签</summary><p class="series-labels">{{ JSON.stringify(selected.identity.labels) }}</p></details>
      <MetricChart :series="selected" :aggregation="query.data.value.aggregation" :bucket-seconds="query.data.value.bucketSeconds" />
      <div class="metric-table"><table><caption>当前序列样本（单位：{{ selected.identity.unit }}）</caption><thead><tr><th>时间</th><th>数值</th><th>样本数</th><th>窗口边界</th></tr></thead><tbody><tr v-for="(point, index) in selected.points" :key="`${point.timestamp}-${index}`"><td>{{ new Date(point.timestamp).toLocaleString() }}</td><td>{{ point.value }}</td><td>{{ point.sampleCount }}</td><td>{{ point.partial ? '边缘桶' : '窗口内' }}</td></tr></tbody></table></div>
    </template>
  </section>
</template>
