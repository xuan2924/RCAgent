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
  CLICKHOUSE_LIST_METRICS: { title: '指标枚举', toolName: 'list_metrics' },
  CLICKHOUSE_METRICS: { title: '指标查询', toolName: 'query_metrics' },
  CLICKHOUSE_QUERY_METRICS: { title: '指标查询', toolName: 'query_metrics' },
  CLICKHOUSE_SEARCH_TRACES: { title: '调用链检索', toolName: 'search_traces' },
  CLICKHOUSE_TRACE: { title: '调用链重建', toolName: 'get_trace' },
  CLICKHOUSE_GET_TRACE: { title: '调用链重建', toolName: 'get_trace' },
  CLICKHOUSE_TOPOLOGY: { title: '服务拓扑分析', toolName: 'query_topology' },
  CLICKHOUSE_QUERY_TOPOLOGY: { title: '服务拓扑分析', toolName: 'query_topology' },
  KNOWLEDGE: { title: '知识库匹配', toolName: 'search_knowledge' },
  KNOWLEDGE_HYBRID: { title: '知识库匹配', toolName: 'search_knowledge' },
  KNOWLEDGE_KEYWORD: { title: '知识库匹配', toolName: 'search_knowledge' },
  WORKSPACE: { title: '沙箱工作区操作', toolName: 'workspace' },
  ROLE_SUMMARIES: { title: '子角色摘要', toolName: 'delegate_roles' },
}

function parseEvidenceSummary(summary: string): {
  evidenceId?: string
  source?: string
  hasObservations?: boolean
} {
  const match = summary.match(/^([\w-]{4,64}):\s*([A-Z0-9_]+)(.*)$/)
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
  return summary
    .replace(/[；;]\s*覆盖未知/g, '')
    .replace(/[；;]\s*覆盖完整性未知/g, '')
    .replace(/[；;]\s*最终发布以任务完成为准/g, '')
    .trim()
}

function deduplicateEvents(events: RunEvent[]): RunEvent[] {
  const deduped: RunEvent[] = []
  const seenKeys = new Set<string>()
  for (const event of events) {
    const key = `${event.runId}|${event.type}|${event.createdAt}|${event.summary}`
    if (seenKeys.has(key)) continue
    seenKeys.add(key)
    deduped.push(event)
  }
  return deduped
}

export function aggregateTimelineSteps(rawEvents: RunEvent[]): TimelineStep[] {
  const events = deduplicateEvents(rawEvents)
  const steps: TimelineStep[] = []
  let i = 0

  while (i < events.length) {
    const cur = events[i]!
    const next = events[i + 1]

    if (
      cur.type === 'TOOL_STARTED' &&
      next &&
      next.runId === cur.runId &&
      (next.type === 'EVIDENCE_SAVED' || next.type === 'TOOL_ERROR')
    ) {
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
          toolName: meta?.toolName ?? (cur.summary.startsWith('query_logs') ? 'query_logs' : undefined),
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
          title: '工具调用异常',
          summary: next.summary,
          startedAt: cur.createdAt,
          completedAt: next.createdAt,
          durationLabel: formatStepDuration(cur.createdAt, next.createdAt),
          rawEvents: [cur, next],
        })
      }
      i += 2
      continue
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
          : cur.summary,
        startedAt: cur.createdAt,
        rawEvents: [cur],
      })
      i += 1
      continue
    }

    if (cur.type === 'TOOL_STARTED') {
      steps.push({
        id: cur.id,
        runId: cur.runId,
        kind: 'tool',
        status: 'running',
        title: cur.summary.startsWith('query_logs') ? '日志检索' : '执行受控工具',
        toolName: cur.summary.startsWith('query_logs') ? 'query_logs' : undefined,
        summary: cur.summary,
        startedAt: cur.createdAt,
        rawEvents: [cur],
      })
      i += 1
      continue
    }

    const isError = cur.type.includes('FAIL') || cur.type.includes('ERROR')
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
    i += 1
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
    default: return type
  }
}
