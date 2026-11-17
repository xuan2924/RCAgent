<script setup lang="ts">
import { computed } from 'vue'
import { use } from 'echarts/core'
import { SVGRenderer } from 'echarts/renderers'
import { BarChart } from 'echarts/charts'
import { GridComponent, TooltipComponent, DataZoomComponent, AriaComponent } from 'echarts/components'
import type { EChartsOption } from 'echarts'
import VChart from 'vue-echarts'
import type { TraceNode } from '../api/traces'
import { useChartTheme } from './chart-theme'
use([SVGRenderer, BarChart, GridComponent, TooltipComponent, DataZoomComponent, AriaComponent])
const props = defineProps<{ nodes: TraceNode[] }>()
const theme = useChartTheme()
const visibleSpans = 20
const option = computed<EChartsOption>(() => ({
  animation: false,
  aria: { enabled: true },
  textStyle: { fontFamily: theme.value.font, color: theme.value.secondary, fontSize: 11 },
  tooltip: { trigger: 'item', renderMode: 'richText' },
  grid: { left: theme.value.traceLeft, right: theme.value.right, top: theme.value.top, bottom: theme.value.bottom },
  xAxis: { type: 'value', min: 0, name: '相对起点 (ms)', nameLocation: 'middle', nameGap: theme.value.axisGap, splitLine: { lineStyle: { type: 'dashed', color: theme.value.border } } },
  yAxis: { type: 'category', inverse: true, data: props.nodes.map((node, index) => `${index + 1}. 层${node.depth} · ${node.span.service} · ${node.span.name}`), axisLabel: { width: theme.value.traceLabelWidth, overflow: 'truncate' } },
  dataZoom: [{ type: 'slider', yAxisIndex: 0, show: props.nodes.length > visibleSpans, width: theme.value.sliderSize, startValue: 0, endValue: Math.min(visibleSpans - 1, props.nodes.length - 1) }],
  series: [
    { type: 'bar', stack: 'trace', silent: true, itemStyle: { opacity: 0 }, emphasis: { disabled: true }, tooltip: { show: false }, data: props.nodes.map(node => node.offsetMillis) },
    { name: '耗时 (ms)', type: 'bar', stack: 'trace', data: props.nodes.map(node => ({ name: `${node.span.name} [${node.span.status}]`, value: node.durationMillis, itemStyle: { color: node.span.status === 'ERROR' ? theme.value.danger : theme.value.primary } })) },
  ],
}))
</script>
<template>
  <VChart
    data-chart
    class="h-[var(--chart-height)] w-full bg-surface border border-border rounded-lg p-2"
    :option="option"
    :init-options="{ renderer: 'svg' }"
    autoresize
  />
</template>
