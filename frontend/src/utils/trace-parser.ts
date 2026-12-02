import dayjs from 'dayjs'
import type { TraceMatch, TraceNode, TraceSpan, TraceView } from '../api/traces'

export interface EnrichedTraceMatch extends TraceMatch {
  durationMillis: number
  durationLabel: string
  relativePct: number
  status: 'ERROR' | 'NO_MATCHED_ERROR'
  statusLabel: string
  rootService: string | null
  rootOperation: string | null
  participatingServices: string[]
}

export interface TraceOverviewSummary {
  totalDurationMillis: number
  totalDurationLabel: string
  spanCount: number
  errorCount: number
  services: { name: string; count: number; errorCount: number; colorIndex: number }[]
  rootSpan: TraceSpan | null
}

export interface SpanAttributeGroup {
  label: string
  items: { key: string; value: string }[]
}

export function formatTraceDuration(ms: number): string {
  if (!Number.isFinite(ms) || ms < 0) return '-'
  if (ms === 0) return '0ms'
  if (ms < 1) return `${ms.toFixed(2)}ms`
  if (ms < 1000) return `${Math.round(ms * 10) / 10}ms`
  return `${(ms / 1000).toFixed(2)}s`
}

export function pickRootSpan(nodes: TraceNode[]): TraceSpan | null {
  if (!nodes.length) return null
  const root = nodes.find(n => n.depth === 0 && !n.span.parentSpanId) ?? nodes.find(n => n.depth === 0) ?? nodes[0]!
  return root.span
}

export function enrichTraceMatches(
  matches: TraceMatch[],
  cachedTraces?: Map<string, TraceView | undefined>,
): EnrichedTraceMatch[] {
  const durations = matches.map(m => {
    const startMs = dayjs(m.firstSeen)
    const endMs = dayjs(m.lastSeen)
    return startMs.isValid() && endMs.isValid() && !endMs.isBefore(startMs) ? endMs.diff(startMs) : 0
  })
  const maxDuration = Math.max(0, ...durations)

  return matches.map((m, idx) => {
    const durationMillis = durations[idx] ?? 0
    const cached = cachedTraces?.get(m.traceId)
    const rootSpan = cached?.nodes.length ? pickRootSpan(cached.nodes) : null
    const services = cached?.nodes.length
      ? [...new Set(cached.nodes.map(n => n.span.service))]
      : []

    return {
      ...m,
      durationMillis,
      durationLabel: formatTraceDuration(durationMillis),
      relativePct: maxDuration > 0 ? Math.max(4, Math.round((durationMillis / maxDuration) * 100)) : 0,
      status: m.matchedErrorCount > 0 ? 'ERROR' : 'NO_MATCHED_ERROR',
      statusLabel: m.matchedErrorCount > 0 ? 'ERROR' : '匹配无报错',
      rootService: rootSpan?.service ?? null,
      rootOperation: rootSpan?.name ?? null,
      participatingServices: services,
    }
  })
}

export function summarizeTraceView(trace: TraceView): TraceOverviewSummary {
  const totalDurationMillis = trace.nodes.reduce(
    (max, node) => Math.max(max, node.offsetMillis + node.durationMillis),
    0,
  )
  const errorCount = trace.nodes.filter(n => n.span.status === 'ERROR').length
  const serviceMap = new Map<string, { count: number; errorCount: number; colorIndex: number }>()
  let nextIdx = 0
  for (const node of trace.nodes) {
    const svc = node.span.service
    const existing = serviceMap.get(svc)
    if (existing) {
      existing.count += 1
      if (node.span.status === 'ERROR') existing.errorCount += 1
    } else {
      serviceMap.set(svc, {
        count: 1,
        errorCount: node.span.status === 'ERROR' ? 1 : 0,
        colorIndex: nextIdx % 5,
      })
      nextIdx += 1
    }
  }
  return {
    totalDurationMillis,
    totalDurationLabel: formatTraceDuration(totalDurationMillis),
    spanCount: trace.nodes.length,
    errorCount,
    services: [...serviceMap.entries()].map(([name, meta]) => ({ name, ...meta })),
    rootSpan: pickRootSpan(trace.nodes),
  }
}

export function groupSpanAttributes(attributes: Record<string, string>): SpanAttributeGroup[] {
  const entries = Object.entries(attributes).filter(([, value]) => value !== '' && value !== undefined)
  if (!entries.length) return []

  const httpNet: { key: string; value: string }[] = []
  const dbDep: { key: string; value: string }[] = []
  const otelMeta: { key: string; value: string }[] = []
  const custom: { key: string; value: string }[] = []

  for (const [key, value] of entries) {
    if (key.startsWith('http.') || key.startsWith('net.') || key.startsWith('url.') || key.startsWith('rpc.')) {
      httpNet.push({ key, value })
    } else if (key.startsWith('db.') || key.startsWith('messaging.') || key.startsWith('peer.')) {
      dbDep.push({ key, value })
    } else if (key.startsWith('otel.') || key.startsWith('telemetry.')) {
      otelMeta.push({ key, value })
    } else {
      custom.push({ key, value })
    }
  }

  return [
    { label: 'HTTP / RPC 属性', items: httpNet },
    { label: '数据库与依赖', items: dbDep },
    { label: '业务与运行时标签', items: custom },
    { label: 'OTel 协议元信息', items: otelMeta },
  ].filter(group => group.items.length > 0)
}
