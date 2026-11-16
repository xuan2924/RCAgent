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
  <section class="panel detail log-results">
    <h2>观测可见性</h2><p class="help">检查任务窗口末尾最多60秒，边界按毫秒向外取整。告警与入库异步；本检查不修改任务状态，也不替代整段故障窗口分析。</p>
    <form @submit.prevent="submit">
      <fieldset><legend>目标信号</legend><div class="signal-options"><label v-for="signal in (['LOGS', 'METRICS', 'TRACES'] as const)" :key="signal" class="signal-choice"><input v-model="signals" type="checkbox" :value="signal" />{{ signalLabel(signal) }}</label></div></fieldset>
      <p class="help">Trace可能因采样而缺失。指标只检查下面指定的名称和类型，不能据此判断其他指标是否存在。</p>
      <div v-if="signals.includes('METRICS')" class="time-range"><label>指标名<input v-model="name" required maxlength="128" /></label><label>指标类型<select v-model="kind"><option value="COUNTER">累计计数</option><option value="GAUGE">瞬时值</option></select></label></div>
      <p v-if="signals.includes('METRICS')" class="help">默认 log.error.count 对应配套 ERROR 计数；其他业务请填写实际接入的指标名，零值也算已观测。</p>
      <p v-if="validation" class="error" role="alert">{{ validation }}</p>
      <PendingButton :pending="check.isPending.value" reason="正在执行有界检查，请等待结果">检查观测</PendingButton>
    </form>
    <div aria-live="polite">
      <p v-if="check.isPending.value" role="status" class="notice">正在查询并按预算等待观测… 不会据等待状态判断服务正常。离开页面只终止浏览器等待，后端仍按自身预算结束。</p>
      <p v-else-if="check.error.value" role="alert" class="error">{{ check.error.value.message }} 可再次点击“检查观测”重试。</p>
      <template v-else-if="check.data.value">
        <p><span class="badge">{{ readinessLabel(check.data.value.state) }}</span></p>
        <p class="notice">{{ check.data.value.notice }}</p>
        <dl>
          <div class="kv-tile"><dt>检查窗口 (UTC)</dt><dd>{{ check.data.value.target.start }} 至 {{ check.data.value.target.end }}</dd></div>
          <div class="kv-tile"><dt>目标</dt><dd>{{ check.data.value.target.service }}<template v-if="check.data.value.target.metric"> / {{ check.data.value.target.metric.name }} / {{ check.data.value.target.metric.kind }}</template></dd></div>
          <div class="kv-tile"><dt>轮数 / 策略用时</dt><dd>{{ check.data.value.attempts }} / {{ check.data.value.elapsedMillis }} ms</dd></div>
          <div v-for="(availability, signal) in check.data.value.observations" :key="signal" class="kv-tile"><dt>{{ signalLabel(signal) }}</dt><dd>{{ availabilityLabel(availability!) }}</dd></div>
        </dl>
      </template>
      <div v-else class="empty"><Database :size="28" /><p>尚未检查目标窗口，不据此判断有无异常。</p></div>
    </div>
  </section>
</template>
