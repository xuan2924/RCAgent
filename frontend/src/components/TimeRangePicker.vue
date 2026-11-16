<script setup lang="ts">
import { ref } from 'vue'
import { Clock } from 'lucide-vue-next'

const props = defineProps<{
  start: string
  end: string
  step?: string
}>()

const emit = defineEmits<{
  'update:start': [value: string]
  'update:end': [value: string]
}>()

type PresetKey = '15m' | '1h' | '6h' | 'custom'
const activePreset = ref<PresetKey>('custom')

const presets: { key: PresetKey; label: string; minutes?: number }[] = [
  { key: '15m', label: '近 15 分钟', minutes: 15 },
  { key: '1h', label: '近 1 小时', minutes: 60 },
  { key: '6h', label: '近 6 小时', minutes: 360 },
  { key: 'custom', label: '自定义' },
]

function toLocalInput(ms: number): string {
  const d = new Date(ms)
  const local = new Date(d.getTime() - d.getTimezoneOffset() * 60000)
  return props.step ? local.toISOString().slice(0, 23) : local.toISOString().slice(0, 16)
}

function applyPreset(preset: { key: PresetKey; minutes?: number }) {
  activePreset.value = preset.key
  if (!preset.minutes) return
  const now = Date.now()
  emit('update:start', toLocalInput(now - preset.minutes * 60000))
  emit('update:end', toLocalInput(now))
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
  <div class="time-picker-bar" role="group" aria-label="时间范围选择">
    <div class="time-quick-group" role="group" aria-label="快捷时间窗口">
      <button
        v-for="item in presets"
        :key="item.key"
        type="button"
        class="time-quick-btn"
        :class="{ 'time-quick-btn-active': activePreset === item.key }"
        @click="applyPreset(item)"
      >
        {{ item.label }}
      </button>
    </div>
    <div class="time-inputs-inline">
      <Clock :size="13" class="text-tertiary shrink-0" aria-hidden="true" />
      <label>
        <span class="sr-only">开始时间</span>
        <input
          :value="start"
          required
          type="datetime-local"
          :step="step"
          aria-label="开始时间"
          @input="onStartInput"
        />
      </label>
      <span class="time-sep" aria-hidden="true">→</span>
      <label>
        <span class="sr-only">结束时间</span>
        <input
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
