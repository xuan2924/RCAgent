<script setup lang="ts">
import { Primitive, type PrimitiveProps } from 'reka-ui'
import { cva } from 'class-variance-authority'
import { clsx, type ClassValue } from 'clsx'
import { twMerge } from 'tailwind-merge'
interface Props extends PrimitiveProps { variant?: 'default' | 'outline'; class?: ClassValue }
const props = withDefaults(defineProps<Props>(), { as: 'button', variant: 'default' })
const variants = cva('inline-flex items-center justify-center gap-2 rounded-md px-4 py-2 text-sm font-medium transition-colors focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary disabled:opacity-50 disabled:pointer-events-none', {
  variants: { variant: { default: 'bg-primary text-white hover:brightness-95', outline: 'border border-border bg-white text-foreground hover:bg-muted' } }, defaultVariants: { variant: 'default' },
})
</script>
<template><Primitive :as="as" :as-child="asChild" :class="twMerge(clsx(variants({ variant }), props.class))"><slot /></Primitive></template>
