import { expect, it } from 'vitest'
import { aggregateTimelineSteps, groupTimelineItems, type TimelineEvidence } from './timeline'

function evidence(id: string, source: string, hasObservations: boolean): TimelineEvidence {
  return { id, source, hasObservations }
}

it('maps tool sources from saved evidence, deduplicates identical events, and collapses consecutive empty probes', () => {
  const steps = aggregateTimelineSteps([
    { id: '1', runId: 'r1', type: 'RUN_STARTED', summary: '开始诊断；覆盖完整性未知', createdAt: '2026-01-01T00:00:00.000Z' },
    { id: '2', runId: 'r1', type: 'TOOL_STARTED', summary: '预取 list_metrics', invocationId: 'i1', createdAt: '2026-01-01T00:00:01.000Z' },
    { id: '3', runId: 'r1', type: 'EVIDENCE_SAVED', summary: '保存观测证据', invocationId: 'i1', createdAt: '2026-01-01T00:00:01.050Z' },
    { id: '4', runId: 'r1', type: 'TOOL_STARTED', summary: '预取 search_knowledge', invocationId: 'i2', createdAt: '2026-01-01T00:00:02.000Z' },
    { id: '5', runId: 'r1', type: 'EVIDENCE_SAVED', summary: '保存观测证据', invocationId: 'i2', createdAt: '2026-01-01T00:00:02.020Z' },
    { id: '6', runId: 'r1', type: 'TOOL_STARTED', summary: '预取 get_trace', invocationId: 'i3', createdAt: '2026-01-01T00:00:03.000Z' },
    { id: '6', runId: 'r1', type: 'TOOL_STARTED', summary: '预取 get_trace', invocationId: 'i3', createdAt: '2026-01-01T00:00:03.000Z' },
    { id: '8', runId: 'r1', type: 'EVIDENCE_SAVED', summary: '保存观测证据', invocationId: 'i3', createdAt: '2026-01-01T00:00:03.090Z' },
  ], new Map([
    ['i1', evidence('aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa', 'CLICKHOUSE_LIST_METRICS', false)],
    ['i2', evidence('bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb', 'KNOWLEDGE', false)],
    ['i3', evidence('cccccccc-cccc-cccc-cccc-cccccccccccc', 'CLICKHOUSE_GET_TRACE', true)],
  ]))

  expect(steps.map(s => s.title)).toEqual(['开始诊断', '指标枚举', '知识库匹配', '调用链重建'])
  expect(steps[1]!.status).toBe('empty')
  expect(steps[2]!.status).toBe('empty')
  expect(steps[3]!.status).toBe('done')
  expect(steps[3]!.evidenceId).toBe('cccccccc-cccc-cccc-cccc-cccccccccccc')

  const grouped = groupTimelineItems(steps)
  expect(grouped).toHaveLength(3)
  expect(grouped[1]!.kind).toBe('empty-group')
  if (grouped[1]!.kind === 'empty-group') {
    expect(grouped[1]!.count).toBe(2)
  }
})

it('pairs interleaved concurrent tool calls by invocation identity instead of adjacency', () => {
  const steps = aggregateTimelineSteps([
    { id: '10', runId: 'r1', type: 'TOOL_STARTED', summary: 'query_logs：执行任务范围内日志查询', invocationId: 'c1', createdAt: '2026-01-01T00:00:01.000Z' },
    { id: '11', runId: 'r1', type: 'TOOL_STARTED', summary: 'query_metrics：执行受控工具', invocationId: 'c2', createdAt: '2026-01-01T00:00:01.000Z' },
    { id: '12', runId: 'r1', type: 'EVIDENCE_SAVED', summary: 'metrics saved', invocationId: 'c2', createdAt: '2026-01-01T00:00:01.200Z' },
    { id: '13', runId: 'r1', type: 'TOOL_ERROR', summary: 'query_logs: AGENT_TOOL_INVALID', invocationId: 'c1', createdAt: '2026-01-01T00:00:01.300Z' },
  ], new Map([['c2', evidence('dddddddd-dddd-dddd-dddd-dddddddddddd', 'CLICKHOUSE_METRICS', true)]]))

  expect(steps).toHaveLength(2)
  expect(steps[0]).toMatchObject({ id: '10', kind: 'error', status: 'error', durationLabel: '300ms' })
  expect(steps[1]).toMatchObject({ id: '11', kind: 'tool', status: 'done', title: '指标查询', durationLabel: '200ms' })
})

