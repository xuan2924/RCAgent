<script setup lang="ts" generic="T">
import { computed, ref } from 'vue'
import { observeElementRect, useVirtualizer, type Rect, type Virtualizer, type VirtualizerOptions } from '@tanstack/vue-virtual'

const props = withDefaults(
  defineProps<{
    items: readonly T[]
    estimateSize?: number
    overscan?: number
    itemKey?: (item: T, index: number) => string | number
    initialRect?: { width: number; height: number }
  }>(),
  {
    estimateSize: 48,
    overscan: 8,
    itemKey: undefined,
    initialRect: () => ({ width: 1024, height: 480 }),
  },
)

const scrollRef = ref<HTMLElement | null>(null)

/** jsdom and first paint report a zero-size scroller; keep a usable window until a real measurement arrives. */
function observeRect(instance: Virtualizer<HTMLElement, Element>, callback: (rect: Rect) => void) {
  return observeElementRect(instance, rect => {
    callback(rect.height > 0 ? rect : props.initialRect)
  })
}

type VirtualOptions = Omit<VirtualizerOptions<HTMLElement, Element>, 'observeElementRect' | 'observeElementOffset' | 'scrollToFn'> &
  Partial<Pick<VirtualizerOptions<HTMLElement, Element>, 'observeElementRect' | 'observeElementOffset' | 'scrollToFn'>>

const virtualizer = useVirtualizer(computed<VirtualOptions>(() => ({
  count: props.items.length,
  getScrollElement: () => scrollRef.value,
  estimateSize: () => props.estimateSize,
  overscan: props.overscan,
  initialRect: props.initialRect,
  observeElementRect: observeRect,
  getItemKey: (index: number) => props.itemKey?.(props.items[index]!, index) ?? index,
})))

const rows = computed(() => virtualizer.value.getVirtualItems())
const totalSize = computed(() => virtualizer.value.getTotalSize())
</script>

<template>
  <div ref="scrollRef" data-slot="virtual-list" class="overflow-y-auto">
    <div :style="{ height: `${totalSize}px`, position: 'relative', width: '100%' }">
      <div
        v-for="row in rows"
        :key="String(row.key)"
        :ref="el => virtualizer.measureElement(el as Element | null)"
        :data-index="row.index"
        class="absolute top-0 left-0 w-full"
        :style="{ transform: `translateY(${row.start}px)` }"
      >
        <slot :item="props.items[row.index]!" :index="row.index" />
      </div>
    </div>
  </div>
</template>
