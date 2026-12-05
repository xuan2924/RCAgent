<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { ChevronDown, ChevronRight, AlertTriangle, Copy, Check, ExternalLink } from 'lucide-vue-next'
import type { TraceNode, TraceView } from './api'
import { traceWarning } from './api'
import { correlationLocation } from '../../shared/observability/observation-navigation'
import { formatTraceDuration, groupSpanAttributes, summarizeTraceView } from './trace-parser'
import { formatCompactTime, shortId } from '../../shared/utils/format'
import StatusBadge from '../../shared/ui/StatusBadge.vue'
import JsonTreeViewer from '../../shared/ui/JsonTreeViewer.vue'
import { detailsBox, inlineLink, summaryTrigger } from '../../shared/ui/recipes'

const props = defineProps<{
  trace: TraceView
}>()

const selectedSpanId = ref<string | null>(null)
const collapsedSpans = ref<Set<string>>(new Set())
const copiedId = ref<string | null>(null)

watch(
  () => props.trace.traceId,
  () => {
    collapsedSpans.value = new Set()
    const errorNode = props.trace.nodes.find(n => n.span.status === 'ERROR')
    selectedSpanId.value = (errorNode ?? props.trace.nodes[0])?.span.spanId ?? null
  },
  { immediate: true },
)

const overview = computed(() => summarizeTraceView(props.trace))

const serviceColorIndexMap = computed(() => {
  const map = new Map<string, number>()
  for (const svc of overview.value.services) {
    map.set(svc.name, svc.colorIndex)
  }
  return map
})

const SERVICE_BAR_CLASSES = [
  'bg-primary',
  'bg-evidence',
  'bg-info',
  'bg-warning',
  'bg-badge',
]

const SERVICE_DOT_CLASSES = [
  'bg-primary',
  'bg-evidence',
  'bg-info',
  'bg-warning',
  'bg-badge',
]

const hasChildrenSet = computed(() => {
  const parents = new Set<string>()
  for (const node of props.trace.nodes) {
    if (node.span.parentSpanId) parents.add(node.span.parentSpanId)
  }
  return parents
})

const visibleNodes = computed(() => {
  const list: TraceNode[] = []
  let hiddenDepth: number | null = null
  for (const node of props.trace.nodes) {
    if (hiddenDepth !== null) {
      if (node.depth > hiddenDepth) continue
      hiddenDepth = null
    }
    list.push(node)
    if (collapsedSpans.value.has(node.span.spanId)) {
      hiddenDepth = node.depth
    }
  }
  return list
})

const selectedNode = computed(
  () => props.trace.nodes.find(n => n.span.spanId === selectedSpanId.value) ?? null,
)

const selectedAttributeGroups = computed(() =>
  selectedNode.value ? groupSpanAttributes(selectedNode.value.span.attributes) : [],
)

function toggleCollapse(spanId: string) {
  const next = new Set(collapsedSpans.value)
  if (next.has(spanId)) next.delete(spanId)
  else next.add(spanId)
  collapsedSpans.value = next
}

function barStyle(node: TraceNode) {
  const total = overview.value.totalDurationMillis
  if (total <= 0) {
    return { left: '0%', width: '4px' }
  }
  const left = Math.max(0, Math.min(99, (node.offsetMillis / total) * 100))
  const width = Math.max(0.8, Math.min(100 - left, (node.durationMillis / total) * 100))
  return { left: `${left}%`, width: `${width}%` }
}

function barColorClass(node: TraceNode): string {
  if (node.span.status === 'ERROR') return 'bg-danger'
  const idx = serviceColorIndexMap.value.get(node.span.service) ?? 0
  return SERVICE_BAR_CLASSES[idx % SERVICE_BAR_CLASSES.length]!
}

function dotColorClass(service: string): string {
  const idx = serviceColorIndexMap.value.get(service) ?? 0
  return SERVICE_DOT_CLASSES[idx % SERVICE_DOT_CLASSES.length]!
}

async function copyText(id: string) {
  try {
    await navigator.clipboard?.writeText(id)
    copiedId.value = id
    setTimeout(() => {
      if (copiedId.value === id) copiedId.value = null
    }, 1400)
  } catch {
    copiedId.value = null
  }
}

