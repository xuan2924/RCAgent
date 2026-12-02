<script setup lang="ts">
import dayjs from 'dayjs'
import { ref } from 'vue'
import { Clock } from 'lucide-vue-next'
import { toLocalDateTimeInput } from '../utils/format'

const props = withDefaults(defineProps<{
  start: string
  end: string
  step?: string
}>(), { step: '0.001' })

const emit = defineEmits<{
  'update:start': [value: string]
  'update:end': [value: string]
}>()

type PresetKey = '15m' | '1h' | '6h' | 'custom'
const activePreset = ref<PresetKey>('custom')

const presets: { key: PresetKey; label: string; minutes?: number }[] = [
  { key: '15m', label: '15m', minutes: 15 },
  { key: '1h', label: '1h', minutes: 60 },
  { key: '6h', label: '6h', minutes: 360 },
  { key: 'custom', label: '自定义' },
]

function applyPreset(preset: { key: PresetKey; minutes?: number }) {
  activePreset.value = preset.key
  if (!preset.minutes) return
  const now = dayjs()
  emit('update:start', toLocalDateTimeInput(now.subtract(preset.minutes, 'minute').valueOf(), true))
  emit('update:end', toLocalDateTimeInput(now.valueOf(), true))
}

function onStartInput(event: Event) {
  activePreset.value = 'custom'
  emit('update:start', (event.target as HTMLInputElement).value)
}

function onEndInput(event: Event) {
  activePreset.value = 'custom'
  emit('update:end', (event.target as HTMLInputElement).value)
}
</script>
<template>
  <div class="flex items-center gap-1.5 shrink-0 max-w-full flex-wrap sm:flex-nowrap" role="group" aria-label="时间范围选择">
    <div class="inline-flex items-center bg-muted-surface border border-border rounded-md p-0.5 h-8 shrink-0" role="group" aria-label="快捷时间窗口">
      <button
        v-for="item in presets"
        :key="item.key"
        type="button"
        class="border-0 bg-transparent text-secondary text-[11px] font-medium px-1.5 h-6.5 rounded cursor-pointer whitespace-nowrap transition-colors hover:text-foreground"
        :class="{ 'bg-surface! text-primary! font-semibold! shadow-selected-control!': activePreset === item.key }"
        @click="applyPreset(item)"
      >
        {{ item.label }}
      </button>
    </div>
    <div class="inline-flex items-center gap-1 bg-surface border border-input-border rounded-md px-1.5 h-8 max-w-full focus-within:border-primary focus-within:shadow-focus shrink-0">
      <Clock :size="12" class="text-tertiary shrink-0" aria-hidden="true" />
      <label class="flex items-center m-0">
        <span class="sr-only">开始时间</span>
        <input
          class="border-0 shadow-none p-0 text-[11px] font-mono tabular-nums text-foreground bg-transparent h-6.5 w-[152px] focus:outline-none"
          :value="start"
          required
          type="datetime-local"
          :step="step"
          aria-label="开始时间"
          @input="onStartInput"
        />
      </label>
      <span class="text-tertiary text-[11px] select-none" aria-hidden="true">→</span>
      <label class="flex items-center m-0">
        <span class="sr-only">结束时间</span>
        <input
          class="border-0 shadow-none p-0 text-[11px] font-mono tabular-nums text-foreground bg-transparent h-6.5 w-[152px] focus:outline-none"
          :value="end"
          required
          type="datetime-local"
          :step="step"
          aria-label="结束时间"
          @input="onEndInput"
        />
      </label>
    </div>
  </div>
</template>
