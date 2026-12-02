import { api, queryParams } from './client'
import { validateOptionalTraceId } from './trace-id'
import type { components } from './generated/schema'
export type ServiceResolution = components['schemas']['Resolution']
export type LogField = components['schemas']['Field']
/** 后端 LogView DTO：message 为原始存储文本，body/attributes/protocol 由后端解析。 */
export interface LogEntry {
  eventId: string
  timestamp: string
  service: string
  instance: string
  severity: string
  message: string
  body: string
  attributes: LogField[]
  protocol: LogField[]
  structured: boolean
  traceId: string | null
  spanId: string | null
}
export interface LogQuery { service: string; domain?: string; instance?: string; start: string; end: string; keyword?: string; severity?: string; traceId?: string | null; offset: number }
export interface LogPage { rows: LogEntry[]; hasMore: boolean; nextOffset: number | null; state: 'NO_DATA' | 'READY'; resolution?: ServiceResolution }
export function queryLogs(query: LogQuery): Promise<LogPage> {
  validateOptionalTraceId(query.traceId)
  return api<LogPage>(`/logs?${queryParams(query)}`)
}
