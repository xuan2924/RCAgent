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
  <header class="m-[0_0_1rem] pb-[0.85rem] [border-bottom:1px_solid_var(--color-border-subtle)] flex items-start justify-between gap-4 flex-wrap">
    <div>
      <div class="flex items-center gap-2">
        <h1 class="text-[1.375rem] font-bold tracking-[-0.025em] leading-[1.25] text-foreground m-[0_0_0.25rem]">指标查询</h1>
        <HelpTip text="按服务和实例读取真实样本。不同单位和标签保持独立；无样本不等于零，也不代表恢复正常。累计计数仅支持原始值或桶内末值，不计算假定速率。" />
      </div>
      <p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">使用 Query Builder 组合服务、指标序列与聚合窗口，检视真实观测趋势。</p>
    </div>
  </header>

  <section class="[background:linear-gradient(180deg,#f8fafc_0%,#f1f5f9_100%)] border border-border rounded-panel p-[0.75rem_1rem] shadow-subtle flex flex-col gap-2.5" aria-label="指标查询构建器">
    <form class="flex flex-col gap-3 flex-[1] [&_>_button]:[align-self:flex-start] [&_>_button]:mt-auto [&_>_span]:[align-self:flex-start] [&_>_span]:mt-auto" @submit.prevent="search">
      <div class="flex flex-row flex-wrap items-center gap-2">
        <label class="inline-flex flex-row gap-0 text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface items-center bg-surface border border-input-border rounded-[0.45rem] h-[34px] overflow-hidden shadow-[0_1px_2px_rgba(15,23,42,0.02)] [transition:border-color_0.15s_ease,box-shadow_0.15s_ease] [&:focus-within]:border-primary [&:focus-within]:shadow-focus [&_input]:border-0 [&_input]:shadow-none [&_input]:rounded-[0] [&_input]:h-full [&_input]:min-h-0 [&_input]:p-[0_0.55rem] [&_input]:text-[0.8125rem] [&_input]:bg-transparent [&_input]:w-auto [&_input]:min-w-[96px] [&_select]:border-0 [&_select]:shadow-none [&_select]:rounded-[0] [&_select]:h-full [&_select]:min-h-0 [&_select]:p-[0_0.55rem] [&_select]:text-[0.8125rem] [&_select]:bg-transparent [&_select]:w-auto [&_select]:min-w-[96px] [&_input:focus]:shadow-none [&_select:focus]:shadow-none [&_input[class~=font-mono]]:font-mono [&_input[class~=font-mono]]:text-[0.78125rem]">
          <span class="bg-muted-surface text-secondary text-[0.75rem] font-semibold p-[0_0.55rem] h-full inline-flex items-center [border-right:1px_solid_var(--color-border)] whitespace-nowrap select-none">服务</span>
          <input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0]" v-model="service" required maxlength="128" placeholder="order-service" aria-label="服务" />
        </label>

        <label class="inline-flex flex-row gap-0 text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface items-center bg-surface border border-input-border rounded-[0.45rem] h-[34px] overflow-hidden shadow-[0_1px_2px_rgba(15,23,42,0.02)] [transition:border-color_0.15s_ease,box-shadow_0.15s_ease] [&:focus-within]:border-primary [&:focus-within]:shadow-focus [&_input]:border-0 [&_input]:shadow-none [&_input]:rounded-[0] [&_input]:h-full [&_input]:min-h-0 [&_input]:p-[0_0.55rem] [&_input]:text-[0.8125rem] [&_input]:bg-transparent [&_input]:w-auto [&_input]:min-w-[96px] [&_select]:border-0 [&_select]:shadow-none [&_select]:rounded-[0] [&_select]:h-full [&_select]:min-h-0 [&_select]:p-[0_0.55rem] [&_select]:text-[0.8125rem] [&_select]:bg-transparent [&_select]:w-auto [&_select]:min-w-[96px] [&_input:focus]:shadow-none [&_select:focus]:shadow-none [&_input[class~=font-mono]]:font-mono [&_input[class~=font-mono]]:text-[0.78125rem]">
          <span class="bg-muted-surface text-secondary text-[0.75rem] font-semibold p-[0_0.55rem] h-full inline-flex items-center [border-right:1px_solid_var(--color-border)] whitespace-nowrap select-none">实例</span>
          <input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0]" v-model="instance" maxlength="128" placeholder="全部 (可选)" aria-label="实例（可选）" />
        </label>

        <label class="inline-flex flex-row gap-0 text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface items-center bg-surface border border-input-border rounded-[0.45rem] h-[34px] overflow-hidden shadow-[0_1px_2px_rgba(15,23,42,0.02)] [transition:border-color_0.15s_ease,box-shadow_0.15s_ease] [&:focus-within]:border-primary [&:focus-within]:shadow-focus [&_input]:border-0 [&_input]:shadow-none [&_input]:rounded-[0] [&_input]:h-full [&_input]:min-h-0 [&_input]:p-[0_0.55rem] [&_input]:text-[0.8125rem] [&_input]:bg-transparent [&_input]:w-auto [&_input]:min-w-[96px] [&_select]:border-0 [&_select]:shadow-none [&_select]:rounded-[0] [&_select]:h-full [&_select]:min-h-0 [&_select]:p-[0_0.55rem] [&_select]:text-[0.8125rem] [&_select]:bg-transparent [&_select]:w-auto [&_select]:min-w-[96px] [&_input:focus]:shadow-none [&_select:focus]:shadow-none [&_input[class~=font-mono]]:font-mono [&_input[class~=font-mono]]:text-[0.78125rem] -order-1">
          <span class="bg-muted-surface text-secondary text-[0.75rem] font-semibold p-[0_0.55rem] h-full inline-flex items-center [border-right:1px_solid_var(--color-border)] whitespace-nowrap select-none">指标</span>
          <input v-model="name" class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0] font-mono" style="min-width: 195px" required maxlength="128" placeholder="pool_active_connections" aria-label="指标名称" />
        </label>

        <label class="inline-flex flex-row gap-0 text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface items-center bg-surface border border-input-border rounded-[0.45rem] h-[34px] overflow-hidden shadow-[0_1px_2px_rgba(15,23,42,0.02)] [transition:border-color_0.15s_ease,box-shadow_0.15s_ease] [&:focus-within]:border-primary [&:focus-within]:shadow-focus [&_input]:border-0 [&_input]:shadow-none [&_input]:rounded-[0] [&_input]:h-full [&_input]:min-h-0 [&_input]:p-[0_0.55rem] [&_input]:text-[0.8125rem] [&_input]:bg-transparent [&_input]:w-auto [&_input]:min-w-[96px] [&_select]:border-0 [&_select]:shadow-none [&_select]:rounded-[0] [&_select]:h-full [&_select]:min-h-0 [&_select]:p-[0_0.55rem] [&_select]:text-[0.8125rem] [&_select]:bg-transparent [&_select]:w-auto [&_select]:min-w-[96px] [&_input:focus]:shadow-none [&_select:focus]:shadow-none [&_input[class~=font-mono]]:font-mono [&_input[class~=font-mono]]:text-[0.78125rem]">
          <span class="bg-muted-surface text-secondary text-[0.75rem] font-semibold p-[0_0.55rem] h-full inline-flex items-center [border-right:1px_solid_var(--color-border)] whitespace-nowrap select-none">类型</span>
          <select class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary bg-surface text-foreground border border-input-border rounded-[0.4375rem] p-[0.35rem_0.625rem] text-[0.8125rem] leading-[1.4] min-h-[34px] w-full min-w-0 shadow-[0_1px_2px_rgba(15,23,42,0.02)] [transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:hover]:border-[#94a3b8] [&:focus]:border-primary [&:focus]:shadow-focus [&:focus]:[outline:none]" v-model="kind" aria-label="指标类型">
            <option value="GAUGE">GAUGE 瞬时值</option>
            <option value="COUNTER">COUNTER 累计计数</option>
          </select>
        </label>

        <label class="inline-flex flex-row gap-0 text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface items-center bg-surface border border-input-border rounded-[0.45rem] h-[34px] overflow-hidden shadow-[0_1px_2px_rgba(15,23,42,0.02)] [transition:border-color_0.15s_ease,box-shadow_0.15s_ease] [&:focus-within]:border-primary [&:focus-within]:shadow-focus [&_input]:border-0 [&_input]:shadow-none [&_input]:rounded-[0] [&_input]:h-full [&_input]:min-h-0 [&_input]:p-[0_0.55rem] [&_input]:text-[0.8125rem] [&_input]:bg-transparent [&_input]:w-auto [&_input]:min-w-[96px] [&_select]:border-0 [&_select]:shadow-none [&_select]:rounded-[0] [&_select]:h-full [&_select]:min-h-0 [&_select]:p-[0_0.55rem] [&_select]:text-[0.8125rem] [&_select]:bg-transparent [&_select]:w-auto [&_select]:min-w-[96px] [&_input:focus]:shadow-none [&_select:focus]:shadow-none [&_input[class~=font-mono]]:font-mono [&_input[class~=font-mono]]:text-[0.78125rem]">
          <span class="bg-muted-surface text-secondary text-[0.75rem] font-semibold p-[0_0.55rem] h-full inline-flex items-center [border-right:1px_solid_var(--color-border)] whitespace-nowrap select-none">聚合</span>
          <select class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary bg-surface text-foreground border border-input-border rounded-[0.4375rem] p-[0.35rem_0.625rem] text-[0.8125rem] leading-[1.4] min-h-[34px] w-full min-w-0 shadow-[0_1px_2px_rgba(15,23,42,0.02)] [transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:hover]:border-[#94a3b8] [&:focus]:border-primary [&:focus]:shadow-focus [&:focus]:[outline:none]" v-model="aggregation" aria-label="聚合方式">
            <option v-for="choice in aggregations" :key="choice" :value="choice">{{ choice }}</option>
          </select>
        </label>
      </div>

      <div class="flex flex-row flex-wrap items-center gap-2 justify-between">
        <div class="flex items-center gap-2 flex-wrap">
          <TimeRangePicker v-model:start="start" v-model:end="end" />
          <label class="inline-flex flex-row gap-0 text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface items-center bg-surface border border-input-border rounded-[0.45rem] h-[34px] overflow-hidden shadow-[0_1px_2px_rgba(15,23,42,0.02)] [transition:border-color_0.15s_ease,box-shadow_0.15s_ease] [&:focus-within]:border-primary [&:focus-within]:shadow-focus [&_input]:border-0 [&_input]:shadow-none [&_input]:rounded-[0] [&_input]:h-full [&_input]:min-h-0 [&_input]:p-[0_0.55rem] [&_input]:text-[0.8125rem] [&_input]:bg-transparent [&_input]:w-auto [&_input]:min-w-[96px] [&_select]:border-0 [&_select]:shadow-none [&_select]:rounded-[0] [&_select]:h-full [&_select]:min-h-0 [&_select]:p-[0_0.55rem] [&_select]:text-[0.8125rem] [&_select]:bg-transparent [&_select]:w-auto [&_select]:min-w-[96px] [&_input:focus]:shadow-none [&_select:focus]:shadow-none [&_input[class~=font-mono]]:font-mono [&_input[class~=font-mono]]:text-[0.78125rem]">
            <span class="bg-muted-surface text-secondary text-[0.75rem] font-semibold p-[0_0.55rem] h-full inline-flex items-center [border-right:1px_solid_var(--color-border)] whitespace-nowrap select-none">桶宽 (s)</span>
            <input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0]" v-model.number="bucketSeconds" required type="number" min="1" max="3600" style="width: 72px !important; min-width: 64px" aria-label="桶宽（秒）" />
          </label>
          <HelpTip text="RAW 返回原始观测，不使用桶宽。AVG/MIN/MAX/LAST 仅聚合窗口内样本，空桶不补零；默认最多 500 点。" />
        </div>

        <div class="inline-flex items-center gap-2 ml-auto h-[34px]">
          <PendingButton :pending="query.isFetching.value" reason="正在读取指标，请等待查询结束" type="submit">
            <Play :size="13" aria-hidden="true" />查询指标
          </PendingButton>
        </div>
      </div>

      <p v-if="validation" class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere m-0" role="alert">{{ validation }}</p>
    </form>
  </section>

  <section class="bg-surface p-[1.15rem_1.25rem] border border-border rounded-panel shadow-card min-w-0 flex flex-col [transition:box-shadow_0.25s_var(--ease-out-expo),border-color_0.25s_var(--ease-out-expo)] mt-[var(--spacing-section)] [.grid>&]:mt-0" aria-live="polite">
    <div class="flex items-center justify-between gap-3 mb-[0.65rem] flex-wrap [&_h2]:m-0 [&_h3]:m-0">
      <div class="flex items-center gap-2">
        <h2 class="text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]">样本与趋势</h2>
        <HelpTip text="连线只连接观测点，不能证明中间时段有数据；聚合结果中的缺失桶断开显示。" />
      </div>
      <div v-if="query.data.value?.series.length" class="flex items-center gap-2">
        <label class="inline-flex flex-row gap-0 text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface items-center bg-surface border border-input-border rounded-[0.45rem] h-[34px] overflow-hidden shadow-[0_1px_2px_rgba(15,23,42,0.02)] [transition:border-color_0.15s_ease,box-shadow_0.15s_ease] [&:focus-within]:border-primary [&:focus-within]:shadow-focus [&_input]:border-0 [&_input]:shadow-none [&_input]:rounded-[0] [&_input]:h-full [&_input]:min-h-0 [&_input]:p-[0_0.55rem] [&_input]:text-[0.8125rem] [&_input]:bg-transparent [&_input]:w-auto [&_input]:min-w-[96px] [&_select]:border-0 [&_select]:shadow-none [&_select]:rounded-[0] [&_select]:h-full [&_select]:min-h-0 [&_select]:p-[0_0.55rem] [&_select]:text-[0.8125rem] [&_select]:bg-transparent [&_select]:w-auto [&_select]:min-w-[96px] [&_input:focus]:shadow-none [&_select:focus]:shadow-none [&_input[class~=font-mono]]:font-mono [&_input[class~=font-mono]]:text-[0.78125rem] m-0">
          <span class="bg-muted-surface text-secondary text-[0.75rem] font-semibold p-[0_0.55rem] h-full inline-flex items-center [border-right:1px_solid_var(--color-border)] whitespace-nowrap select-none">当前序列</span>
          <select class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary bg-surface text-foreground border border-input-border rounded-[0.4375rem] p-[0.35rem_0.625rem] text-[0.8125rem] leading-[1.4] min-h-[34px] w-full min-w-0 shadow-[0_1px_2px_rgba(15,23,42,0.02)] [transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:hover]:border-[#94a3b8] [&:focus]:border-primary [&:focus]:shadow-focus [&:focus]:[outline:none]" v-model.number="selectedIndex" aria-label="当前序列">
            <option v-for="(series, index) in query.data.value.series" :key="index" :value="index">
              {{ series.identity.instance }} / {{ series.identity.unit }} / {{ JSON.stringify(series.identity.labels) }}
            </option>
          </select>
        </label>
      </div>
    </div>

    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="query.isFetching.value" role="status">正在查询指标…</p>
    <div v-else-if="query.error.value" class="text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere" role="alert">
      {{ query.error.value.message }}
      <Button variant="outline" @click="query.refetch()">重试</Button>
    </div>
    <div v-else-if="!submitted" class="flex min-h-[170px] flex-col items-center justify-center gap-[0.65rem] text-tertiary [background:linear-gradient(180deg,rgba(248,250,252,0.6)_0%,rgba(241,245,249,0.4)_100%)] [border:1px_dashed_var(--color-border)] rounded-[0.675rem] p-[1.5rem_1.25rem] text-center m-[0.4rem_0] [&_svg]:text-[#94a3b8] [&_svg]:[stroke-width:1.6]">
      <ChartNoAxesCombined :size="28" aria-hidden="true" />
      <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">选择指标与时间范围，查看已接入的时间序列。</p>
      <div class="flex flex-wrap items-center justify-center gap-[0.4rem] mt-1 text-[0.75rem] text-secondary">
        <span>试试常用指标公式：</span>
        <button type="button" class="inline-flex items-center gap-1 p-[0.2rem_0.6rem] rounded-full border border-border bg-surface text-primary font-mono text-[0.725rem] font-medium cursor-pointer [transition:all_0.15s_ease] [&:hover]:bg-selected [&:hover]:border-badge-border [&:hover]:[transform:translateY(-1px)]" @click="applyPresetMetric('pool_active_connections', 'order-service', 'GAUGE')">pool_active_connections</button>
        <button type="button" class="inline-flex items-center gap-1 p-[0.2rem_0.6rem] rounded-full border border-border bg-surface text-primary font-mono text-[0.725rem] font-medium cursor-pointer [transition:all_0.15s_ease] [&:hover]:bg-selected [&:hover]:border-badge-border [&:hover]:[transform:translateY(-1px)]" @click="applyPresetMetric('pool_pending_requests', 'order-service', 'GAUGE')">pool_pending_requests</button>
        <button type="button" class="inline-flex items-center gap-1 p-[0.2rem_0.6rem] rounded-full border border-border bg-surface text-primary font-mono text-[0.725rem] font-medium cursor-pointer [transition:all_0.15s_ease] [&:hover]:bg-selected [&:hover]:border-badge-border [&:hover]:[transform:translateY(-1px)]" @click="applyPresetMetric('http_server_errors_total', 'gateway-service', 'COUNTER')">http_server_errors_total</button>
      </div>
    </div>
    <div v-else-if="!selected" class="flex min-h-[170px] flex-col items-center justify-center gap-[0.65rem] text-tertiary [background:linear-gradient(180deg,rgba(248,250,252,0.6)_0%,rgba(241,245,249,0.4)_100%)] [border:1px_dashed_var(--color-border)] rounded-[0.675rem] p-[1.5rem_1.25rem] text-center m-[0.4rem_0] [&_svg]:text-[#94a3b8] [&_svg]:[stroke-width:1.6]">
      <ChartNoAxesCombined :size="28" aria-hidden="true" />
      <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">该窗口暂无指标样本，不能判断是否正常。</p>
      <div class="flex flex-wrap items-center justify-center gap-[0.4rem] mt-1 text-[0.75rem] text-secondary">
        <button type="button" class="inline-flex items-center gap-1 p-[0.2rem_0.6rem] rounded-full border border-border bg-surface text-primary font-mono text-[0.725rem] font-medium cursor-pointer [transition:all_0.15s_ease] [&:hover]:bg-selected [&:hover]:border-badge-border [&:hover]:[transform:translateY(-1px)]" @click="applyPresetMetric('pool_active_connections', 'order-service', 'GAUGE')">pool_active_connections</button>
        <Button variant="outline" @click="query.refetch()">刷新</Button>
      </div>
    </div>
    <template v-else-if="query.data.value">
      <p v-if="query.data.value.truncated" class="m-[0.5rem_0] leading-[1.5] [&:last-child]:mb-0 bg-evidence-subtle text-[#115e59] p-[0.6rem_0.9rem] [border:1px_solid_#99f6e4] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem]" role="status">结果已截断，请缩小时间范围或增加桶宽；未展示部分不能当作缺失数据。</p>
      <details class="rounded-[0.45rem] [&_>_summary]:cursor-pointer [&_>_summary]:font-medium [&_>_summary]:text-foreground [&_>_summary]:p-[0.25rem_0] [&_>_summary]:select-none [&_>_summary]:[transition:color_0.18s_var(--ease-out-expo)] [&_>_summary:hover]:text-primary">
        <summary class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary text-xs">查看完整序列标签</summary>
        <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0 wrap-anywhere text-[length:var(--text-help)] text-secondary bg-surface border border-border-subtle rounded-[0.45rem] p-[0.6rem] mt-[0.4rem]">{{ JSON.stringify(selected.identity.labels) }}</p>
      </details>
      <MetricChart class="h-[clamp(24rem,52vh,34rem)]" :series="selected" :aggregation="query.data.value.aggregation" :bucket-seconds="query.data.value.bucketSeconds" />
      <div class="overflow-x-auto mt-[0.85rem] border border-border rounded-[0.675rem] bg-surface [&_table]:w-full [&_table]:border-collapse [&_table]:table-fixed [&_table]:text-[0.8125rem] [&_table]:tabular-nums [&_caption]:text-left [&_caption]:text-secondary [&_caption]:text-[0.75rem] [&_caption]:p-[0.55rem_0.85rem] [&_caption]:bg-muted [&_caption]:[border-bottom:1px_solid_var(--color-border)] [&_th]:text-left [&_th]:text-[0.725rem] [&_th]:font-semibold [&_th]:uppercase [&_th]:tracking-[0.03em] [&_th]:text-secondary [&_th]:bg-muted [&_th]:[border-bottom:1px_solid_var(--color-border)] [&_th]:p-[0.55rem_0.85rem] [&_td]:text-left [&_td]:[border-bottom:1px_solid_var(--color-border-subtle)] [&_td]:p-[0.6rem_0.85rem] [&_td]:wrap-anywhere [&_td]:align-top [&_tbody_tr]:[transition:background-color_0.15s_var(--ease-out-expo)] [&_tbody_tr:hover]:bg-muted [&_tbody_tr:last-child_td]:[border-bottom:none] [&_th:first-child]:w-[40%]">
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
