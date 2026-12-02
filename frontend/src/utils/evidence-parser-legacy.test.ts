import { expect, it } from 'vitest'
import { parseEvidenceItem } from './evidence-parser'

function logEvidence(row: Record<string, unknown>) {
  return parseEvidenceItem({
    id: 'ev-legacy', runId: 'run-1', source: 'CLICKHOUSE_LOGS', hasObservations: true, createdAt: '2026-01-01T00:00:00Z',
    content: JSON.stringify({ service: 'mock-gateway', keyword: '504', ingestion: 'CAUGHT_UP', queryState: 'READY', truncated: false,
      rows: [{ eventId: 'e1', timestamp: '2026-01-01T00:00:00Z', service: 'mock-gateway', instance: 'gw-1', severity: 'ERROR', traceId: null, spanId: null, ...row }] }),
  })
}

it('legacy CLICKHOUSE_LOGS evidence without body parses the message JSON into body, attributes and protocol', () => {
  const parsed = logEvidence({ message: JSON.stringify({ body: 'gateway 504', attributes: { 'mock.epoch': '1' }, scope: 'mock-scope', eventName: 'http.error' }) })
  expect(parsed.kind).toBe('LOGS')
  if (parsed.kind !== 'LOGS') return
  const row = parsed.rows[0]!
  expect(row.entry.structured).toBe(true)
  expect(row.entry.body).toBe('gateway 504')
  expect(row.parsed.displayBody).toBe('gateway 504')
  expect(row.parsed.attributeFields.map(f => [f.key, f.value])).toContainEqual(['mock.epoch', '1'])
  expect(row.parsed.protocolFields.map(f => f.key)).toEqual(expect.arrayContaining(['scope', 'eventName']))
  expect(row.parsed.isJson).toBe(true)
})

it('legacy CLICKHOUSE_LOGS evidence with plain text message shows the text and is not structured', () => {
  const parsed = logEvidence({ message: 'HikariPool timeout' })
  expect(parsed.kind).toBe('LOGS')
  if (parsed.kind !== 'LOGS') return
  const row = parsed.rows[0]!
  expect(row.parsed.displayBody).toBe('HikariPool timeout')
  expect(row.parsed.attributeFields).toEqual([])
  expect(row.parsed.protocolFields).toEqual([])
  expect(row.parsed.isJson).toBe(false)
})

it('new-format CLICKHOUSE_LOGS evidence uses the backend body and fields and does not reparse message', () => {
  const parsed = logEvidence({ message: JSON.stringify({ body: 'from message', attributes: { a: 'x' } }), body: 'from backend', attributes: [{ key: 'k', value: 'v', empty: false }], protocol: [], structured: true })
  expect(parsed.kind).toBe('LOGS')
  if (parsed.kind !== 'LOGS') return
  const row = parsed.rows[0]!
  expect(row.parsed.displayBody).toBe('from backend')
  expect(row.parsed.attributeFields.map(f => f.key)).toEqual(['k'])
})
