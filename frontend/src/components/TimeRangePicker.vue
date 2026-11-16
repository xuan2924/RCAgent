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
  <div class="flex flex-wrap items-center gap-[0.45rem] max-w-full" role="group" aria-label="时间范围选择">
    <div class="inline-flex items-center bg-muted-surface border border-border rounded-[0.45rem] p-[2px] h-[34px]" role="group" aria-label="快捷时间窗口">
      <button
        v-for="item in presets"
        :key="item.key"
        type="button"
        class="border-0 bg-transparent text-secondary text-[0.75rem] font-medium p-[0_0.55rem] h-[28px] rounded-[0.35rem] cursor-pointer whitespace-nowrap [transition:all_0.15s_ease] [&:hover]:text-foreground"
        :class="{ 'bg-surface! text-primary! font-semibold! shadow-[0_1px_2px_rgba(15,23,42,0.08)]!': activePreset === item.key }"
        @click="applyPreset(item)"
      >
        {{ item.label }}
      </button>
    </div>
    <div class="inline-flex flex-wrap items-center gap-[0.35rem] bg-surface border border-input-border rounded-[0.45rem] p-[0_0.45rem] min-h-[34px] max-w-full [&:focus-within]:border-primary [&:focus-within]:shadow-focus [&_label]:flex-row [&_label]:items-center [&_label]:gap-1 [&_label]:m-0 [&_label]:text-[0.725rem] [&_label]:text-tertiary [&_input[type=datetime-local]]:border-0 [&_input[type=datetime-local]]:shadow-none [&_input[type=datetime-local]]:p-[0_0.2rem] [&_input[type=datetime-local]]:min-h-[28px] [&_input[type=datetime-local]]:h-[28px] [&_input[type=datetime-local]]:text-[0.78125rem] [&_input[type=datetime-local]]:w-auto [&_input[type=datetime-local]]:bg-transparent [&_input[type=datetime-local]:focus]:shadow-none">
      <Clock :size="13" class="text-tertiary shrink-0" aria-hidden="true" />
      <label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface">
        <span class="sr-only">开始时间</span>
        <input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0]"
          :value="start"
          required
          type="datetime-local"
          :step="step"
          aria-label="开始时间"
          @input="onStartInput"
        />
      </label>
      <span class="text-tertiary text-[0.75rem] select-none" aria-hidden="true">→</span>
      <label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface">
        <span class="sr-only">结束时间</span>
        <input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0]"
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
