import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { router } from './router'
beforeEach(async () => { setActivePinia(createPinia()); await router.push('/login') })
afterEach(() => vi.unstubAllGlobals())
it('redirects expired authentication to login', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('', { status: 401 })))
  await router.push('/tasks'); expect(router.currentRoute.value.path).toBe('/login')
})
it('does not describe an unavailable backend as a login problem', async () => {
  vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('offline')))
  await router.push('/tasks'); expect(router.currentRoute.value.path).toBe('/unavailable')
})
it('serves the alias and domain maintenance page to an authenticated user', async () => {
  vi.stubGlobal('fetch', vi.fn(() => Promise.resolve(new Response('{"username":"admin"}'))))
  await router.push('/aliases'); expect(router.currentRoute.value.path).toBe('/aliases')
})
it('serves the outbound delivery page to an authenticated user', async () => {
  vi.stubGlobal('fetch', vi.fn(() => Promise.resolve(new Response('{"username":"admin"}'))))
  await router.push('/deliveries'); expect(router.currentRoute.value.path).toBe('/deliveries')
})
it('allows the authenticated administrator to read tasks and knowledge base', async () => {
  vi.stubGlobal('fetch', vi.fn(() => Promise.resolve(new Response('{"username":"admin"}'))))
  await router.push('/tasks'); expect(router.currentRoute.value.path).toBe('/tasks')
  await router.push('/knowledge'); expect(router.currentRoute.value.path).toBe('/knowledge')
})
