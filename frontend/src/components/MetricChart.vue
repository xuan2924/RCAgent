<script setup lang="ts">
import { computed } from 'vue'
import { useChartTheme } from './chart-theme'
import { use } from 'echarts/core'
import { SVGRenderer } from 'echarts/renderers'
import { LineChart } from 'echarts/charts'
import { GridComponent, TooltipComponent, DataZoomComponent, LegendComponent, AriaComponent } from 'echarts/components'
import type { EChartsOption } from 'echarts'
import VChart from 'vue-echarts'
import type { MetricSeries, MetricAggregation } from '../api/metrics'
import { transformMetricPoints, type CounterViewMode } from './metric-points'

use([SVGRenderer, LineChart, GridComponent, TooltipComponent, DataZoomComponent, LegendComponent, AriaComponent])

const props = withDefaults(
  defineProps<{
    series: MetricSeries
    aggregation: MetricAggregation
    bucketSeconds: number
    counterMode?: CounterViewMode
    compareSeries?: MetricSeries[]
  }>(),
  {
    counterMode: 'RAW',
    compareSeries: undefined,
  },
)

const theme = useChartTheme()
const canAutoResize = typeof ResizeObserver !== 'undefined'

const activeSeriesList = computed(() => {
  if (props.compareSeries && props.compareSeries.length > 1) {
    return props.compareSeries.slice(0, 5)
  }
  return [props.series]
})

function labelSummary(s: MetricSeries, idx: number): string {
  const tags = Object.entries(s.identity.labels)
    .slice(0, 2)
    .map(([k, v]) => `${k}=${v}`)
    .join(', ')
  const inst = s.identity.instance || `序列${idx + 1}`
  return tags ? `${inst} (${tags})` : inst
}

const effectiveUnit = computed(() => {
  const transformed = transformMetricPoints(props.series, props.aggregation, props.bucketSeconds, props.counterMode)
  return transformed.effectiveUnit
})

const palette = computed(() => {
  const styles = typeof document !== 'undefined' ? getComputedStyle(document.documentElement) : null
  const get = (name: string, fallback: string) => styles?.getPropertyValue(name).trim() || fallback
  return [
    theme.value.primary,
    get('--color-series-2', theme.value.success),
    get('--color-series-3', theme.value.primary),
    get('--color-series-4', theme.value.warning),
    get('--color-series-5', theme.value.danger),
  ]
})

const option = computed<EChartsOption>(() => {
  const multi = activeSeriesList.value.length > 1
  return {
    animation: false,
    aria: { enabled: true },
    color: palette.value,
    textStyle: { fontFamily: theme.value.font, color: theme.value.secondary, fontSize: 11 },
    tooltip: { trigger: 'axis', renderMode: 'richText' },
    legend: multi
      ? { top: 2, type: 'scroll', textStyle: { fontSize: 11, color: theme.value.secondary } }
      : undefined,
    grid: {
      left: theme.value.left,
      right: theme.value.right,
      top: multi ? 34 : theme.value.top,
      bottom: theme.value.bottom,
    },
    xAxis: {
      type: 'time',
      axisLine: { lineStyle: { color: theme.value.border } },
      splitLine: { show: false },
    },
    yAxis: {
      type: 'value',
      name: effectiveUnit.value,
      scale: true,
      splitLine: { lineStyle: { type: 'dashed', color: theme.value.border } },
    },
    dataZoom: [{ type: 'inside' }, { type: 'slider', height: theme.value.sliderSize }],
    series: activeSeriesList.value.map((s, idx) => ({
      name: multi ? labelSummary(s, idx) : s.identity.name,
      type: 'line',
      connectNulls: false,
      smooth: false,
      showSymbol: !multi,
      symbolSize: 5,
      lineStyle: { width: 2 },
      areaStyle: multi ? undefined : { opacity: 0.1 },
      data: transformMetricPoints(s, props.aggregation, props.bucketSeconds, props.counterMode).points,
    })),
  }
})
</script>
<template>
  <VChart
    data-chart
    class="h-[var(--chart-height)] w-full bg-surface border border-border rounded-lg p-2"
    :option="option"
    :init-options="{ renderer: 'svg' }"
    :autoresize="canAutoResize"
  />
</template>
