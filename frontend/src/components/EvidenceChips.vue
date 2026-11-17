<script setup lang="ts">
import { FileSearch } from 'lucide-vue-next'
import { evidenceChip } from './ui/recipes'

const props = defineProps<{
  evidenceIds: string[]
  runId?: string | null
  sources?: Record<string, string>
  label?: string
}>()

const emit = defineEmits<{
  select: [evidenceId: string, runId?: string | null]
}>()

const sourceLabels: Record<string, string> = {
  CLICKHOUSE_LOGS: '日志',
  CLICKHOUSE_METRICS: '指标',
  CLICKHOUSE_TRACES: '调用链',
  KNOWLEDGE: '知识库',
  WORKSPACE: '工作区',
}

function shortId(id: string) {
  return id.slice(0, 8)
}

function sourceLabel(id: string) {
  const raw = props.sources?.[id]
  return raw ? (sourceLabels[raw] ?? raw) : ''
}
</script>
<template>
  <div v-if="evidenceIds.length" class="flex flex-wrap items-center gap-1.5 mt-1.5">
    <span v-if="label" class="text-[0.75rem] text-secondary">{{ label }}</span>
    <button
      v-for="id in evidenceIds"
      :key="id"
      type="button"
      :class="evidenceChip"
      :aria-label="`定位证据 ${id}`"
      @click="emit('select', id, runId)"
    >
      <FileSearch :size="12" aria-hidden="true" />
      <span>证据 {{ shortId(id) }}</span>
      <span v-if="sourceLabel(id)" class="text-[0.6875rem] opacity-80">· {{ sourceLabel(id) }}</span>
    </button>
  </div>
</template>
