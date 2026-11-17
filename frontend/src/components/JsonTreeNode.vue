<script setup lang="ts">
import { computed, ref } from 'vue'
import { ChevronRight, ChevronDown } from 'lucide-vue-next'

const props = withDefaults(
  defineProps<{
    label?: string
    value: unknown
    depth?: number
    defaultExpandDepth?: number
  }>(),
  {
    label: undefined,
    depth: 0,
    defaultExpandDepth: 2,
  },
)

const isArray = computed(() => Array.isArray(props.value))
const isObject = computed(
  () => props.value !== null && typeof props.value === 'object' && !Array.isArray(props.value),
)
const isContainer = computed(() => isArray.value || isObject.value)

const entries = computed<[string, unknown][]>(() => {
  if (isArray.value) {
    return (props.value as unknown[]).map((v, i) => [String(i), v])
  }
  if (isObject.value) {
    return Object.entries(props.value as Record<string, unknown>)
  }
  return []
})

const expanded = ref(props.depth < props.defaultExpandDepth)

const valueClass = computed(() => {
  if (props.value === null || props.value === undefined) return 'text-json-null italic'
  if (typeof props.value === 'string') return 'text-json-string'
  if (typeof props.value === 'number') return 'text-json-number'
  if (typeof props.value === 'boolean') return 'text-json-boolean font-semibold'
  return 'text-foreground'
})

const formattedScalar = computed(() => {
  if (props.value === null) return 'null'
  if (props.value === undefined) return 'undefined'
  if (typeof props.value === 'string') return `"${props.value}"`
  return String(props.value)
})

const containerBadge = computed(() =>
  isArray.value ? `[${entries.value.length}]` : `{${entries.value.length}}`,
)
</script>
<template>
  <div class="font-mono text-xs leading-relaxed">
    <div v-if="isContainer" class="flex items-start gap-1">
      <button
        type="button"
        class="inline-flex items-center gap-0.5 text-tertiary hover:text-foreground bg-transparent border-0 p-0 cursor-pointer shrink-0 mt-0.5"
        :aria-expanded="expanded"
        :aria-label="expanded ? '折叠节点' : '展开节点'"
        @click="expanded = !expanded"
      >
        <ChevronDown v-if="expanded" :size="13" aria-hidden="true" />
        <ChevronRight v-else :size="13" aria-hidden="true" />
      </button>
      <div class="min-w-0 flex-1">
        <button
          type="button"
          class="inline-flex items-baseline gap-1 bg-transparent border-0 p-0 text-left cursor-pointer hover:underline"
          @click="expanded = !expanded"
        >
          <span v-if="label !== undefined" class="text-json-key font-medium">{{ label }}:</span>
          <span class="text-tertiary">{{ containerBadge }}</span>
        </button>

        <div v-if="expanded && entries.length" class="pl-3.5 ml-1 border-l border-border-subtle space-y-0.5 mt-0.5">
          <JsonTreeNode
            v-for="[childKey, childVal] in entries"
            :key="childKey"
            :label="childKey"
            :value="childVal"
            :depth="depth + 1"
            :default-expand-depth="defaultExpandDepth"
          />
        </div>
        <span v-else-if="expanded && !entries.length" class="text-tertiary ml-1">
          {{ isArray ? '[]' : '{}' }}
        </span>
      </div>
    </div>

    <div v-else class="pl-4 flex items-baseline gap-1.5 break-all">
      <span v-if="label !== undefined" class="text-json-key font-medium shrink-0">{{ label }}:</span>
      <span :class="valueClass" class="whitespace-pre-wrap">{{ formattedScalar }}</span>
    </div>
  </div>
</template>
