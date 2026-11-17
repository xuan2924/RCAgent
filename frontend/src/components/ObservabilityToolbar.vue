<script setup lang="ts">
defineProps<{
  title: string
}>()
</script>
<template>
  <header class="sticky top-0 z-30 bg-surface/95 backdrop-blur-md border-b border-border shadow-subtle px-4 py-1.5 shrink-0">
    <div class="flex items-center gap-2 min-h-[34px] flex-wrap xl:flex-nowrap">
      <h1 class="text-sm font-semibold tracking-tight text-foreground m-0 mr-1 shrink-0 whitespace-nowrap">{{ title }}</h1>
      <div class="h-4 w-px bg-border shrink-0 hidden sm:block" aria-hidden="true" />
      <slot />
    </div>
    <div v-if="$slots.subbar" class="mt-1.5 pt-1.5 border-t border-border-subtle flex items-center gap-2 min-w-0 flex-wrap">
      <slot name="subbar" />
    </div>
  </header>
</template>
