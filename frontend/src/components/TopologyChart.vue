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
const props = defineProps<{ topology: ServiceTopology }>()
const emit = defineEmits<{ select: [service: string] }>()
const theme = useChartTheme()
const option = computed<EChartsOption>(() => ({
  animation: false, aria: { enabled: true }, textStyle: { fontFamily: theme.value.font }, tooltip: { renderMode: 'richText' },
  series: [{ type: 'graph', layout: 'circular', roam: true, symbolSize: theme.value.nodeSize, edgeSymbol: ['none', 'arrow'], edgeSymbolSize: theme.value.arrowSize,
    label: { show: true, position: 'bottom', width: theme.value.traceLabelWidth, overflow: 'truncate' }, lineStyle: { width: theme.value.edgeWidth },
    data: props.topology.nodes.map(node => ({ id: node.service, name: `${node.service}\nERROR ${node.errorSpans}`, value: node.observedSpans, itemStyle: { color: node.errorSpans ? theme.value.danger : theme.value.primary } })),
    links: props.topology.edges.map(edge => ({ source: edge.source, target: edge.target, value: edge.observedRelations, name: `${edge.source} → ${edge.target} / ERROR ${edge.errorRelations}` })),
  }],
}))
function select(event: { dataType?: string; data?: unknown }) {
  const data = event.data as { id?: unknown } | undefined
  if (event.dataType === 'node' && typeof data?.id === 'string' && props.topology.nodes.some(node => node.service === data.id)) emit('select', data.id)
}
</script>
<template><VChart data-chart class="h-[var(--chart-height)] w-full bg-muted border border-border-subtle rounded-[0.675rem] p-2 m-[0.5rem_0]" :option="option" :init-options="{ renderer: 'svg' }" autoresize @click="select" /></template>
