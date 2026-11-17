import { expect, it } from 'vitest'
import { parseLogPayload, tryParseJsonRecursive } from './log-parser'

it('recursively unescapes double-encoded JSON strings safely', () => {
  const doubleEncoded = JSON.stringify(
    JSON.stringify({
      body: 'simulated gateway returned HTTP 504 waiting for mock-orders',
      attributes: { 'mock.epoch': '12', 'rcagent.source': 'mock' },
      scopeSchemaUrl: '',
      droppedAttributes: 0,
    }),
  )
  const parsed = tryParseJsonRecursive(doubleEncoded)
  expect(parsed).toMatchObject({
    body: 'simulated gateway returned HTTP 504 waiting for mock-orders',
    attributes: { 'mock.epoch': '12', 'rcagent.source': 'mock' },
  })
})

it('extracts readable body, top attribute highlights, and flags empty OTel protocol noise', () => {
  const result = parseLogPayload({
    eventId: 'evt-1',
    timestamp: '2026-01-01T00:00:00.123Z',
    service: 'mock-gateway',
    instance: 'gw-1',
    severity: 'ERROR',
    traceId: '00000000000000000000000000000001',
    spanId: '0000000000000002',
    message: JSON.stringify({
      body: 'simulated gateway returned HTTP 504 waiting for mock-orders',
      attributes: {
        'mock.epoch': '7',
        'rcagent.source': 'mock',
        'http.status_code': '504',
        'extra.field': 'ignored-in-top-3',
      },
      scope: 'gateway',
      scopeVersion: '',
      scopeAttributes: {},
      scopeSchemaUrl: '',
      eventName: '',
      droppedAttributes: 0,
      timestampBasis: 'EVENT_TIME',
    }),
  })

  expect(result.isJson).toBe(true)
  expect(result.displayBody).toBe('simulated gateway returned HTTP 504 waiting for mock-orders')
  expect(result.highlights.map(h => `${h.key}=${h.value}`)).toEqual([
    'mock.epoch=7',
    'rcagent.source=mock',
    'http.status_code=504',
  ])
  expect(result.protocolFields.find(f => f.key === 'scopeSchemaUrl')?.isNoiseEmpty).toBe(true)
  expect(result.protocolFields.find(f => f.key === 'droppedAttributes')?.isNoiseEmpty).toBe(true)
  expect(result.protocolFields.find(f => f.key === 'scope')?.isNoiseEmpty).toBe(false)
})

it('falls back safely on plain text and untrusted HTML strings without throwing', () => {
  const result = parseLogPayload({
    eventId: 'evt-2',
    timestamp: '2026-01-01T00:00:00Z',
    service: 'orders',
    instance: 'one',
    severity: 'INFO',
    traceId: null,
    spanId: null,
    message: '<script>untrusted()</script>',
  })
  expect(result.isJson).toBe(false)
  expect(result.displayBody).toBe('<script>untrusted()</script>')
  expect(result.highlights).toEqual([])
})
