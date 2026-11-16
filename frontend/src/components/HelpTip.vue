<script setup lang="ts">
import { TooltipProvider, TooltipRoot, TooltipTrigger, TooltipPortal, TooltipContent, TooltipArrow } from 'reka-ui'
import { CircleHelp } from 'lucide-vue-next'
defineProps<{ text: string; label?: string }>()
</script>
<template>
  <TooltipProvider :delay-duration="150">
    <TooltipRoot>
      <TooltipTrigger as-child>
        <button type="button" class="help-tip-btn" :aria-label="label || text" :title="text">
          <CircleHelp :size="12" aria-hidden="true" />
        </button>
      </TooltipTrigger>
      <TooltipPortal>
        <TooltipContent
          class="z-50 max-w-xs rounded-lg bg-foreground/95 px-3 py-2 text-xs leading-relaxed font-normal text-white shadow-lg backdrop-blur-md"
          :side-offset="6"
        >
          {{ text }}
          <TooltipArrow class="fill-foreground/95" />
        </TooltipContent>
      </TooltipPortal>
    </TooltipRoot>
  </TooltipProvider>
</template>
