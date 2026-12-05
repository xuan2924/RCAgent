<script setup lang="ts">
import { ref, watch } from 'vue'
import { useMutation, useQueryClient } from '@tanstack/vue-query'
import { tasks } from './api'
import { errorText } from '../../shared/api/client'
import PendingButton from '../../shared/ui/PendingButton.vue'
import TimeRangePicker from '../../shared/observability/TimeRangePicker.vue'
import ServiceDiscoveryBar from '../../shared/observability/ServiceDiscoveryBar.vue'
import { useObservationWindow } from '../../shared/observability/observation-navigation'
import { useServiceDiscovery } from '../../shared/observability/use-discovery'
import { fieldLabel, fieldInput, fieldTextarea, noticeBox } from '../../shared/ui/recipes'
import { newRequestId } from '../../shared/utils/uuid'
import type { ServiceResolution } from '../logs/api'

const props = defineProps<{
  initialService?: string
  initialSymptom?: string
  initialStart?: string
  initialEnd?: string
}>()
const emit = defineEmits<{ created: [id: string] }>()
const queryClient = useQueryClient()
const symptom = ref(props.initialSymptom ?? ''), service = ref(props.initialService ?? ''), domain = ref(''), start = ref(''), end = ref(''), validation = ref('')
const resolution = ref<ServiceResolution | null>(null)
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

const requestId = ref(newRequestId())
watch([service, domain, symptom, start, end, () => props.initialStart, () => props.initialEnd], () => { requestId.value = newRequestId() }, { flush: 'sync' })

const mutation = useMutation({
  mutationFn: tasks.create,
  onSuccess: async (task, input) => {
    if (requestId.value === input.requestId) requestId.value = newRequestId()
    resolution.value = task.resolution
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
    requestId: requestId.value,
    symptom: symptom.value,
    service: service.value,
    domain: domain.value.trim() || undefined,
    start: window.start,
    end: window.end,
  })
}
</script>
<template>
  <form class="flex flex-col gap-3" @submit.prevent="submit">
    <label :class="fieldLabel">
      目标服务
      <input :class="fieldInput" v-model="service" required pattern="[a-zA-Z0-9._:\-]{1,128}" maxlength="128" placeholder="输入已接入服务名" />
    </label>
    <label :class="fieldLabel">
      业务域（可选）
      <input :class="fieldInput" v-model="domain" maxlength="64" aria-label="业务域（可选）" placeholder="限定别名所属业务域，留空则跨域解析" />
    </label>
    <ServiceDiscoveryBar
      :services="serviceDiscovery.services.value"
      :selected="service"
      :loading="serviceDiscovery.isFetching.value"
      :error="serviceDiscovery.error.value"
      :truncated="serviceDiscovery.truncated.value"
      :window-valid="serviceDiscovery.window.value !== null"
      :using-default-window="serviceDiscovery.usingDefaultWindow.value"
      label="已入库服务："
      empty-text="最近 1 小时暂无已入库服务，可直接手动填写"
      @select="service = $event"
      @refresh="serviceDiscovery.refresh()"
    />
    <label :class="fieldLabel">
      故障现象
      <textarea :class="fieldTextarea" v-model="symptom" required maxlength="4000" rows="3" placeholder="例如：接口响应变慢、报错率升高或连接池超时" />
    </label>
    <div class="flex flex-col gap-1">
      <span class="text-xs font-medium text-secondary">故障观测窗口（本地时间，最长 24 小时）</span>
      <TimeRangePicker v-model:start="start" v-model:end="end" step="0.001" />
    </div>
    <p v-if="validation || errorText(mutation.error.value)" :class="noticeBox({ tone: 'danger' })" role="alert">
      {{ validation || errorText(mutation.error.value) }}
    </p>
    <p v-if="resolution?.aliased" data-testid="service-resolution" :class="noticeBox({ tone: 'info' })" role="status">
      输入服务 <span class="font-mono">{{ resolution.input }}</span> 已解析为规范服务 <span class="font-mono font-medium">{{ resolution.service }}</span>
      <template v-if="resolution.domain">（业务域 {{ resolution.domain }}）</template>
    </p>
    <p class="m-0 text-xs text-secondary" v-if="mutation.isPending.value" role="status">正在创建任务…</p>
    <div class="pt-1 flex justify-end">
      <PendingButton :pending="mutation.isPending.value" reason="正在提交请求" type="submit">创建诊断任务</PendingButton>
    </div>
  </form>
</template>
