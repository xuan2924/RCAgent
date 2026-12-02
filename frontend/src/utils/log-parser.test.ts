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

it('uses backend-parsed body, picks top attribute highlights, and carries protocol noise flags', () => {
  const result = parseLogPayload({
    eventId: 'evt-1',
    timestamp: '2026-01-01T00:00:00.123Z',
    service: 'mock-gateway',
    instance: 'gw-1',
    severity: 'ERROR',
    traceId: '00000000000000000000000000000001',
    spanId: '0000000000000002',
    body: 'simulated gateway returned HTTP 504 waiting for mock-orders',
    structured: true,
    attributes: [
      { key: 'mock.epoch', value: '7', empty: false },
      { key: 'rcagent.source', value: 'mock', empty: false },
      { key: 'http.status_code', value: '504', empty: false },
      { key: 'extra.field', value: 'ignored-in-top-3', empty: false },
      { key: 'blank', value: '', empty: true },
    ],
    protocol: [
      { key: 'scopeSchemaUrl', value: '', empty: true },
      { key: 'droppedAttributes', value: '0', empty: true },
      { key: 'scope', value: 'gateway', empty: false },
    ],
  })

  expect(result.isJson).toBe(true)
  expect(result.displayBody).toBe('simulated gateway returned HTTP 504 waiting for mock-orders')
  expect(result.highlights.map(h => `${h.key}=${h.value}`)).toEqual([
    'mock.epoch=7',
    'rcagent.source=mock',
    'http.status_code=504',
  ])
  expect(result.attributeFields.map(f => f.key)).not.toContain('blank')
  expect(result.protocolFields.find(f => f.key === 'scopeSchemaUrl')?.isNoiseEmpty).toBe(true)
  expect(result.protocolFields.find(f => f.key === 'droppedAttributes')?.isNoiseEmpty).toBe(true)
  expect(result.protocolFields.find(f => f.key === 'scope')?.isNoiseEmpty).toBe(false)
})

it('keeps plain text and untrusted HTML bodies inert without highlights', () => {
  const result = parseLogPayload({
    eventId: 'evt-2',
    timestamp: '2026-01-01T00:00:00Z',
    service: 'orders',
    instance: 'one',
    severity: 'INFO',
    traceId: null,
    spanId: null,
    body: '<script>untrusted()</script>',
    structured: false,
    attributes: [],
    protocol: [],
  })
  expect(result.isJson).toBe(false)
  expect(result.displayBody).toBe('<script>untrusted()</script>')
  expect(result.highlights).toEqual([])
  expect(result.attributeFields).toEqual([])
})
