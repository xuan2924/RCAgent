<script setup lang="ts">
import { computed } from 'vue'

const props = defineProps<{
  status: string
  label?: string
}>()

const variantClass = computed(() => {
  switch (props.status.toUpperCase()) {
    case 'FIRING':
    case 'FAILED':
    case 'ERROR':
    case 'FATAL':
    case 'CRITICAL':
      return 'badge-danger'
    case 'RESOLVED':
    case 'COMPLETED':
    case 'OK':
    case 'READY':
      return 'badge-success'
    case 'WAITING_APPROVAL':
    case 'NEEDS_ATTENTION':
    case 'WARN':
    case 'WARNING':
    case 'STALE':
      return 'badge-warning'
    case 'RUNNING':
    case 'INDEXING':
    case 'INFO':
      return 'badge-info'
    case 'QUEUED':
    case 'CANCELLED':
    case 'NO_PENDING':
      return 'badge-neutral'
    default:
      return ''
  }
})
</script>
<template>
  <span class="badge" :class="variantClass">
    <span class="badge-dot" aria-hidden="true" />
    <slot>{{ label ?? status }}</slot>
  </span>
</template>
