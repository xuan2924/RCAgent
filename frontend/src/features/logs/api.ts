import { api, queryParams } from '../../shared/api/client'
import { validateOptionalTraceId } from '../../shared/observability/trace-id'
import type { components } from '../../shared/api/generated/schema'

type Schemas = components['schemas']
export type ServiceResolution = Schemas['ServiceAliasResolution']
export type LogField = Schemas['Field']
/** 后端 LogView DTO：message 为原始存储文本，body/attributes/protocol 由后端解析。 */
export type LogView = Schemas['LogView']
/** GET /api/logs 响应。 */
export type LogsPage = Schemas['LogsResolvedView']

/** 请求参数（前端查询输入，非响应契约）。 */
export interface LogQuery { service: string; domain?: string; instance?: string; start: string; end: string; keyword?: string; severity?: string; traceId?: string | null; offset: number }

export function queryLogs(query: LogQuery, signal?: AbortSignal): Promise<LogsPage> {
  validateOptionalTraceId(query.traceId)
  return api<LogsPage>(`/logs?${queryParams(query)}`, { signal })
}
