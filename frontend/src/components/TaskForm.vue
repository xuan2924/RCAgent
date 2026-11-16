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
  <section class="panel">
    <div class="flex items-center gap-2 mb-1">
      <h2>发起诊断</h2>
      <HelpTip text="描述已观测到的现象，不必预先确定原因。使用采集数据中的服务名称，时间按浏览器本地时区输入并保存为 UTC（左闭右开，最长 24 小时）。" />
    </div>
    <p class="help">指定目标服务、故障现象与观测时间范围，交由主 Agent 与子智能体协同调查。</p>
    <form @submit.prevent="submit">
      <label>
        目标服务
        <input v-model="service" required pattern="[a-zA-Z0-9._:\-]{1,128}" maxlength="128" placeholder="例如 order-service" />
      </label>
      <label>
        故障现象
        <textarea v-model="symptom" required maxlength="4000" rows="3" placeholder="例如：订单创建接口响应变慢，数据库连接池等待超时并伴随上游网关 504" />
      </label>
      <div>
        <span class="text-xs font-semibold text-secondary block mb-1">故障观测窗口（本地时间，最长 24 小时）</span>
        <TimeRangePicker v-model:start="start" v-model:end="end" />
      </div>
      <p v-if="validation || mutation.error.value" class="error" role="alert">{{ validation || mutation.error.value?.message }}</p>
      <p v-if="mutation.isPending.value" role="status">正在保存任务，请勿重复提交…</p>
      <PendingButton :pending="mutation.isPending.value" reason="正在保存任务，请等待本次请求结束" type="submit">创建诊断任务</PendingButton>
    </form>
  </section>
</template>
