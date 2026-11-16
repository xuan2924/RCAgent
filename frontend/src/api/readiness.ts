import { api, json } from './client'
import type { MetricKind } from './metrics'
export type ReadinessSignal = 'LOGS' | 'METRICS' | 'TRACES'
export interface ReadinessInput { signals: ReadinessSignal[]; metric: { name: string; kind: MetricKind } | null }
export type Availability = 'OBSERVED' | 'NOT_OBSERVED' | 'QUERY_FAILED' | 'NOT_CHECKED'
export interface ReadinessResult {
  state: 'WAITING' | 'OBSERVATIONS_AVAILABLE' | 'INSUFFICIENT_DATA' | 'QUERY_FAILED'
  target: ReadinessInput & { service: string; start: string; end: string }
  attempts: number; elapsedMillis: number; observations: Partial<Record<ReadinessSignal, Availability>>
  source: string; coverage: string; notice: string
}
export function checkReadiness(id: string, input: ReadinessInput, signal?: AbortSignal) {
  return api<ReadinessResult>(`/tasks/${encodeURIComponent(id)}/readiness`, { ...json(input), signal })
}
export function readinessLabel(state: string): string {
  return ({ WAITING: '等待观测', OBSERVATIONS_AVAILABLE: '已发现目标观测', INSUFFICIENT_DATA: '数据不足', QUERY_FAILED: '读取失败' } as Record<string, string>)[state] ?? '未知检查状态'
}
export function availabilityLabel(value: string): string {
  return ({ OBSERVED: '已有观测', NOT_OBSERVED: '尚未查到', QUERY_FAILED: '读取失败', NOT_CHECKED: '预算内未检查' } as Record<string, string>)[value] ?? '未知'
}
export function signalLabel(value: string): string {
  return ({ LOGS: '日志', METRICS: '指标', TRACES: 'Trace' } as Record<string, string>)[value] ?? value
}
