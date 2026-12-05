<script setup lang="ts">
import { computed } from 'vue'
import { Activity, RefreshCw } from 'lucide-vue-next'
import { visibleError } from '../../shared/api/client'
import type { DiscoveredMetric } from '../../shared/observability/discovery'

const props = withDefaults(
  defineProps<{
    service: string
    metrics: DiscoveredMetric[]
    selectedName?: string
    loading?: boolean
    error?: unknown
    truncated?: boolean
    windowValid?: boolean
  }>(),
  {
    selectedName: '',
    loading: false,
    truncated: false,
    windowValid: true,
  },
)

const emit = defineEmits<{
  select: [metric: DiscoveredMetric]
  refresh: []
}>()

const failure = computed(() => visibleError(props.error))

function metricTitle(metric: DiscoveredMetric): string {
  const unit = metric.unit ? `单位：${metric.unit}` : '无单位'
  const labels = metric.labelKeys.length
    ? `标签键：${metric.labelKeys.join(', ')}${metric.labelsTruncated ? '…（已截断）' : ''}`
    : '无标签键'
  return `${metric.name} (${metric.kind}) · ${unit} · ${labels}`
}
</script>
<template>
  <div class="flex items-center gap-1.5 text-xs text-secondary min-w-0 overflow-x-auto whitespace-nowrap py-0.5" data-slot="metric-discovery">
    <span class="inline-flex items-center gap-1 font-medium text-tertiary shrink-0">
      <Activity :size="12" class="text-primary" aria-hidden="true" />
      已发现指标：
    </span>
    <span v-if="!service" class="text-tertiary shrink-0">选择服务后自动发现已入库指标</span>
    <span v-else-if="!windowValid" class="text-tertiary shrink-0">请先选择有效的 24 小时内时间窗口</span>
    <span v-else-if="loading && !metrics.length" class="text-tertiary shrink-0" role="status">正在发现 {{ service }} 指标…</span>
    <template v-else-if="failure">
      <span class="text-tertiary shrink-0">指标目录暂不可用</span>
      <button
        type="button"
        class="inline-flex items-center gap-1 px-1.5 py-0.5 rounded border border-border bg-surface text-secondary text-[11px] font-medium cursor-pointer transition-colors hover:bg-muted-surface hover:text-foreground shrink-0"
        @click="emit('refresh')"
      >
        <RefreshCw :size="11" aria-hidden="true" />重试
      </button>
    </template>
    <template v-else-if="metrics.length">
      <button
        v-for="metric in metrics"
        :key="`${metric.name}:${metric.kind}:${metric.unit}`"
        type="button"
        :title="metricTitle(metric)"
        class="inline-flex items-center gap-1 px-2 py-0.5 rounded border font-mono text-[11px] font-medium cursor-pointer transition-colors hover:bg-selected hover:border-badge-border shrink-0"
        :class="selectedName === metric.name ? 'border-primary bg-selected text-primary font-semibold' : 'border-border bg-muted text-foreground'"
        @click="emit('select', metric)"
      >
        <span>{{ metric.name }}</span>
        <span class="font-sans text-[10px] font-semibold px-1 rounded bg-surface text-secondary border border-border-subtle">
          {{ metric.kind }}
        </span>
      </button>
      <span v-if="truncated" class="text-[11px] text-warning bg-warning-subtle border border-warning-border px-1.5 py-0.5 rounded shrink-0">
        已截断（最多 100 项）
      </span>
      <button
        type="button"
        class="inline-flex items-center gap-1 px-1.5 py-0.5 rounded border border-border bg-surface text-tertiary text-[11px] cursor-pointer transition-colors hover:bg-muted-surface hover:text-foreground shrink-0"
        :disabled="loading"
        title="刷新已发现指标"
        aria-label="刷新指标发现"
        @click="emit('refresh')"
      >
        <RefreshCw :size="11" aria-hidden="true" />
      </button>
    </template>
    <template v-else>
      <span class="text-tertiary shrink-0">服务 {{ service }} 在当前窗口暂无已入库指标</span>
      <button
        type="button"
        class="inline-flex items-center gap-1 px-1.5 py-0.5 rounded border border-border bg-surface text-tertiary text-[11px] cursor-pointer transition-colors hover:bg-muted-surface hover:text-foreground shrink-0"
        :disabled="loading"
        title="刷新已发现指标"
        aria-label="刷新指标发现"
        @click="emit('refresh')"
      >
        <RefreshCw :size="11" aria-hidden="true" />
      </button>
    </template>
  </div>
</template>
