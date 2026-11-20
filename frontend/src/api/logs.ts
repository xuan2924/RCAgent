import { api, queryParams } from './client'
import { validateOptionalTraceId } from './trace-id'
export interface LogEntry { eventId: string; timestamp: string; service: string; instance: string; severity: string; message: string; traceId: string | null; spanId: string | null }
export interface LogQuery { service: string; instance?: string; start: string; end: string; keyword?: string; severity?: string; traceId?: string | null; offset: number }
export interface LogPage { rows: LogEntry[]; hasMore: boolean; nextOffset: number | null; state: 'NO_DATA' | 'READY' }
export function queryLogs(query: LogQuery): Promise<LogPage> {
  validateOptionalTraceId(query.traceId)
  return api<LogPage>(`/logs?${queryParams(query)}`)
}
