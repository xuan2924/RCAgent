import { expect, it } from 'vitest'
import { metricChartPoints } from './metric-points'
import type { MetricSeries } from '../api/metrics'
const identity = { service: 'orders', instance: 'one', name: 'latency', kind: 'GAUGE' as const, unit: 'ms', labels: {} }
it('keeps a real zero and breaks missing buckets rather than filling zeros', () => {
  const series: MetricSeries = { identity, points: [{ timestamp: '1970-01-01T00:00:00Z', value: 0, sampleCount: 1, partial: false }, { timestamp: '1970-01-01T00:02:00Z', value: 4, sampleCount: 2, partial: false }] }
  expect(metricChartPoints(series, 'AVG', 60)).toEqual([[0, 0], [60000, null], [120000, 4]])
  expect(metricChartPoints(series, 'RAW', 60)).toEqual([[0, 0], [120000, 4]])
})
it('empty observations stay empty', () => { expect(metricChartPoints({ identity, points: [] }, 'AVG', 60)).toEqual([]) })
