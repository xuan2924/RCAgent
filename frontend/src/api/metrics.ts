import { api } from './client'
export type MetricKind = 'GAUGE' | 'COUNTER'
export type MetricAggregation = 'RAW' | 'AVG' | 'MIN' | 'MAX' | 'LAST'
export interface MetricIdentity { service: string; instance: string; name: string; kind: MetricKind; unit: string; labels: Record<string, string> }
export interface MetricPoint { timestamp: string; value: number; sampleCount: number; partial: boolean }
export interface MetricSeries { identity: MetricIdentity; points: MetricPoint[] }
export interface MetricResult { series: MetricSeries[]; truncated: boolean; state: 'NO_DATA' | 'READY'; start: string; end: string; aggregation: MetricAggregation; bucketSeconds: number }
export interface MetricQuery { service: string; name: string; kind: MetricKind; instance?: string; start: string; end: string; aggregation: MetricAggregation; bucketSeconds: number }
export function queryMetrics(query: MetricQuery): Promise<MetricResult> {
  const params = new URLSearchParams()
  for (const [key, value] of Object.entries(query)) if (value !== undefined && value !== '') params.set(key, String(value))
  return api<MetricResult>(`/metrics?${params}`)
}
