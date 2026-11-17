<script setup lang="ts">
import { cva } from 'class-variance-authority'
withDefaults(defineProps<{ kind?: 'default' | 'trace' | 'alert' }>(), { kind: 'default' })
const tableFrame = cva(
  'overflow-x-auto border-y border-border bg-surface [&_table]:w-full [&_table]:border-collapse [&_table]:table-fixed [&_table]:text-xs [&_table]:tabular-nums [&_caption]:text-left [&_caption]:text-tertiary [&_caption]:text-[11px] [&_caption]:px-4 [&_caption]:py-1.5 [&_caption]:bg-muted [&_caption]:border-b [&_caption]:border-border [&_th]:text-left [&_th]:text-[11px] [&_th]:font-semibold [&_th]:text-secondary [&_th]:bg-muted [&_th]:border-b [&_th]:border-border [&_th]:px-3 [&_th]:py-2 [&_td]:text-left [&_td]:border-b [&_td]:border-border-subtle [&_td]:px-3 [&_td]:py-2 [&_td]:wrap-anywhere [&_td]:align-middle [&_tbody_tr]:transition-colors [&_tbody_tr:hover]:bg-muted/70 [&_tbody_tr:last-child_td]:border-b-0',
  {
    variants: {
      kind: {
        default: '',
        trace: 'max-h-[var(--trace-table-height)] [&_table]:min-w-[var(--trace-table-width)]',
        alert: '[&_table]:min-w-[var(--alert-table-width)] [&_th:first-child]:w-auto',
      },
    },
  },
)
</script>
<template><div :class="tableFrame({ kind })"><slot /></div></template>
