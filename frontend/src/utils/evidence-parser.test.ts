import { expect, it } from 'vitest'
import { parseEvidenceItem } from './evidence-parser'

it('allows only internal observed-evidence navigation and never propagates credentials', () => {
  const evidence = (content: unknown) => parseEvidenceItem({
    id: 'ev', runId: 'r', source: 'CLICKHOUSE_LOGS', hasObservations: true, createdAt: 'now',
    content: JSON.stringify(content),
  })
  expect(evidence({ navigation: { path: 'https://untrusted.invalid', query: {} } }).navigation).toBeNull()
  expect(evidence({ navigation: { path: '/traces', query: { start: 'start', end: 'end', traceId: 'trace', token: 'secret' } } }).navigation)
    .toEqual({ path: '/traces', query: { start: 'start', end: 'end', traceId: 'trace' } })
  expect(parseEvidenceItem({
    id: 'ev', runId: 'r', source: 'CLICKHOUSE_LOGS', hasObservations: true, createdAt: 'now', content: 'not-json',
  }).navigation).toBeNull()
})

it('preserves current and preceding baseline windows and drill-down labels', () => {
  const scope = {service:'orders', queryStart:'2026-01-01T01:00:00Z',queryEnd:'2026-01-01T02:00:00Z',baselineStart:'2026-01-01T00:00:00Z',baselineEnd:'2026-01-01T01:00:00Z',viewTruncated:true}
  const parsed = parseEvidenceItem({id:'ev',runId:'r',source:'CLICKHOUSE_METRIC_BASELINE',hasObservations:true,createdAt:'now',scope,
    content:JSON.stringify({ observations:{current:[{mean:0}],baseline:[{mean:3}]}, navigation:{path:'/metrics',query:{start:scope.queryStart,end:scope.queryEnd,labelKey:'route',labelValue:'/cart'}} })})
  expect(parsed).toMatchObject({kind:'METRIC_BASELINE',scope,navigation:{query:{labelKey:'route',labelValue:'/cart'}},summaryPairs:[{key:'当前窗',value:'[{"mean":0}]'},{key:'前置基线窗',value:'[{"mean":3}]'}]})
})

it('parses KNOWLEDGE evidence including degraded vector search reasoning', () => {
  const parsed = parseEvidenceItem({
    id: 'ev-1',
    runId: 'run-1',
    source: 'KNOWLEDGE',
    hasObservations: false,
    createdAt: '2026-01-01T00:00:00Z',
    content: JSON.stringify({
      mode: 'KEYWORD',
      query: 'mock-orders 504 timeout',
      matches: [],
      hasMore: false,
      indexCoverage: 'PARTIAL',
      degradedReason: 'EMBEDDING_NOT_CONFIGURED',
    }),
  })

  expect(parsed.kind).toBe('KNOWLEDGE')
  if (parsed.kind === 'KNOWLEDGE') {
    expect(parsed.sourceLabel).toBe('知识库匹配')
    expect(parsed.modeLabel).toBe('关键词检索')
    expect(parsed.degradedText).toContain('未配置向量检索模型')
    expect(parsed.matches).toHaveLength(0)
  }
})

it('parses CLICKHOUSE_LOGS evidence and unwraps OTel JSON messages', () => {
  const parsed = parseEvidenceItem({
    id: 'ev-2',
    runId: 'run-1',
    source: 'CLICKHOUSE_LOGS',
    hasObservations: true,
    createdAt: '2026-01-01T00:00:00Z',
    content: JSON.stringify({
      service: 'mock-gateway',
      keyword: '504',
      ingestion: 'CAUGHT_UP',
      queryState: 'READY',
      truncated: false,
      rows: [
        {
          eventId: 'e1',
          timestamp: '2026-01-01T00:00:00Z',
          service: 'mock-gateway',
          instance: 'gw-1',
          severity: 'ERROR',
          traceId: '00000000000000000000000000000001',
          spanId: '0000000000000002',
          message: JSON.stringify({ body: 'simulated gateway returned HTTP 504', attributes: { 'mock.epoch': '1' } }),
          body: 'simulated gateway returned HTTP 504',
          attributes: [{ key: 'mock.epoch', value: '1', empty: false }],
          protocol: [],
          structured: true,
        },
      ],
    }),
  })

  expect(parsed.kind).toBe('LOGS')
  if (parsed.kind === 'LOGS') {
    expect(parsed.rows).toHaveLength(1)
    expect(parsed.rows[0]!.parsed.displayBody).toBe('simulated gateway returned HTTP 504')
  }
})

it('falls back gracefully on plain text or malformed evidence payloads', () => {
  const parsed = parseEvidenceItem({
    id: 'ev-3',
    runId: 'run-1',
    source: 'CLICKHOUSE_LOGS',
    hasObservations: true,
    createdAt: '2026-01-01T00:00:00Z',
    content: 'HikariPool timeout',
  })

  expect(parsed.kind).toBe('GENERIC')
  if (parsed.kind === 'GENERIC') {
    expect(parsed.rawText).toBe('HikariPool timeout')
  }
})

it('prefers full-window metric summaries over truncated 30-point excerpts', () => {
  const parsed = parseEvidenceItem({
    id: 'ev-4',
    runId: 'run-1',
    source: 'CLICKHOUSE_QUERY_METRICS',
    hasObservations: true,
    createdAt: '2026-01-01T00:00:00Z',
    content: JSON.stringify({
      service: 'mock-orders',
      ingestion: 'CAUGHT_UP',
      agentViewTruncated: true,
      observations: {
        truncated: true,
        series: [
          {
            identity: { service: 'mock-orders', instance: 'i-1', name: 'pool.usage', kind: 'GAUGE', unit: '1', labels: {} },
            totalPoints: 45,
            pointsTruncated: true,
            windowLatest: 0.95,
            windowMin: 0.1,
            windowMax: 0.98,
            points: [{ value: 0.2 }, { value: 0.3 }],
          },
        ],
      },
    }),
  })

  expect(parsed.kind).toBe('QUERY_METRICS')
  if (parsed.kind === 'QUERY_METRICS') {
    expect(parsed.sourceTruncated).toBe(true)
    expect(parsed.agentViewTruncated).toBe(true)
    expect(parsed.series[0]).toMatchObject({
      pointCount: 2,
      totalPoints: 45,
      pointsTruncated: true,
      latest: 0.95,
      min: 0.1,
      max: 0.98,
    })
  }
})
