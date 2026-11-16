<script setup lang="ts">
import { TooltipProvider, TooltipRoot, TooltipTrigger, TooltipPortal, TooltipContent, TooltipArrow } from 'reka-ui'
import Button from './ui/button/Button.vue'
defineProps<{ pending: boolean; reason: string }>()
const emit = defineEmits<{ click: [event: MouseEvent] }>()
</script>
<template>
  <TooltipProvider><TooltipRoot :disabled="!pending"><TooltipTrigger as-child>
    <span class="pending-trigger self-start inline-flex rounded-lg" :tabindex="pending ? 0 : undefined" :aria-label="pending ? reason : undefined" :aria-busy="pending">
      <Button :disabled="pending" @click="emit('click', $event)"><slot /></Button>
    </span>
  </TooltipTrigger><TooltipPortal><TooltipContent class="z-50 rounded-lg bg-foreground/95 px-3 py-1.5 text-xs font-medium tracking-tight text-white shadow-lg backdrop-blur-md" :side-offset="6">{{ reason }}<TooltipArrow class="fill-foreground/95" /></TooltipContent></TooltipPortal></TooltipRoot></TooltipProvider>
</template>
