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

const SOURCE_TO_TOOL: Record<string, { title: string; toolName: string }> = {
  CLICKHOUSE_LOGS: { title: '检索日志', toolName: 'query_logs' },
  CLICKHOUSE_LIST_METRICS: { title: '枚举服务指标', toolName: 'list_metrics' },
  CLICKHOUSE_METRICS: { title: '查询指标时序', toolName: 'query_metrics' },
  CLICKHOUSE_SEARCH_TRACES: { title: '搜索调用链', toolName: 'search_traces' },
  CLICKHOUSE_TRACE: { title: '重建 Trace 瀑布图', toolName: 'get_trace' },
  CLICKHOUSE_TOPOLOGY: { title: '查询服务拓扑', toolName: 'query_topology' },
  KNOWLEDGE_HYBRID: { title: '检索知识库', toolName: 'search_knowledge' },
  KNOWLEDGE_KEYWORD: { title: '检索知识库', toolName: 'search_knowledge' },
  WORKSPACE: { title: '工作区沙箱操作', toolName: 'workspace' },
}

function parseEvidenceSummary(summary: string): {
  evidenceId?: string
  source?: string
  hasObservations?: boolean
} {
  const match = summary.match(/^([0-9a-fA-F-]{8,36}):\s*([A-Z0-9_]+)(.*)$/)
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
    .replace(/[；;]\s*最终发布以任务完成为准/g, '')
    .trim()
}

export function aggregateTimelineSteps(events: RunEvent[]): TimelineStep[] {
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
        steps.push({
          id: cur.id,
          runId: cur.runId,
          kind: 'tool',
          status,
          title: meta?.title ?? '工具查询',
          toolName: meta?.toolName ?? (cur.summary.startsWith('query_logs') ? 'query_logs' : undefined),
          source: parsed.source,
          evidenceId: parsed.evidenceId,
          summary: parsed.source
            ? `${parsed.source} · ${parsed.hasObservations ? '命中观测' : '无匹配数据'}`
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
      steps.push({
        id: cur.id,
        runId: cur.runId,
        kind: 'tool',
        status: parsed.hasObservations === false ? 'empty' : 'done',
        title: meta?.title ?? '保存观测证据',
        toolName: meta?.toolName,
        source: parsed.source,
        evidenceId: parsed.evidenceId,
        summary: parsed.source
          ? `${parsed.source} · ${parsed.hasObservations ? '命中观测' : '无匹配数据'}`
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
        title: cur.summary.startsWith('query_logs') ? '检索日志' : '执行只读工具',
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

function stepTitleForEvent(type: string): string {
  switch (type) {
    case 'RUN_STARTED': return '开始诊断'
    case 'RUN_COMPLETED': return '诊断完成'
    case 'RUN_FAILED': return '诊断中止'
    case 'REPORT_DRAFT': return '生成诊断报告'
    case 'SHARED_EVIDENCE_READ': return '读取共享证据'
    case 'CHILD_STARTED': return '委派子角色'
    case 'CHILD_COMPLETED': return '子角色完成'
    case 'CHILD_FAILED': return '子角色失败'
    case 'CHILD_REPORT_READY': return '子分析就绪'
    case 'CHILD_EVIDENCE': return '子角色证据'
    case 'TOOL_ERROR': return '工具调用异常'
    default: return type
  }
}
