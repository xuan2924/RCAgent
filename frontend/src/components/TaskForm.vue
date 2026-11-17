<script setup lang="ts">
import { ref, watch } from 'vue'
import { useMutation, useQueryClient } from '@tanstack/vue-query'
import { tasks } from '../api/tasks'
import PendingButton from './PendingButton.vue'
import TimeRangePicker from './TimeRangePicker.vue'
import HelpTip from './HelpTip.vue'
import ServiceDiscoveryBar from './ServiceDiscoveryBar.vue'
import { useObservationWindow } from '../observation-navigation'
import { useServiceDiscovery } from '../discovery'

const props = defineProps<{
  initialService?: string
  initialSymptom?: string
  initialStart?: string
  initialEnd?: string
}>()
const emit = defineEmits<{ created: [id: string] }>()
const queryClient = useQueryClient()
const symptom = ref(props.initialSymptom ?? ''), service = ref(props.initialService ?? ''), start = ref(''), end = ref(''), validation = ref('')
const timeWindow = useObservationWindow(start, end)
const serviceDiscovery = useServiceDiscovery()

watch(
  () => [props.initialService, props.initialSymptom, props.initialStart, props.initialEnd] as const,
  ([nextSvc, nextSym, nextStart, nextEnd]) => {
    if (nextSvc !== undefined) service.value = nextSvc
    if (nextSym !== undefined) symptom.value = nextSym
    if (nextStart && nextEnd) timeWindow.restore(nextStart, nextEnd)
  },
  { immediate: true },
)

const mutation = useMutation({
  mutationFn: tasks.create,
  onSuccess: async task => {
    await queryClient.invalidateQueries({ queryKey: ['tasks'] })
    emit('created', task.id)
  },
})

function submit() {
  validation.value = ''
  const window = timeWindow.resolve()
  if (!window) {
    validation.value = '时间范围须递增且不超过 24 小时'
    return
  }
  mutation.mutate({
    symptom: symptom.value,
    service: service.value,
    start: window.start,
    end: window.end,
  })
}
</script>
<template>
  <section class="bg-surface p-[1.15rem_1.25rem] border border-border rounded-panel shadow-card min-w-0 flex flex-col [transition:box-shadow_0.25s_var(--ease-out-expo),border-color_0.25s_var(--ease-out-expo)]">
    <div class="flex items-center gap-2 mb-1">
      <h2 class="text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]">发起诊断</h2>
      <HelpTip text="描述已观测到的现象，不必预先确定原因。使用采集数据中的服务名称，时间按浏览器本地时区输入并保存为 UTC（左闭右开，最长 24 小时）。" />
    </div>
    <p class="m-[0_0_0.65rem] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">指定目标服务、故障现象与观测时间范围，交由主 Agent 与子智能体协同调查。</p>
    <form class="flex flex-col gap-3 flex-[1] [&_>_button]:[align-self:flex-start] [&_>_button]:mt-auto [&_>_span]:[align-self:flex-start] [&_>_span]:mt-auto" @submit.prevent="submit">
      <label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary">
        目标服务
        <input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary bg-surface text-foreground border border-input-border rounded-[0.4375rem] p-[0.35rem_0.625rem] text-[0.8125rem] leading-[1.4] min-h-[34px] w-full min-w-0 shadow-control [transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] placeholder:text-placeholder hover:border-placeholder focus:border-primary focus:shadow-focus focus:[outline:none]" v-model="service" required pattern="[a-zA-Z0-9._:\-]{1,128}" maxlength="128" placeholder="输入已接入服务名" />
      </label>
      <ServiceDiscoveryBar
        :services="serviceDiscovery.services.value"
        :selected="service"
        :loading="serviceDiscovery.isFetching.value"
        :error="serviceDiscovery.error.value"
        :truncated="serviceDiscovery.truncated.value"
        :window-valid="serviceDiscovery.window.value !== null"
        :using-default-window="serviceDiscovery.usingDefaultWindow.value"
        label="可选已入库服务："
        empty-text="最近 1 小时暂无已入库服务，可直接手动填写服务名。"
        @select="service = $event"
        @refresh="serviceDiscovery.refresh()"
      />
      <label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary">
        故障现象
        <textarea class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary bg-surface text-foreground border border-input-border rounded-[0.4375rem] p-[0.45rem_0.65rem] text-[0.8125rem] leading-[1.5] min-h-[4.5rem] w-full min-w-0 shadow-control [transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&::placeholder]:text-placeholder [&:hover]:border-placeholder [&:focus]:border-primary [&:focus]:shadow-focus [&:focus]:[outline:none] resize-y" v-model="symptom" required maxlength="4000" rows="3" placeholder="例如：接口响应变慢、报错率升高或依赖等待超时" />
      </label>
      <div>
        <span class="text-xs font-semibold text-secondary block mb-1">故障观测窗口（本地时间，最长 24 小时）</span>
        <TimeRangePicker v-model:start="start" v-model:end="end" step="0.001" />
      </div>
      <p v-if="validation || mutation.error.value" class="m-[0_0_0.5rem] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere" role="alert">{{ validation || mutation.error.value?.message }}</p>
      <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="mutation.isPending.value" role="status">正在保存任务，请勿重复提交…</p>
      <PendingButton :pending="mutation.isPending.value" reason="正在保存任务，请等待本次请求结束" type="submit">创建诊断任务</PendingButton>
    </form>
  </section>
</template>
