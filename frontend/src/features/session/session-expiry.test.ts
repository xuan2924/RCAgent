import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { QueryClient } from '@tanstack/vue-query'
import { api, setUnauthorizedHandler } from '../../shared/api/client'
import { installSessionExpiry } from './session-expiry'
import { useSession } from './store'

beforeEach(() => setActivePinia(createPinia()))
afterEach(() => { setUnauthorizedHandler(null); vi.unstubAllGlobals() })

function setup(path = '/tasks') {
  const client = new QueryClient()
  const router = { currentRoute: { value: { path } }, replace: vi.fn().mockResolvedValue(undefined) }
  const session = useSession()
  session.username = 'viewer1'
  const closeStreams = vi.fn()
  installSessionExpiry({ client, router, session, closeStreams })
  return { client, router, session, closeStreams }
}

it('clears the session, stops all queries and redirects to login on a protected 401', async () => {
  const { client, router, session, closeStreams } = setup()
  const cancel = vi.spyOn(client, 'cancelQueries')
  const clear = vi.spyOn(client, 'clear')
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('', { status: 401 })))
  await expect(api('/tasks')).rejects.toMatchObject({ status: 401 })
  expect(session.username).toBeNull()
  expect(cancel).toHaveBeenCalled()
  expect(clear).toHaveBeenCalled()
  expect(closeStreams).toHaveBeenCalledTimes(1)
  expect(router.replace).toHaveBeenCalledWith('/login')
})

it('does not redirect again when already on the login page', async () => {
  const { router } = setup('/login')
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('', { status: 401 })))
  await expect(api('/tasks')).rejects.toMatchObject({ status: 401 })
  expect(router.replace).not.toHaveBeenCalled()
})

it('keeps the session after a wrong-password login response', async () => {
  const { router, session } = setup('/login')
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('{"code":"INVALID_CREDENTIALS","message":"x"}', { status: 401 })))
  await expect(api('/session/login')).rejects.toMatchObject({ status: 401 })
  expect(session.username).toBe('viewer1')
  expect(router.replace).not.toHaveBeenCalled()
})
