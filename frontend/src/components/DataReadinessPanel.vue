<script setup lang="ts">
import { ref, onScopeDispose } from 'vue'
import { useMutation } from '@tanstack/vue-query'
import { Database } from 'lucide-vue-next'
import { checkReadiness, readinessLabel, availabilityLabel, signalLabel, type ReadinessInput, type ReadinessSignal } from '../api/readiness'
import type { MetricKind } from '../api/metrics'
import PendingButton from './PendingButton.vue'
const props = defineProps<{ taskId: string }>()
const signals = ref<ReadinessSignal[]>(['LOGS', 'METRICS']), name = ref('log.error.count'), kind = ref<MetricKind>('COUNTER'), validation = ref('')
let controller: AbortController | undefined
const check = useMutation({ mutationFn: (input: ReadinessInput) => {
  controller = new AbortController()
  return checkReadiness(props.taskId, input, controller.signal)
} })
onScopeDispose(() => controller?.abort())
function submit() {
  if (check.isPending.value) return
  validation.value = ''
  if (!signals.value.length) { validation.value = '至少选择一种信号'; return }
  if (signals.value.includes('METRICS') && !/^[a-zA-Z_:][a-zA-Z0-9_.:]{0,127}$/.test(name.value.trim())) { validation.value = '填写合法指标名，最多128字符'; return }
  check.mutate({ signals: [...signals.value], metric: signals.value.includes('METRICS') ? { name: name.value.trim(), kind: kind.value } : null })
}
</script>
<template>
  <section class="bg-surface p-[1.15rem_1.25rem] border border-border rounded-panel shadow-card min-w-0 flex flex-col [transition:box-shadow_0.25s_var(--ease-out-expo),border-color_0.25s_var(--ease-out-expo)] max-w-full mt-[var(--spacing-section)] [.grid>&]:mt-0">
    <h2 class="text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]">观测可见性</h2><p class="m-[0_0_0.65rem] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">检查任务窗口末尾最多60秒，边界按毫秒向外取整。告警与入库异步；本检查不修改任务状态，也不替代整段故障窗口分析。</p>
    <form class="flex flex-col gap-3 flex-[1] [&_>_button]:[align-self:flex-start] [&_>_button]:mt-auto [&_>_span]:[align-self:flex-start] [&_>_span]:mt-auto" @submit.prevent="submit">
      <fieldset class="border border-border rounded-[0.675rem] p-[0.95rem_1.05rem] m-0 bg-muted flex flex-col gap-[0.65rem]"><legend class="text-[0.78125rem] font-semibold text-foreground p-[0.15rem_0.6rem] bg-surface border border-border rounded-full shadow-subtle">目标信号</legend><div class="flex flex-wrap gap-[0.65rem] mt-1"><label v-for="signal in (['LOGS', 'METRICS', 'TRACES'] as const)" :key="signal" class="flex text-[0.75rem] tracking-[-0.005em] flex-row gap-[0.45rem] font-medium text-secondary cursor-pointer select-none p-[0.3rem_0.6rem] rounded-[0.4375rem] bg-muted border border-border-subtle w-fit [transition:all_0.18s_var(--ease-out-expo)] hover:border-input-border hover:text-foreground hover:bg-muted-surface items-center [&_input]:w-auto"><input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary w-[0.9375rem] h-[0.9375rem] m-0 [accent-color:var(--color-primary)] rounded cursor-pointer shrink-[0]" v-model="signals" type="checkbox" :value="signal" />{{ signalLabel(signal) }}</label></div></fieldset>
      <p class="m-[0_0_0.65rem] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">Trace可能因采样而缺失。指标只检查下面指定的名称和类型，不能据此判断其他指标是否存在。</p>
      <div v-if="signals.includes('METRICS')" class="grid grid-cols-[repeat(auto-fit,minmax(170px,1fr))] gap-3 [align-items:start] max-[650px]:grid-cols-[1fr]"><label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary">指标名<input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary bg-surface text-foreground border border-input-border rounded-[0.4375rem] p-[0.35rem_0.625rem] text-[0.8125rem] leading-[1.4] min-h-[34px] w-full min-w-0 shadow-control [transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] placeholder:text-placeholder hover:border-placeholder focus:border-primary focus:shadow-focus focus:[outline:none]" v-model="name" required maxlength="128" /></label><label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary">指标类型<select class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary bg-surface text-foreground border border-input-border rounded-[0.4375rem] p-[0.35rem_0.625rem] text-[0.8125rem] leading-[1.4] min-h-[34px] w-full min-w-0 shadow-control [transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:hover]:border-placeholder [&:focus]:border-primary [&:focus]:shadow-focus [&:focus]:[outline:none]" v-model="kind"><option value="COUNTER">累计计数</option><option value="GAUGE">瞬时值</option></select></label></div>
      <p v-if="signals.includes('METRICS')" class="m-[0_0_0.65rem] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">默认 log.error.count 对应配套 ERROR 计数；其他业务请填写实际接入的指标名，零值也算已观测。</p>
      <p v-if="validation" class="m-[0_0_0.5rem] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere" role="alert">{{ validation }}</p>
      <PendingButton :pending="check.isPending.value" reason="正在执行有界检查，请等待结果">检查观测</PendingButton>
    </form>
    <div aria-live="polite">
      <p v-if="check.isPending.value" role="status" class="m-[0.5rem_0] [&:last-child]:mb-0 bg-evidence-subtle text-evidence-text p-[0.6rem_0.9rem] [border:1px_solid_var(--color-evidence-border)] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem]">正在查询并按预算等待观测… 不会据等待状态判断服务正常。离开页面只终止浏览器等待，后端仍按自身预算结束。</p>
      <p v-else-if="check.error.value" role="alert" class="m-[0_0_0.5rem] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere">{{ check.error.value.message }} 可再次点击“检查观测”重试。</p>
      <template v-else-if="check.data.value">
        <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0"><span class="inline-flex items-center gap-[0.325rem] rounded-full p-[0.15rem_0.55rem] bg-badge-subtle text-badge border border-badge-border text-[0.725rem] font-semibold tracking-[0.01em] whitespace-nowrap leading-[1.35]">{{ readinessLabel(check.data.value.state) }}</span></p>
        <p class="m-[0.5rem_0] [&:last-child]:mb-0 bg-evidence-subtle text-evidence-text p-[0.6rem_0.9rem] [border:1px_solid_var(--color-evidence-border)] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem]">{{ check.data.value.notice }}</p>
        <dl class="grid grid-cols-[repeat(auto-fit,minmax(200px,1fr))] gap-3 m-[0.85rem_0]">
          <div class="p-[0.65rem_0.85rem] bg-muted border border-border-subtle rounded-lg flex flex-col gap-[0.2rem]"><dt class="text-tertiary text-[0.725rem] font-semibold uppercase tracking-[0.03em]">检查窗口 (UTC)</dt><dd class="m-0 text-[0.8125rem] font-medium text-foreground wrap-anywhere whitespace-pre-wrap">{{ check.data.value.target.start }} 至 {{ check.data.value.target.end }}</dd></div>
          <div class="p-[0.65rem_0.85rem] bg-muted border border-border-subtle rounded-lg flex flex-col gap-[0.2rem]"><dt class="text-tertiary text-[0.725rem] font-semibold uppercase tracking-[0.03em]">目标</dt><dd class="m-0 text-[0.8125rem] font-medium text-foreground wrap-anywhere whitespace-pre-wrap">{{ check.data.value.target.service }}<template v-if="check.data.value.target.metric"> / {{ check.data.value.target.metric.name }} / {{ check.data.value.target.metric.kind }}</template></dd></div>
          <div class="p-[0.65rem_0.85rem] bg-muted border border-border-subtle rounded-lg flex flex-col gap-[0.2rem]"><dt class="text-tertiary text-[0.725rem] font-semibold uppercase tracking-[0.03em]">轮数 / 策略用时</dt><dd class="m-0 text-[0.8125rem] font-medium text-foreground wrap-anywhere whitespace-pre-wrap">{{ check.data.value.attempts }} / {{ check.data.value.elapsedMillis }} ms</dd></div>
          <div v-for="(availability, signal) in check.data.value.observations" :key="signal" class="p-[0.65rem_0.85rem] bg-muted border border-border-subtle rounded-lg flex flex-col gap-[0.2rem]"><dt class="text-tertiary text-[0.725rem] font-semibold uppercase tracking-[0.03em]">{{ signalLabel(signal) }}</dt><dd class="m-0 text-[0.8125rem] font-medium text-foreground wrap-anywhere whitespace-pre-wrap">{{ availabilityLabel(availability!) }}</dd></div>
        </dl>
      </template>
      <div v-else class="flex min-h-[170px] flex-col items-center justify-center gap-[0.65rem] text-tertiary bg-linear-to-b from-muted/60 to-muted-surface/40 [border:1px_dashed_var(--color-border)] rounded-[0.675rem] p-[1.5rem_1.25rem] text-center m-[0.4rem_0] [&_svg]:text-placeholder [&_svg]:[stroke-width:1.6]"><Database :size="28" /><p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">尚未检查目标窗口，不据此判断有无异常。</p></div>
    </div>
  </section>
</template>
