<script setup lang="ts">
import { Activity, RefreshCw } from 'lucide-vue-next'
import type { DiscoveredMetric } from '../api/discovery'

withDefaults(
  defineProps<{
    service: string
    metrics: DiscoveredMetric[]
    selectedName?: string
    loading?: boolean
    error?: Error | null
    truncated?: boolean
    windowValid?: boolean
  }>(),
  {
    selectedName: '',
    loading: false,
    error: null,
    truncated: false,
    windowValid: true,
  },
)

const emit = defineEmits<{
  select: [metric: DiscoveredMetric]
  refresh: []
}>()

function metricTitle(metric: DiscoveredMetric): string {
  const unit = metric.unit ? `单位：${metric.unit}` : '无单位'
  const labels = metric.labelKeys.length
    ? `标签键：${metric.labelKeys.join(', ')}${metric.labelsTruncated ? '…（已截断）' : ''}`
    : '无标签键'
  return `${metric.name} (${metric.kind}) · ${unit} · ${labels}`
}
</script>
<template>
  <div class="flex flex-wrap items-center gap-2 pt-2 border-t border-border-subtle text-xs text-secondary" data-slot="metric-discovery">
    <span class="inline-flex items-center gap-1 font-semibold text-secondary shrink-0">
      <Activity :size="13" class="text-primary" aria-hidden="true" />
      已发现指标：
    </span>
    <span v-if="!service" class="text-tertiary">选择或输入有效服务名后，自动发现该服务已入库的指标。</span>
    <span v-else-if="!windowValid" class="text-tertiary">请先选择递增且不超过 24 小时的有效时间窗口以发现指标。</span>
    <span v-else-if="loading && !metrics.length" class="text-tertiary" role="status">正在发现 {{ service }} 的已入库指标…</span>
    <template v-else-if="error">
      <span class="text-tertiary">指标目录暂不可用，可直接手动输入指标名称与类型。</span>
      <button
        type="button"
        class="inline-flex items-center gap-1 px-2 py-0.5 rounded-md border border-border bg-surface text-secondary text-[0.725rem] font-medium cursor-pointer transition-colors hover:bg-muted-surface hover:text-foreground"
        @click="emit('refresh')"
      >
        <RefreshCw :size="11" aria-hidden="true" />重试发现
      </button>
    </template>
    <template v-else-if="metrics.length">
      <button
        v-for="metric in metrics"
        :key="`${metric.name}:${metric.kind}:${metric.unit}`"
        type="button"
        :title="metricTitle(metric)"
        class="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full border font-mono text-[0.725rem] font-medium cursor-pointer [transition:all_0.15s_ease] [&:hover]:bg-selected [&:hover]:border-badge-border [&:hover]:[transform:translateY(-1px)]"
        :class="selectedName === metric.name ? 'border-primary bg-selected text-primary font-semibold' : 'border-border bg-surface text-primary'"
        @click="emit('select', metric)"
      >
        <span>{{ metric.name }}</span>
        <span class="font-sans text-[0.65rem] font-semibold px-1.5 py-0 rounded-full bg-muted-surface text-secondary border border-border-subtle">
          {{ metric.kind }}
        </span>
        <span v-if="metric.unit" class="font-sans text-[0.65rem] text-tertiary">{{ metric.unit }}</span>
      </button>
      <span v-if="truncated" class="text-[0.725rem] text-warning bg-warning-subtle border border-warning-border px-2 py-0.5 rounded-full">
        已截断（最多展示 100 项指标，可缩小窗口）
      </span>
      <button
        type="button"
        class="inline-flex items-center gap-1 px-2 py-0.5 rounded-md border border-border bg-surface text-secondary text-[0.725rem] font-medium cursor-pointer transition-colors hover:bg-muted-surface hover:text-foreground"
        :disabled="loading"
        @click="emit('refresh')"
      >
        <RefreshCw :size="11" aria-hidden="true" />刷新发现
      </button>
    </template>
    <template v-else>
      <span class="text-tertiary">服务 {{ service }} 在当前窗口暂无已入库指标，请确认接入状态或调整窗口。</span>
      <button
        type="button"
        class="inline-flex items-center gap-1 px-2 py-0.5 rounded-md border border-border bg-surface text-secondary text-[0.725rem] font-medium cursor-pointer transition-colors hover:bg-muted-surface hover:text-foreground"
        :disabled="loading"
        @click="emit('refresh')"
      >
        <RefreshCw :size="11" aria-hidden="true" />刷新发现
      </button>
    </template>
  </div>
</template>
