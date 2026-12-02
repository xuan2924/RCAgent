<script setup lang="ts">
import dayjs from 'dayjs'
import { computed, ref } from 'vue'
import { ZoomIn, ZoomOut, RotateCcw } from 'lucide-vue-next'
import type { ServiceEdge, ServiceNode, ServiceTopology } from '../api/evidence'

const props = withDefaults(
  defineProps<{
    topology: ServiceTopology
    selectedService?: string
    activeNodeFilter?: string | null
    activeEdgeKey?: string | null
  }>(),
  {
    selectedService: '',
    activeNodeFilter: null,
    activeEdgeKey: null,
  },
)

const emit = defineEmits<{
  select: [service: string]
  'select-edge': [edge: ServiceEdge]
}>()

const zoom = ref(1)
const pan = ref({ x: 0, y: 0 })
const dragging = ref(false)
const dragStart = ref({ x: 0, y: 0 })

const NODE_W = 204
const NODE_H = 74
const COL_GAP = 272
const ROW_GAP = 104
const PAD_X = 48
const PAD_Y = 52

const prefersReducedMotion = computed(() =>
  typeof window !== 'undefined' && window.matchMedia?.('(prefers-reduced-motion: reduce)').matches,
)

const windowMinutes = computed(() => {
  const start = dayjs(props.topology.start), end = dayjs(props.topology.end)
  if (!start.isValid() || !end.isValid() || !end.isAfter(start)) return null
  return Math.max(1 / 60, end.diff(start, 'minute', true))
})

function formatRate(count: number): string {
  const mins = windowMinutes.value
  if (!mins) return '-'
  const perMin = count / mins
  if (perMin >= 100) return `${Math.round(perMin)}/m`
  if (perMin >= 1) return `${perMin.toFixed(1)}/m`
  return `${perMin.toFixed(2)}/m`
}

interface PositionedNode {
  node: ServiceNode
  x: number
  y: number
  errorRate: number
  health: 'healthy' | 'degraded' | 'error'
}

interface PositionedEdge {
  edge: ServiceEdge
  key: string
  path: string
  labelX: number
  labelY: number
  errorRate: number
  hasError: boolean
}

