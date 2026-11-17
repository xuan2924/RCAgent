<script setup lang="ts">
import { ref } from 'vue'
import { TooltipProvider, TooltipRoot, TooltipTrigger, TooltipPortal, TooltipContent, TooltipArrow } from 'reka-ui'
import { AlertTriangle, Info } from 'lucide-vue-next'

withDefaults(
  defineProps<{
    label?: string
    tone?: 'warning' | 'info'
    details: string[]
  }>(),
  {
    label: '采样受限',
    tone: 'warning',
  },
)

const open = ref(false)
</script>
<template>
  <div v-if="details.length" class="relative inline-flex items-center">
    <TooltipProvider :delay-duration="120">
      <TooltipRoot>
        <TooltipTrigger as-child>
          <button
            type="button"
            class="inline-flex items-center gap-1 px-2 py-0.5 rounded-md border text-[11px] font-medium cursor-pointer transition-colors"
            :class="tone === 'warning'
              ? 'bg-warning-subtle text-warning border-warning-border hover:bg-warning-border/30'
              : 'bg-info-subtle text-info border-info-border hover:bg-info-border/30'"
            :aria-expanded="open"
            :aria-label="`${label}：${details.join('；')}`"
            :title="details.join('；')"
            @click="open = !open"
          >
            <AlertTriangle v-if="tone === 'warning'" :size="12" aria-hidden="true" />
            <Info v-else :size="12" aria-hidden="true" />
            <span>{{ label }}</span>
          </button>
        </TooltipTrigger>
        <TooltipPortal>
          <TooltipContent
            class="z-50 max-w-sm rounded-lg bg-foreground/95 px-3 py-2 text-xs leading-relaxed font-normal text-white shadow-lg"
            :side-offset="6"
          >
            <ul class="m-0 pl-3.5 space-y-1">
              <li v-for="(item, idx) in details" :key="idx">{{ item }}</li>
            </ul>
            <TooltipArrow class="fill-foreground/95" />
          </TooltipContent>
        </TooltipPortal>
      </TooltipRoot>
    </TooltipProvider>

    <div
      v-if="open"
      class="absolute right-0 top-full mt-1.5 z-30 w-72 rounded-lg bg-surface border border-border shadow-floating p-2.5 text-xs text-secondary"
      role="status"
    >
      <ul class="m-0 pl-3.5 space-y-1">
        <li v-for="(item, idx) in details" :key="idx">{{ item }}</li>
      </ul>
    </div>
  </div>
</template>
