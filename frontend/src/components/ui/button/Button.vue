<script setup lang="ts">
import { Primitive, type PrimitiveProps } from 'reka-ui'
import { cva } from 'class-variance-authority'
import { clsx, type ClassValue } from 'clsx'
import { twMerge } from 'tailwind-merge'
interface Props extends PrimitiveProps { variant?: 'default' | 'outline'; class?: ClassValue }
const props = withDefaults(defineProps<Props>(), { as: 'button', variant: 'default' })
const variants = cva(
  'ui-btn inline-flex h-[34px] items-center justify-center gap-1.5 rounded-[7px] px-3 py-1.5 text-[13px] font-medium tracking-[-0.01em] whitespace-nowrap select-none cursor-pointer transition-all duration-200 ease-[cubic-bezier(0.16,1,0.3,1)] focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary active:scale-[0.98] disabled:opacity-45 disabled:pointer-events-none disabled:shadow-none',
  {
    variants: {
      variant: {
        default:
          'bg-primary text-white shadow-[0_1px_2px_rgba(15,23,42,0.16),inset_0_1px_0_rgba(255,255,255,0.22)] hover:bg-[#4338ca] hover:-translate-y-[1px] hover:shadow-[0_4px_12px_rgba(79,70,229,0.28),inset_0_1px_0_rgba(255,255,255,0.25)]',
        outline:
          'border border-border bg-white/95 text-foreground shadow-[0_1px_2px_rgba(15,23,42,0.03)] hover:bg-muted/80 hover:border-input-border hover:-translate-y-[0.5px] hover:shadow-[0_2px_6px_rgba(15,23,42,0.05)]',
      },
    },
    defaultVariants: { variant: 'default' },
  },
)
</script>
<template><Primitive :as="as" :as-child="asChild" :class="twMerge(clsx(variants({ variant }), props.class))"><slot /></Primitive></template>
