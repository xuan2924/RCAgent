<script setup lang="ts">
defineProps<{
  title: string
}>()
</script>
<template>
  <header class="sticky top-0 z-20 bg-surface border-b border-border px-4 py-2 shrink-0">
    <div class="flex flex-wrap items-center gap-2 min-h-[34px]">
      <h1 class="text-sm font-semibold tracking-tight text-foreground m-0 mr-1 shrink-0">{{ title }}</h1>
      <slot />
    </div>
    <div v-if="$slots.subbar" class="mt-1.5 pt-1.5 border-t border-border-subtle flex flex-wrap items-center gap-2">
      <slot name="subbar" />
    </div>
  </header>
</template>
