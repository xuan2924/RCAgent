import { parseLogPayload, tryParseJsonRecursive, type ParsedLogPayload } from './log-parser'
import { describeKnowledgeDegraded } from './error-catalog'
import { enrichTraceMatches, type EnrichedTraceMatch } from './trace-parser'
import type { Evidence } from '../api/agent'
import type { LogEntry, LogField } from '../api/logs'
import type { DiscoveredMetric } from '../api/discovery'
import type { MetricSeries } from '../api/metrics'
import type { ServiceEdge, ServiceNode } from '../api/evidence'
import type { TraceMatch } from '../api/traces'

export interface EvidenceBase {
  id: string
  source: string
  sourceLabel: string
  hasObservations: boolean
  rawParsed: unknown | null
  scope?: Evidence['scope']
  rawText: string
  navigation: { path: string; query: Record<string, string> } | null
}

export interface ParsedKnowledgeEvidence extends EvidenceBase {
  kind: 'KNOWLEDGE'
  mode: string
  modeLabel: string
  query: string
  indexCoverage: string
  degradedReason: string | null
  degradedText: string
  hasMore: boolean
  matches: {
    id: string
    title: string
    version: number
    source: string
    content: string
    score: number
    scoreMeaning: string
  }[]
}

export interface ParsedLogsEvidence extends EvidenceBase {
  kind: 'LOGS'
  service: string
  keyword: string
  ingestion: string
  queryState: string
  truncated: boolean
  rows: { entry: LogEntry; parsed: ParsedLogPayload }[]
}

export interface ParsedMetricListEvidence extends EvidenceBase {
  kind: 'LIST_METRICS'
  service: string
  ingestion: string
  truncated: boolean
  metrics: DiscoveredMetric[]
}

export interface ParsedMetricQueryEvidence extends EvidenceBase {
  kind: 'QUERY_METRICS'
  service: string
  ingestion: string
  sourceTruncated: boolean
  agentViewTruncated: boolean
  series: {
    identity: MetricSeries['identity']
    pointCount: number
    totalPoints: number
    pointsTruncated: boolean
    latest: number | null
    min: number | null
    max: number | null
  }[]
}

export interface ParsedTraceSearchEvidence extends EvidenceBase {
  kind: 'SEARCH_TRACES'
  service: string
  ingestion: string
  truncated: boolean
  traces: EnrichedTraceMatch[]
}

export interface ParsedTraceDetailEvidence extends EvidenceBase {
  kind: 'GET_TRACE'
  traceId: string
  completeness: string
  spanCount: number
  errorCount: number
  warnings: string[]
  services: string[]
}

export interface ParsedTopologyEvidence extends EvidenceBase {
  kind: 'TOPOLOGY'
  service: string
  completeness: string
  nodes: ServiceNode[]
  edges: ServiceEdge[]
}

export interface ParsedGenericEvidence extends EvidenceBase {
  kind: 'GENERIC' | 'LOG_PATTERNS' | 'METRIC_BASELINE' | 'HISTOGRAM_QUANTILES'
  summaryPairs: { key: string; value: string }[]
}

export type ParsedEvidence =
  | ParsedKnowledgeEvidence
  | ParsedLogsEvidence
  | ParsedMetricListEvidence
  | ParsedMetricQueryEvidence
  | ParsedTraceSearchEvidence
  | ParsedTraceDetailEvidence
  | ParsedTopologyEvidence
  | ParsedGenericEvidence

const SOURCE_LABELS: Record<string, string> = {
  CLICKHOUSE_LOGS: '日志检索',
  CLICKHOUSE_LOG_PATTERNS: '日志模式聚类',
  CLICKHOUSE_LIST_METRICS: '指标枚举',
  CLICKHOUSE_METRICS: '指标时序',
  CLICKHOUSE_QUERY_METRICS: '指标时序',
  CLICKHOUSE_METRIC_BASELINE: '指标基线对比',
  CLICKHOUSE_HISTOGRAM_QUANTILES: '直方图分位数',
  CLICKHOUSE_SEARCH_TRACES: '调用链检索',
  CLICKHOUSE_TRACE: '调用链瀑布图',
  CLICKHOUSE_GET_TRACE: '调用链瀑布图',
  CLICKHOUSE_TOPOLOGY: '服务拓扑',
  CLICKHOUSE_QUERY_TOPOLOGY: '服务拓扑',
  KNOWLEDGE: '知识库匹配',
  KNOWLEDGE_HYBRID: '知识库匹配',
  KNOWLEDGE_KEYWORD: '知识库匹配',
  TASK_ATTACHMENT: '任务附件',
  ROLE_SUMMARIES: '子角色摘要',
}

