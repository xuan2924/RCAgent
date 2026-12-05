<script setup lang="ts">
import dayjs from 'dayjs'
import { computed } from 'vue'
import type { LogView } from './api'
import { formatCompactTime } from '../../shared/utils/format'

const props = defineProps<{
  rows: LogView[]
}>()

interface Bucket {
  startMs: number
  endMs: number
  total: number
  errors: number
  warns: number
  others: number
  label: string
}

const buckets = computed<Bucket[]>(() => {
  const valid = props.rows
    .map(row => ({ at: dayjs(row.timestamp), severity: row.severity.toUpperCase() }))
    .filter(item => item.at.isValid())
    .map(item => ({ ms: item.at.valueOf(), severity: item.severity }))

  if (!valid.length) return []

  const minMs = Math.min(...valid.map(v => v.ms))
  const maxMs = Math.max(...valid.map(v => v.ms))
  const count = 24
  const span = Math.max(maxMs - minMs, count)
  const step = span / count

  const list: Bucket[] = Array.from({ length: count }, (_, idx) => {
    const startMs = minMs + idx * step
    const endMs = idx === count - 1 ? minMs + span : startMs + step
    return {
      startMs,
      endMs,
      total: 0,
      errors: 0,
      warns: 0,
      others: 0,
      label: `${formatCompactTime(dayjs(startMs).toISOString(), false)} – ${formatCompactTime(dayjs(endMs).toISOString(), false)}`,
    }
  })

  for (const item of valid) {
    const rawIdx = Math.floor(((item.ms - minMs) / span) * count)
    const idx = Math.max(0, Math.min(count - 1, rawIdx))
    const bucket = list[idx]!
    bucket.total += 1
    if (['ERROR', 'FATAL', 'CRITICAL'].includes(item.severity)) bucket.errors += 1
    else if (['WARN', 'WARNING'].includes(item.severity)) bucket.warns += 1
    else bucket.others += 1
  }

  return list
})

const maxBucketTotal = computed(() => Math.max(1, ...buckets.value.map(b => b.total)))
const errorTotal = computed(() => buckets.value.reduce((acc, b) => acc + b.errors, 0))
const rangeLabel = computed(() => {
  if (!buckets.value.length) return ''
  const first = buckets.value[0]!
  const last = buckets.value.at(-1)!
  return `${formatCompactTime(dayjs(first.startMs).toISOString(), false)} → ${formatCompactTime(dayjs(last.endMs).toISOString(), false)}`
})
</script>
<template>
  <div v-if="buckets.length" class="px-4 py-2 bg-surface border-b border-border shrink-0" aria-label="日志时序分布">
    <div class="flex items-center justify-between text-[11px] text-tertiary mb-1">
      <div class="flex items-center gap-3">
        <span>当前页时序分布</span>
        <span class="font-mono text-secondary">{{ rangeLabel }}</span>
      </div>
      <div class="flex items-center gap-3 font-mono tabular-nums">
        <span v-if="errorTotal > 0" class="text-danger font-medium">ERROR {{ errorTotal }}</span>
        <span>{{ rows.length }} 条</span>
      </div>
    </div>
    <div class="h-9 flex items-end gap-1">
      <div
        v-for="(bucket, idx) in buckets"
        :key="idx"
        class="flex-1 h-full flex flex-col justify-end group"
        :title="`${bucket.label} · 共 ${bucket.total} 条 (ERROR ${bucket.errors} / WARN ${bucket.warns})`"
      >
        <div
          v-if="bucket.total > 0"
          class="w-full rounded-t-xs overflow-hidden flex flex-col justify-end transition-opacity group-hover:opacity-85"
          :style="{ height: `${Math.max(12, Math.round((bucket.total / maxBucketTotal) * 100))}%` }"
        >
          <div
            v-if="bucket.errors > 0"
            class="w-full bg-danger"
            :style="{ height: `${Math.round((bucket.errors / bucket.total) * 100)}%` }"
          />
          <div
            v-if="bucket.warns > 0"
            class="w-full bg-warning"
            :style="{ height: `${Math.round((bucket.warns / bucket.total) * 100)}%` }"
          />
          <div
            v-if="bucket.others > 0"
            class="w-full bg-primary/40 flex-1"
          />
        </div>
        <div v-else class="w-full h-[2px] bg-border-subtle rounded-xs" />
      </div>
    </div>
  </div>
</template>
