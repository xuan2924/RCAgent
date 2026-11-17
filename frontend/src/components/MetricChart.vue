<script setup lang="ts">
import { computed } from 'vue'
import { useChartTheme } from './chart-theme'
import { use } from 'echarts/core'
import { SVGRenderer } from 'echarts/renderers'
import { LineChart } from 'echarts/charts'
import { GridComponent, TooltipComponent, DataZoomComponent, AriaComponent } from 'echarts/components'
import type { EChartsOption } from 'echarts'
import VChart from 'vue-echarts'
import type { MetricSeries, MetricAggregation } from '../api/metrics'
import { metricChartPoints } from './metric-points'

use([SVGRenderer, LineChart, GridComponent, TooltipComponent, DataZoomComponent, AriaComponent])
const props = defineProps<{ series: MetricSeries; aggregation: MetricAggregation; bucketSeconds: number }>()
const theme = useChartTheme()
const option = computed<EChartsOption>(() => ({
  animation: false,
  aria: { enabled: true },
  color: [theme.value.primary],
  textStyle: { fontFamily: theme.value.font, color: theme.value.secondary, fontSize: 11 },
  tooltip: { trigger: 'axis', renderMode: 'richText' },
  grid: { left: theme.value.left, right: theme.value.right, top: theme.value.top, bottom: theme.value.bottom },
  xAxis: {
    type: 'time',
    axisLine: { lineStyle: { color: theme.value.border } },
    splitLine: { show: false },
  },
  yAxis: {
    type: 'value',
    name: props.series.identity.unit,
    scale: true,
    splitLine: { lineStyle: { type: 'dashed', color: theme.value.border } },
  },
  dataZoom: [{ type: 'inside' }, { type: 'slider', height: theme.value.sliderSize }],
  series: [
    {
      name: props.series.identity.name,
      type: 'line',
      connectNulls: false,
      smooth: false,
      showSymbol: true,
      symbolSize: 5,
      lineStyle: { width: 2 },
      areaStyle: { opacity: 0.12 },
      data: metricChartPoints(props.series, props.aggregation, props.bucketSeconds),
    },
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
