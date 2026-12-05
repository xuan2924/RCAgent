import { api, queryParams } from '../../shared/api/client'
import { requireTraceId } from '../../shared/observability/trace-id'
import type { components } from '../../shared/api/generated/schema'

type Schemas = components['schemas']
export type TraceCoverage = Schemas['TraceCoverage']
export type TraceSpan = Schemas['TraceSpan']
export type TraceNode = Schemas['TraceNode']
/** GET /api/traces/{traceId} 响应。 */
export type TraceView = Schemas['TraceView']
export type TraceMatch = Schemas['TraceMatch']
/** GET /api/traces 响应：搜索结果加服务别名解析。 */
export type TraceMatches = Schemas['TracesSearchResolvedView']

/** 请求参数（前端查询输入，非响应契约）。 */
export interface TraceWindow { traceId: string; start: string; end: string }
export interface TraceSearch { service: string; domain?: string; instance?: string; keyword?: string; start: string; end: string }

export function queryTraces(query: TraceSearch, signal?: AbortSignal): Promise<TraceMatches> { return api<TraceMatches>(`/traces?${queryParams(query)}`, { signal }) }
export function queryTrace(query: TraceWindow, signal?: AbortSignal): Promise<TraceView> {
  requireTraceId(query.traceId)
  const { traceId, ...window } = query
  return api<TraceView>(`/traces/${encodeURIComponent(traceId)}?${queryParams(window)}`, { signal })
}
const warnings: Record<string, string> = { MISSING_PARENT: '当前结果未包含父 Span', CYCLE: '父关系存在环，未连接异常边', CONFLICTING_SPAN_ID: '相同 Span ID 存在冲突版本', AMBIGUOUS_PARENT: '父 Span 身份存在冲突', MULTIPLE_ROOTS: '存在多个未连接的根', TRUNCATED: '结果已截断', TIMING_OUTSIDE_PARENT: '时间超出父 Span，可能存在异步执行或时钟偏差' }
export function traceWarning(code: string): string { return warnings[code] ?? '其他链路数据异常' }
