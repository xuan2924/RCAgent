import dayjs from 'dayjs'
import type { RunEvent } from './api/agent-run'

export interface TimelineEvidence {
  id: string
  source: string
  hasObservations: boolean
}

export interface TimelineStep {
  id: string
  runId: string
  kind: 'lifecycle' | 'tool' | 'error' | 'report'
  status: 'done' | 'empty' | 'running' | 'error'
  title: string
  toolName?: string
  source?: string
  evidenceId?: string
  summary: string
  startedAt: string
  completedAt?: string
  durationLabel?: string
  rawEvents: RunEvent[]
}

export interface TimelineEmptyGroup {
  id: string
  kind: 'empty-group'
  title: string
  count: number
  steps: TimelineStep[]
  startedAt: string
  completedAt?: string
}

export type TimelineDisplayItem =
  | { kind: 'step'; step: TimelineStep }
  | TimelineEmptyGroup

const SOURCE_TO_TOOL: Record<string, { title: string; toolName: string }> = {
  CLICKHOUSE_LOGS: { title: '日志检索', toolName: 'query_logs' },
  CLICKHOUSE_LOG_PATTERNS: { title: '日志模式聚类', toolName: 'aggregate_log_patterns' },
  CLICKHOUSE_LIST_METRICS: { title: '指标枚举', toolName: 'list_metrics' },
  CLICKHOUSE_METRICS: { title: '指标查询', toolName: 'query_metrics' },
  CLICKHOUSE_QUERY_METRICS: { title: '指标查询', toolName: 'query_metrics' },
  CLICKHOUSE_METRIC_BASELINE: { title: '指标基线对比', toolName: 'compare_metric_baseline' },
  CLICKHOUSE_HISTOGRAM_QUANTILES: { title: '直方图分位数', toolName: 'query_histogram_quantiles' },
  CLICKHOUSE_SEARCH_TRACES: { title: '调用链检索', toolName: 'search_traces' },
  CLICKHOUSE_TRACE: { title: '调用链重建', toolName: 'get_trace' },
  CLICKHOUSE_GET_TRACE: { title: '调用链重建', toolName: 'get_trace' },
  CLICKHOUSE_TOPOLOGY: { title: '服务拓扑分析', toolName: 'query_topology' },
  CLICKHOUSE_QUERY_TOPOLOGY: { title: '服务拓扑分析', toolName: 'query_topology' },
  KNOWLEDGE: { title: '知识库匹配', toolName: 'search_knowledge' },
  KNOWLEDGE_HYBRID: { title: '知识库匹配', toolName: 'search_knowledge' },
  KNOWLEDGE_KEYWORD: { title: '知识库匹配', toolName: 'search_knowledge' },
  TASK_ATTACHMENT: { title: '任务附件读取', toolName: 'read_attachment' },
}

const KNOWN_TOOLS = [...new Set(Object.values(SOURCE_TO_TOOL).map(meta => meta.toolName))]

/** Structured evidence saved for the same invocation; event summaries are display text only. */
function evidenceFor(event: RunEvent, evidenceByInvocation: Map<string, TimelineEvidence>) {
  return event.invocationId ? evidenceByInvocation.get(event.invocationId) : undefined
}

function toolNameFromSummary(summary: string): string | undefined {
  return KNOWN_TOOLS.find(name => summary.includes(name))
}

function formatStepDuration(startIso: string, endIso?: string): string | undefined {
  if (!endIso) return undefined
  const start = dayjs(startIso), end = dayjs(endIso)
  if (!start.isValid() || !end.isValid() || end.isBefore(start)) return undefined
  const ms = end.diff(start)
  return ms >= 1000 ? `${(ms / 1000).toFixed(2)}s` : `${ms}ms`
}

function cleanLifecycleSummary(summary: string): string {
  return summary.trim()
}

function deduplicateEvents(events: RunEvent[]): RunEvent[] {
  const deduped: RunEvent[] = []
  const seenIds = new Set<string>()
  for (const event of events) {
    if (seenIds.has(event.id)) continue
    seenIds.add(event.id)
    deduped.push(event)
  }
  return deduped
}

function correlation(event: RunEvent) {
  return event.invocationId ? `${event.runId}:tool:${event.invocationId}` : null
}

