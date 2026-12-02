<script setup lang="ts">
import { computed } from 'vue'
import { Compass, RefreshCw } from 'lucide-vue-next'
import { visibleError } from '../api/client'

const props = withDefaults(
  defineProps<{
    services: string[]
    selected?: string
    loading?: boolean
    error?: unknown
    truncated?: boolean
    windowValid?: boolean
    usingDefaultWindow?: boolean
    label?: string
    emptyText?: string
  }>(),
  {
    selected: '',
    loading: false,
    truncated: false,
    windowValid: true,
    usingDefaultWindow: true,
    label: '已发现服务：',
    emptyText: '当前窗口暂无已入库服务',
  },
)

const emit = defineEmits<{
  select: [service: string]
  refresh: []
}>()

const failure = computed(() => visibleError(props.error))
</script>
<template>
  <div class="flex items-center gap-1.5 text-xs text-secondary min-w-0 overflow-x-auto whitespace-nowrap py-0.5" data-slot="service-discovery">
    <span class="inline-flex items-center gap-1 font-medium text-tertiary shrink-0">
      <Compass :size="12" class="text-primary" aria-hidden="true" />
      {{ label }}
    </span>
    <span v-if="!windowValid" class="text-tertiary shrink-0">请先选择有效的 24 小时内时间窗口</span>
    <span v-else-if="loading && !services.length" class="text-tertiary shrink-0" role="status">正在发现服务…</span>
    <template v-else-if="failure">
      <span class="text-tertiary shrink-0">服务目录暂不可用</span>
      <button
        type="button"
        class="inline-flex items-center gap-1 px-1.5 py-0.5 rounded border border-border bg-surface text-secondary text-[11px] font-medium cursor-pointer transition-colors hover:bg-muted-surface hover:text-foreground shrink-0"
        @click="emit('refresh')"
      >
        <RefreshCw :size="11" aria-hidden="true" />重试
      </button>
    </template>
    <template v-else-if="services.length">
      <button
        v-for="svc in services"
        :key="svc"
        type="button"
        class="inline-flex items-center px-2 py-0.5 rounded border font-mono text-[11px] font-medium cursor-pointer transition-colors hover:bg-selected hover:border-badge-border shrink-0"
        :class="selected === svc ? 'border-primary bg-selected text-primary font-semibold' : 'border-border bg-muted text-foreground'"
        @click="emit('select', svc)"
      >
        {{ svc }}
      </button>
      <span v-if="truncated" class="text-[11px] text-warning bg-warning-subtle border border-warning-border px-1.5 py-0.5 rounded shrink-0">
        已截断（最多 100 个）
      </span>
      <button
        type="button"
        class="inline-flex items-center gap-1 px-1.5 py-0.5 rounded border border-border bg-surface text-tertiary text-[11px] cursor-pointer transition-colors hover:bg-muted-surface hover:text-foreground shrink-0"
        :disabled="loading"
        title="刷新已发现服务"
        aria-label="刷新发现"
        @click="emit('refresh')"
      >
        <RefreshCw :size="11" aria-hidden="true" />
      </button>
    </template>
    <template v-else>
      <span class="text-tertiary shrink-0">{{ emptyText }}</span>
      <button
        type="button"
        class="inline-flex items-center gap-1 px-1.5 py-0.5 rounded border border-border bg-surface text-tertiary text-[11px] cursor-pointer transition-colors hover:bg-muted-surface hover:text-foreground shrink-0"
        :disabled="loading"
        title="刷新已发现服务"
        aria-label="刷新发现"
        @click="emit('refresh')"
      >
        <RefreshCw :size="11" aria-hidden="true" />
      </button>
    </template>
    <span v-if="usingDefaultWindow && windowValid && !failure" class="text-[11px] text-tertiary ml-auto pl-2 font-mono shrink-0">默认近 1h</span>
  </div>
</template>
