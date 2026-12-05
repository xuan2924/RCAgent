import { api, queryParams } from '../../shared/api/client'
import type { components } from '../../shared/api/generated/schema'

type Schemas = components['schemas']
export type MetricIdentity = Schemas['MetricIdentity']
export type MetricKind = MetricIdentity['kind']
export type MetricPoint = Schemas['MetricPoint']
export type MetricSeries = Schemas['MetricSeries']
/** 指标查询结果（关联接口内嵌使用，不含别名解析）。 */
export type MetricResult = Schemas['MetricResult']
export type MetricAggregation = MetricResult['aggregation']
/** GET /api/metrics 响应：查询结果加服务别名解析。 */
export type MetricsQueryResult = Schemas['MetricsQueryResolvedView']

/** 请求参数（前端查询输入，非响应契约）。 */
export interface MetricQuery { service: string; domain?: string; name: string; kind: MetricKind; instance?: string; labelKey?: string; labelValue?: string; start: string; end: string; aggregation: MetricAggregation; bucketSeconds: number }

export function queryMetrics(query: MetricQuery, signal?: AbortSignal): Promise<MetricsQueryResult> {
  return api<MetricsQueryResult>(`/metrics?${queryParams(query)}`, { signal })
}
