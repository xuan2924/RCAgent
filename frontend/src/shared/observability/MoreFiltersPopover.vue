<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { SlidersHorizontal } from 'lucide-vue-next'

withDefaults(
  defineProps<{
    activeCount?: number
    label?: string
  }>(),
  {
    activeCount: 0,
    label: '更多筛选',
  },
)

const open = ref(false)
const root = ref<HTMLElement | null>(null)

function onDocumentClick(event: MouseEvent) {
  if (!open.value) return
  if (root.value && !root.value.contains(event.target as Node)) {
    open.value = false
  }
}

function onKeyDown(event: KeyboardEvent) {
  if (event.key === 'Escape' && open.value) {
    open.value = false
  }
}

onMounted(() => {
  document.addEventListener('mousedown', onDocumentClick)
  document.addEventListener('keydown', onKeyDown)
})

onBeforeUnmount(() => {
  document.removeEventListener('mousedown', onDocumentClick)
  document.removeEventListener('keydown', onKeyDown)
})
</script>
<template>
  <div ref="root" class="relative shrink-0">
    <button
      type="button"
      class="inline-flex items-center gap-1.5 h-8 px-2.5 rounded-md border text-xs font-medium cursor-pointer transition-colors"
      :class="open || activeCount > 0
        ? 'border-primary/50 bg-selected/60 text-primary'
        : 'border-input-border bg-surface text-secondary hover:text-foreground hover:bg-muted'"
      :aria-expanded="open"
      @click="open = !open"
    >
      <SlidersHorizontal :size="13" aria-hidden="true" />
      <span>{{ label }}</span>
      <span
        v-if="activeCount > 0"
        class="inline-flex items-center justify-center min-w-4 h-4 px-1 rounded-full bg-primary text-white font-mono text-[10px] leading-none"
      >
        {{ activeCount }}
      </span>
    </button>

    <div
      v-show="open"
      class="absolute right-0 top-full mt-1.5 z-40 w-[min(360px,90vw)] rounded-lg bg-surface border border-border shadow-floating p-3 space-y-2.5"
      role="region"
      :aria-label="label"
    >
      <slot :close="() => (open = false)" />
    </div>
  </div>
</template>
