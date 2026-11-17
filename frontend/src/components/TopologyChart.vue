<script setup lang="ts">
import { computed } from 'vue'
import { use } from 'echarts/core'
import { SVGRenderer } from 'echarts/renderers'
import { GraphChart } from 'echarts/charts'
import { TooltipComponent, AriaComponent } from 'echarts/components'
import type { EChartsOption } from 'echarts'
import VChart from 'vue-echarts'
import type { ServiceTopology } from '../api/evidence'
import { useChartTheme } from './chart-theme'

use([SVGRenderer, GraphChart, TooltipComponent, AriaComponent])
const props = defineProps<{ topology: ServiceTopology; selectedService?: string }>()
const emit = defineEmits<{ select: [service: string] }>()
const theme = useChartTheme()

const positionedNodes = computed(() => {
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
  for (const s of queue) rank.set(s, 0)
  let head = 0
  while (head < queue.length) {
    const cur = queue[head++]!
    const curRank = rank.get(cur) ?? 0
    for (const next of adj.get(cur) ?? []) {
      if ((rank.get(next) ?? -1) < curRank + 1 && curRank < nodes.length) {
        rank.set(next, curRank + 1)
        queue.push(next)
      }
    }
  }
  const columns = new Map<number, typeof nodes>()
  for (const n of nodes) {
    const r = rank.get(n.service) ?? 0
    const list = columns.get(r) ?? []
    list.push(n)
    columns.set(r, list)
  }
  const colKeys = [...columns.keys()].sort((a, b) => a - b)
  const coords = new Map<string, { x: number; y: number }>()
  colKeys.forEach((col, colIdx) => {
    const list = columns.get(col) ?? []
    list.forEach((node, rowIdx) => {
      coords.set(node.service, {
        x: colIdx * 240 + 120,
        y: (rowIdx - (list.length - 1) / 2) * 110 + 180,
      })
    })
  })
  return nodes.map(node => ({ node, ...(coords.get(node.service) ?? { x: 120, y: 180 }) }))
})

const option = computed<EChartsOption>(() => ({
  animation: false,
  aria: { enabled: true },
  textStyle: { fontFamily: theme.value.font },
  tooltip: { renderMode: 'richText' },
  series: [
    {
      type: 'graph',
      layout: 'none',
      roam: true,
      symbol: 'roundRect',
      symbolSize: [148, 48],
      edgeSymbol: ['none', 'arrow'],
      edgeSymbolSize: theme.value.arrowSize ?? 8,
      label: {
        show: true,
        position: 'inside',
        fontSize: 11,
        lineHeight: 15,
        color: theme.value.foreground,
        width: 136,
        overflow: 'truncate',
      },
      edgeLabel: {
        show: true,
        fontSize: 10,
        color: theme.value.secondary,
        formatter: (params: unknown) => {
          const item = (params as { data?: { value?: number; errorRelations?: number } }).data
          if (!item) return ''
          return item.errorRelations ? `${item.value} 次 (ERR ${item.errorRelations})` : `${item.value} 次`
        },
      },
      data: positionedNodes.value.map(({ node, x, y }) => {
        const hasError = node.errorSpans > 0
        const isSelected = props.selectedService === node.service
        return {
          id: node.service,
          x,
          y,
          name: `${node.service}\nSpan ${node.observedSpans} · ERR ${node.errorSpans}`,
          value: node.observedSpans,
          itemStyle: {
            color: theme.value.surface,
            borderColor: hasError ? theme.value.danger : (isSelected ? theme.value.primary : theme.value.border),
            borderWidth: isSelected ? 2 : 1.5,
          },
        }
      }),
      links: props.topology.edges.map(edge => ({
        source: edge.source,
        target: edge.target,
        value: edge.observedRelations,
        errorRelations: edge.errorRelations,
        name: `${edge.source} → ${edge.target} / ERROR ${edge.errorRelations}`,
        lineStyle: {
          width: edge.errorRelations > 0 ? 2 : (theme.value.edgeWidth ?? 1.5),
          type: edge.errorRelations > 0 ? 'dashed' : 'solid',
          color: edge.errorRelations > 0 ? theme.value.danger : theme.value.secondary,
          curveness: 0.08,
        },
      })),
    },
  ],
}))

function select(event: { dataType?: string; data?: unknown }) {
  const data = event.data as { id?: unknown } | undefined
  if (event.dataType === 'node' && typeof data?.id === 'string' && props.topology.nodes.some(node => node.service === data.id)) {
    emit('select', data.id)
  }
}
</script>
<template>
  <VChart
    data-chart
    class="h-[var(--chart-height)] w-full bg-transparent"
    :option="option"
    :init-options="{ renderer: 'svg' }"
    autoresize
    @click="select"
  />
</template>
