<script setup lang="ts">
import { computed, ref } from 'vue'
import { Check, Copy } from 'lucide-vue-next'
import JsonTreeNode from './JsonTreeNode.vue'

const props = withDefaults(
  defineProps<{
    data: unknown
    rawFallback?: string
    defaultExpandDepth?: number
  }>(),
  {
    rawFallback: '',
    defaultExpandDepth: 3,
  },
)

const copied = ref(false)
const expandKey = ref(0)
const currentDepth = ref(props.defaultExpandDepth)

const formattedText = computed(() => {
  if (props.data !== null && props.data !== undefined && typeof props.data === 'object') {
    return JSON.stringify(props.data, null, 2)
  }
  return props.rawFallback || String(props.data ?? '')
})

const isStructured = computed(
  () => props.data !== null && props.data !== undefined && typeof props.data === 'object',
)

function expandAll() {
  currentDepth.value = 10
  expandKey.value += 1
}

function collapseAll() {
  currentDepth.value = 1
  expandKey.value += 1
}

async function copyAll() {
  try {
    await navigator.clipboard?.writeText(formattedText.value)
    copied.value = true
    setTimeout(() => { copied.value = false }, 1500)
  } catch {
    copied.value = false
  }
}
</script>
<template>
  <div class="border border-border rounded-lg bg-muted/40 overflow-hidden">
    <div class="px-3 py-1.5 bg-muted border-b border-border-subtle flex items-center justify-between gap-2 text-[11px]">
      <span class="font-mono text-tertiary">JSON</span>
      <div class="flex items-center gap-2">
        <template v-if="isStructured">
          <button
            type="button"
            class="text-secondary hover:text-foreground bg-transparent border-0 p-0 cursor-pointer"
            @click="expandAll"
          >
            展开全部
          </button>
          <span class="text-border">|</span>
          <button
            type="button"
            class="text-secondary hover:text-foreground bg-transparent border-0 p-0 cursor-pointer"
            @click="collapseAll"
          >
            折叠
          </button>
          <span class="text-border">|</span>
        </template>
        <button
          type="button"
          class="inline-flex items-center gap-1 text-secondary hover:text-foreground bg-transparent border-0 p-0 cursor-pointer"
          @click="copyAll"
        >
          <Check v-if="copied" :size="12" class="text-success" aria-hidden="true" />
          <Copy v-else :size="12" aria-hidden="true" />
          {{ copied ? '已复制' : '复制' }}
        </button>
      </div>
    </div>
    <div class="p-3 overflow-x-auto max-h-[420px] overflow-y-auto bg-surface">
      <JsonTreeNode v-if="isStructured" :key="expandKey" :value="data" :default-expand-depth="currentDepth" />
      <pre v-else class="m-0 font-mono text-xs text-foreground whitespace-pre-wrap break-all">{{ formattedText }}</pre>
    </div>
  </div>
</template>
