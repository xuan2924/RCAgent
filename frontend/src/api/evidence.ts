import { api, queryParams } from './client'
import { validateOptionalTraceId } from './trace-id'
import type { LogEntry, LogPage } from './logs'
import type { MetricKind, MetricResult } from './metrics'
import type { TraceCoverage } from './traces'
export interface EvidenceScope { service: string; instance?: string; start: string; end: string }
export interface CorrelationQuery extends EvidenceScope { traceId?: string | null; metricName?: string; metricKind: MetricKind }
export interface CorrelationResult {
  linkedLogs: { method: 'TRACE_ID'; state: 'NOT_REQUESTED' | 'NO_DATA' | 'READY'; page: LogPage | null }
  timeContext: { entry: LogEntry; relation: 'UNLINKED' | 'INVALID_TRACE_ID' | 'TRACE_ID' | 'OTHER_TRACE' | 'HAS_TRACE_ID' }[]
  timeContextState: 'NO_DATA' | 'READY'; contextTruncated: boolean
  metrics: { method: 'SERVICE_INSTANCE_TIME'; state: 'NOT_REQUESTED' | 'NO_DATA' | 'READY'; result: MetricResult | null }
  start: string; end: string; source: string; consistency: 'INDEPENDENT_QUERIES'
}
export interface ServiceNode { service: string; instances: string[]; observedSpans: number; errorSpans: number; conflictingSpans: number }
export interface ServiceEdge { source: string; target: string; observedRelations: number; errorRelations: number; examples: { traceId: string; parentSpanId: string; spanId: string }[]; examplesTruncated: boolean }
export interface ServiceTopology { traceCoverage?: TraceCoverage; nodes: ServiceNode[]; edges: ServiceEdge[]; issues: { traceId: string; warnings: string[]; missingParentIds: string[] }[]; restrictions: string[]; candidateTraceIds: string[]; truncated: boolean; completeness: 'UNKNOWN' | 'INCOMPLETE'; state: 'NO_DATA' | 'READY'; start: string; end: string; source: string }
export function queryCorrelation(query: CorrelationQuery): Promise<CorrelationResult> { validateOptionalTraceId(query.traceId); return api(`/correlation?${queryParams(query)}`) }
export function queryTopology(query: EvidenceScope): Promise<ServiceTopology> { return api(`/topology?${queryParams(query)}`) }
export const relationLabels = { INVALID_TRACE_ID: '标识无效，未建立关联', UNLINKED: '未关联：无 Trace ID', TRACE_ID: '同一 Trace ID', OTHER_TRACE: '其他 Trace，仅时间上下文', HAS_TRACE_ID: '有 Trace ID，未指定关联目标' }
