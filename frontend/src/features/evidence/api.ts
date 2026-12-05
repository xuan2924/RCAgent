import { api, queryParams } from '../../shared/api/client'
import { validateOptionalTraceId } from '../../shared/observability/trace-id'
import type { components } from '../../shared/api/generated/schema'
import type { MetricKind } from '../metrics/api'

type Schemas = components['schemas']
/** GET /api/correlation 响应；日志行为后端解析后的 LogView。 */
export type CorrelationResult = Schemas['CorrelationResult']
export type CorrelationRelation = Schemas['CorrelationContextLog']['relation']
/** GET /api/topology 响应。 */
export type ServiceTopology = Schemas['ServiceTopology']
export type ServiceNode = Schemas['ServiceNode']
export type ServiceEdge = Schemas['ServiceEdge']

/** 请求参数（前端查询输入，非响应契约）。 */
export interface EvidenceScope { service: string; instance?: string; start: string; end: string }
export interface CorrelationQuery extends EvidenceScope { traceId?: string | null; metricName?: string; metricKind: MetricKind }

export function queryCorrelation(query: CorrelationQuery, signal?: AbortSignal): Promise<CorrelationResult> { validateOptionalTraceId(query.traceId); return api<CorrelationResult>(`/correlation?${queryParams(query)}`, { signal }) }
export function queryTopology(query: EvidenceScope, signal?: AbortSignal): Promise<ServiceTopology> { return api<ServiceTopology>(`/topology?${queryParams(query)}`, { signal }) }
export const relationLabels: Record<CorrelationRelation, string> = { INVALID_TRACE_ID: '标识无效，未建立关联', UNLINKED: '未关联：无 Trace ID', TRACE_ID: '同一 Trace ID', OTHER_TRACE: '其他 Trace，仅时间上下文', HAS_TRACE_ID: '有 Trace ID，未指定关联目标' }
