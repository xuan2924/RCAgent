import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  createDefaultDiscoveryWindow,
  discoverMetrics,
  discoverServices,
  isValidServiceName,
  normalizeDiscoveryWindow,
} from './discovery'

afterEach(() => vi.unstubAllGlobals())

describe('discovery api helpers', () => {
  it('validates and normalizes discovery windows to millisecond ISO UTC', () => {
    expect(normalizeDiscoveryWindow('', '2026-01-01T01:00:00Z')).toBeNull()
    expect(normalizeDiscoveryWindow('2026-01-01T01:00:00Z', '2026-01-01T01:00:00Z')).toBeNull()
    expect(normalizeDiscoveryWindow('2026-01-01T02:00:00Z', '2026-01-01T01:00:00Z')).toBeNull()
    expect(normalizeDiscoveryWindow('2026-01-01T00:00:00Z', '2026-01-02T00:00:00.001Z')).toBeNull()

    expect(normalizeDiscoveryWindow('2026-01-01T00:00:00.123456Z', '2026-01-01T01:00:00.456789Z')).toEqual({
      start: '2026-01-01T00:00:00.123Z',
      end: '2026-01-01T01:00:00.456Z',
    })
  })

  it('creates a 1-hour millisecond-precision default discovery window', () => {
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2026-05-01T12:00:00.500Z'))
    expect(createDefaultDiscoveryWindow()).toEqual({
      start: '2026-05-01T11:00:00.500Z',
      end: '2026-05-01T12:00:00.500Z',
    })
    vi.useRealTimers()
  })

  it('validates service names against backend constraints', () => {
    expect(isValidServiceName('checkout-api')).toBe(true)
    expect(isValidServiceName('svc.v1:8080_prod')).toBe(true)
    expect(isValidServiceName('')).toBe(false)
    expect(isValidServiceName('bad service')).toBe(false)
  })

  it('requests services and metrics discovery endpoints with expected query params', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response(JSON.stringify({ services: ['checkout'], truncated: false, start: '2026-01-01T00:00:00.000Z', end: '2026-01-01T01:00:00.000Z', nextCursor: null }), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ metrics: [{ name: 'req_total', kind: 'COUNTER', unit: '1', labelKeys: ['status'], labelsTruncated: false }], truncated: false, start: '2026-01-01T00:00:00.000Z', end: '2026-01-01T01:00:00.000Z', nextCursor: null }), { status: 200 }))
    vi.stubGlobal('fetch', fetchMock)

    const window = { start: '2026-01-01T00:00:00.000Z', end: '2026-01-01T01:00:00.000Z', nextCursor: null }
    const servicesRes = await discoverServices(window)
    const metricsRes = await discoverMetrics('checkout', window)

    expect(servicesRes.services).toEqual(['checkout'])
    expect(metricsRes.metrics[0]?.kind).toBe('COUNTER')
    expect(fetchMock.mock.calls[0]?.[0]).toBe('/api/telemetry/services?start=2026-01-01T00%3A00%3A00.000Z&end=2026-01-01T01%3A00%3A00.000Z')
    expect(fetchMock.mock.calls[1]?.[0]).toBe('/api/telemetry/metrics?service=checkout&start=2026-01-01T00%3A00%3A00.000Z&end=2026-01-01T01%3A00%3A00.000Z')
  })
})