const layout = computed(() => {
  const nodes = props.topology.nodes
  const edges = props.topology.edges

  const inDegree = new Map<string, number>()
  const adj = new Map<string, string[]>()
  for (const n of nodes) {
    inDegree.set(n.service, 0)
    adj.set(n.service, [])
  }
  for (const e of edges) {
    if (adj.has(e.source) && inDegree.has(e.target) && e.source !== e.target) {
      adj.get(e.source)!.push(e.target)
      inDegree.set(e.target, (inDegree.get(e.target) ?? 0) + 1)
    }
  }

  const rank = new Map<string, number>()
  const queue = nodes.filter(n => (inDegree.get(n.service) ?? 0) === 0).map(n => n.service)
  if (!queue.length && nodes.length) queue.push(nodes[0]!.service)
  for (const s of queue) rank.set(s, 0)

  let head = 0
  while (head < queue.length) {
    const cur = queue[head++]!
    const curRank = rank.get(cur) ?? 0
    for (const next of adj.get(cur) ?? []) {
      if ((rank.get(next) ?? -1) < curRank + 1 && curRank + 1 < nodes.length) {
        rank.set(next, curRank + 1)
        queue.push(next)
      }
    }
  }

  const columns = new Map<number, ServiceNode[]>()
  for (const n of nodes) {
    const r = rank.get(n.service) ?? 0
    const list = columns.get(r) ?? []
    list.push(n)
    columns.set(r, list)
  }

  const colKeys = [...columns.keys()].sort((a, b) => a - b)
  const maxRows = Math.max(1, ...colKeys.map(k => columns.get(k)?.length ?? 0))
  const totalHeight = Math.max(260, maxRows * ROW_GAP + PAD_Y * 2)
  const totalWidth = Math.max(580, colKeys.length * COL_GAP + PAD_X * 2)

  const coords = new Map<string, { x: number; y: number }>()
  colKeys.forEach((col, colIdx) => {
    const list = columns.get(col) ?? []
    const colStartY = (totalHeight - (list.length * NODE_H + (list.length - 1) * (ROW_GAP - NODE_H))) / 2
    list.forEach((node, rowIdx) => {
      coords.set(node.service, {
        x: PAD_X + colIdx * COL_GAP,
        y: colStartY + rowIdx * ROW_GAP,
      })
    })
  })

  const positionedNodes: PositionedNode[] = nodes.map(node => {
    const pos = coords.get(node.service) ?? { x: PAD_X, y: PAD_Y }
    const errorRate = node.observedSpans > 0 ? (node.errorSpans / node.observedSpans) * 100 : 0
    const health: PositionedNode['health'] =
      node.errorSpans === 0 ? 'healthy' : errorRate >= 10 ? 'error' : 'degraded'
    return { node, x: pos.x, y: pos.y, errorRate, health }
  })

  const pairCounts = new Map<string, number>()
  const positionedEdges: PositionedEdge[] = edges
    .map(edge => {
      const from = coords.get(edge.source)
      const to = coords.get(edge.target)
      if (!from || !to) return null

      const key = `${edge.source}->${edge.target}`
      const reverseKey = `${edge.target}->${edge.source}`
      const hasReverse = edges.some(other => `${other.source}->${other.target}` === reverseKey)
      const curveSign = hasReverse ? (edge.source < edge.target ? -1 : 1) : 0
      const idx = pairCounts.get(key) ?? 0
      pairCounts.set(key, idx + 1)

      let path: string
      let labelX: number
      let labelY: number

      if (edge.source === edge.target) {
        const sx = from.x + NODE_W * 0.72
        const sy = from.y
        path = `M ${sx} ${sy} C ${sx + 30} ${sy - 56}, ${sx - 56} ${sy - 56}, ${from.x + NODE_W * 0.28} ${sy}`
        labelX = from.x + NODE_W * 0.5
        labelY = from.y - 46
      } else if (to.x >= from.x) {
        const x1 = from.x + NODE_W
        const y1 = from.y + NODE_H / 2 + curveSign * 12
        const x2 = to.x
        const y2 = to.y + NODE_H / 2 + curveSign * 12
        const dx = Math.max(48, (x2 - x1) * 0.48)
        const offset = curveSign * 26
        path = `M ${x1} ${y1} C ${x1 + dx} ${y1 + offset}, ${x2 - dx} ${y2 + offset}, ${x2} ${y2}`
        labelX = (x1 + x2) / 2
        labelY = (y1 + y2) / 2 + offset * 0.75
      } else {
        // Back edge curves smoothly below/above
        const x1 = from.x
        const y1 = from.y + NODE_H / 2
        const x2 = to.x + NODE_W
        const y2 = to.y + NODE_H / 2
        const arcY = Math.max(from.y, to.y) + NODE_H + 44
        path = `M ${x1} ${y1} C ${x1 - 40} ${arcY}, ${x2 + 40} ${arcY}, ${x2} ${y2}`
        labelX = (x1 + x2) / 2
        labelY = arcY - 12
      }

      const errorRate = edge.observedRelations > 0 ? (edge.errorRelations / edge.observedRelations) * 100 : 0
      return {
        edge,
        key,
        path,
        labelX,
        labelY,
        errorRate,
        hasError: edge.errorRelations > 0,
      }
    })
    .filter((item): item is PositionedEdge => item !== null)

  return {
    width: totalWidth,
    height: totalHeight,
    nodes: positionedNodes,
    edges: positionedEdges,
  }
})

function isNodeDimmed(service: string): boolean {
  if (props.activeEdgeKey) {
    const [src, dst] = props.activeEdgeKey.split('->')
    return service !== src && service !== dst
  }
  if (props.activeNodeFilter) {
    if (service === props.activeNodeFilter) return false
    const connected = props.topology.edges.some(
      e =>
        (e.source === props.activeNodeFilter && e.target === service) ||
        (e.target === props.activeNodeFilter && e.source === service),
    )
    return !connected
  }
  return false
}

function isEdgeDimmed(edgeKey: string, source: string, target: string): boolean {
  if (props.activeEdgeKey) return edgeKey !== props.activeEdgeKey
  if (props.activeNodeFilter) {
    return source !== props.activeNodeFilter && target !== props.activeNodeFilter
  }
  return false
}

function onPointerDown(event: PointerEvent) {
  if ((event.target as HTMLElement)?.closest('[data-topology-interactive]')) return
  dragging.value = true
  dragStart.value = { x: event.clientX - pan.value.x, y: event.clientY - pan.value.y }
}

function onPointerMove(event: PointerEvent) {
  if (!dragging.value) return
  pan.value = { x: event.clientX - dragStart.value.x, y: event.clientY - dragStart.value.y }
}

function onPointerUp() {
  dragging.value = false
}

function adjustZoom(delta: number) {
  zoom.value = Math.max(0.65, Math.min(1.6, Math.round((zoom.value + delta) * 100) / 100))
}

function resetView() {
  zoom.value = 1
  pan.value = { x: 0, y: 0 }
}

function healthAccentClass(health: PositionedNode['health']): string {
  if (health === 'error') return 'fill-danger'
  if (health === 'degraded') return 'fill-warning'
  return 'fill-success'
}

