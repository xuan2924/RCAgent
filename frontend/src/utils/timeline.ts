import type { RunEvent } from '../api/agent'

export interface TimelineStep {
  id: string
  runId: string
  kind: 'lifecycle' | 'tool' | 'child' | 'error' | 'report'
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
  ROLE_SUMMARIES: { title: '子角色摘要', toolName: 'delegate_roles' },
}

function extractCallId(summary: string): { callId?: string; cleanSummary: string } {
  const match = summary.match(/\s*\[call:([^\]]+)\]\s*$/)
  if (!match) return { cleanSummary: summary }
  return {
    callId: match[1],
    cleanSummary: summary.slice(0, match.index).trim(),
  }
}

function parseEvidenceSummary(summary: string): {
  evidenceId?: string
  source?: string
  hasObservations?: boolean
} {
  const { cleanSummary } = extractCallId(summary)
  const match = cleanSummary.match(/^([\w-]{4,64}):\s*([A-Z0-9_]+)(.*)$/)
  if (!match) return {}
  const [, evidenceId, source, rest = ''] = match
  const hasObservations = rest.includes('有观测') ? true : rest.includes('未获得观测') ? false : undefined
  return { evidenceId, source, hasObservations }
}

function formatStepDuration(startIso: string, endIso?: string): string | undefined {
  if (!endIso) return undefined
  const s = Date.parse(startIso)
  const e = Date.parse(endIso)
  if (!Number.isFinite(s) || !Number.isFinite(e) || e < s) return undefined
  const ms = e - s
  return ms >= 1000 ? `${(ms / 1000).toFixed(2)}s` : `${ms}ms`
}

function cleanLifecycleSummary(summary: string): string {
  return extractCallId(summary).cleanSummary
    .replace(/[；;]\s*覆盖未知/g, '')
    .replace(/[；;]\s*覆盖完整性未知/g, '')
    .replace(/[；;]\s*最终发布以任务完成为准/g, '')
    .trim()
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
  if (event.invocationId) return `${event.runId}:tool:${event.invocationId}`
  const legacy = extractCallId(event.summary).callId
  return legacy ? `${event.runId}:legacy:${legacy}` : null
}

export function aggregateTimelineSteps(rawEvents: RunEvent[]): TimelineStep[] {
  const events = deduplicateEvents(rawEvents)
  const steps: TimelineStep[] = []
  const consumed = new Set<number>()
  const starts = new Map<string, number>(), outcomes = new Map<string, number>()
  for (const event of events) {
    const key = correlation(event)
    if (!key) continue
    const counts = event.type === 'TOOL_STARTED' ? starts : ['EVIDENCE_SAVED', 'TOOL_ERROR', 'TOOL_APPROVAL_DENIED'].includes(event.type) ? outcomes : null
    if (counts) counts.set(key, (counts.get(key) ?? 0) + 1)
  }

  for (let i = 0; i < events.length; i += 1) {
    if (consumed.has(i)) continue
    const cur = events[i]!
    const curCall = extractCallId(cur.summary)

    if (cur.type === 'TOOL_STARTED') {
      let matchIdx = -1
      const key = correlation(cur)
      if (key && starts.get(key) === 1 && outcomes.get(key) === 1) {
        for (let j = i + 1; j < events.length; j += 1) {
          if (consumed.has(j)) continue
          const candidate = events[j]!
          if (candidate.runId !== cur.runId) continue
          if (candidate.type !== 'EVIDENCE_SAVED' && candidate.type !== 'TOOL_ERROR' && candidate.type !== 'TOOL_APPROVAL_DENIED') continue
          if (correlation(candidate) === key) {
            matchIdx = j
            break
          }
        }
      } else if (!key) {
        const next = events[i + 1]
        if (
          next &&
          !consumed.has(i + 1) &&
          next.runId === cur.runId &&
          (next.type === 'EVIDENCE_SAVED' || next.type === 'TOOL_ERROR' || next.type === 'TOOL_APPROVAL_DENIED') &&
          !correlation(next)
        ) {
          matchIdx = i + 1
        }
      }

      if (matchIdx !== -1) {
        consumed.add(matchIdx)
        const next = events[matchIdx]!
        const nextClean = extractCallId(next.summary).cleanSummary
        if (next.type === 'EVIDENCE_SAVED') {
          const parsed = parseEvidenceSummary(next.summary)
          const meta = parsed.source ? SOURCE_TO_TOOL[parsed.source] : undefined
          const status = parsed.hasObservations === false ? 'empty' : 'done'
          const isKnowledge = parsed.source?.startsWith('KNOWLEDGE')
          const emptyText = isKnowledge ? '已检索（历史参考）' : '无匹配观测数据'
          steps.push({
            id: cur.id,
            runId: cur.runId,
            kind: 'tool',
            status,
            title: meta?.title ?? '只读查询',
            toolName: meta?.toolName ?? (curCall.cleanSummary.startsWith('query_logs') ? 'query_logs' : undefined),
            source: parsed.source,
            evidenceId: parsed.evidenceId,
            summary: parsed.source
              ? (parsed.hasObservations ? '已捕获有效观测证据' : emptyText)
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
            title: next.type === 'TOOL_APPROVAL_DENIED' ? '审批拒绝或过期（未执行）' : '工具调用异常',
            summary: nextClean,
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
      const parsed = parseEvidenceSummary(cur.summary)
      const meta = parsed.source ? SOURCE_TO_TOOL[parsed.source] : undefined
      const isKnowledge = parsed.source?.startsWith('KNOWLEDGE')
      steps.push({
        id: cur.id,
        runId: cur.runId,
        kind: 'tool',
        status: parsed.hasObservations === false ? 'empty' : 'done',
        title: meta?.title ?? '观测证据保存',
        toolName: meta?.toolName,
        source: parsed.source,
        evidenceId: parsed.evidenceId,
        summary: parsed.source
          ? (parsed.hasObservations ? '已捕获有效观测证据' : (isKnowledge ? '已检索（历史参考）' : '无匹配观测数据'))
          : curCall.cleanSummary,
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
        title: curCall.cleanSummary.startsWith('query_logs') ? '日志检索' : '执行受控工具',
        toolName: curCall.cleanSummary.startsWith('query_logs') ? 'query_logs' : undefined,
        summary: curCall.cleanSummary,
        startedAt: cur.createdAt,
        rawEvents: [cur],
      })
      continue
    }

    const isError = cur.type.includes('FAIL') || cur.type.includes('ERROR') || cur.type === 'TOOL_APPROVAL_DENIED'
    const isChild = cur.type.startsWith('CHILD_')
    const isReport = cur.type.includes('REPORT')
    steps.push({
      id: cur.id,
      runId: cur.runId,
      kind: isError ? 'error' : isChild ? 'child' : isReport ? 'report' : 'lifecycle',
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
    case 'CHECKPOINT_ADOPTED': return '恢复安全检查点'
    case 'CHILD_STARTED': return '委派子角色'
    case 'CHILD_COMPLETED': return '子角色完成'
    case 'CHILD_FAILED': return '子角色失败'
    case 'CHILD_REPORT_READY': return '子分析就绪'
    case 'CHILD_EVIDENCE': return '子角色证据'
    case 'TOOL_ERROR': return '工具调用异常'
    case 'TOOL_APPROVAL_DENIED': return '审批拒绝或过期（未执行）'
    default: return type
  }
}
