import { expect, it } from 'vitest'
import { enrichTraceMatches, formatTraceDuration, groupSpanAttributes, summarizeTraceView } from './trace-parser'
const unknownCoverage = { populationCoverage: 'UNKNOWN', historicalPolicy: 'UNKNOWN', samplingPossible: true, requestTotalsAvailable: false, notice: '采样覆盖未知' } as const

it('computes trace durations, relative bars, and cached root operations accurately', () => {
  const cache = new Map([
    [
      't1',
      {
        traceId: 't1',
        start: '2026-01-01T00:00:00Z',
        end: '2026-01-01T00:01:00Z',
        state: 'READY' as const,
        completeness: 'UNKNOWN' as const,
        traceCoverage: unknownCoverage,
        missingParentIds: [],
        warnings: [],
        truncated: false,
        source: 'CLICKHOUSE',
        nodes: [
          {
            span: {
              traceId: 't1',
              spanId: 's1',
              parentSpanId: null,
              service: 'mock-gateway',
              instance: 'gw-1',
              name: 'POST /orders',
              kind: 'SERVER' as const,
              start: '2026-01-01T00:00:00.000Z',
              end: '2026-01-01T00:00:00.080Z',
              status: 'ERROR' as const,
              statusMessage: '504',
              attributes: {},
            },
            conflictingVariants: [],
            depth: 0,
            offsetMillis: 0,
            durationMillis: 80,
            warnings: [],
          },
        ],
      },
    ],
  ])

  const enriched = enrichTraceMatches(
    [
      {
        traceId: 't1',
        firstSeen: '2026-01-01T00:00:00.000Z',
        lastSeen: '2026-01-01T00:00:00.080Z',
        matchedSpanCount: 3,
        matchedErrorCount: 1,
      },
      {
        traceId: 't2',
        firstSeen: '2026-01-01T00:00:01.000Z',
        lastSeen: '2026-01-01T00:00:01.020Z',
        matchedSpanCount: 2,
        matchedErrorCount: 0,
      },
    ],
    cache,
  )

  expect(enriched[0]!.durationLabel).toBe('80ms')
  expect(enriched[0]!.relativePct).toBe(100)
  expect(enriched[0]!.status).toBe('ERROR')
  expect(enriched[0]!.rootService).toBe('mock-gateway')
  expect(enriched[0]!.rootOperation).toBe('POST /orders')

  expect(enriched[1]!.durationLabel).toBe('20ms')
  expect(enriched[1]!.relativePct).toBe(25)
  expect(enriched[1]!.status).toBe('NO_MATCHED_ERROR')
  expect(enriched[1]!.statusLabel).toBe('匹配无报错')
  expect(enriched[1]!.rootOperation).toBeNull()
})

it('formats sub-ms, ms, and second durations and groups span attributes semantically', () => {
  expect(formatTraceDuration(0)).toBe('0ms')
  expect(formatTraceDuration(1250)).toBe('1.25s')
  const groups = groupSpanAttributes({
    'http.method': 'POST',
    'db.system': 'postgresql',
    'otel.scope.name': 'gateway',
    'mock.epoch': '3',
    'empty.val': '',
  })
  expect(groups.map(g => g.label)).toEqual([
    'HTTP / RPC 属性',
    '数据库与依赖',
    '业务与运行时标签',
    'OTel 协议元信息',
  ])

  const summary = summarizeTraceView({
    traceId: 't1',
    start: '2026-01-01T00:00:00Z',
    end: '2026-01-01T00:01:00Z',
    state: 'READY',
    completeness: 'UNKNOWN', traceCoverage: unknownCoverage,
    missingParentIds: [],
    warnings: [],
    truncated: false,
    source: 'CLICKHOUSE',
    nodes: [
      {
        span: {
          traceId: 't1',
          spanId: 's1',
          parentSpanId: null,
          service: 'mock-gateway',
          instance: 'gw-1',
          name: 'POST /orders',
          kind: 'SERVER',
          start: '2026-01-01T00:00:00Z',
          end: '2026-01-01T00:00:00.080Z',
          status: 'OK',
          statusMessage: '',
          attributes: {},
        },
        conflictingVariants: [],
        depth: 0,
        offsetMillis: 0,
        durationMillis: 80,
        warnings: [],
      },
    ],
  })
  expect(summary.totalDurationMillis).toBe(80)
  expect(summary.services[0]!.name).toBe('mock-gateway')
})
