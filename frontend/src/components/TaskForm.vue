<script setup lang="ts">
import { ref } from 'vue'
import { useMutation, useQueryClient } from '@tanstack/vue-query'
import { tasks } from '../api/tasks'
import PendingButton from './PendingButton.vue'
const emit = defineEmits<{ created: [id: string] }>()
const queryClient = useQueryClient()
const symptom = ref(''), service = ref(''), start = ref(''), end = ref(''), validation = ref('')
const mutation = useMutation({ mutationFn: tasks.create, onSuccess: async task => {
  await queryClient.invalidateQueries({ queryKey: ['tasks'] }); emit('created', task.id)
}})
function submit() {
  validation.value = ''
  const from = Date.parse(start.value), to = Date.parse(end.value)
  if (!Number.isFinite(from) || !Number.isFinite(to) || to <= from || to - from > 86400000) {
    validation.value = '时间范围须递增且不超过 24 小时'; return
  }
  mutation.mutate({ symptom: symptom.value, service: service.value, start: new Date(from).toISOString(), end: new Date(to).toISOString() })
}
</script>
<template>
  <section class="panel">
    <h2>发起诊断</h2><p class="help">描述已观测到的现象，不必预先确定原因。创建后可查看任务状态。</p>
    <form @submit.prevent="submit">
      <label>目标服务<input v-model="service" required pattern="[a-zA-Z0-9._:\-]{1,128}" maxlength="128" placeholder="例如 order-service" /></label>
      <p class="help">使用采集数据中的服务名称，支持字母、数字、点、下划线、冒号和连字符。</p>
      <label>故障现象<textarea v-model="symptom" required maxlength="4000" rows="4" placeholder="例如订单请求变慢，上游出现超时" /></label>
      <div class="time-range">
        <label>开始时间<input v-model="start" required type="datetime-local" /></label>
        <label>结束时间<input v-model="end" required type="datetime-local" /></label>
      </div>
      <p class="help">按浏览器本地时区输入，保存为 UTC。范围左闭右开，最长 24 小时。</p>
      <p v-if="validation || mutation.error.value" class="error" role="alert">{{ validation || mutation.error.value?.message }}</p>
      <p v-if="mutation.isPending.value" role="status">正在保存任务，请勿重复提交…</p>
      <PendingButton :pending="mutation.isPending.value" reason="正在保存任务，请等待本次请求结束">创建诊断任务</PendingButton>
    </form>
  </section>
</template>
