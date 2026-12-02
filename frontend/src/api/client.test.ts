import { afterEach, describe, expect, it, vi } from 'vitest'
import { api, ApiError, setUnauthorizedHandler } from './client'

afterEach(() => vi.unstubAllGlobals())
describe('API boundary', () => {
  it('keeps empty results distinct from failed queries', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('[]', { status: 200 })))
    expect(await api('/tasks')).toEqual([])
  })
  it('reports expired authentication without exposing a response body', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('', { status: 401 })))
    await expect(api('/tasks')).rejects.toMatchObject({ status: 401, message: '请先登录或重新登录' })
  })
  it('loads CSRF before a write and sends it with same-origin cookies', async () => {
    const fetcher = vi.fn().mockResolvedValueOnce(new Response('{"headerName":"X-CSRF-TOKEN","token":"test"}'))
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
    vi.stubGlobal('fetch', fetcher)
    await api('/session/logout', { method: 'POST' })
    expect(fetcher.mock.calls[1]?.[1].headers.get('X-CSRF-TOKEN')).toBe('test')
    expect(fetcher.mock.calls[1]?.[1].credentials).toBe('same-origin')
  })
  it('preserves wrong-password feedback instead of treating it as an expired session', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('{"code":"INVALID_CREDENTIALS","message":"用户名或密码错误"}', { status: 401 })))
    await expect(api('/session/login')).rejects.toMatchObject({ status: 401, code: 'INVALID_CREDENTIALS', message: '用户名或密码错误' })
  })
  it('notifies the session-expiry handler once per protected 401 but not for a wrong-password login', async () => {
    const expired = vi.fn()
    setUnauthorizedHandler(expired)
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('', { status: 401 })))
    await expect(api('/tasks')).rejects.toMatchObject({ status: 401 })
    expect(expired).toHaveBeenCalledTimes(1)
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('{"code":"INVALID_CREDENTIALS","message":"x"}', { status: 401 })))
    await expect(api('/session/login')).rejects.toMatchObject({ status: 401 })
    expect(expired).toHaveBeenCalledTimes(1)
    setUnauthorizedHandler(null)
  })
  it('preserves typed API errors', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('{"code":"INVALID_WINDOW","message":"时间范围无效"}', { status: 400 })))
    await expect(api('/tasks')).rejects.toBeInstanceOf(ApiError)
  })
  it('propagates an explicit AbortError instead of disguising a cancelled request as a network failure', async () => {
    const aborted = new DOMException('The operation was aborted.', 'AbortError')
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(aborted))
    await expect(api('/tasks', { signal: new AbortController().signal })).rejects.toBe(aborted)
    const rejection = await api('/tasks', { signal: new AbortController().signal }).catch((error: unknown) => error)
    expect(rejection).not.toBeInstanceOf(ApiError)
    expect((rejection as Error).name).toBe('AbortError')
  })
})
