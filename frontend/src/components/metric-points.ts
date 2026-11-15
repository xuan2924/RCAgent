import type { MetricSeries, MetricAggregation } from '../api/metrics'
export function metricChartPoints(series: MetricSeries, aggregation: MetricAggregation, bucketSeconds: number): [number, number | null][] {
  const points: [number, number | null][] = []
  let previous: number | undefined
  for (const point of series.points) {
    const time = Date.parse(point.timestamp)
    if (aggregation !== 'RAW' && previous !== undefined && time - previous > bucketSeconds * 1000)
      points.push([previous + bucketSeconds * 1000, null])
    points.push([time, point.value])
    previous = time
  }
  return points
}