it('keeps events without an invocation identity as separate steps instead of guessing by summary text', () => {
  const steps = aggregateTimelineSteps([
    ['TOOL_STARTED', 'query_logs #1'],
    ['TOOL_STARTED', 'query_metrics #2'],
    ['EVIDENCE_SAVED', 'aaaa: CLICKHOUSE_LOGS 有观测'],
  ].map(([type, text], i) => ({ id: String(i), runId: 'r', type: type!, summary: text!, createdAt: '2026-01-01T00:00:00Z' })))

  expect(steps).toHaveLength(3)
  expect(steps.every(step => !step.durationLabel && step.rawEvents.length === 1)).toBe(true)
  expect(steps.map(step => step.evidenceId)).toEqual([undefined, undefined, undefined])
})

it('pairs reused call labels by immutable invocation id and resolves evidence ids from the typed list', () => {
  const events = [['a', 'TOOL_STARTED', 'LOGS'], ['b', 'TOOL_STARTED', 'METRICS'], ['b', 'EVIDENCE_SAVED', 'bbbb: CLICKHOUSE_METRICS 有观测'], ['a', 'EVIDENCE_SAVED', 'aaaa: CLICKHOUSE_LOGS 有观测']]
  const steps = aggregateTimelineSteps(events.map(([id, type, text], i) => ({ id: String(i), invocationId: id!, runId: 'run', type: type!, summary: text!, createdAt: '2026-01-01T00:00:00Z' })), new Map([
    ['a', evidence('aaaa', 'CLICKHOUSE_LOGS', true)],
    ['b', evidence('bbbb', 'CLICKHOUSE_METRICS', true)],
  ]))
  expect(steps.map(s => s.evidenceId)).toEqual(['aaaa', 'bbbb'])
})

it('maps analysis tools and TOOL_GUARDRAIL_DENIED events accurately', () => {
  const steps = aggregateTimelineSteps([
    { id: '20', runId: 'r1', type: 'TOOL_STARTED', summary: 'aggregate_log_patterns：执行受控工具', invocationId: 'p1', createdAt: '2026-01-01T00:00:01.000Z' },
    { id: '21', runId: 'r1', type: 'EVIDENCE_SAVED', summary: 'saved', invocationId: 'p1', createdAt: '2026-01-01T00:00:01.100Z' },
    { id: '22', runId: 'r1', type: 'TOOL_STARTED', summary: 'compare_metric_baseline：执行受控工具', invocationId: 'b1', createdAt: '2026-01-01T00:00:02.000Z' },
    { id: '23', runId: 'r1', type: 'EVIDENCE_SAVED', summary: 'saved', invocationId: 'b1', createdAt: '2026-01-01T00:00:02.150Z' },
    { id: '24', runId: 'r1', type: 'TOOL_GUARDRAIL_DENIED', summary: 'query_logs: TOOL_GUARDRAIL_DENIED', invocationId: 'r1', createdAt: '2026-01-01T00:00:03.000Z' },
  ], new Map([
    ['p1', evidence('11111111-1111-1111-1111-111111111111', 'CLICKHOUSE_LOG_PATTERNS', true)],
    ['b1', evidence('22222222-2222-2222-2222-222222222222', 'CLICKHOUSE_METRIC_BASELINE', true)],
  ]))

  expect(steps[0]).toMatchObject({ title: '日志模式聚类', toolName: 'aggregate_log_patterns', status: 'done' })
  expect(steps[1]).toMatchObject({ title: '指标基线对比', toolName: 'compare_metric_baseline', status: 'done' })
  expect(steps[2]).toMatchObject({ title: '只读护栏拒绝（未执行）', kind: 'error', status: 'error' })
})
