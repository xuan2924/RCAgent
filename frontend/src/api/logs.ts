import { api } from './client'
export interface LogEntry { eventId: string; timestamp: string; service: string; instance: string; severity: string; message: string; traceId: string | null; spanId: string | null }
export interface LogQuery { service: string; instance?: string; start: string; end: string; keyword?: string; traceId?: string; offset: number }
export interface LogPage { rows: LogEntry[]; hasMore: boolean; nextOffset: number | null; state: 'NO_DATA' | 'READY' }
export function queryLogs(query: LogQuery): Promise<LogPage> {
  const params = new URLSearchParams()
  for (const [key, value] of Object.entries(query)) if (value !== undefined && value !== '') params.set(key, String(value))
  return api<LogPage>(`/logs?${params}`)
}
