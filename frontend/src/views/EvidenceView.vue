<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { useQuery } from '@tanstack/vue-query'
import { Network, Search } from 'lucide-vue-next'
import { queryCorrelation, queryTopology, relationLabels, type CorrelationQuery } from '../api/evidence'
import type { MetricKind } from '../api/metrics'
import { traceWarning } from '../api/traces'
import { useObservationQuery, queryText, useObservationWindow } from '../observation-navigation'
import TopologyChart from '../components/TopologyChart.vue'
import TraceCoverageNotice from '../components/TraceCoverageNotice.vue'
import Button from '../components/ui/button/Button.vue'
import PendingButton from '../components/PendingButton.vue'
import TimeRangePicker from '../components/TimeRangePicker.vue'
import HelpTip from '../components/HelpTip.vue'
import StatusBadge from '../components/StatusBadge.vue'

const service = ref(''), instance = ref(''), traceId = ref(''), metricName = ref(''), start = ref(''), end = ref(''), validation = ref('')
const timeWindow = useObservationWindow(start, end)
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
  timeWindow.restore(query.start, query.end)
  if (Date.parse(queryText(query.end)) - Date.parse(queryText(query.start)) > 86400000) {
    submitted.value = null; validation.value = '对齐后的窗口超过 24 小时，请调整范围；未自动截去观测。'
  } else if (!timeWindow.resolve() && (query.start || query.end)) {
    submitted.value = null; validation.value = '时间范围须递增且不超过 24 小时'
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
  const window = timeWindow.resolve()
  validation.value = ''
  if (!window) {
    validation.value = '时间范围须递增且不超过 24 小时'
    return
  }
  const next: CorrelationQuery = {
    service: service.value,
    instance: instance.value,
    traceId: traceId.value || undefined,
    metricName: metricName.value || undefined,
    metricKind: metricKind.value,
    ...window,
  }
  if (JSON.stringify(next) === JSON.stringify(submitted.value)) { void evidence.refetch(); void topology.refetch() }
  else submitted.value = next
}

function inspect(target: string) {
  if (!submitted.value) return
  validation.value = ''; service.value = target; instance.value = ''
  timeWindow.restore(submitted.value.start, submitted.value.end)
  submitted.value = { ...submitted.value, service: target, instance: undefined }
}

