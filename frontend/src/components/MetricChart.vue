<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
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
const color = ref(''), font = ref('')
const layout = ref<{ left?: number; right?: number; top?: number; bottom?: number; sliderHeight?: number }>({})
onMounted(() => {
  const styles = getComputedStyle(document.documentElement)
  const dimension = (name: string) => { const value = Number.parseFloat(styles.getPropertyValue(name)); return Number.isFinite(value) ? value : undefined }
  color.value = styles.getPropertyValue('--color-primary').trim()
  font.value = getComputedStyle(document.body).fontFamily
  layout.value = { left: dimension('--chart-grid-left'), right: dimension('--chart-grid-right'), top: dimension('--chart-grid-top'), bottom: dimension('--chart-grid-bottom'), sliderHeight: dimension('--chart-slider-height') }
})
const option = computed<EChartsOption>(() => ({
  animation: false, aria: { enabled: true }, color: [color.value], textStyle: { fontFamily: font.value },
  tooltip: { trigger: 'axis', renderMode: 'richText' },
  grid: { left: layout.value.left, right: layout.value.right, top: layout.value.top, bottom: layout.value.bottom },
  xAxis: { type: 'time' }, yAxis: { type: 'value', name: props.series.identity.unit, scale: true },
  dataZoom: [{ type: 'inside' }, { type: 'slider', height: layout.value.sliderHeight }],
  series: [{ name: props.series.identity.name, type: 'line', connectNulls: false, smooth: false, showSymbol: true, data: metricChartPoints(props.series, props.aggregation, props.bucketSeconds) }],
}))
</script>
<template><VChart class="metric-chart" :option="option" :init-options="{ renderer: 'svg' }" autoresize /></template>
