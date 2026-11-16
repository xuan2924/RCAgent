import { afterEach, expect, it, vi } from 'vitest'
import { embedding } from './embedding'
afterEach(() => vi.unstubAllGlobals())
it('treats successful retry 204 as success and sends the confirmed version with CSRF', async () => {
  const fetcher = vi.fn().mockResolvedValueOnce(new Response(JSON.stringify({ headerName: 'X-CSRF-TOKEN', token: 'test-token' }), { status: 200 }))
    .mockResolvedValueOnce(new Response(null, { status: 204 }))
  vi.stubGlobal('fetch', fetcher)
  await expect(embedding.retry({ version: 3, confirmed: true })).resolves.toBeUndefined()
  expect(fetcher).toHaveBeenCalledTimes(2)
  expect(fetcher.mock.calls[1][0]).toBe('/api/knowledge/embedding/retry-failed')
  const request = fetcher.mock.calls[1][1] as RequestInit
  expect(new Headers(request.headers).get('X-CSRF-TOKEN')).toBe('test-token')
  expect(JSON.parse(request.body as string)).toEqual({ version: 3, confirmed: true })
})
