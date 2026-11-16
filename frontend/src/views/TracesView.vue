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
  <header class="m-[0_0_1rem] pb-[0.85rem] [border-bottom:1px_solid_var(--color-border-subtle)] flex items-start justify-between gap-4 flex-wrap">
    <div>
      <div class="flex items-center gap-2">
        <h1 class="text-[1.375rem] font-bold tracking-[-0.025em] leading-[1.25] text-foreground m-[0_0_0.25rem]">调用链查询</h1>
        <HelpTip text="根据已采集 Span 的父标识重建调用链。图中没有的节点不代表没有发生调用，采样和数据延迟可能影响完整性。" />
      </div>
      <p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">按服务检索候选链路或通过 Trace ID 直接重建单次分布式调用瀑布图。</p>
    </div>
  </header>

  <section class="bg-surface border border-border rounded-panel p-[0.75rem_1rem] shadow-subtle flex flex-col gap-2" aria-label="调用链筛选工具栏">
    <form class="flex flex-col gap-3 flex-[1] [&_>_button]:[align-self:flex-start] [&_>_button]:mt-auto [&_>_span]:[align-self:flex-start] [&_>_span]:mt-auto" @submit.prevent="search">
      <div class="flex flex-row flex-wrap items-end gap-2 flex-[0_1_auto]">
        <label class="flex flex-col gap-1 text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface min-w-[115px] flex-[0_1_140px]">
          <span>服务</span>
          <input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0]" v-model="service" :required="!traceId" maxlength="128" placeholder="order-service" />
        </label>
        <label class="flex flex-col gap-1 text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface min-w-[115px] flex-[0_1_140px]">
          <span>实例（可选）</span>
          <input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0]" v-model="instance" maxlength="128" placeholder="全部实例" />
        </label>
        <label class="flex flex-col gap-1 text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface min-w-[130px] flex-[1_1_150px]">
          <span>操作关键字（可选）</span>
          <input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0]" v-model="keyword" maxlength="200" placeholder="例如 POST /orders" />
        </label>
        <label class="flex flex-col gap-1 text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface min-w-[200px] flex-[2_1_240px]">
          <span class="flex items-center gap-1">
            Trace ID（可选直查）
            <HelpTip text="Trace ID 为非零、32 位小写十六进制；直接查询时不使用服务、实例和关键字筛选，避免误删跨服务父节点。" />
          </span>
          <input v-model="traceId" class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0] font-mono" maxlength="32" pattern="(?!0{32}$)[0-9a-f]{32}" placeholder="32 位十六进制 Trace ID" />
        </label>
      </div>
      <div class="flex flex-row flex-wrap items-end gap-2 flex-[0_1_auto] justify-between">
        <TimeRangePicker v-model:start="start" v-model:end="end" step="0.001" />
        <div class="inline-flex items-center gap-2 ml-auto h-[34px]">
          <PendingButton :pending="pending" reason="正在读取调用链，请等待查询结束" type="submit">
            <Search :size="14" aria-hidden="true" />查询调用链
          </PendingButton>
        </div>
      </div>
      <p v-if="validation" class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere m-0" role="alert">{{ validation }}</p>
    </form>
  </section>

  <section v-if="submitted" class="bg-surface p-[1.15rem_1.25rem] border border-border rounded-panel shadow-card min-w-0 flex flex-col [transition:box-shadow_0.25s_var(--ease-out-expo),border-color_0.25s_var(--ease-out-expo)] mt-[var(--spacing-section)] [.grid>&]:mt-0" aria-live="polite">
    <div class="flex items-center justify-between gap-3 mb-[0.65rem] flex-wrap [&_h2]:m-0 [&_h3]:m-0">
      <div class="flex items-center gap-2">
        <h2 class="text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]">匹配的 Trace</h2>
        <HelpTip text="数量只统计筛选命中的 Span 标识，不是整条调用链的总数。" />
      </div>
    </div>
    <TraceCoverageNotice v-if="!matches.isFetching.value && !matches.error.value" :coverage="matches.data.value?.traceCoverage" />
    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="matches.isFetching.value" role="status">正在检索 Trace…</p>
    <div v-else-if="matches.error.value" class="text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere" role="alert">
      {{ matches.error.value.message }}
      <Button variant="outline" @click="matches.refetch()">重试</Button>
    </div>
    <div v-else-if="!matches.data.value?.traces.length" class="flex min-h-[170px] flex-col items-center justify-center gap-[0.65rem] text-tertiary [background:linear-gradient(180deg,rgba(248,250,252,0.6)_0%,rgba(241,245,249,0.4)_100%)] [border:1px_dashed_var(--color-border)] rounded-[0.675rem] p-[1.5rem_1.25rem] text-center m-[0.4rem_0] [&_svg]:text-[#94a3b8] [&_svg]:[stroke-width:1.6]">
      <Workflow :size="28" aria-hidden="true" />
      <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">当前窗口暂无匹配链路，可能尚未就绪或未被采样。</p>
      <div class="flex flex-wrap items-center justify-center gap-[0.4rem] mt-1 text-[0.75rem] text-secondary">
        <Button variant="outline" @click="matches.refetch()">刷新</Button>
      </div>
    </div>
    <template v-else>
      <p v-if="matches.data.value.truncated" class="m-[0.5rem_0] leading-[1.5] [&:last-child]:mb-0 bg-evidence-subtle text-[#115e59] p-[0.6rem_0.9rem] [border:1px_solid_#99f6e4] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem]">检索结果已截断，请缩小窗口或筛选范围。</p>
      <ul class="list-none p-0 m-0 flex flex-col gap-2 [&_>_li]:border [&_>_li]:border-border-subtle [&_>_li]:rounded-[0.625rem] [&_>_li]:bg-surface [&_>_li]:[transition:all_0.2s_var(--ease-out-expo)] [&_>_li:hover]:border-input-border [&_>_li:hover]:shadow-subtle [&_>_li:hover]:[transform:translateY(-1px)]">
        <li v-for="match in matches.data.value.traces" :key="match.traceId" class="p-[0.85rem_1rem] m-[0.5rem_0] bg-muted border border-border-subtle rounded-[0.625rem] wrap-anywhere [transition:border-color_0.2s_var(--ease-out-expo),background-color_0.2s_var(--ease-out-expo)] [ol>&]:m-0 [&:hover]:border-border [&_time]:text-secondary [&_time]:text-[length:var(--text-help)] [&_time]:tabular-nums [&_details]:text-secondary [&_details]:text-[length:var(--text-help)] [&_details]:tabular-nums [&_pre]:font-mono [&_pre]:text-[0.78125rem] [&_pre]:leading-[1.55] [&_pre]:whitespace-pre-wrap [&_pre]:wrap-anywhere [&_pre]:bg-[#0f172a] [&_pre]:text-[#e2e8f0] [&_pre]:p-[0.65rem_0.85rem] [&_pre]:rounded-[0.45rem] [&_pre]:[border:1px_solid_#1e293b] [&_pre]:m-[0.45rem_0] [&_pre]:overflow-x-auto">
          <div class="flex items-center justify-between gap-3 mb-[0.65rem] flex-wrap [&_h2]:m-0 [&_h3]:m-0 m-0">
            <div class="flex items-center gap-3 flex-wrap">
              <code class="font-mono text-[0.78125em] bg-muted-surface text-[#1e293b] p-[0.125rem_0.4rem] rounded-[0.325rem] border border-border-subtle">{{ match.traceId }}</code>
              <span class="text-xs text-secondary">匹配 Span：{{ match.matchedSpanCount }} · 其中含 ERROR：{{ match.matchedErrorCount }}</span>
            </div>
            <Button variant="outline" @click="select(match.traceId)">查看调用链</Button>
          </div>
        </li>
      </ul>
    </template>
  </section>

  <section v-if="selected" class="bg-surface p-[1.15rem_1.25rem] border border-border rounded-panel shadow-card min-w-0 flex flex-col [transition:box-shadow_0.25s_var(--ease-out-expo),border-color_0.25s_var(--ease-out-expo)] mt-[var(--spacing-section)] [.grid>&]:mt-0" aria-live="polite">
    <div class="flex items-center justify-between gap-3 mb-[0.65rem] flex-wrap [&_h2]:m-0 [&_h3]:m-0">
      <div>
        <div class="flex items-center gap-2">
          <h2 class="text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]">调用链瀑布图</h2>
          <code class="font-mono text-[0.78125em] bg-muted-surface text-[#1e293b] p-[0.125rem_0.4rem] rounded-[0.325rem] border border-border-subtle">{{ selected.traceId }}</code>
          <HelpTip text="横轴为相对最早观测的毫秒偏移；层级只来自可确定的父关系，零耗时可在明细表查看。" />
        </div>
      </div>
    </div>
    <TraceCoverageNotice v-if="!trace.isFetching.value && !trace.error.value" :coverage="trace.data.value?.traceCoverage" />
    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="trace.isFetching.value" role="status">正在重建调用链…</p>
    <div v-else-if="trace.error.value" class="text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere" role="alert">
      {{ trace.error.value.message }}
      <Button variant="outline" @click="trace.refetch()">重试</Button>
    </div>
    <div v-else-if="!trace.data.value?.nodes.length" class="flex min-h-[170px] flex-col items-center justify-center gap-[0.65rem] text-tertiary [background:linear-gradient(180deg,rgba(248,250,252,0.6)_0%,rgba(241,245,249,0.4)_100%)] [border:1px_dashed_var(--color-border)] rounded-[0.675rem] p-[1.5rem_1.25rem] text-center m-[0.4rem_0] [&_svg]:text-[#94a3b8] [&_svg]:[stroke-width:1.6]">
      <Workflow :size="28" aria-hidden="true" />
      <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">该窗口没有可读取的 Span，不能判断服务正常。</p>
      <Button variant="outline" @click="trace.refetch()">刷新</Button>
    </div>
    <template v-else>
      <p class="m-[0.5rem_0] leading-[1.5] [&:last-child]:mb-0 bg-evidence-subtle text-[#115e59] p-[0.6rem_0.9rem] [border:1px_solid_#99f6e4] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem]">{{ trace.data.value.completeness === 'INCOMPLETE' ? '存在缺失、截断或异常关系，不能完整重建。' : '已收到的父关系可连接，但完整性仍未确认；可能存在未采集的子 Span。' }}</p>
      <ul v-if="trace.data.value.warnings.length">
        <li v-for="warning in trace.data.value.warnings" :key="warning">{{ traceWarning(warning) }}</li>
      </ul>
      <p v-if="trace.data.value.missingParentIds.length" class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0 wrap-anywhere text-[length:var(--text-help)] text-secondary bg-surface border border-border-subtle rounded-[0.45rem] p-[0.6rem] mt-[0.4rem]">缺失的父标识：{{ trace.data.value.missingParentIds.join('、') }}</p>
      <TraceChart :nodes="trace.data.value.nodes" />
      <div class="overflow-x-auto mt-[0.85rem] border border-border rounded-[0.675rem] bg-surface [&_table]:w-full [&_table]:border-collapse [&_table]:table-fixed [&_table]:text-[0.8125rem] [&_table]:tabular-nums [&_caption]:text-left [&_caption]:text-secondary [&_caption]:text-[0.75rem] [&_caption]:p-[0.55rem_0.85rem] [&_caption]:bg-muted [&_caption]:[border-bottom:1px_solid_var(--color-border)] [&_th]:text-left [&_th]:text-[0.725rem] [&_th]:font-semibold [&_th]:uppercase [&_th]:tracking-[0.03em] [&_th]:text-secondary [&_th]:bg-muted [&_th]:[border-bottom:1px_solid_var(--color-border)] [&_th]:p-[0.55rem_0.85rem] [&_td]:text-left [&_td]:[border-bottom:1px_solid_var(--color-border-subtle)] [&_td]:p-[0.6rem_0.85rem] [&_td]:wrap-anywhere [&_td]:align-top [&_tbody_tr]:[transition:background-color_0.15s_var(--ease-out-expo)] [&_tbody_tr:hover]:bg-muted [&_tbody_tr:last-child_td]:[border-bottom:none] [&_th:first-child]:w-[40%] max-h-[var(--trace-table-height)] [&_table]:min-w-[var(--trace-table-width)]">
        <table>
          <caption>Span 明细（展开操作名称查看原始时间、父标识与属性）</caption>
          <colgroup>
            <col class="trace-name-column" />
            <col class="w-[var(--trace-id-width)]" />
            <col class="w-[var(--trace-status-width)]" />
            <col class="w-[var(--trace-number-width)]" />
            <col class="w-[var(--trace-number-width)]" />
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
                <details class="rounded-[0.45rem] [&_>_summary]:cursor-pointer [&_>_summary]:font-medium [&_>_summary]:text-foreground [&_>_summary]:p-[0.25rem_0] [&_>_summary]:select-none [&_>_summary]:[transition:color_0.18s_var(--ease-out-expo)] [&_>_summary:hover]:text-primary" :style="{ marginInlineStart: `calc(var(--spacing-compact) * ${Math.min(node.depth, 12)})` }">
                  <summary class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary cursor-pointer overflow-hidden text-ellipsis whitespace-nowrap font-medium">层 {{ node.depth }} · {{ node.span.name }}</summary>
                  <div class="wrap-anywhere text-[length:var(--text-help)] text-secondary bg-surface border border-border-subtle rounded-[0.45rem] p-[0.6rem] mt-[0.4rem]">
                    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">{{ node.span.name }}</p>
                    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">{{ node.span.service }} / {{ node.span.instance }} / {{ node.span.kind }}</p>
                    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">父 Span：{{ node.span.parentSpanId ?? '无父标识' }}</p>
                    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">开始：{{ node.span.start }}</p>
                    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">结束：{{ node.span.end }}</p>
                    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">状态信息：{{ node.span.statusMessage || '暂无' }}</p>
                    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">{{ JSON.stringify(node.span.attributes) }}</p>
                    <div class="flex flex-wrap gap-[0.65rem] mt-2">
                      <RouterLink class="text-primary [text-decoration:none] font-medium [transition:color_0.18s_var(--ease-out-expo),opacity_0.18s_var(--ease-out-expo)] [&:hover]:text-primary-hover [&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary" :to="correlationLocation(node.span, trace.data.value.start, trace.data.value.end)">按此版本查看关联证据与拓扑</RouterLink>
                    </div>
                    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-for="warning in node.warnings" :key="warning">{{ traceWarning(warning) }}</p>
                    <details class="rounded-[0.45rem] [&_>_summary]:cursor-pointer [&_>_summary]:font-medium [&_>_summary]:text-foreground [&_>_summary]:p-[0.25rem_0] [&_>_summary]:select-none [&_>_summary]:[transition:color_0.18s_var(--ease-out-expo)] [&_>_summary:hover]:text-primary" v-if="node.conflictingVariants.length">
                      <summary class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary">查看其他冲突版本（图中仅展示一个观测版本）</summary>
                      <pre class="font-mono text-[0.78125rem] leading-[1.55] whitespace-pre-wrap wrap-anywhere bg-[#0f172a] text-[#e2e8f0] p-[0.65rem_0.85rem] rounded-[0.45rem] [border:1px_solid_#1e293b] m-[0.45rem_0] overflow-x-auto">{{ JSON.stringify(node.conflictingVariants, null, 2) }}</pre>
                    </details>
                  </div>
                </details>
              </td>
              <td><code class="font-mono text-[0.78125em] bg-muted-surface text-[#1e293b] p-[0.125rem_0.4rem] rounded-[0.325rem] border border-border-subtle">{{ node.span.spanId }}</code></td>
              <td><StatusBadge :status="node.span.status" /></td>
              <td>{{ node.offsetMillis }}</td>
              <td>{{ node.durationMillis }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>
  </section>

  <section v-if="!submitted && !selected" class="[background:linear-gradient(180deg,rgba(248,250,252,0.6)_0%,rgba(241,245,249,0.4)_100%)] p-[1.5rem_1.25rem] [border:1px_dashed_var(--color-border)] rounded-[0.675rem] shadow-card min-w-0 flex flex-col [transition:box-shadow_0.25s_var(--ease-out-expo),border-color_0.25s_var(--ease-out-expo)] mt-[var(--spacing-section)] [.grid>&]:mt-0 min-h-[170px] items-center justify-center gap-[0.65rem] text-tertiary text-center m-[0.4rem_0] [&_svg]:text-[#94a3b8] [&_svg]:[stroke-width:1.6]">
    <Workflow :size="28" aria-hidden="true" />
    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">选择服务或 Trace ID 与时间范围，查看实际观测到的调用链。</p>
    <div class="flex flex-wrap items-center justify-center gap-[0.4rem] mt-1 text-[0.75rem] text-secondary">
      <span>试试检索服务调用链：</span>
      <button type="button" class="inline-flex items-center gap-1 p-[0.2rem_0.6rem] rounded-full border border-border bg-surface text-primary font-mono text-[0.725rem] font-medium cursor-pointer [transition:all_0.15s_ease] [&:hover]:bg-selected [&:hover]:border-badge-border [&:hover]:[transform:translateY(-1px)]" @click="quickSearchService('order-service')">order-service</button>
      <button type="button" class="inline-flex items-center gap-1 p-[0.2rem_0.6rem] rounded-full border border-border bg-surface text-primary font-mono text-[0.725rem] font-medium cursor-pointer [transition:all_0.15s_ease] [&:hover]:bg-selected [&:hover]:border-badge-border [&:hover]:[transform:translateY(-1px)]" @click="quickSearchService('gateway-service')">gateway-service</button>
      <button type="button" class="inline-flex items-center gap-1 p-[0.2rem_0.6rem] rounded-full border border-border bg-surface text-primary font-mono text-[0.725rem] font-medium cursor-pointer [transition:all_0.15s_ease] [&:hover]:bg-selected [&:hover]:border-badge-border [&:hover]:[transform:translateY(-1px)]" @click="quickSearchService('payment-service')">payment-service</button>
    </div>
  </section>
</template>