export function humanSourceLabel(source: string): string {
  return SOURCE_LABELS[source] ?? source
}

function asObj(val: unknown): Record<string, unknown> | null {
  return val !== null && typeof val === 'object' && !Array.isArray(val) ? (val as Record<string, unknown>) : null
}

function asStr(val: unknown, fallback = ''): string {
  return typeof val === 'string' ? val : fallback
}

function asNum(val: unknown, fallback = 0): number {
  return typeof val === 'number' && Number.isFinite(val) ? val : fallback
}

function extractNav(obj: Record<string, unknown> | null): { path: string; query: Record<string, string> } | null {
  const nav = asObj(obj?.navigation)
  if (!nav) return null
  const path = asStr(nav.path)
  if (!['/logs', '/metrics', '/traces', '/evidence'].includes(path)) return null
  const qObj = asObj(nav.query)
  if (!qObj) return null
  const query: Record<string, string> = {}
  for (const key of ['service', 'start', 'end', 'traceId', 'metricName', 'metricKind', 'keyword', 'instance', 'severity', 'labelKey', 'labelValue']) {
    if (typeof qObj[key] === 'string' && (qObj[key] as string).length <= 256) {
      query[key] = qObj[key] as string
    }
  }
  if (!query.start || !query.end) return null
  return { path, query }
}

/** Single production whitelist validator for evidence navigation payloads. */
export function evidenceNavigation(content: string): { path: string; query: Record<string, string> } | null {
  return extractNav(asObj(tryParseJsonRecursive(content)))
}

