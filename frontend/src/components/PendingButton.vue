<script setup lang="ts">
import { TooltipProvider, TooltipRoot, TooltipTrigger, TooltipPortal, TooltipContent, TooltipArrow } from 'reka-ui'
import Button from './ui/button/Button.vue'
defineProps<{ pending: boolean; reason: string }>()
</script>
<template>
  <TooltipProvider><TooltipRoot :disabled="!pending"><TooltipTrigger as-child>
    <span class="self-start inline-flex" :tabindex="pending ? 0 : undefined" :aria-label="pending ? reason : undefined" :aria-busy="pending">
      <Button :disabled="pending"><slot /></Button>
    </span>
  </TooltipTrigger><TooltipPortal><TooltipContent class="rounded-md bg-foreground px-3 py-2 text-sm text-white" :side-offset="6">{{ reason }}<TooltipArrow class="fill-foreground" /></TooltipContent></TooltipPortal></TooltipRoot></TooltipProvider>
</template>
