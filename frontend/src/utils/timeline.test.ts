import { expect, it } from 'vitest'
import { aggregateTimelineSteps, groupTimelineItems } from './timeline'

it('maps all backend tool sources accurately, deduplicates identical events, and collapses consecutive empty probes', () => {
  const steps = aggregateTimelineSteps([
    { id: '1', runId: 'r1', type: 'RUN_STARTED', summary: '开始诊断；覆盖完整性未知', createdAt: '2026-01-01T00:00:00.000Z' },
    { id: '2', runId: 'r1', type: 'TOOL_STARTED', summary: '请求受控工具；服务端校验权限', createdAt: '2026-01-01T00:00:01.000Z' },
    { id: '3', runId: 'r1', type: 'EVIDENCE_SAVED', summary: 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa: CLICKHOUSE_LIST_METRICS 未获得观测', createdAt: '2026-01-01T00:00:01.050Z' },
    { id: '4', runId: 'r1', type: 'TOOL_STARTED', summary: '请求受控工具；服务端校验权限', createdAt: '2026-01-01T00:00:02.000Z' },
    { id: '5', runId: 'r1', type: 'EVIDENCE_SAVED', summary: 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb: KNOWLEDGE 未获得观测', createdAt: '2026-01-01T00:00:02.020Z' },
    // Duplicate event replay with the same event id should be removed
    { id: '6', runId: 'r1', type: 'TOOL_STARTED', summary: '请求受控工具；服务端校验权限', createdAt: '2026-01-01T00:00:03.000Z' },
    { id: '6', runId: 'r1', type: 'TOOL_STARTED', summary: '请求受控工具；服务端校验权限', createdAt: '2026-01-01T00:00:03.000Z' },
    { id: '8', runId: 'r1', type: 'EVIDENCE_SAVED', summary: 'cccccccc-cccc-cccc-cccc-cccccccccccc: CLICKHOUSE_GET_TRACE 有观测；覆盖未知', createdAt: '2026-01-01T00:00:03.090Z' },
  ])

  expect(steps.map(s => s.title)).toEqual(['开始诊断', '指标枚举', '知识库匹配', '调用链重建'])
  expect(steps[1]!.status).toBe('empty')
  expect(steps[2]!.status).toBe('empty')
  expect(steps[3]!.status).toBe('done')

  const grouped = groupTimelineItems(steps)
  expect(grouped).toHaveLength(3)
  expect(grouped[1]!.kind).toBe('empty-group')
  if (grouped[1]!.kind === 'empty-group') {
    expect(grouped[1]!.count).toBe(2)
  }
})

it('pairs interleaved concurrent tool calls by callId instead of adjacency', () => {
  const steps = aggregateTimelineSteps([
    { id: '10', runId: 'r1', type: 'TOOL_STARTED', summary: 'query_logs：执行任务范围内日志查询 [call:c1]', createdAt: '2026-01-01T00:00:01.000Z' },
    { id: '11', runId: 'r1', type: 'TOOL_STARTED', summary: '请求受控工具；服务端校验权限 [call:c2]', createdAt: '2026-01-01T00:00:01.000Z' },
    { id: '12', runId: 'r1', type: 'EVIDENCE_SAVED', summary: 'dddddddd-dddd-dddd-dddd-dddddddddddd: CLICKHOUSE_METRICS 有观测；覆盖未知 [call:c2]', createdAt: '2026-01-01T00:00:01.200Z' },
    { id: '13', runId: 'r1', type: 'TOOL_ERROR', summary: 'query_logs: AGENT_TOOL_INVALID [call:c1]', createdAt: '2026-01-01T00:00:01.300Z' },
  ])

  expect(steps).toHaveLength(2)
  expect(steps[0]).toMatchObject({ id: '10', kind: 'error', status: 'error', durationLabel: '300ms' })
  expect(steps[1]).toMatchObject({ id: '11', kind: 'tool', status: 'done', title: '指标查询', durationLabel: '200ms' })
})

it.each([['LOGS child1：query_logs', 'METRICS child2：query_metrics'], ['delegate_roles', 'LOGS child：query_logs']])('keeps ambiguous starts %s and %s separate', (a, b) => {
  const steps = aggregateTimelineSteps([['TOOL_STARTED', a], ['TOOL_STARTED', b], ['EVIDENCE_SAVED', 'aaaa: CLICKHOUSE_LOGS 有观测']].map(([type, text], i) => ({ id: String(i), runId: 'r', type: type!, summary: `${text} [call:call_0]`, createdAt: '2026-01-01T00:00:00Z' })))
  expect(steps).toHaveLength(3)
  expect(steps.every(step => !step.durationLabel && step.rawEvents.length === 1)).toBe(true)
  expect(steps.map(step => step.evidenceId)).toEqual([undefined, undefined, 'aaaa'])
})

it('pairs reused call_0 across roles by immutable invocation id', () => {
  const events = [['a','TOOL_STARTED','LOGS'],['b','TOOL_STARTED','METRICS'],['b','EVIDENCE_SAVED','bbbb: CLICKHOUSE_METRICS 有观测'],['a','EVIDENCE_SAVED','aaaa: CLICKHOUSE_LOGS 有观测']]
  const steps = aggregateTimelineSteps(events.map(([id,type,text], i) => ({ id: String(i), invocationId: id!, runId:'run', type:type!, summary: `${text} [call:call_0]`, createdAt:'2026-01-01T00:00:00Z' })))
  expect(steps.map(s => s.evidenceId)).toEqual(['aaaa','bbbb'])
})
it('maps new analysis tools and TOOL_APPROVAL_DENIED events accurately', () => {
  const steps = aggregateTimelineSteps([
    { id: '20', runId: 'r1', type: 'TOOL_STARTED', summary: '请求受控工具；服务端校验权限 [call:p1]', createdAt: '2026-01-01T00:00:01.000Z' },
    { id: '21', runId: 'r1', type: 'EVIDENCE_SAVED', summary: '11111111-1111-1111-1111-111111111111: CLICKHOUSE_LOG_PATTERNS 有观测 [call:p1]', createdAt: '2026-01-01T00:00:01.100Z' },
    { id: '22', runId: 'r1', type: 'TOOL_STARTED', summary: '请求受控工具；服务端校验权限 [call:b1]', createdAt: '2026-01-01T00:00:02.000Z' },
    { id: '23', runId: 'r1', type: 'EVIDENCE_SAVED', summary: '22222222-2222-2222-2222-222222222222: CLICKHOUSE_METRIC_BASELINE 有观测 [call:b1]', createdAt: '2026-01-01T00:00:02.150Z' },
    { id: '24', runId: 'r1', type: 'TOOL_APPROVAL_DENIED', summary: 'query_logs: APPROVAL_REJECTED [call:r1]', createdAt: '2026-01-01T00:00:03.000Z' },
  ])

  expect(steps[0]).toMatchObject({ title: '日志模式聚类', toolName: 'aggregate_log_patterns', status: 'done' })
  expect(steps[1]).toMatchObject({ title: '指标基线对比', toolName: 'compare_metric_baseline', status: 'done' })
  expect(steps[2]).toMatchObject({ title: '审批拒绝或过期（未执行）', kind: 'error', status: 'error' })
})