const rulerTicks = computed(() => {
  const total = overview.value.totalDurationMillis
  return [0, 0.25, 0.5, 0.75, 1].map(ratio => ({
    label: formatTraceDuration(total * ratio),
    pct: `${ratio * 100}%`,
  }))
})
</script>
<template>
  <div class="space-y-3">
    <!-- Trace Overview KPI & Service Legend -->
    <div class="px-3.5 py-2.5 bg-muted/60 border border-border rounded-lg flex flex-wrap items-center justify-between gap-3 text-xs">
      <div class="flex flex-wrap items-center gap-3 font-mono tabular-nums">
        <span class="text-secondary">
          总耗时 <strong class="text-foreground">{{ overview.totalDurationLabel }}</strong>
        </span>
        <span class="text-border">|</span>
        <span class="text-secondary">
          Span <strong class="text-foreground">{{ overview.spanCount }}</strong>
        </span>
        <span v-if="overview.errorCount > 0" class="inline-flex items-center gap-1 text-danger font-semibold">
          <AlertTriangle :size="12" aria-hidden="true" />
          {{ overview.errorCount }} 个异常 Span
        </span>
      </div>

      <div class="flex flex-wrap items-center gap-1.5">
        <span
          v-for="svc in overview.services"
          :key="svc.name"
          class="inline-flex items-center gap-1.5 px-2 py-0.5 rounded bg-surface border border-border-subtle font-mono text-[11px] text-foreground"
        >
          <span class="size-2 rounded-full shrink-0" :class="SERVICE_DOT_CLASSES[svc.colorIndex % SERVICE_DOT_CLASSES.length]" aria-hidden="true" />
          <span>{{ svc.name }}</span>
          <span class="text-tertiary">{{ svc.count }}</span>
        </span>
      </div>
    </div>

    <!-- Unified Waterfall + Span Inspector -->
    <div class="grid grid-cols-1 xl:grid-cols-[minmax(0,1.45fr)_minmax(320px,1fr)] gap-3 items-start">
      <!-- Waterfall Tree & Timeline -->
      <div class="border border-border rounded-lg bg-surface overflow-hidden">
        <!-- Header + Time Ruler -->
        <div class="grid grid-cols-[minmax(220px,46%)_minmax(200px,54%)] bg-muted border-b border-border text-[11px] font-semibold text-secondary">
          <div class="px-3 py-1.5 border-r border-border-subtle">服务与操作层级</div>
          <div class="px-3 py-1.5 relative flex items-center justify-between font-mono tabular-nums text-[10px] text-tertiary">
            <span v-for="tick in rulerTicks" :key="tick.pct">{{ tick.label }}</span>
          </div>
        </div>

        <div class="divide-y divide-border-subtle max-h-[460px] overflow-y-auto">
          <div
            v-for="node in visibleNodes"
            :key="node.span.spanId"
            role="button"
            tabindex="0"
            class="grid grid-cols-[minmax(220px,46%)_minmax(200px,54%)] items-center text-xs cursor-pointer transition-colors"
            :class="selectedSpanId === node.span.spanId ? 'bg-selected/60' : 'hover:bg-muted/60'"
            @click="selectedSpanId = node.span.spanId"
            @keydown.enter.prevent="selectedSpanId = node.span.spanId"
            @keydown.space.prevent="selectedSpanId = node.span.spanId"
          >
            <!-- Left Tree Cell -->
            <div class="px-2.5 py-1.5 border-r border-border-subtle flex items-center gap-1.5 min-w-0">
              <div
                class="flex items-center gap-1 min-w-0 flex-1"
                :style="{ paddingLeft: `${Math.min(node.depth, 10) * 14}px` }"
              >
                <button
                  v-if="hasChildrenSet.has(node.span.spanId)"
                  type="button"
                  class="p-0.5 text-tertiary hover:text-foreground bg-transparent border-0 cursor-pointer shrink-0"
                  :aria-label="collapsedSpans.has(node.span.spanId) ? '展开子 Span' : '折叠子 Span'"
                  @click.stop="toggleCollapse(node.span.spanId)"
                >
                  <ChevronRight v-if="collapsedSpans.has(node.span.spanId)" :size="12" aria-hidden="true" />
                  <ChevronDown v-else :size="12" aria-hidden="true" />
                </button>
                <span v-else class="w-4 shrink-0" aria-hidden="true" />
                <span class="size-2 rounded-full shrink-0" :class="dotColorClass(node.span.service)" aria-hidden="true" />
                <span class="font-mono text-[11px] font-semibold text-foreground shrink-0">{{ node.span.service }}</span>
                <span class="text-secondary truncate font-mono text-[11px]" :title="node.span.name">{{ node.span.name }}</span>
              </div>
              <StatusBadge v-if="node.span.status === 'ERROR'" status="ERROR" :dot="false" class="shrink-0" />
            </div>

            <!-- Right Timeline Bar Cell -->
            <div class="px-3 py-1.5 relative h-8 flex items-center">
              <div class="relative w-full h-3.5 bg-muted-surface/70 rounded-xs overflow-hidden">
                <div
                  class="absolute top-0 bottom-0 rounded-xs transition-all"
                  :class="barColorClass(node)"
                  :style="barStyle(node)"
                />
              </div>
              <span class="ml-2 font-mono text-[11px] text-secondary tabular-nums shrink-0 w-14 text-right">
                {{ formatTraceDuration(node.durationMillis) }}
              </span>
            </div>
          </div>
        </div>
      </div>

      <!-- Right Span Attribute Inspector -->
      <aside class="border border-border rounded-lg bg-surface p-3.5 space-y-3" aria-label="Span 属性检视">
        <template v-if="selectedNode">
          <div class="flex items-start justify-between gap-2 pb-2.5 border-b border-border-subtle">
            <div class="min-w-0">
              <div class="flex items-center gap-1.5 flex-wrap">
                <span class="size-2 rounded-full shrink-0" :class="dotColorClass(selectedNode.span.service)" aria-hidden="true" />
                <span class="font-mono text-xs font-semibold text-foreground">{{ selectedNode.span.service }}</span>
                <span class="px-1.5 py-0.5 rounded bg-muted-surface border border-border-subtle font-mono text-[10px] text-secondary">
                  {{ selectedNode.span.kind }}
                </span>
                <StatusBadge :status="selectedNode.span.status" />
              </div>
              <h3 class="m-0 mt-1 font-mono text-xs font-medium text-foreground break-all">{{ selectedNode.span.name }}</h3>
            </div>
            <div class="text-right font-mono tabular-nums shrink-0">
              <div class="text-sm font-semibold text-foreground">{{ formatTraceDuration(selectedNode.durationMillis) }}</div>
              <div class="text-[11px] text-tertiary">+{{ formatTraceDuration(selectedNode.offsetMillis) }}</div>
            </div>
          </div>

          <div v-if="selectedNode.span.statusMessage" class="p-2.5 rounded-md bg-danger-subtle border border-danger-border text-xs text-danger font-mono break-all">
            {{ selectedNode.span.statusMessage }}
          </div>

          <div v-if="selectedNode.warnings.length" class="p-2.5 rounded-md bg-warning-subtle border border-warning-border text-xs text-warning space-y-0.5">
            <div v-for="w in selectedNode.warnings" :key="w">{{ traceWarning(w) }}</div>
          </div>

          <div class="grid grid-cols-2 gap-2 text-xs">
            <div class="px-2.5 py-1.5 bg-muted rounded border border-border-subtle">
              <div class="text-[10px] text-tertiary">Span ID</div>
              <div class="flex items-center justify-between gap-1 font-mono text-[11px] text-foreground">
                <span :title="selectedNode.span.spanId">{{ shortId(selectedNode.span.spanId, 12) }}</span>
                <button
                  type="button"
                  class="text-tertiary hover:text-foreground bg-transparent border-0 p-0 cursor-pointer"
                  aria-label="复制 Span ID"
                  @click="copyText(selectedNode.span.spanId)"
                >
                  <Check v-if="copiedId === selectedNode.span.spanId" :size="11" class="text-success" aria-hidden="true" />
                  <Copy v-else :size="11" aria-hidden="true" />
                </button>
              </div>
            </div>
            <div class="px-2.5 py-1.5 bg-muted rounded border border-border-subtle">
              <div class="text-[10px] text-tertiary">实例</div>
              <div class="font-mono text-[11px] text-foreground truncate" :title="selectedNode.span.instance">
                {{ selectedNode.span.instance || '-' }}
              </div>
            </div>
            <div class="px-2.5 py-1.5 bg-muted rounded border border-border-subtle col-span-2">
              <div class="text-[10px] text-tertiary">精确时间窗</div>
              <div class="font-mono text-[11px] text-secondary tabular-nums">
                {{ formatCompactTime(selectedNode.span.start) }} → {{ formatCompactTime(selectedNode.span.end) }}
              </div>
            </div>
          </div>

          <div v-if="selectedAttributeGroups.length" class="space-y-2">
            <div v-for="group in selectedAttributeGroups" :key="group.label" class="space-y-1">
              <div class="text-[11px] font-semibold text-tertiary">{{ group.label }}</div>
              <div class="border border-border-subtle rounded-md divide-y divide-border-subtle text-xs font-mono">
                <div v-for="attr in group.items" :key="attr.key" class="px-2.5 py-1 flex items-baseline justify-between gap-2">
                  <span class="text-tertiary shrink-0">{{ attr.key }}</span>
                  <span class="text-foreground break-all text-right">{{ attr.value }}</span>
                </div>
              </div>
            </div>
          </div>

          <details v-if="selectedNode.conflictingVariants.length" :class="detailsBox" class="border border-warning-border rounded-md p-2 bg-warning-subtle/30">
            <summary :class="summaryTrigger" class="text-xs text-warning">
              存在 {{ selectedNode.conflictingVariants.length }} 个冲突 Span 版本
            </summary>
            <div class="mt-2">
              <JsonTreeViewer :data="selectedNode.conflictingVariants" :default-expand-depth="2" />
            </div>
          </details>

          <div class="pt-1 border-t border-border-subtle">
            <RouterLink
              :class="inlineLink"
              class="text-xs"
              :to="correlationLocation(selectedNode.span, trace.start, trace.end)"
            >
              <ExternalLink :size="12" aria-hidden="true" />
              按此 Span 查看关联证据与拓扑
            </RouterLink>
          </div>
        </template>
      </aside>
    </div>
  </div>
</template>