function healthBorderClass(node: ServiceNode, health: PositionedNode['health']): string {
  const isFocused = props.activeNodeFilter === node.service || props.selectedService === node.service
  if (isFocused) return 'stroke-primary stroke-[2px]'
  if (health === 'error') return 'stroke-danger-border stroke-[1.5px]'
  if (health === 'degraded') return 'stroke-warning-border stroke-[1.5px]'
  return 'stroke-border stroke-[1.5px]'
}

function edgeText(item: PositionedEdge): string {
  if (item.hasError) {
    return `${item.edge.observedRelations} reqs · ERR ${Math.round(item.errorRate)}%`
  }
  return `${item.edge.observedRelations} reqs`
}

function pillWidth(text: string): number {
  return Math.max(66, text.length * 6.8 + 18)
}
</script>
<template>
  <div class="relative w-full h-[clamp(17rem,36vh,23rem)] overflow-hidden select-none">
    <!-- Top Floating Legend & Zoom Bar -->
    <div class="absolute top-2.5 left-3 right-3 z-10 flex items-center justify-between gap-2 pointer-events-none">
      <div class="pointer-events-auto inline-flex items-center gap-3 px-2.5 py-1 rounded-md bg-surface/95 backdrop-blur-sm border border-border shadow-subtle text-[11px] text-secondary">
        <span class="inline-flex items-center gap-1"><span class="size-2 rounded-full bg-success" aria-hidden="true" />健康</span>
        <span class="inline-flex items-center gap-1"><span class="size-2 rounded-full bg-warning" aria-hidden="true" />部分报错</span>
        <span class="inline-flex items-center gap-1"><span class="size-2 rounded-full bg-danger" aria-hidden="true" />高错误率</span>
        <span class="hidden sm:inline text-tertiary">点击节点或连线联动过滤下方信号</span>
      </div>

      <div class="pointer-events-auto inline-flex items-center gap-1 px-1.5 py-1 rounded-md bg-surface/95 backdrop-blur-sm border border-border shadow-subtle">
        <button
          type="button"
          class="p-1 rounded text-secondary hover:text-foreground hover:bg-muted bg-transparent border-0 cursor-pointer"
          aria-label="放大拓扑"
          @click="adjustZoom(0.15)"
        >
          <ZoomIn :size="13" aria-hidden="true" />
        </button>
        <span class="font-mono text-[11px] text-tertiary tabular-nums w-10 text-center">{{ Math.round(zoom * 100) }}%</span>
        <button
          type="button"
          class="p-1 rounded text-secondary hover:text-foreground hover:bg-muted bg-transparent border-0 cursor-pointer"
          aria-label="缩小拓扑"
          @click="adjustZoom(-0.15)"
        >
          <ZoomOut :size="13" aria-hidden="true" />
        </button>
        <button
          type="button"
          class="p-1 rounded text-secondary hover:text-foreground hover:bg-muted bg-transparent border-0 cursor-pointer"
          aria-label="重置拓扑视口"
          @click="resetView"
        >
          <RotateCcw :size="12" aria-hidden="true" />
        </button>
      </div>
    </div>

    <!-- Interactive SVG Directed Acyclic Graph -->
    <svg
      data-topology-graph
      class="w-full h-full cursor-grab active:cursor-grabbing"
      :viewBox="`0 0 ${layout.width} ${layout.height}`"
      preserveAspectRatio="xMidYMid meet"
      role="img"
      aria-label="服务调用依赖有向图"
      @pointerdown="onPointerDown"
      @pointermove="onPointerMove"
      @pointerup="onPointerUp"
      @pointerleave="onPointerUp"
    >
      <defs>
        <marker id="topo-arrow-normal" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">
          <path d="M 0 1.5 L 8.5 5 L 0 8.5 z" class="fill-tertiary" />
        </marker>
        <marker id="topo-arrow-primary" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">
          <path d="M 0 1.5 L 8.5 5 L 0 8.5 z" class="fill-primary" />
        </marker>
        <marker id="topo-arrow-danger" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">
          <path d="M 0 1.5 L 8.5 5 L 0 8.5 z" class="fill-danger" />
        </marker>
      </defs>

      <g :transform="`translate(${pan.x} ${pan.y}) scale(${zoom})`">
        <!-- Directed Edges -->
        <g
          v-for="item in layout.edges"
          :key="item.key"
          data-topology-interactive
          data-topology-edge
          role="button"
          tabindex="0"
          class="cursor-pointer transition-opacity focus:outline-none"
          :class="isEdgeDimmed(item.key, item.edge.source, item.edge.target) ? 'opacity-25' : 'opacity-100'"
          :aria-label="`调用边 ${item.edge.source} 到 ${item.edge.target}，${item.edge.observedRelations} 次，错误 ${item.edge.errorRelations} 次`"
          @click.stop="emit('select-edge', item.edge)"
          @keydown.enter.prevent="emit('select-edge', item.edge)"
        >
          <!-- Wide invisible hit target -->
          <path :d="item.path" fill="none" stroke="transparent" stroke-width="16" />
          <!-- Base curve -->
          <path
            :d="item.path"
            fill="none"
            :class="activeEdgeKey === item.key
              ? 'stroke-primary stroke-[2.5px]'
              : (item.hasError ? 'stroke-danger stroke-[2px]' : 'stroke-input-border stroke-[1.75px]')"
            :marker-end="activeEdgeKey === item.key ? 'url(#topo-arrow-primary)' : (item.hasError ? 'url(#topo-arrow-danger)' : 'url(#topo-arrow-normal)')"
          />
          <!-- Animated flow dash -->
          <path
            v-if="!prefersReducedMotion"
            :d="item.path"
            fill="none"
            stroke-dasharray="5 7"
            :class="activeEdgeKey === item.key
              ? 'stroke-primary stroke-[2px]'
              : (item.hasError ? 'stroke-danger stroke-[1.75px]' : 'stroke-primary/60 stroke-[1.5px]')"
          >
            <animate attributeName="stroke-dashoffset" from="24" to="0" dur="1.4s" repeatCount="indefinite" />
          </path>

          <!-- Edge Metric Pill -->
          <g :transform="`translate(${item.labelX}, ${item.labelY})`">
            <rect
              :x="-pillWidth(edgeText(item)) / 2"
              y="-11"
              :width="pillWidth(edgeText(item))"
              height="22"
              rx="11"
              :class="activeEdgeKey === item.key
                ? 'fill-selected stroke-primary stroke-[1.5px]'
                : (item.hasError ? 'fill-danger-subtle stroke-danger-border stroke-[1px]' : 'fill-surface stroke-border stroke-[1px]')"
            />
            <text
              x="0"
              y="3.5"
              text-anchor="middle"
              class="font-mono text-[10px] font-semibold"
              :class="activeEdgeKey === item.key ? 'fill-primary' : (item.hasError ? 'fill-danger' : 'fill-secondary')"
            >
              {{ edgeText(item) }}
            </text>
          </g>
        </g>

        <!-- Service Nodes -->
        <g
          v-for="item in layout.nodes"
          :key="item.node.service"
          data-topology-interactive
          data-topology-node
          role="button"
          tabindex="0"
          class="cursor-pointer transition-opacity focus:outline-none"
          :class="isNodeDimmed(item.node.service) ? 'opacity-35' : 'opacity-100'"
          :transform="`translate(${item.x}, ${item.y})`"
          :aria-label="`服务节点 ${item.node.service}，Span ${item.node.observedSpans}，错误 ${item.node.errorSpans}`"
          @click.stop="emit('select', item.node.service)"
          @keydown.enter.prevent="emit('select', item.node.service)"
        >
          <title>{{ item.node.service }} · 实例 {{ item.node.instances.join(', ') || '-' }}</title>
          <rect
            x="0"
            y="0"
            :width="NODE_W"
            :height="NODE_H"
            rx="8"
            class="fill-surface"
            :class="healthBorderClass(item.node, item.health)"
          />
          <!-- Left Status Accent Strip -->
          <rect
            x="0"
            y="8"
            width="4"
            :height="NODE_H - 16"
            rx="2"
            :class="healthAccentClass(item.health)"
          />
          <!-- Health Indicator Dot -->
          <circle cx="18" cy="21" r="4.5" :class="healthAccentClass(item.health)" />
          <!-- Service Title -->
          <text
            x="29"
            y="25"
            class="font-mono text-[12px] font-semibold fill-foreground"
          >
            {{ item.node.service.length > 18 ? `${item.node.service.slice(0, 17)}…` : item.node.service }}
          </text>
          <!-- Sub-metadata: Instances & Rate -->
          <text
            x="16"
            y="44"
            class="font-mono text-[10.5px] fill-tertiary"
          >
            {{ item.node.instances.length }} 实例 · {{ formatRate(item.node.observedSpans) }}
          </text>
          <!-- Bottom Badges: Spans + Errors -->
          <text x="16" y="61" class="font-mono text-[10.5px] font-medium fill-secondary">
            Span {{ item.node.observedSpans }}
          </text>
          <text
            x="188"
            y="61"
            text-anchor="end"
            class="font-mono text-[10.5px] font-semibold"
            :class="item.node.errorSpans > 0 ? 'fill-danger' : 'fill-success'"
          >
            {{ item.node.errorSpans > 0 ? `ERR ${item.node.errorSpans} (${Math.round(item.errorRate)}%)` : 'OK' }}
          </text>
        </g>
      </g>
    </svg>
  </div>
</template>
