<script setup lang="ts">
import { ref, watch } from 'vue'
import { useMutation, useQueryClient } from '@tanstack/vue-query'
import { tasks } from '../api/tasks'
import PendingButton from './PendingButton.vue'
import TimeRangePicker from './TimeRangePicker.vue'
import HelpTip from './HelpTip.vue'

const props = defineProps<{
  initialService?: string
  initialSymptom?: string
}>()
const emit = defineEmits<{ created: [id: string] }>()
const queryClient = useQueryClient()
const symptom = ref(props.initialSymptom ?? ''), service = ref(props.initialService ?? ''), start = ref(''), end = ref(''), validation = ref('')

watch(() => [props.initialService, props.initialSymptom], ([nextSvc, nextSym]) => {
  if (nextSvc !== undefined) service.value = nextSvc
  if (nextSym !== undefined) symptom.value = nextSym
})

const mutation = useMutation({
  mutationFn: tasks.create,
  onSuccess: async task => {
    await queryClient.invalidateQueries({ queryKey: ['tasks'] })
    emit('created', task.id)
  },
})

function submit() {
  validation.value = ''
  const from = Date.parse(start.value), to = Date.parse(end.value)
  if (!Number.isFinite(from) || !Number.isFinite(to) || to <= from || to - from > 86400000) {
    validation.value = '时间范围须递增且不超过 24 小时'
    return
  }
  mutation.mutate({
    symptom: symptom.value,
    service: service.value,
    start: new Date(from).toISOString(),
    end: new Date(to).toISOString(),
  })
}
</script>
<template>
  <section class="bg-surface p-[1.15rem_1.25rem] border border-border rounded-panel shadow-card min-w-0 flex flex-col [transition:box-shadow_0.25s_var(--ease-out-expo),border-color_0.25s_var(--ease-out-expo)]">
    <div class="flex items-center gap-2 mb-1">
      <h2 class="text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]">发起诊断</h2>
      <HelpTip text="描述已观测到的现象，不必预先确定原因。使用采集数据中的服务名称，时间按浏览器本地时区输入并保存为 UTC（左闭右开，最长 24 小时）。" />
    </div>
    <p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">指定目标服务、故障现象与观测时间范围，交由主 Agent 与子智能体协同调查。</p>
    <form class="flex flex-col gap-3 flex-[1] [&_>_button]:[align-self:flex-start] [&_>_button]:mt-auto [&_>_span]:[align-self:flex-start] [&_>_span]:mt-auto" @submit.prevent="submit">
      <label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface">
        目标服务
        <input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0]" v-model="service" required pattern="[a-zA-Z0-9._:\-]{1,128}" maxlength="128" placeholder="例如 order-service" />
      </label>
      <label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface">
        故障现象
        <textarea class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary bg-surface text-foreground border border-input-border rounded-[0.4375rem] p-[0.45rem_0.65rem] text-[0.8125rem] leading-[1.5] min-h-[4.5rem] w-full min-w-0 shadow-[0_1px_2px_rgba(15,23,42,0.02)] [transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&::placeholder]:text-[#94a3b8] [&:hover]:border-[#94a3b8] [&:focus]:border-primary [&:focus]:shadow-focus [&:focus]:[outline:none] resize-y" v-model="symptom" required maxlength="4000" rows="3" placeholder="例如：订单创建接口响应变慢，数据库连接池等待超时并伴随上游网关 504" />
      </label>
      <div>
        <span class="text-xs font-semibold text-secondary block mb-1">故障观测窗口（本地时间，最长 24 小时）</span>
        <TimeRangePicker v-model:start="start" v-model:end="end" />
      </div>
      <p v-if="validation || mutation.error.value" class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere" role="alert">{{ validation || mutation.error.value?.message }}</p>
      <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="mutation.isPending.value" role="status">正在保存任务，请勿重复提交…</p>
      <PendingButton :pending="mutation.isPending.value" reason="正在保存任务，请等待本次请求结束" type="submit">创建诊断任务</PendingButton>
    </form>
  </section>
</template>
