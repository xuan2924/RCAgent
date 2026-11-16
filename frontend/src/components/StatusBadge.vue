<script setup lang="ts">
import { computed } from 'vue'
import { cva } from 'class-variance-authority'
const props = defineProps<{ status: string; label?: string }>()
const badge = cva('inline-flex items-center gap-[0.325rem] rounded-full px-[0.55rem] py-[0.15rem] border text-[0.725rem] font-semibold tracking-[0.01em] whitespace-nowrap leading-[1.35]', {
  variants: { tone: {
    danger: 'text-danger bg-danger-subtle border-danger-border',
    success: 'text-success bg-success-subtle border-success-border',
    warning: 'text-warning bg-warning-subtle border-warning-border',
    info: 'text-info bg-info-subtle border-info-border',
    neutral: 'text-neutral bg-neutral-subtle border-neutral-border',
    default: 'text-badge bg-badge-subtle border-badge-border',
  } },
})
const tone = computed(() => {
  switch (props.status.toUpperCase()) {
    case 'FIRING': case 'FAILED': case 'ERROR': case 'FATAL': case 'CRITICAL': return 'danger'
    case 'RESOLVED': case 'COMPLETED': case 'OK': case 'READY': return 'success'
    case 'WAITING_APPROVAL': case 'NEEDS_ATTENTION': case 'WARN': case 'WARNING': case 'STALE': return 'warning'
    case 'RUNNING': case 'INDEXING': case 'INFO': return 'info'
    case 'QUEUED': case 'CANCELLED': case 'NO_PENDING': return 'neutral'
    default: return 'default'
  }
})
</script>
<template>
  <span :class="badge({ tone })" data-slot="status-badge">
    <span class="size-1.5 shrink-0 rounded-full bg-current" aria-hidden="true" />
    <slot>{{ label ?? status }}</slot>
  </span>
</template>