export function parseEvidenceItem(item: Evidence): ParsedEvidence {
  const parsed = tryParseJsonRecursive(item.content)
  const obj = asObj(parsed)
  const base: EvidenceBase = {
    id: item.id,
    source: item.source,
    sourceLabel: humanSourceLabel(item.source),
    hasObservations: item.hasObservations,
    rawParsed: parsed,
    rawText: item.content,
    scope: item.scope ?? asObj(obj?.scope),
    navigation: extractNav(obj),
  }

  if (!obj) {
    return { ...base, kind: 'GENERIC', summaryPairs: [] }
  }

  if (item.source.startsWith('KNOWLEDGE')) {
    const mode = asStr(obj.mode, 'KEYWORD')
    const degradedReason = typeof obj.degradedReason === 'string' ? obj.degradedReason : null
    const rawMatches = Array.isArray(obj.matches) ? obj.matches : []
    return {
      ...base,
      kind: 'KNOWLEDGE',
      mode,
      modeLabel: mode === 'HYBRID_RRF' ? '语义 + 关键词混合检索' : '关键词检索',
      query: asStr(obj.query),
      indexCoverage: asStr(obj.indexCoverage, 'UNKNOWN'),
      degradedReason,
      degradedText: describeKnowledgeDegraded(degradedReason),
      hasMore: Boolean(obj.hasMore),
      matches: rawMatches
        .map(asObj)
        .filter((m): m is Record<string, unknown> => m !== null)
        .map(m => ({
          id: asStr(m.id),
          title: asStr(m.title, '未命名知识条目'),
          version: asNum(m.version, 1),
          source: asStr(m.source),
          content: asStr(m.content),
          score: asNum(m.score, 0),
          scoreMeaning: asStr(m.scoreMeaning),
        })),
    }
  }

  if (item.source === 'CLICKHOUSE_LOG_PATTERNS') {
    return { ...base, kind: 'LOG_PATTERNS', summaryPairs: (Array.isArray(obj.patterns) ? obj.patterns : []).map((p, i) => ({ key: `模式 ${i + 1}`, value: `${asStr(p.pattern)} · ${asNum(p.count)} 条 · ${asStr(p.example)}` })) }
  }
  if (item.source === 'CLICKHOUSE_METRIC_BASELINE') {
    const data = asObj(obj.observations)
    return { ...base, kind: 'METRIC_BASELINE', summaryPairs: [{ key: '当前窗', value: JSON.stringify(data?.current ?? []) }, { key: '前置基线窗', value: JSON.stringify(data?.baseline ?? []) }] }
  }
  if (item.source === 'CLICKHOUSE_HISTOGRAM_QUANTILES') {
    return { ...base, kind: 'HISTOGRAM_QUANTILES', summaryPairs: (Array.isArray(obj.observations) ? obj.observations : []).map((q, i) => ({ key: `序列 ${i + 1}`, value: `P50 ${q.p50 ?? '-'} · P95 ${q.p95 ?? '-'} · P99 ${q.p99 ?? '-'}` })) }
  }
  if (item.source === 'CLICKHOUSE_LOGS') {
    const toLogFields = (value: unknown): LogField[] =>
      Array.isArray(value)
        ? value
            .map(asObj)
            .filter((f): f is Record<string, unknown> => f !== null)
            .map(f => ({ key: asStr(f.key), value: asStr(f.value), empty: f.empty === true }))
        : []
    // 兼容旧版证据：当时只存了 message，没有后端解析出的 body/attributes/protocol。
    const envelopeKeys = new Set(['body', 'attributes', 'scope', 'scopeVersion', 'scopeAttributes', 'scopeSchemaUrl', 'eventName', 'flags', 'eventTimeUnixNano', 'observedTimeUnixNano', 'timestampBasis', 'severityText', 'droppedAttributes'])
    const flattenLegacy = (out: LogField[], prefix: string, value: unknown): void => {
      const nested = asObj(value)
      if (nested) {
        for (const [k, v] of Object.entries(nested)) flattenLegacy(out, prefix ? `${prefix}.${k}` : k, v)
        return
      }
      if (!prefix || value === null || value === undefined || value === '') return
      out.push({ key: prefix, value: typeof value === 'string' ? value : JSON.stringify(value), empty: false })
    }
    const legacyLogView = (message: string): { body: string; attributes: LogField[]; protocol: LogField[]; structured: boolean } => {
      const parsed = tryParseJsonRecursive(message)
      const node = asObj(parsed)
      if (!node) return { body: typeof parsed === 'string' ? parsed : message, attributes: [], protocol: [], structured: false }
      const envelope = 'body' in node || 'attributes' in node || 'eventTimeUnixNano' in node || 'timestampBasis' in node
      const attributes: LogField[] = []
      const protocol: LogField[] = []
      for (const [key, value] of Object.entries(node)) {
        if (envelope) {
          if (key === 'body') continue
          if (key === 'attributes' || key === 'scopeAttributes') { flattenLegacy(attributes, key === 'attributes' ? '' : key, value); continue }
          if (envelopeKeys.has(key)) {
            const text = typeof value === 'string' ? value : JSON.stringify(value ?? '')
            protocol.push({ key, value: text, empty: value === null || value === undefined || value === '' || value === 0 })
            continue
          }
        } else if (key === 'body' || key === 'message' || key === 'msg') {
          continue
        }
        flattenLegacy(attributes, key, value)
      }
      let body = ''
      for (const key of ['body', 'message', 'msg', 'error', 'err', 'detail', 'summary']) {
        const value = node[key]
        if (typeof value === 'string' && value.trim()) { body = value; break }
        if (asObj(value)) { body = JSON.stringify(value); break }
      }
      return { body: body || message, attributes, protocol, structured: true }
    }
    const rawRows = Array.isArray(obj.rows) ? obj.rows : []
    const rows = rawRows
      .map(asObj)
      .filter((r): r is Record<string, unknown> => r !== null)
      .map(r => {
        const isLegacy = typeof r.body !== 'string'
        const legacy = isLegacy ? legacyLogView(asStr(r.message)) : null
        const entry: LogEntry = {
          eventId: asStr(r.eventId),
          timestamp: asStr(r.timestamp),
          service: asStr(r.service, asStr(obj.service)),
          instance: asStr(r.instance),
          severity: asStr(r.severity, 'INFO'),
          message: asStr(r.message),
          body: legacy ? legacy.body : asStr(r.body),
          attributes: legacy ? legacy.attributes : toLogFields(r.attributes),
          protocol: legacy ? legacy.protocol : toLogFields(r.protocol),
          structured: legacy ? legacy.structured : r.structured === true,
          traceId: typeof r.traceId === 'string' ? r.traceId : null,
          spanId: typeof r.spanId === 'string' ? r.spanId : null,
        }
        return { entry, parsed: parseLogPayload(entry) }
      })
    return {
      ...base,
      kind: 'LOGS',
      service: asStr(obj.service),
      keyword: asStr(obj.keyword),
      ingestion: asStr(obj.ingestion),
      queryState: asStr(obj.queryState),
      truncated: Boolean(obj.truncated),
      rows,
    }
  }

  const obs = asObj(obj.observations) ?? obj

  if (item.source === 'CLICKHOUSE_LIST_METRICS') {
    const rawMetrics = Array.isArray(obs.metrics) ? obs.metrics : []
    const metrics: DiscoveredMetric[] = rawMetrics
      .map(asObj)
      .filter((m): m is Record<string, unknown> => m !== null)
      .map(m => ({
        name: asStr(m.name),
        kind: asStr(m.kind) === 'COUNTER' ? 'COUNTER' : 'GAUGE',
        unit: asStr(m.unit),
        labelKeys: Array.isArray(m.labelKeys) ? m.labelKeys.map(v => String(v)) : [],
        labelsTruncated: Boolean(m.labelsTruncated),
      }))
    return {
      ...base,
      kind: 'LIST_METRICS',
      service: asStr(obj.service),
      ingestion: asStr(obj.ingestion),
      truncated: Boolean(obs.truncated),
      metrics,
    }
  }

  if (item.source === 'CLICKHOUSE_QUERY_METRICS' || item.source === 'CLICKHOUSE_METRICS') {
    const rawSeries = Array.isArray(obs.series) ? obs.series : []
    const series = rawSeries
      .map(asObj)
      .filter((s): s is Record<string, unknown> => s !== null)
      .map(s => {
        const idObj = asObj(s.identity)
        const points = Array.isArray(s.points)
          ? s.points.map(asObj).filter((p): p is Record<string, unknown> => p !== null).map(p => asNum(p.value, NaN)).filter(Number.isFinite)
          : []
        const labelsObj = asObj(idObj?.labels) ?? {}
        const labels: Record<string, string> = {}
        for (const [k, v] of Object.entries(labelsObj)) labels[k] = String(v)
        const totalPoints = typeof s.totalPoints === 'number' && Number.isFinite(s.totalPoints) ? s.totalPoints : points.length
        const pointsTruncated = Boolean(s.pointsTruncated) || totalPoints > points.length
        const latest = typeof s.windowLatest === 'number' && Number.isFinite(s.windowLatest)
          ? s.windowLatest
          : (points.length ? points[points.length - 1]! : null)
        const min = typeof s.windowMin === 'number' && Number.isFinite(s.windowMin)
          ? s.windowMin
          : (points.length ? Math.min(...points) : null)
        const max = typeof s.windowMax === 'number' && Number.isFinite(s.windowMax)
          ? s.windowMax
          : (points.length ? Math.max(...points) : null)
        return {
          identity: {
            service: asStr(idObj?.service, asStr(obj.service)),
            instance: asStr(idObj?.instance),
            name: asStr(idObj?.name),
            kind: (asStr(idObj?.kind) === 'COUNTER' ? 'COUNTER' : 'GAUGE') as 'GAUGE' | 'COUNTER',
            unit: asStr(idObj?.unit),
            labels,
          },
          pointCount: points.length,
          totalPoints,
          pointsTruncated,
          latest,
          min,
          max,
        }
      })
    return {
      ...base,
      kind: 'QUERY_METRICS',
      service: asStr(obj.service),
      ingestion: asStr(obj.ingestion),
      sourceTruncated: Boolean(obs.truncated),
      agentViewTruncated: Boolean(obj.agentViewTruncated),
      series,
    }
  }

  if (item.source === 'CLICKHOUSE_SEARCH_TRACES') {
    const rawTraces = Array.isArray(obs.traces) ? obs.traces : []
    const matches: TraceMatch[] = rawTraces
      .map(asObj)
      .filter((t): t is Record<string, unknown> => t !== null)
      .map(t => ({
        traceId: asStr(t.traceId),
        firstSeen: asStr(t.firstSeen),
        lastSeen: asStr(t.lastSeen),
        matchedSpanCount: asNum(t.matchedSpanCount, 0),
        matchedErrorCount: asNum(t.matchedErrorCount, 0),
      }))
    return {
      ...base,
      kind: 'SEARCH_TRACES',
      service: asStr(obj.service),
      ingestion: asStr(obj.ingestion),
      truncated: Boolean(obs.truncated),
      traces: enrichTraceMatches(matches),
    }
  }

  if (item.source === 'CLICKHOUSE_GET_TRACE' || item.source === 'CLICKHOUSE_TRACE') {
    const nodes = Array.isArray(obs.nodes) ? obs.nodes.map(asObj).filter((n): n is Record<string, unknown> => n !== null) : []
    const services = new Set<string>()
    let errorCount = 0
    for (const node of nodes) {
      const span = asObj(node.span)
      if (span) {
        if (typeof span.service === 'string') services.add(span.service)
        if (span.status === 'ERROR') errorCount += 1
      }
    }
    const warnings = Array.isArray(obs.warnings) ? obs.warnings.map(String) : []
    return {
      ...base,
      kind: 'GET_TRACE',
      traceId: asStr(obs.traceId, base.navigation?.query.traceId ?? ''),
      completeness: asStr(obs.completeness, 'UNKNOWN'),
      spanCount: nodes.length,
      errorCount,
      warnings,
      services: [...services],
    }
  }

  if (item.source === 'CLICKHOUSE_QUERY_TOPOLOGY' || item.source === 'CLICKHOUSE_TOPOLOGY') {
    const rawNodes = Array.isArray(obs.nodes) ? obs.nodes.map(asObj).filter((n): n is Record<string, unknown> => n !== null) : []
    const rawEdges = Array.isArray(obs.edges) ? obs.edges.map(asObj).filter((e): e is Record<string, unknown> => e !== null) : []
    return {
      ...base,
      kind: 'TOPOLOGY',
      service: asStr(obj.service),
      completeness: asStr(obs.completeness, 'UNKNOWN'),
      nodes: rawNodes.map(n => ({
        service: asStr(n.service),
        instances: Array.isArray(n.instances) ? n.instances.map(String) : [],
        observedSpans: asNum(n.observedSpans, 0),
        errorSpans: asNum(n.errorSpans, 0),
        conflictingSpans: asNum(n.conflictingSpans, 0),
      })),
      edges: rawEdges.map(e => ({
        source: asStr(e.source),
        target: asStr(e.target),
        observedRelations: asNum(e.observedRelations, 0),
        errorRelations: asNum(e.errorRelations, 0),
        examples: [],
        examplesTruncated: Boolean(e.examplesTruncated),
      })),
    }
  }

  const summaryPairs: { key: string; value: string }[] = []
  for (const [k, v] of Object.entries(obj)) {
    if (k === 'navigation' || k === 'notice') continue
    if (v === null || v === undefined || v === '') continue
    summaryPairs.push({ key: k, value: typeof v === 'object' ? JSON.stringify(v) : String(v) })
    if (summaryPairs.length >= 12) break
  }

  return { ...base, kind: 'GENERIC', summaryPairs }
}
