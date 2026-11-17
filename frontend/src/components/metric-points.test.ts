import { expect, it } from 'vitest'
import { computeMetricKpis, metricChartPoints, transformMetricPoints } from './metric-points'
import type { MetricSeries } from '../api/metrics'

const identity = { service: 'orders', instance: 'one', name: 'latency', kind: 'GAUGE' as const, unit: 'ms', labels: {} }

it('keeps a real zero and breaks missing buckets rather than filling zeros', () => {
  const series: MetricSeries = { identity, points: [{ timestamp: '1970-01-01T00:00:00Z', value: 0, sampleCount: 1, partial: false }, { timestamp: '1970-01-01T00:02:00Z', value: 4, sampleCount: 2, partial: false }] }
  expect(metricChartPoints(series, 'AVG', 60)).toEqual([[0, 0], [60000, null], [120000, 4]])
  expect(metricChartPoints(series, 'RAW', 60)).toEqual([[0, 0], [120000, 4]])
})

it('empty observations stay empty', () => {
  expect(metricChartPoints({ identity, points: [] }, 'AVG', 60)).toEqual([])
})

it('transforms COUNTER series into DELTA and RATE with counter-reset protection', () => {
  const counterSeries: MetricSeries = {
    identity: { service: 'gateway', instance: 'gw-1', name: 'http_requests_total', kind: 'COUNTER', unit: 'req', labels: {} },
    points: [
      { timestamp: '2026-01-01T00:00:00Z', value: 100, sampleCount: 1, partial: false },
      { timestamp: '2026-01-01T00:00:10Z', value: 150, sampleCount: 1, partial: false },
      { timestamp: '2026-01-01T00:00:20Z', value: 10, sampleCount: 1, partial: false },
      { timestamp: '2026-01-01T00:00:30Z', value: 30, sampleCount: 1, partial: false },
    ],
  }

  const delta = transformMetricPoints(counterSeries, 'RAW', 60, 'DELTA')
  expect(delta.resetCount).toBe(1)
  expect(delta.points.map(p => p[1])).toEqual([50, null, 20])

  const rate = transformMetricPoints(counterSeries, 'RAW', 60, 'RATE')
  expect(rate.effectiveUnit).toBe('req/s')
  expect(rate.points.map(p => p[1])).toEqual([5, null, 2])
})

it('computes KPI summary cards cleanly including valid zero', () => {
  const gaugeSeries: MetricSeries = {
    identity,
    points: [
      { timestamp: '2026-01-01T00:00:00Z', value: 0, sampleCount: 1, partial: false },
      { timestamp: '2026-01-01T00:01:00Z', value: 20, sampleCount: 1, partial: false },
      { timestamp: '2026-01-01T00:02:00Z', value: 40, sampleCount: 1, partial: false },
      { timestamp: '2026-01-01T00:03:00Z', value: 100, sampleCount: 1, partial: false },
    ],
  }

  const kpis = computeMetricKpis(gaugeSeries, 'RAW', 60, 'GAUGE', 'RAW')
  expect(kpis.latest).toBe(100)
  expect(kpis.avg).toBe(40)
  expect(kpis.max).toBe(100)
  expect(kpis.p95).toBe(100)
  expect(kpis.delta).toBe(100)
})
