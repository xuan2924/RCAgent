<script setup lang="ts">
import { Compass, RefreshCw } from 'lucide-vue-next'

withDefaults(
  defineProps<{
    services: string[]
    selected?: string
    loading?: boolean
    error?: Error | null
    truncated?: boolean
    windowValid?: boolean
    usingDefaultWindow?: boolean
    label?: string
    emptyText?: string
  }>(),
  {
    selected: '',
    loading: false,
    error: null,
    truncated: false,
    windowValid: true,
    usingDefaultWindow: true,
    label: '已发现服务：',
    emptyText: '当前窗口暂无已入库服务，请确认观测数据已接入或调整时间窗口。',
  },
)

const emit = defineEmits<{
  select: [service: string]
  refresh: []
}>()
</script>
<template>
  <div class="flex flex-wrap items-center gap-2 pt-2 border-t border-border-subtle text-xs text-secondary" data-slot="service-discovery">
    <span class="inline-flex items-center gap-1 font-semibold text-secondary shrink-0">
      <Compass :size="13" class="text-primary" aria-hidden="true" />
      {{ label }}
    </span>
    <span v-if="!windowValid" class="text-tertiary">请先选择递增且不超过 24 小时的有效时间窗口以发现服务。</span>
    <span v-else-if="loading && !services.length" class="text-tertiary" role="status">正在发现已入库服务…</span>
    <template v-else-if="error">
      <span class="text-tertiary">服务目录暂不可用，可直接手动输入服务名。</span>
      <button
        type="button"
        class="inline-flex items-center gap-1 px-2 py-0.5 rounded-md border border-border bg-surface text-secondary text-[0.725rem] font-medium cursor-pointer transition-colors hover:bg-muted-surface hover:text-foreground"
        @click="emit('refresh')"
      >
        <RefreshCw :size="11" aria-hidden="true" />重试发现
      </button>
    </template>
    <template v-else-if="services.length">
      <button
        v-for="svc in services"
        :key="svc"
        type="button"
        class="inline-flex items-center gap-1 px-2.5 py-1 rounded-full border font-mono text-[0.725rem] font-medium cursor-pointer [transition:all_0.15s_ease] [&:hover]:bg-selected [&:hover]:border-badge-border [&:hover]:[transform:translateY(-1px)]"
        :class="selected === svc ? 'border-primary bg-selected text-primary font-semibold' : 'border-border bg-surface text-primary'"
        @click="emit('select', svc)"
      >
        {{ svc }}
      </button>
      <span v-if="truncated" class="text-[0.725rem] text-warning bg-warning-subtle border border-warning-border px-2 py-0.5 rounded-full">
        已截断（最多展示 100 个服务，可缩小窗口）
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
      <span class="text-tertiary">{{ emptyText }}</span>
      <button
        type="button"
        class="inline-flex items-center gap-1 px-2 py-0.5 rounded-md border border-border bg-surface text-secondary text-[0.725rem] font-medium cursor-pointer transition-colors hover:bg-muted-surface hover:text-foreground"
        :disabled="loading"
        @click="emit('refresh')"
      >
        <RefreshCw :size="11" aria-hidden="true" />刷新发现
      </button>
    </template>
    <span v-if="usingDefaultWindow && windowValid && !error" class="text-[0.7rem] text-tertiary ml-auto">默认检索近 1 小时</span>
  </div>
</template>
