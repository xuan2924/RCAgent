<script setup lang="ts">
import StatusBadge from './StatusBadge.vue'
import { ref, onScopeDispose } from 'vue'
import { useMutation } from '@tanstack/vue-query'
import { Database } from 'lucide-vue-next'
import { checkReadiness, readinessLabel, availabilityLabel, signalLabel, type ReadinessInput, type ReadinessSignal } from '../api/readiness'
import type { MetricKind } from '../api/metrics'
import PendingButton from './PendingButton.vue'
import {
  noticeBox, emptyState, fieldLabel, fieldInput,
  checkboxLabel, checkboxInput, sectionTitle,
  kvGrid, kvTile, kvLabel, kvValue,
} from './ui/recipes'

const props = defineProps<{ taskId: string }>()
const signals = ref<ReadinessSignal[]>(['LOGS', 'METRICS']), name = ref('log.error.count'), kind = ref<MetricKind>('COUNTER'), validation = ref('')
let controller: AbortController | undefined
const check = useMutation({
  mutationFn: (input: ReadinessInput) => {
    controller = new AbortController()
    return checkReadiness(props.taskId, input, controller.signal)
  },
})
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
  <section class="bg-surface border border-border rounded-lg p-4 flex flex-col gap-3" aria-label="观测预检">
    <div class="flex items-center justify-between gap-2 flex-wrap">
      <div>
        <h2 :class="sectionTitle">观测可见性预检</h2>
        <p class="m-0 mt-0.5 text-xs text-tertiary">核查任务窗口末尾 60 秒内 ClickHouse 遥测数据是否已入库。</p>
      </div>
    </div>

    <form class="flex flex-wrap items-end gap-3 pb-3 border-b border-border-subtle" @submit.prevent="submit">
      <div class="flex flex-col gap-1">
        <span class="text-xs font-medium text-secondary">目标信号</span>
        <div class="flex flex-wrap gap-1.5">
          <label v-for="signal in (['LOGS', 'METRICS', 'TRACES'] as const)" :key="signal" :class="checkboxLabel">
            <input :class="checkboxInput" v-model="signals" type="checkbox" :value="signal" />{{ signalLabel(signal) }}
          </label>
        </div>
      </div>

      <template v-if="signals.includes('METRICS')">
        <label :class="[fieldLabel, 'min-w-[180px] flex-1 max-w-xs']">
          指标名
          <input :class="[fieldInput, 'font-mono']" v-model="name" required maxlength="128" />
        </label>
        <label :class="[fieldLabel, 'w-32']">
          指标类型
          <select :class="fieldInput" v-model="kind">
            <option value="COUNTER">累计计数</option>
            <option value="GAUGE">瞬时值</option>
          </select>
        </label>
      </template>

      <div class="ml-auto">
        <PendingButton :pending="check.isPending.value" reason="正在执行有界检查">检查观测</PendingButton>
      </div>
    </form>

    <p v-if="validation" :class="noticeBox({ tone: 'danger' })" role="alert">{{ validation }}</p>

    <div aria-live="polite">
      <p v-if="check.isPending.value" role="status" :class="noticeBox({ tone: 'info' })">正在查询目标窗口遥测状态…</p>
      <p v-else-if="check.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">{{ check.error.value.message }}</p>
      <template v-else-if="check.data.value">
        <div class="flex items-center justify-between gap-2 flex-wrap mb-2">
          <StatusBadge tone="default" :dot="false">{{ readinessLabel(check.data.value.state) }}</StatusBadge>
          <span class="text-xs font-mono text-tertiary">轮次 {{ check.data.value.attempts }} · {{ check.data.value.elapsedMillis }} ms</span>
        </div>
        <p :class="noticeBox({ tone: 'neutral' })">{{ check.data.value.notice }}</p>
        <dl :class="kvGrid">
          <div :class="kvTile"><dt :class="kvLabel">检查窗口 (UTC)</dt><dd :class="[kvValue, 'font-mono']">{{ check.data.value.target.start }} → {{ check.data.value.target.end }}</dd></div>
          <div :class="kvTile"><dt :class="kvLabel">目标</dt><dd :class="[kvValue, 'font-mono']">{{ check.data.value.target.service }}<template v-if="check.data.value.target.metric"> / {{ check.data.value.target.metric.name }}</template></dd></div>
          <div v-for="(availability, signal) in check.data.value.observations" :key="signal" :class="kvTile"><dt :class="kvLabel">{{ signalLabel(signal) }}</dt><dd :class="kvValue">{{ availabilityLabel(availability!) }}</dd></div>
        </dl>
      </template>
      <div v-else :class="emptyState">
        <Database :size="24" />
        <p class="m-0 text-xs">点击「检查观测」核对目标服务在任务窗口内是否已有数据入库。</p>
      </div>
    </div>
  </section>
</template>
