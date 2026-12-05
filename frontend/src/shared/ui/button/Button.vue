<script setup lang="ts">
import { Primitive, type PrimitiveProps } from 'reka-ui'
import { cva } from 'class-variance-authority'
import { clsx, type ClassValue } from 'clsx'
import { twMerge } from 'tailwind-merge'
interface Props extends PrimitiveProps { variant?: 'default' | 'outline'; class?: ClassValue }
const props = withDefaults(defineProps<Props>(), { as: 'button', variant: 'default' })
const variants = cva(
  'inline-flex h-8 items-center justify-center gap-1.5 rounded-md px-2.5 py-1 text-xs font-medium whitespace-nowrap select-none cursor-pointer transition-colors focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary active:scale-[0.99] disabled:opacity-45 disabled:pointer-events-none',
  {
    variants: {
      variant: {
        default: 'bg-primary text-white hover:bg-primary-hover',
        outline: 'border border-border bg-surface text-foreground hover:bg-muted hover:border-input-border',
      },
    },
    defaultVariants: { variant: 'default' },
  },
)
</script>
<template><Primitive :as="as" :as-child="asChild" :class="twMerge(clsx(variants({ variant }), props.class))"><slot /></Primitive></template>
