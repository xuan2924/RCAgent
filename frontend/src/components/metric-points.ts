import dayjs from 'dayjs'
import type { MetricSeries, MetricAggregation, MetricKind } from '../api/metrics'

export type CounterViewMode = 'RATE' | 'DELTA' | 'RAW'

export interface MetricKpiSummary {
  latest: number | null
  avg: number | null
  max: number | null
  p95: number | null
  delta: number | null
  deltaPct: number | null
  sampleCount: number
  resetCount: number
  effectiveUnit: string
}

export function metricChartPoints(
  series: MetricSeries,
  aggregation: MetricAggregation,
  bucketSeconds: number,
): [number, number | null][] {
  const points: [number, number | null][] = []
  let previous: number | undefined
  for (const point of series.points) {
    const time = dayjs(point.timestamp).valueOf()
    if (aggregation !== 'RAW' && previous !== undefined && time - previous > bucketSeconds * 1000)
      points.push([previous + bucketSeconds * 1000, null])
    points.push([time, point.value])
    previous = time
  }
  return points
}

export function transformMetricPoints(
  series: MetricSeries,
  aggregation: MetricAggregation,
  bucketSeconds: number,
  counterMode: CounterViewMode = 'RAW',
): { points: [number, number | null][]; resetCount: number; effectiveUnit: string } {
  const rawUnit = series.identity.unit || ''
  if (series.identity.kind !== 'COUNTER' || counterMode === 'RAW') {
    return {
      points: metricChartPoints(series, aggregation, bucketSeconds),
      resetCount: 0,
      effectiveUnit: rawUnit,
    }
  }

  const points: [number, number | null][] = []
  let prevTime: number | undefined
  let prevValue: number | undefined
  let resetCount = 0

  for (const point of series.points) {
    const time = dayjs(point.timestamp).valueOf()
    if (!Number.isFinite(time)) continue

    if (prevTime === undefined || prevValue === undefined) {
      prevTime = time
      prevValue = point.value
      continue
    }

    const dtSeconds = (time - prevTime) / 1000
    if (aggregation !== 'RAW' && time - prevTime > bucketSeconds * 1000) {
      points.push([prevTime + bucketSeconds * 1000, null])
    }

    const diff = point.value - prevValue
    if (diff < 0) {
      resetCount += 1
      points.push([time, null])
    } else if (counterMode === 'DELTA') {
      points.push([time, Math.round(diff * 1000) / 1000])
    } else if (dtSeconds > 0) {
      const rate = diff / dtSeconds
      points.push([time, Math.round(rate * 1000) / 1000])
    }

    prevTime = time
    prevValue = point.value
  }

  const effectiveUnit =
    counterMode === 'RATE'
      ? (rawUnit && rawUnit !== '1' ? `${rawUnit}/s` : '/s')
      : rawUnit

  return { points, resetCount, effectiveUnit }
}

export function computeMetricKpis(
  series: MetricSeries,
  aggregation: MetricAggregation,
  bucketSeconds: number,
  kind: MetricKind,
  counterMode: CounterViewMode = 'RAW',
): MetricKpiSummary {
  const mode = kind === 'COUNTER' ? counterMode : 'RAW'
  const { points, resetCount, effectiveUnit } = transformMetricPoints(series, aggregation, bucketSeconds, mode)
  const values = points.map(([, v]) => v).filter((v): v is number => v !== null && Number.isFinite(v))

  if (!values.length) {
    return {
      latest: null,
      avg: null,
      max: null,
      p95: null,
      delta: null,
      deltaPct: null,
      sampleCount: 0,
      resetCount,
      effectiveUnit,
    }
  }

  const latest = values[values.length - 1]!
  const first = values[0]!
  const sum = values.reduce((acc, v) => acc + v, 0)
  const avg = sum / values.length
  const max = Math.max(...values)
  const sorted = [...values].sort((a, b) => a - b)
  const p95Idx = Math.min(sorted.length - 1, Math.max(0, Math.ceil(sorted.length * 0.95) - 1))
  const p95 = sorted[p95Idx]!

  let delta: number | null = null
  let deltaPct: number | null = null
  if (kind === 'COUNTER' && mode === 'DELTA') {
    delta = sum
  } else if (values.length >= 2) {
    delta = latest - first
    deltaPct = first !== 0 ? (delta / Math.abs(first)) * 100 : null
  }

  return {
    latest,
    avg,
    max,
    p95,
    delta,
    deltaPct,
    sampleCount: values.length,
    resetCount,
    effectiveUnit,
  }
}

export function formatMetricNumber(value: number | null | undefined): string {
  if (value === null || value === undefined || !Number.isFinite(value)) return '-'
  if (value === 0) return '0'
  const abs = Math.abs(value)
  if (abs >= 10000) return value.toLocaleString('en-US', { maximumFractionDigits: 1 })
  if (abs >= 100) return String(Math.round(value * 10) / 10)
  if (abs >= 1) return String(Math.round(value * 100) / 100)
  return String(Math.round(value * 1000) / 1000)
}
