import { api, queryParams } from '../../shared/api/client'
import type { components } from '../../shared/api/generated/schema'

export type AlertStatus = 'FIRING' | 'RESOLVED'
export type AlertSummary = components['schemas']['AlertView']
export type AlertPage = components['schemas']['AlertPageAlertView']
export type AlertEventPage = components['schemas']['AlertPageAlertEventView']
export type AlertDetail = components['schemas']['AlertDetail']
export type AlertEvent = components['schemas']['AlertEventView']

/** Request filters (frontend input, not a response contract). */
export interface AlertSearch { service?: string; status?: AlertStatus; before?: string }

export const alerts = {
  list: (query: AlertSearch, signal?: AbortSignal) => api<AlertPage>(`/alerts?${queryParams(query)}`, { signal }),
  get: (id: string, signal?: AbortSignal) => api<AlertDetail>(`/alerts/${encodeURIComponent(id)}`, { signal }),
  events: (id: string, before?: string, signal?: AbortSignal) => api<AlertEventPage>(`/alerts/${encodeURIComponent(id)}/events?${queryParams({ before })}`, { signal }),
}

export function alertStatusLabel(status: string): string {
  return ({ FIRING: '触发通知', RESOLVED: '恢复通知' } as Record<string, string>)[status] ?? '未知通知状态'
}
