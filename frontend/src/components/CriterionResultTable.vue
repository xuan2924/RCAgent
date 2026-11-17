<script setup lang="ts">
import type { CriterionResult } from '../api/remediation'
import StatusBadge from './StatusBadge.vue'

defineProps<{ criteria: CriterionResult[] }>()

const statusMeta: Record<CriterionResult['status'], { label: string; tone: 'success' | 'danger' | 'warning' }> = {
  PASS: { label: '通过', tone: 'success' },
  FAIL: { label: '未达标', tone: 'danger' },
  INSUFFICIENT: { label: '样本不足', tone: 'warning' },
}

function formatNumber(value: number | null | undefined) {
  return value === null || value === undefined ? '-' : String(value)
}
</script>
<template>
  <div v-if="criteria.length" class="overflow-x-auto my-2 border border-border-subtle rounded-lg bg-surface">
    <table class="w-full border-collapse text-left text-[0.78125rem]">
      <thead class="bg-muted text-secondary border-b border-border-subtle">
        <tr>
          <th class="px-2.5 py-2 font-semibold">准则</th>
          <th class="px-2.5 py-2 font-semibold">服务 / 指标</th>
          <th class="px-2.5 py-2 font-semibold whitespace-nowrap">实测值</th>
          <th class="px-2.5 py-2 font-semibold whitespace-nowrap">阈值</th>
          <th class="px-2.5 py-2 font-semibold whitespace-nowrap">样本数</th>
          <th class="px-2.5 py-2 font-semibold whitespace-nowrap">判定</th>
          <th class="px-2.5 py-2 font-semibold">原因说明</th>
        </tr>
      </thead>
      <tbody class="divide-y divide-border-subtle">
        <tr v-for="item in criteria" :key="`${item.name}-${item.service}-${item.metricName}`">
          <td class="px-2.5 py-2 font-medium text-foreground">{{ item.name }}</td>
          <td class="px-2.5 py-2 text-secondary font-mono text-[0.75rem]">{{ item.service }} · {{ item.metricName }}</td>
          <td class="px-2.5 py-2 font-mono tabular-nums text-foreground">{{ formatNumber(item.observedValue) }}</td>
          <td class="px-2.5 py-2 font-mono tabular-nums text-secondary">{{ formatNumber(item.threshold) }}</td>
          <td class="px-2.5 py-2 font-mono tabular-nums text-foreground">{{ item.sampleCount }}</td>
          <td class="px-2.5 py-2">
            <StatusBadge :tone="statusMeta[item.status]?.tone ?? 'neutral'" :dot="false">
              {{ statusMeta[item.status]?.label ?? item.status }}
            </StatusBadge>
          </td>
          <td class="px-2.5 py-2 text-secondary">{{ item.reason || '-' }}</td>
        </tr>
      </tbody>
    </table>
  </div>
</template>
