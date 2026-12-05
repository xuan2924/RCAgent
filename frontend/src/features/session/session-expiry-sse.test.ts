import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { QueryClient } from '@tanstack/vue-query'
import { api, setUnauthorizedHandler } from '../../shared/api/client'
import { closeAllRunSubscriptions, subscribeRun } from '../tasks/detail/api/agent-run'
import { installSessionExpiry } from './session-expiry'
import { useSession } from './store'

beforeEach(() => setActivePinia(createPinia()))
afterEach(() => { setUnauthorizedHandler(null); vi.unstubAllGlobals() })

function fakeSource() {
  return { readyState: 1, onopen: null, onerror: null, addEventListener: vi.fn(), close: vi.fn() }
}

it('closes every open SSE subscription directly on a protected 401, without waiting for unmount', async () => {
  const client = new QueryClient()
  const router = { currentRoute: { value: { path: '/tasks/a' } }, replace: vi.fn().mockReturnValue(new Promise(() => {})) }
  const session = useSession()
  session.username = 'viewer1'
  installSessionExpiry({ client, router, session, closeStreams: closeAllRunSubscriptions })
  const first = fakeSource(), second = fakeSource()
  const states: string[] = []
  subscribeRun('a', vi.fn(), s => states.push(s), vi.fn(), '0', () => first as unknown as EventSource)
  subscribeRun('b', vi.fn(), vi.fn(), vi.fn(), '0', () => second as unknown as EventSource)
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('', { status: 401 })))
  await expect(api('/tasks')).rejects.toMatchObject({ status: 401 })
  expect(first.close).toHaveBeenCalledTimes(1)
  expect(second.close).toHaveBeenCalledTimes(1)
  expect(states.at(-1)).toBe('closed')
})

it('does not close SSE subscriptions on a wrong-password login response', async () => {
  const client = new QueryClient()
  const router = { currentRoute: { value: { path: '/login' } }, replace: vi.fn() }
  const session = useSession()
  installSessionExpiry({ client, router, session, closeStreams: closeAllRunSubscriptions })
  const source = fakeSource()
  const close = subscribeRun('a', vi.fn(), vi.fn(), vi.fn(), '0', () => source as unknown as EventSource)
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('{"code":"INVALID_CREDENTIALS","message":"x"}', { status: 401 })))
  await expect(api('/session/login')).rejects.toMatchObject({ status: 401 })
  expect(source.close).not.toHaveBeenCalled()
  close()
})
