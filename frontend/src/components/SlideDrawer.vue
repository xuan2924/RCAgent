<script setup lang="ts">
import { DialogRoot, DialogOverlay, DialogContent, DialogTitle, DialogDescription, DialogClose } from 'reka-ui'
import { X } from 'lucide-vue-next'

withDefaults(
  defineProps<{
    open: boolean
    title: string
    description?: string
    widthClass?: string
  }>(),
  {
    description: '',
    widthClass: 'w-[min(460px,94vw)]',
  },
)

const emit = defineEmits<{
  'update:open': [value: boolean]
}>()
</script>
<template>
  <DialogRoot :open="open" @update:open="emit('update:open', $event)">
    <DialogOverlay class="fixed inset-0 z-40 bg-foreground/25 backdrop-blur-[1px]" />
    <DialogContent
      :class="[
        'fixed top-0 right-0 bottom-0 z-50 bg-surface border-l border-border shadow-drawer flex flex-col focus:outline-none',
        widthClass,
      ]"
    >
      <div class="px-4 py-3 border-b border-border flex items-center justify-between gap-3 shrink-0">
        <div class="min-w-0">
          <DialogTitle as="h3" class="m-0 text-sm font-semibold text-foreground truncate">
            {{ title }}
          </DialogTitle>
          <DialogDescription v-if="description" class="m-0 mt-0.5 text-xs text-tertiary truncate">
            {{ description }}
          </DialogDescription>
          <DialogDescription v-else class="sr-only">{{ title }}</DialogDescription>
        </div>
        <DialogClose as-child>
          <button
            type="button"
            class="p-1.5 rounded-md text-tertiary hover:text-foreground hover:bg-muted-surface cursor-pointer border-0 bg-transparent transition-colors"
            aria-label="关闭抽屉"
          >
            <X :size="16" aria-hidden="true" />
          </button>
        </DialogClose>
      </div>
      <div class="flex-1 overflow-y-auto p-4 min-h-0">
        <slot />
      </div>
    </DialogContent>
  </DialogRoot>
</template>