const restrictions: Record<string, string> = {
  TRACE_SELECTION_TRUNCATED: '候选 Trace 已截断',
  SPAN_SELECTION_TRUNCATED: 'Span 版本已截断',
  SELECTED_TRACES_MISSING: '部分候选 Trace 未返回观测',
}
</script>
<template>
  <header class="m-[0_0_1rem] pb-[0.85rem] [border-bottom:1px_solid_var(--color-border-subtle)] flex items-start justify-between gap-4 flex-wrap">
    <div>
      <div class="flex items-center gap-2">
        <h1 class="text-[1.375rem] font-bold tracking-[-0.025em] leading-[1.25] text-foreground m-[0_0_0.25rem]">关联证据与服务拓扑</h1>
        <HelpTip text="Trace ID 用于标识同一调用链；服务、实例和时间只提供相关上下文，不代表因果。拓扑根据目标服务关联的有限 Trace 重建，不是整个环境的完整依赖图。" />
      </div>
      <p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">画布优先展示已观测跨服务依赖拓扑，点击节点沿上下游继续下钻关联日志与指标。</p>
    </div>
  </header>

  <div>
    <div class="relative min-h-[540px] bg-[#f8fafc] [background-image:radial-gradient(#cbd5e1_1px,transparent_1px)] [background-size:18px_18px] border border-border rounded-panel shadow-card overflow-hidden flex flex-col [&_[data-chart]]:bg-transparent [&_[data-chart]]:border-0 [&_[data-chart]]:h-[400px] [&_[data-chart]]:m-0 [&_[data-chart]]:p-0">
    <section class="relative z-[10] m-[0.85rem] p-[0.65rem_0.9rem] [background:rgba(255,255,255,0.88)] [backdrop-filter:blur(12px)] border border-border rounded-[0.675rem] shadow-[0_4px_16px_rgba(15,23,42,0.06)]" aria-label="拓扑与关联调查控制条">
      <p v-if="windowNotice" class="m-[0.5rem_0] leading-[1.5] [&:last-child]:mb-0 bg-evidence-subtle text-[#115e59] p-[0.6rem_0.9rem] [border:1px_solid_#99f6e4] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem] mt-0 mb-2">{{ windowNotice }}</p>
      <form class="flex flex-col gap-3 flex-[1] [&_>_button]:[align-self:flex-start] [&_>_button]:mt-auto [&_>_span]:[align-self:flex-start] [&_>_span]:mt-auto" @submit.prevent="search">
        <div class="flex flex-row flex-wrap items-end gap-2 flex-[0_1_auto]">
          <label class="flex flex-col gap-1 text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface min-w-[115px] flex-[0_1_140px]">
            <span>服务</span>
            <input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0]" v-model="service" required maxlength="128" placeholder="order-service" />
          </label>
          <label class="flex flex-col gap-1 text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface min-w-[115px] flex-[0_1_140px]">
            <span>实例（可选）</span>
            <input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0]" v-model="instance" maxlength="128" placeholder="全部实例" />
          </label>
          <label class="flex flex-col gap-1 text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface min-w-[130px] flex-[1_1_150px]">
            <span>Trace ID（可选日志关联）</span>
            <input v-model="traceId" class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0] font-mono" maxlength="32" pattern="(?!0{32}$)[0-9a-f]{32}" placeholder="32 位十六进制" />
          </label>
          <label class="flex flex-col gap-1 text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface min-w-[115px] flex-[0_1_140px]">
            <span>指标名称（可选）</span>
            <input v-model="metricName" class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0] font-mono" maxlength="128" placeholder="pool_active_connections" />
          </label>
          <label class="flex flex-col gap-1 text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface min-w-[115px] flex-[0_1_140px]">
            <span>指标类型</span>
            <select class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary bg-surface text-foreground border border-input-border rounded-[0.4375rem] p-[0.35rem_0.625rem] text-[0.8125rem] leading-[1.4] min-h-[34px] w-full min-w-0 shadow-[0_1px_2px_rgba(15,23,42,0.02)] [transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:hover]:border-[#94a3b8] [&:focus]:border-primary [&:focus]:shadow-focus [&:focus]:[outline:none]" v-model="metricKind">
              <option value="GAUGE">GAUGE 瞬时值</option>
              <option value="COUNTER">COUNTER 累计值</option>
            </select>
          </label>
        </div>
        <div class="flex flex-row flex-wrap items-end gap-2 flex-[0_1_auto] justify-between">
          <TimeRangePicker v-model:start="start" v-model:end="end" step="0.001" />
          <div class="inline-flex items-center gap-2 ml-auto h-[34px]">
            <PendingButton :pending="evidence.isFetching.value || topology.isFetching.value" reason="正在查询关联证据和拓扑" type="submit">
              <Search :size="14" aria-hidden="true" />查询证据与拓扑
            </PendingButton>
          </div>
        </div>
        <p v-if="validation" role="alert" class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere m-0">{{ validation }}</p>
      </form>
    </section>

    <section v-if="submitted" class="flex-[1] flex flex-col justify-between gap-3 p-[0_0.85rem_0.85rem]" aria-live="polite">
      <div class="[background:rgba(255,255,255,0.88)] [backdrop-filter:blur(8px)] border border-border rounded-[0.625rem] p-[0.75rem_1rem]">
        <div class="flex items-center justify-between gap-3 mb-[0.65rem] flex-wrap [&_h2]:m-0 [&_h3]:m-0 mb-1">
          <div class="flex items-center gap-2">
            <h2 class="text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]">服务上下游 · {{ submitted.service }}</h2>
            <HelpTip text="箭头仅来自无歧义的 Span 父关系，不表示所有调用均已采集。点击节点或下方服务按钮沿上下游排查；切换服务会清除实例筛选。" />
          </div>
          <span v-if="topology.data.value" class="inline-flex items-center gap-[0.325rem] rounded-full p-[0.15rem_0.55rem] bg-neutral-subtle text-neutral border border-badge-border text-[0.725rem] font-semibold tracking-[0.01em] whitespace-nowrap leading-[1.35] border-neutral-border">
            已查询窗口：{{ topology.data.value.start }} — {{ topology.data.value.end }}
          </span>
        </div>

        <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="topology.isFetching.value" role="status">正在计算服务依赖…</p>
        <div v-else-if="topology.error.value" class="text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere" role="alert">
          {{ topology.error.value.message }}
          <Button variant="outline" @click="topology.refetch()">重试拓扑</Button>
        </div>
        <template v-else-if="topology.data.value">
          <TraceCoverageNotice :coverage="topology.data.value.traceCoverage" />
          <p class="m-[0.5rem_0] leading-[1.5] [&:last-child]:mb-0 bg-evidence-subtle text-[#115e59] p-[0.6rem_0.9rem] [border:1px_solid_#99f6e4] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem] mb-0">{{ topology.data.value.completeness === 'INCOMPLETE' ? '当前拓扑存在缺失、异常或截断。' : '当前结构来自已观测关系，完整性仍未知。' }}</p>
          <ul v-if="topology.data.value.restrictions.length" class="mt-2 mb-0">
            <li v-for="code in topology.data.value.restrictions" :key="code">{{ restrictions[code] ?? '查询范围受限' }}</li>
          </ul>
          <p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden sr-only">已查询窗口：{{ topology.data.value.start }} — {{ topology.data.value.end }}</p>
        </template>
      </div>

      <template v-if="!topology.isFetching.value && !topology.error.value && topology.data.value">
        <div v-if="!topology.data.value.nodes.length" class="flex min-h-[170px] flex-col items-center justify-center gap-[0.65rem] text-tertiary [background:linear-gradient(180deg,rgba(248,250,252,0.6)_0%,rgba(241,245,249,0.4)_100%)] [border:1px_dashed_var(--color-border)] rounded-[0.675rem] p-[1.5rem_1.25rem] text-center m-[0.4rem_0] [&_svg]:text-[#94a3b8] [&_svg]:[stroke-width:1.6]" style="background: rgba(255, 255, 255, 0.85); backdrop-filter: blur(6px)">
          <Network :size="28" aria-hidden="true" />
          <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">暂无可用于计算拓扑的观测，不代表服务没有上下游。</p>
        </div>
        <TopologyChart v-else :topology="topology.data.value" @select="inspect" />

        <div class="[background:rgba(255,255,255,0.88)] [backdrop-filter:blur(8px)] border border-border rounded-[0.625rem] p-[0.75rem_1rem]">
          <ul class="list-none p-0 m-0 flex flex-col gap-2 [&_>_li]:border [&_>_li]:border-border-subtle [&_>_li]:rounded-[0.625rem] [&_>_li]:bg-surface [&_>_li]:[transition:all_0.2s_var(--ease-out-expo)] [&_>_li:hover]:border-input-border [&_>_li:hover]:shadow-subtle [&_>_li:hover]:[transform:translateY(-1px)]">
            <li v-for="node in topology.data.value.nodes" :key="node.service" class="p-[0.85rem_1rem] m-[0.5rem_0] bg-muted border border-border-subtle rounded-[0.625rem] wrap-anywhere [transition:border-color_0.2s_var(--ease-out-expo),background-color_0.2s_var(--ease-out-expo)] [ol>&]:m-0 [&:hover]:border-border [&_time]:text-secondary [&_time]:text-[length:var(--text-help)] [&_time]:tabular-nums [&_details]:text-secondary [&_details]:text-[length:var(--text-help)] [&_details]:tabular-nums [&_pre]:font-mono [&_pre]:text-[0.78125rem] [&_pre]:leading-[1.55] [&_pre]:whitespace-pre-wrap [&_pre]:wrap-anywhere [&_pre]:bg-[#0f172a] [&_pre]:text-[#e2e8f0] [&_pre]:p-[0.65rem_0.85rem] [&_pre]:rounded-[0.45rem] [&_pre]:[border:1px_solid_#1e293b] [&_pre]:m-[0.45rem_0] [&_pre]:overflow-x-auto">
              <div class="flex items-center justify-between gap-3 mb-[0.65rem] flex-wrap [&_h2]:m-0 [&_h3]:m-0 m-0">
                <div>
                  <strong>{{ node.service }}</strong>
                  <StatusBadge :status="node.errorSpans > 0 ? 'ERROR' : 'OK'" :label="`ERROR ${node.errorSpans}`" />
                  <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0 m-0 mt-1 text-xs text-secondary">实例：{{ node.instances.join('、') }} · 观测 Span 标识 {{ node.observedSpans }} · ERROR {{ node.errorSpans }} · 冲突 {{ node.conflictingSpans }}</p>
                </div>
                <Button variant="outline" @click="inspect(node.service)">以此服务继续排查</Button>
              </div>
            </li>
          </ul>
          <p v-if="topology.data.value.nodes.length && !topology.data.value.edges.length" class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden mt-2 mb-0">未获得可确定的跨服务父关系，保留孤立节点，不补造边。</p>
          <details v-for="edge in topology.data.value.edges" :key="JSON.stringify([edge.source, edge.target])" class="rounded-[0.625rem] [&_>_summary]:cursor-pointer [&_>_summary]:font-medium [&_>_summary]:text-foreground [&_>_summary]:p-[0.25rem_0] [&_>_summary]:select-none [&_>_summary]:[transition:color_0.18s_var(--ease-out-expo)] [&_>_summary:hover]:text-primary p-[0.85rem_1rem] m-[0.5rem_0] bg-muted border border-border-subtle wrap-anywhere [transition:border-color_0.2s_var(--ease-out-expo),background-color_0.2s_var(--ease-out-expo)] [ol>&]:m-0 [&:hover]:border-border [&_time]:text-secondary [&_time]:text-[length:var(--text-help)] [&_time]:tabular-nums [&_details]:text-secondary [&_details]:text-[length:var(--text-help)] [&_details]:tabular-nums [&_pre]:font-mono [&_pre]:text-[0.78125rem] [&_pre]:leading-[1.55] [&_pre]:whitespace-pre-wrap [&_pre]:wrap-anywhere [&_pre]:bg-[#0f172a] [&_pre]:text-[#e2e8f0] [&_pre]:p-[0.65rem_0.85rem] [&_pre]:rounded-[0.45rem] [&_pre]:[border:1px_solid_#1e293b] [&_pre]:m-[0.45rem_0] [&_pre]:overflow-x-auto">
            <summary class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary">{{ edge.source }} → {{ edge.target }} · 观测关系 {{ edge.observedRelations }} · 子 Span ERROR {{ edge.errorRelations }}</summary>
            <p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">计数仅针对返回的父关系，不是请求总量或真实错误率。</p>
            <p v-if="edge.examplesTruncated" class="m-[0.5rem_0] leading-[1.5] [&:last-child]:mb-0 bg-evidence-subtle text-[#115e59] p-[0.6rem_0.9rem] [border:1px_solid_#99f6e4] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem]">仅展示部分证据示例。</p>
            <ul>
              <li v-for="example in edge.examples" :key="`${example.traceId}:${example.spanId}`">
                <RouterLink class="text-primary [text-decoration:none] font-medium [transition:color_0.18s_var(--ease-out-expo),opacity_0.18s_var(--ease-out-expo)] [&:hover]:text-primary-hover [&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary" :to="{ path: '/traces', query: { traceId: example.traceId, start: topology.data.value.start, end: topology.data.value.end } }">
                  {{ example.traceId }} · {{ example.parentSpanId }} → {{ example.spanId }}
                </RouterLink>
              </li>
            </ul>
          </details>
          <details v-for="issue in topology.data.value.issues" :key="issue.traceId" class="rounded-[0.625rem] [&_>_summary]:cursor-pointer [&_>_summary]:font-medium [&_>_summary]:text-foreground [&_>_summary]:p-[0.25rem_0] [&_>_summary]:select-none [&_>_summary]:[transition:color_0.18s_var(--ease-out-expo)] [&_>_summary:hover]:text-primary p-[0.85rem_1rem] m-[0.5rem_0] bg-muted border border-border-subtle wrap-anywhere [transition:border-color_0.2s_var(--ease-out-expo),background-color_0.2s_var(--ease-out-expo)] [ol>&]:m-0 [&:hover]:border-border [&_time]:text-secondary [&_time]:text-[length:var(--text-help)] [&_time]:tabular-nums [&_details]:text-secondary [&_details]:text-[length:var(--text-help)] [&_details]:tabular-nums [&_pre]:font-mono [&_pre]:text-[0.78125rem] [&_pre]:leading-[1.55] [&_pre]:whitespace-pre-wrap [&_pre]:wrap-anywhere [&_pre]:bg-[#0f172a] [&_pre]:text-[#e2e8f0] [&_pre]:p-[0.65rem_0.85rem] [&_pre]:rounded-[0.45rem] [&_pre]:[border:1px_solid_#1e293b] [&_pre]:m-[0.45rem_0] [&_pre]:overflow-x-auto">
            <summary class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary">链路限制：{{ issue.traceId }}</summary>
            <ul>
              <li v-for="warning in issue.warnings" :key="warning">{{ traceWarning(warning) }}</li>
            </ul>
            <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">当前结果未包含的父标识：{{ issue.missingParentIds.join('、') || '无已识别的缺失父标识' }}</p>
          </details>
        </div>
      </template>
    </section>

    <section v-if="!submitted" class="flex-[1] flex flex-col justify-between gap-3 p-[0_0.85rem_0.85rem]">
      <div class="flex min-h-[170px] flex-col items-center justify-center gap-[0.65rem] text-tertiary [background:linear-gradient(180deg,rgba(248,250,252,0.6)_0%,rgba(241,245,249,0.4)_100%)] [border:1px_dashed_var(--color-border)] rounded-[0.675rem] p-[1.5rem_1.25rem] text-center m-[0.4rem_0] [&_svg]:text-[#94a3b8] [&_svg]:[stroke-width:1.6]" style="background: rgba(255, 255, 255, 0.85); backdrop-filter: blur(6px)">
        <Network :size="32" aria-hidden="true" />
        <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">在左上方悬浮控制条选择调查范围，或从调用链中的 Span 打开关联证据与服务拓扑。</p>
        <div class="flex flex-wrap items-center justify-center gap-[0.4rem] mt-1 text-[0.75rem] text-secondary">
          <span>试试加载服务拓扑：</span>
          <button type="button" class="inline-flex items-center gap-1 p-[0.2rem_0.6rem] rounded-full border border-border bg-surface text-primary font-mono text-[0.725rem] font-medium cursor-pointer [transition:all_0.15s_ease] [&:hover]:bg-selected [&:hover]:border-badge-border [&:hover]:[transform:translateY(-1px)]" @click="quickInspect('order-service', 'pool_active_connections')">order-service</button>
          <button type="button" class="inline-flex items-center gap-1 p-[0.2rem_0.6rem] rounded-full border border-border bg-surface text-primary font-mono text-[0.725rem] font-medium cursor-pointer [transition:all_0.15s_ease] [&:hover]:bg-selected [&:hover]:border-badge-border [&:hover]:[transform:translateY(-1px)]" @click="quickInspect('gateway-service')">gateway-service</button>
        </div>
      </div>
    </section>
  </div>

  <section v-if="submitted" class="bg-surface p-[1.15rem_1.25rem] border border-border rounded-panel shadow-card min-w-0 flex flex-col [transition:box-shadow_0.25s_var(--ease-out-expo),border-color_0.25s_var(--ease-out-expo)] mt-[var(--spacing-section)] [.grid>&]:mt-0" aria-live="polite">
    <div class="flex items-center justify-between gap-3 mb-[0.65rem] flex-wrap [&_h2]:m-0 [&_h3]:m-0">
      <div class="flex items-center gap-2">
        <h2 class="text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]">关联观测 · {{ submitted.service }}</h2>
        <HelpTip text="独立查询并非同一采集快照；同一 Trace 的日志也不能单独证明故障因果。" />
      </div>
      <span v-if="evidence.data.value" class="inline-flex items-center gap-[0.325rem] rounded-full p-[0.15rem_0.55rem] bg-neutral-subtle text-neutral border border-badge-border text-[0.725rem] font-semibold tracking-[0.01em] whitespace-nowrap leading-[1.35] border-neutral-border">
        已查询窗口：{{ evidence.data.value.start }} — {{ evidence.data.value.end }}
      </span>
    </div>

    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="evidence.isFetching.value" role="status">正在查询日志与指标…</p>
    <div v-else-if="evidence.error.value" class="text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere" role="alert">
      {{ evidence.error.value.message }}
      <Button variant="outline" @click="evidence.refetch()">重试证据</Button>
    </div>
    <template v-else-if="evidence.data.value">
      <p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden sr-only">已查询窗口：{{ evidence.data.value.start }} — {{ evidence.data.value.end }}</p>
      <h3 class="text-[0.875rem] font-semibold tracking-[-0.01em] leading-[1.4] text-foreground m-[0.85rem_0_0.35rem]">Trace ID 关联日志</h3>
      <p v-if="evidence.data.value.linkedLogs.state === 'NOT_REQUESTED'" class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">未指定 Trace ID，不建立确定的标识关联。</p>
      <p v-else-if="!evidence.data.value.linkedLogs.page?.rows.length" class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">当前未获取到匹配 Trace ID 的日志，不代表没有异常。</p>
      <template v-else>
        <p v-if="evidence.data.value.linkedLogs.page.hasMore" class="m-[0.5rem_0] leading-[1.5] [&:last-child]:mb-0 bg-evidence-subtle text-[#115e59] p-[0.6rem_0.9rem] [border:1px_solid_#99f6e4] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem]">关联日志已截断，请缩小窗口。</p>
        <article v-for="log in evidence.data.value.linkedLogs.page.rows" :key="JSON.stringify([log.service, log.timestamp, log.eventId])" class="p-[0.85rem_1rem] m-[0.5rem_0] bg-muted border border-border-subtle rounded-[0.625rem] wrap-anywhere [transition:border-color_0.2s_var(--ease-out-expo),background-color_0.2s_var(--ease-out-expo)] [ol>&]:m-0 [&:hover]:border-border [&_time]:text-secondary [&_time]:text-[length:var(--text-help)] [&_time]:tabular-nums [&_details]:text-secondary [&_details]:text-[length:var(--text-help)] [&_details]:tabular-nums [&_pre]:font-mono [&_pre]:text-[0.78125rem] [&_pre]:leading-[1.55] [&_pre]:whitespace-pre-wrap [&_pre]:wrap-anywhere [&_pre]:bg-[#0f172a] [&_pre]:text-[#e2e8f0] [&_pre]:p-[0.65rem_0.85rem] [&_pre]:rounded-[0.45rem] [&_pre]:[border:1px_solid_#1e293b] [&_pre]:m-[0.45rem_0] [&_pre]:overflow-x-auto">
          <div class="flex items-center gap-2">
            <time>{{ log.timestamp }}</time>
            <StatusBadge :status="log.severity" />
            <span class="text-xs text-secondary">同一 Trace ID</span>
          </div>
          <pre class="font-mono text-[0.78125rem] leading-[1.55] whitespace-pre-wrap wrap-anywhere bg-[#0f172a] text-[#e2e8f0] p-[0.65rem_0.85rem] rounded-[0.45rem] [border:1px_solid_#1e293b] m-[0.45rem_0] overflow-x-auto [&:is(h3,p)]:font-sans [&:is(h3,p)]:bg-transparent [&:is(h3,p)]:text-inherit [&:is(h3,p)]:p-0 [&:is(h3,p)]:border-0 [&:is(h3,p)]:m-[0_0_0.25rem]">{{ log.message }}</pre>
        </article>
      </template>

      <details class="rounded-[0.625rem] [&_>_summary]:cursor-pointer [&_>_summary]:font-medium [&_>_summary]:text-foreground [&_>_summary]:p-[0.25rem_0] [&_>_summary]:select-none [&_>_summary]:[transition:color_0.18s_var(--ease-out-expo)] [&_>_summary:hover]:text-primary p-[0.85rem_1rem] m-[0.5rem_0] bg-muted border border-border-subtle wrap-anywhere [transition:border-color_0.2s_var(--ease-out-expo),background-color_0.2s_var(--ease-out-expo)] [ol>&]:m-0 [&:hover]:border-border [&_time]:text-secondary [&_time]:text-[length:var(--text-help)] [&_time]:tabular-nums [&_details]:text-secondary [&_details]:text-[length:var(--text-help)] [&_details]:tabular-nums [&_pre]:font-mono [&_pre]:text-[0.78125rem] [&_pre]:leading-[1.55] [&_pre]:whitespace-pre-wrap [&_pre]:wrap-anywhere [&_pre]:bg-[#0f172a] [&_pre]:text-[#e2e8f0] [&_pre]:p-[0.65rem_0.85rem] [&_pre]:rounded-[0.45rem] [&_pre]:[border:1px_solid_#1e293b] [&_pre]:m-[0.45rem_0] [&_pre]:overflow-x-auto">
        <summary class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary">时间上下文日志（非确定调用关系）</summary>
        <p v-if="evidence.data.value.contextTruncated" class="m-[0.5rem_0] leading-[1.5] [&:last-child]:mb-0 bg-evidence-subtle text-[#115e59] p-[0.6rem_0.9rem] [border:1px_solid_#99f6e4] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem]">时间上下文已截断，不能据此断言其他日志不存在。</p>
        <p v-if="!evidence.data.value.timeContext.length" class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">当前窗口暂无上下文日志。</p>
        <article v-for="item in evidence.data.value.timeContext" :key="JSON.stringify([item.entry.service, item.entry.timestamp, item.entry.eventId])" class="p-[0.85rem_1rem] m-[0.5rem_0] bg-muted border border-border-subtle rounded-[0.625rem] wrap-anywhere [transition:border-color_0.2s_var(--ease-out-expo),background-color_0.2s_var(--ease-out-expo)] [ol>&]:m-0 [&:hover]:border-border [&_time]:text-secondary [&_time]:text-[length:var(--text-help)] [&_time]:tabular-nums [&_details]:text-secondary [&_details]:text-[length:var(--text-help)] [&_details]:tabular-nums [&_pre]:font-mono [&_pre]:text-[0.78125rem] [&_pre]:leading-[1.55] [&_pre]:whitespace-pre-wrap [&_pre]:wrap-anywhere [&_pre]:bg-[#0f172a] [&_pre]:text-[#e2e8f0] [&_pre]:p-[0.65rem_0.85rem] [&_pre]:rounded-[0.45rem] [&_pre]:[border:1px_solid_#1e293b] [&_pre]:m-[0.45rem_0] [&_pre]:overflow-x-auto">
          <span class="inline-flex items-center gap-[0.325rem] rounded-full p-[0.15rem_0.55rem] bg-badge-subtle text-badge border border-badge-border text-[0.725rem] font-semibold tracking-[0.01em] whitespace-nowrap leading-[1.35]">{{ relationLabels[item.relation] }}</span>
          <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">{{ item.entry.timestamp }} · {{ item.entry.severity }} · {{ item.entry.traceId ?? '无 Trace ID' }}</p>
          <pre class="font-mono text-[0.78125rem] leading-[1.55] whitespace-pre-wrap wrap-anywhere bg-[#0f172a] text-[#e2e8f0] p-[0.65rem_0.85rem] rounded-[0.45rem] [border:1px_solid_#1e293b] m-[0.45rem_0] overflow-x-auto [&:is(h3,p)]:font-sans [&:is(h3,p)]:bg-transparent [&:is(h3,p)]:text-inherit [&:is(h3,p)]:p-0 [&:is(h3,p)]:border-0 [&:is(h3,p)]:m-[0_0_0.25rem]">{{ item.entry.message }}</pre>
        </article>
      </details>

      <h3 class="text-[0.875rem] font-semibold tracking-[-0.01em] leading-[1.4] text-foreground m-[0.85rem_0_0.35rem]">指标：仅服务 / 实例 / 时间相关</h3>
      <p v-if="evidence.data.value.metrics.state === 'NOT_REQUESTED'" class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">未请求指标；填写指标名称后查询，不将未请求显示为无样本。</p>
      <p v-else-if="!evidence.data.value.metrics.result?.series.length" class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">当前未获取到指标样本，不能判断恢复正常。</p>
      <template v-else>
        <p v-if="evidence.data.value.metrics.result.truncated" class="m-[0.5rem_0] leading-[1.5] [&:last-child]:mb-0 bg-evidence-subtle text-[#115e59] p-[0.6rem_0.9rem] [border:1px_solid_#99f6e4] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem]">指标结果已截断。</p>
        <details v-for="(series, index) in evidence.data.value.metrics.result.series" :key="index" class="rounded-[0.625rem] [&_>_summary]:cursor-pointer [&_>_summary]:font-medium [&_>_summary]:text-foreground [&_>_summary]:p-[0.25rem_0] [&_>_summary]:select-none [&_>_summary]:[transition:color_0.18s_var(--ease-out-expo)] [&_>_summary:hover]:text-primary p-[0.85rem_1rem] m-[0.5rem_0] bg-muted border border-border-subtle wrap-anywhere [transition:border-color_0.2s_var(--ease-out-expo),background-color_0.2s_var(--ease-out-expo)] [ol>&]:m-0 [&:hover]:border-border [&_time]:text-secondary [&_time]:text-[length:var(--text-help)] [&_time]:tabular-nums [&_details]:text-secondary [&_details]:text-[length:var(--text-help)] [&_details]:tabular-nums [&_pre]:font-mono [&_pre]:text-[0.78125rem] [&_pre]:leading-[1.55] [&_pre]:whitespace-pre-wrap [&_pre]:wrap-anywhere [&_pre]:bg-[#0f172a] [&_pre]:text-[#e2e8f0] [&_pre]:p-[0.65rem_0.85rem] [&_pre]:rounded-[0.45rem] [&_pre]:[border:1px_solid_#1e293b] [&_pre]:m-[0.45rem_0] [&_pre]:overflow-x-auto">
          <summary class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary">{{ series.identity.name }} / {{ series.identity.instance }} / {{ series.identity.unit }}</summary>
          <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0 wrap-anywhere text-[length:var(--text-help)] text-secondary bg-surface border border-border-subtle rounded-[0.45rem] p-[0.6rem] mt-[0.4rem]">{{ JSON.stringify(series.identity.labels) }}</p>
          <div class="overflow-x-auto mt-[0.85rem] border border-border rounded-[0.675rem] bg-surface [&_table]:w-full [&_table]:border-collapse [&_table]:table-fixed [&_table]:text-[0.8125rem] [&_table]:tabular-nums [&_caption]:text-left [&_caption]:text-secondary [&_caption]:text-[0.75rem] [&_caption]:p-[0.55rem_0.85rem] [&_caption]:bg-muted [&_caption]:[border-bottom:1px_solid_var(--color-border)] [&_th]:text-left [&_th]:text-[0.725rem] [&_th]:font-semibold [&_th]:uppercase [&_th]:tracking-[0.03em] [&_th]:text-secondary [&_th]:bg-muted [&_th]:[border-bottom:1px_solid_var(--color-border)] [&_th]:p-[0.55rem_0.85rem] [&_td]:text-left [&_td]:[border-bottom:1px_solid_var(--color-border-subtle)] [&_td]:p-[0.6rem_0.85rem] [&_td]:wrap-anywhere [&_td]:align-top [&_tbody_tr]:[transition:background-color_0.15s_var(--ease-out-expo)] [&_tbody_tr:hover]:bg-muted [&_tbody_tr:last-child_td]:[border-bottom:none] [&_th:first-child]:w-[40%]">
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
