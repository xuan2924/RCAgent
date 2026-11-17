import { expect, it } from 'vitest'
import { aggregateTimelineSteps, groupTimelineItems } from './timeline'

it('maps all backend tool sources accurately, deduplicates identical events, and collapses consecutive empty probes', () => {
  const steps = aggregateTimelineSteps([
    { id: '1', runId: 'r1', type: 'RUN_STARTED', summary: '开始诊断；覆盖完整性未知', createdAt: '2026-01-01T00:00:00.000Z' },
    { id: '2', runId: 'r1', type: 'TOOL_STARTED', summary: '请求受控工具；服务端校验权限', createdAt: '2026-01-01T00:00:01.000Z' },
    { id: '3', runId: 'r1', type: 'EVIDENCE_SAVED', summary: 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa: CLICKHOUSE_LIST_METRICS 未获得观测', createdAt: '2026-01-01T00:00:01.050Z' },
    { id: '4', runId: 'r1', type: 'TOOL_STARTED', summary: '请求受控工具；服务端校验权限', createdAt: '2026-01-01T00:00:02.000Z' },
    { id: '5', runId: 'r1', type: 'EVIDENCE_SAVED', summary: 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb: KNOWLEDGE 未获得观测', createdAt: '2026-01-01T00:00:02.020Z' },
    // Duplicate event in same millisecond should be removed
    { id: '6', runId: 'r1', type: 'TOOL_STARTED', summary: '请求受控工具；服务端校验权限', createdAt: '2026-01-01T00:00:03.000Z' },
    { id: '7', runId: 'r1', type: 'TOOL_STARTED', summary: '请求受控工具；服务端校验权限', createdAt: '2026-01-01T00:00:03.000Z' },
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