export function aggregateTimelineSteps(
  rawEvents: RunEvent[],
  evidenceByInvocation: Map<string, TimelineEvidence> = new Map(),
): TimelineStep[] {
  const events = deduplicateEvents(rawEvents)
  const steps: TimelineStep[] = []
  const consumed = new Set<number>()
  const starts = new Map<string, number>(), outcomes = new Map<string, number>()
  for (const event of events) {
    const key = correlation(event)
    if (!key) continue
    const counts = event.type === 'TOOL_STARTED' ? starts : ['EVIDENCE_SAVED', 'TOOL_ERROR', 'TOOL_GUARDRAIL_DENIED'].includes(event.type) ? outcomes : null
    if (counts) counts.set(key, (counts.get(key) ?? 0) + 1)
  }

  for (let i = 0; i < events.length; i += 1) {
    if (consumed.has(i)) continue
    const cur = events[i]!
    const curTool = toolNameFromSummary(cur.summary)

    if (cur.type === 'TOOL_STARTED') {
      let matchIdx = -1
      const key = correlation(cur)
      if (key && starts.get(key) === 1 && outcomes.get(key) === 1) {
        for (let j = i + 1; j < events.length; j += 1) {
          if (consumed.has(j)) continue
          const candidate = events[j]!
          if (candidate.runId !== cur.runId) continue
          if (candidate.type !== 'EVIDENCE_SAVED' && candidate.type !== 'TOOL_ERROR' && candidate.type !== 'TOOL_GUARDRAIL_DENIED') continue
          if (correlation(candidate) === key) {
            matchIdx = j
            break
          }
        }
      }

      if (matchIdx !== -1) {
        consumed.add(matchIdx)
        const next = events[matchIdx]!
        if (next.type === 'EVIDENCE_SAVED') {
          const saved = evidenceFor(next, evidenceByInvocation)
          const meta = saved ? SOURCE_TO_TOOL[saved.source] : undefined
          const status = saved?.hasObservations === false ? 'empty' : 'done'
          const isKnowledge = saved?.source.startsWith('KNOWLEDGE') ?? false
          const emptyText = isKnowledge ? '已检索（历史参考）' : '无匹配观测数据'
          steps.push({
            id: cur.id,
            runId: cur.runId,
            kind: 'tool',
            status,
            title: meta?.title ?? (curTool ? '只读查询' : '观测证据保存'),
            toolName: meta?.toolName ?? curTool,
            source: saved?.source,
            evidenceId: saved?.id,
            summary: saved
              ? (saved.hasObservations ? '已捕获有效观测证据' : emptyText)
              : cleanLifecycleSummary(next.summary),
            startedAt: cur.createdAt,
            completedAt: next.createdAt,
            durationLabel: formatStepDuration(cur.createdAt, next.createdAt),
            rawEvents: [cur, next],
          })
        } else {
          steps.push({
            id: cur.id,
            runId: cur.runId,
            kind: 'error',
            status: 'error',
            title: next.type === 'TOOL_GUARDRAIL_DENIED' ? '只读护栏拒绝（未执行）' : '工具调用异常',
            summary: cleanLifecycleSummary(next.summary),
            startedAt: cur.createdAt,
            completedAt: next.createdAt,
            durationLabel: formatStepDuration(cur.createdAt, next.createdAt),
            rawEvents: [cur, next],
          })
        }
        continue
      }
    }

    if (cur.type === 'EVIDENCE_SAVED') {
      const saved = evidenceFor(cur, evidenceByInvocation)
      const meta = saved ? SOURCE_TO_TOOL[saved.source] : undefined
      const isKnowledge = saved?.source.startsWith('KNOWLEDGE') ?? false
      steps.push({
        id: cur.id,
        runId: cur.runId,
        kind: 'tool',
        status: saved?.hasObservations === false ? 'empty' : 'done',
        title: meta?.title ?? '观测证据保存',
        toolName: meta?.toolName ?? curTool,
        source: saved?.source,
        evidenceId: saved?.id,
        summary: saved
          ? (saved.hasObservations ? '已捕获有效观测证据' : (isKnowledge ? '已检索（历史参考）' : '无匹配观测数据'))
          : cleanLifecycleSummary(cur.summary),
        startedAt: cur.createdAt,
        rawEvents: [cur],
      })
      continue
    }

    if (cur.type === 'TOOL_STARTED') {
      steps.push({
        id: cur.id,
        runId: cur.runId,
        kind: 'tool',
        status: 'running',
        title: curTool === 'query_logs' ? '日志检索' : '执行受控工具',
        toolName: curTool,
        summary: cleanLifecycleSummary(cur.summary),
        startedAt: cur.createdAt,
        rawEvents: [cur],
      })
      continue
    }

    const isError = cur.type.includes('FAIL') || cur.type.includes('ERROR') || cur.type === 'TOOL_GUARDRAIL_DENIED'
    const isReport = cur.type.includes('REPORT')
    steps.push({
      id: cur.id,
      runId: cur.runId,
      kind: isError ? 'error' : isReport ? 'report' : 'lifecycle',
      status: isError ? 'error' : 'done',
      title: stepTitleForEvent(cur.type),
      summary: cleanLifecycleSummary(cur.summary),
      startedAt: cur.createdAt,
      rawEvents: [cur],
    })
  }

  return steps
}

/** Collapses 2+ consecutive empty probe steps into a single expandable group item. */
export function groupTimelineItems(steps: TimelineStep[]): TimelineDisplayItem[] {
  const result: TimelineDisplayItem[] = []
  let buffer: TimelineStep[] = []

  const flush = () => {
    if (buffer.length >= 2) {
      const first = buffer[0]!
      const last = buffer[buffer.length - 1]!
      result.push({
        id: `empty-group-${first.id}`,
        kind: 'empty-group',
        title: '常规遥测探测',
        count: buffer.length,
        steps: buffer,
        startedAt: first.startedAt,
        completedAt: last.completedAt ?? last.startedAt,
      })
    } else if (buffer.length === 1) {
      result.push({ kind: 'step', step: buffer[0]! })
    }
    buffer = []
  }

  for (const step of steps) {
    if (step.kind === 'tool' && step.status === 'empty') {
      buffer.push(step)
    } else {
      flush()
      result.push({ kind: 'step', step })
    }
  }
  flush()
  return result
}

function stepTitleForEvent(type: string): string {
  switch (type) {
    case 'MODEL_ROUND': return '模型分析轮次'
    case 'REPORT_ONLY': return '进入报告阶段'
    case 'REPORT_REPAIR_REQUESTED': return '请求修正报告'
    case 'RUN_METRICS': return '运行统计'
    case 'RUN_STARTED': return '开始诊断'
    case 'RUN_COMPLETED': return '诊断完成'
    case 'RUN_FAILED': return '诊断中止'
    case 'REPORT_DRAFT': return '生成诊断报告'
    case 'SHARED_EVIDENCE_READ': return '读取共享证据'
    case 'PREFETCH_READY': return '预取证据就绪'
    case 'TOOL_ERROR': return '工具调用异常'
    case 'TOOL_GUARDRAIL_DENIED': return '只读护栏拒绝（未执行）'
    default: return type
  }
}
