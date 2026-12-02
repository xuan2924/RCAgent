import { api, queryParams } from './client'
import type { ServiceResolution } from './logs'
import { requireTraceId } from './trace-id'
export interface TraceCoverage { populationCoverage: 'UNKNOWN'; historicalPolicy: 'UNKNOWN'; samplingPossible: boolean; requestTotalsAvailable: boolean; notice: string }
export interface TraceSpan { traceId: string; spanId: string; parentSpanId: string | null; service: string; instance: string; name: string; kind: 'INTERNAL' | 'SERVER' | 'CLIENT' | 'PRODUCER' | 'CONSUMER'; start: string; end: string; status: 'UNSET' | 'OK' | 'ERROR'; statusMessage: string; attributes: Record<string, string> }
export interface TraceNode { span: TraceSpan; conflictingVariants: TraceSpan[]; depth: number; offsetMillis: number; durationMillis: number; warnings: string[] }
export interface TraceWindow { traceId: string; start: string; end: string }
export interface TraceView extends TraceWindow { traceCoverage?: TraceCoverage; state: 'NO_DATA' | 'READY'; completeness: 'UNKNOWN' | 'INCOMPLETE'; nodes: TraceNode[]; missingParentIds: string[]; warnings: string[]; truncated: boolean; source: string }
export interface TraceSearch { service: string; domain?: string; instance?: string; keyword?: string; start: string; end: string }
export interface TraceMatch { traceId: string; firstSeen: string; lastSeen: string; matchedSpanCount: number; matchedErrorCount: number }
export interface TraceMatches { traceCoverage?: TraceCoverage; traces: TraceMatch[]; truncated: boolean; state: 'NO_DATA' | 'READY'; start: string; end: string; source: string; resolution?: ServiceResolution }
export function queryTraces(query: TraceSearch): Promise<TraceMatches> { return api(`/traces?${queryParams(query)}`) }
export function queryTrace(query: TraceWindow): Promise<TraceView> {
  requireTraceId(query.traceId)
  const { traceId, ...window } = query
  return api(`/traces/${encodeURIComponent(traceId)}?${queryParams(window)}`)
}
const warnings: Record<string, string> = { MISSING_PARENT: '当前结果未包含父 Span', CYCLE: '父关系存在环，未连接异常边', CONFLICTING_SPAN_ID: '相同 Span ID 存在冲突版本', AMBIGUOUS_PARENT: '父 Span 身份存在冲突', MULTIPLE_ROOTS: '存在多个未连接的根', TRUNCATED: '结果已截断', TIMING_OUTSIDE_PARENT: '时间超出父 Span，可能存在异步执行或时钟偏差' }
export function traceWarning(code: string): string { return warnings[code] ?? '其他链路数据异常' }
