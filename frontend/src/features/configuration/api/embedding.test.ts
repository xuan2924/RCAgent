import { afterEach, expect, it, vi } from 'vitest'
import { embedding, type EmbeddingStatus } from './embedding'

const status: EmbeddingStatus = {
  settings: { version: 2, enabled: true, model: 'embedding', dimensions: 1536, minimumScore: 0.2, providerIdentity: 'space' },
  keyConfigured: true,
  providerMatches: true,
  counts: { total: 70, ready: 64, pending: 6 },
  indexer: { running: false, lastErrorCode: null, lastBatchSize: 64, lastPublished: 64, lastFailed: 0, lastRunAt: '2026-01-01T00:00:00Z' },
}

afterEach(() => vi.unstubAllGlobals())

it('reads the automatic batch indexer status', async () => {
  const fetcher = vi.fn().mockResolvedValueOnce(new Response(JSON.stringify(status), { status: 200 }))
  vi.stubGlobal('fetch', fetcher)
  await expect(embedding.status()).resolves.toEqual(status)
  expect(fetcher.mock.calls[0][0]).toBe('/api/knowledge/embedding')
})

it('sends confirmed configuration changes with CSRF and the version fence', async () => {
  const fetcher = vi.fn().mockResolvedValueOnce(new Response(JSON.stringify({ headerName: 'X-CSRF-TOKEN', token: 'test-token' }), { status: 200 }))
    .mockResolvedValueOnce(new Response(JSON.stringify(status), { status: 200 }))
  vi.stubGlobal('fetch', fetcher)
  await embedding.configure({ version: 1, enabled: true, model: 'embedding', dimensions: 1536, minimumScore: 0.2, confirmed: true })
  expect(fetcher.mock.calls[1][0]).toBe('/api/knowledge/embedding')
  const request = fetcher.mock.calls[1][1] as RequestInit
  expect(request.method).toBe('PUT')
  expect(new Headers(request.headers).get('X-CSRF-TOKEN')).toBe('test-token')
  expect(JSON.parse(request.body as string)).toEqual({ version: 1, enabled: true, model: 'embedding', dimensions: 1536, minimumScore: 0.2, confirmed: true })
})
