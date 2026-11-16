import { api, queryParams } from './client'
export type AlertStatus = 'FIRING' | 'RESOLVED'
export interface AlertSummary {
  id: string; source: string; service: string | null; name: string | null; status: AlertStatus
  startsAt: string; endsAt: string | null; createdAt: string; lastReceivedAt: string
  taskId: string | null; taskStatus: string | null
}
export interface AlertPage<T> { items: T[]; hasMore: boolean; nextCursor: string | null }
export interface AlertDetail { alert: AlertSummary; labels: Record<string, string> }
export interface AlertEvent {
  id: string; alertId: string; groupId: string; status: AlertStatus; startsAt: string; endsAt: string | null
  annotations: Record<string, string>; groupKey: string; receiver: string
  firstReceivedAt: string; lastReceivedAt: string; deliveries: number; truncatedAlerts: number
}
export interface AlertSearch { service?: string; status?: AlertStatus; before?: string }
export const alerts = {
  list: (query: AlertSearch, signal?: AbortSignal) => api<AlertPage<AlertSummary>>(`/alerts?${queryParams(query)}`, { signal }),
  get: (id: string, signal?: AbortSignal) => api<AlertDetail>(`/alerts/${encodeURIComponent(id)}`, { signal }),
  events: (id: string, before?: string, signal?: AbortSignal) => api<AlertPage<AlertEvent>>(`/alerts/${encodeURIComponent(id)}/events?${queryParams({ before })}`, { signal }),
}
export function alertStatusLabel(status: AlertStatus): string {
  return ({ FIRING: '触发通知', RESOLVED: '恢复通知' } as Record<string, string>)[status] ?? '未知通知状态'
}
