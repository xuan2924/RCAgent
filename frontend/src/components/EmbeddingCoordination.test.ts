import { createPinia } from 'pinia'
import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { afterEach, expect, it, vi } from 'vitest'
import EmbeddingPanel from './EmbeddingPanel.vue'

const idle = { settings: { version: 1, enabled: true, model: 'embedding', dimensions: 2, minimumScore: 0, providerIdentity: 'space' }, keyConfigured: true, providerMatches: true, executionState: 'IDLE', counts: { pending: 2, indexing: 0, ready: 0, failed: 0 } }
const response = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status })
afterEach(() => vi.unstubAllGlobals())
function render(post: (input: Record<string, unknown>) => Promise<Response>, state = idle, csrf?: () => Response) {
  const submitted: Record<string, unknown>[] = [], recovered: Record<string, unknown>[] = []
  vi.stubGlobal('fetch', vi.fn(async (url: string, options?: RequestInit) => {
    if (url.endsWith('/session/csrf') && csrf) return csrf()
    if (url.endsWith('/session/csrf')) return response({ headerName: 'X-CSRF-TOKEN', token: 'test-csrf' })
    if (url.endsWith('/index-next')) { const input = JSON.parse(String(options?.body)); submitted.push(input); return post(input) }
    if (url.endsWith('/retry-failed')) { recovered.push(JSON.parse(String(options?.body))); state.executionState = 'IDLE'; return new Response(null, { status: 204 }) }
    return response(state)
  }))
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
  const pinia = createPinia()
  const mountPanel = () => mount(EmbeddingPanel, { global: { plugins: [pinia, [VueQueryPlugin, { queryClient: client }]] } })
  let wrapper = mountPanel()
  const button = (label: string) => wrapper.findAll('button').find(button => button.text() === label)!
  const consent = async () => { await wrapper.findAll('input[type=checkbox]')[2]!.setValue(true) }
  return { get wrapper() { return wrapper }, submitted, recovered, button, consent, remount: () => { wrapper.unmount(); client.clear(); wrapper = mountPanel() }, dispose: () => { wrapper.unmount(); client.clear() } }
}
it.each(['NETWORK', 'EMBEDDING_COORDINATION_UNAVAILABLE', 'EMBEDDING_BUSY'])('retries %s and RUNNING with one request ID; only a new confirmed action advances', async code => {
  let calls = 0
  const fixture = render(async () => {
    calls++
    if (calls === 1) {
      if (code === 'NETWORK') throw new TypeError('offline')
      return response({ code, message: '生成暂不可用' }, code === 'EMBEDDING_BUSY' ? 409 : 503)
    }
    return response({ state: calls === 2 ? 'RUNNING' : 'READY', entryId: 'entry' })
  })
  try {
    await flushPromises(); expect(fixture.submitted).toHaveLength(0)
    await fixture.consent(); await fixture.button('建立下一条索引').trigger('click'); await flushPromises()
    const first = fixture.submitted[0]!
    expect(first.requestId).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i)
    await fixture.button('重试同一索引请求').trigger('click'); await flushPromises()
    expect(fixture.submitted.at(-1)).toEqual(first)
    expect(fixture.wrapper.text()).toContain('同一请求仍在处理中')
    await fixture.button('重试同一索引请求').trigger('click'); await flushPromises()
    expect(fixture.submitted.at(-1)).toEqual(first)
    expect(fixture.wrapper.text()).toContain('索引已发布')
    await fixture.consent(); await fixture.button('建立下一条索引').trigger('click'); await flushPromises()
    expect(fixture.submitted.at(-1)!.requestId).not.toBe(first.requestId)
    expect(fixture.submitted).toHaveLength(4)
  } finally { fixture.dispose() }
})
it('requires explicit expired-request recovery and does not generate from status refresh or recovery', async () => {
  const fixture = render(async () => response({ state: 'READY', entryId: 'entry' }), { ...idle, executionState: 'RETRY_REQUIRED' })
  try {
    await flushPromises()
    expect(fixture.wrapper.text()).toContain('需要显式恢复')
    await fixture.consent()
    expect(fixture.button('建立下一条索引').attributes('disabled')).toBeDefined()
    await fixture.button('重排失败或过期条目').trigger('click'); await flushPromises()
    expect(fixture.recovered).toEqual([{ version: 1, confirmed: true }])
    expect(fixture.submitted).toHaveLength(0)
    await fixture.consent(); await fixture.button('建立下一条索引').trigger('click'); await flushPromises()
    expect(fixture.submitted).toHaveLength(1)
  } finally { fixture.dispose() }
})
it.each(['FAILED', 'RETRY_REQUIRED', 'UNCERTAIN', 'EMBEDDING_GENERATION_FAILED', 'EMBEDDING_RETRY_REQUIRED', 'EMBEDDING_INTERRUPTED'])('shows %s without authorizing another generation until recovery', async state => {
  const fixture = render(async () => state.startsWith('EMBEDDING_')
    ? response({ code: state, message: '生成结果需核对' }, 409)
    : response({ state, entryId: 'entry' }))
  try {
    await flushPromises()
    expect(fixture.wrapper.text()).toContain('部分索引覆盖')
    await fixture.consent()
    await fixture.button('建立下一条索引').trigger('click'); await flushPromises()
    if (state === 'UNCERTAIN') expect(fixture.wrapper.text()).toContain('不会自动重发模型请求')
    await fixture.consent()
    expect(fixture.button('建立下一条索引').attributes('disabled')).toBeDefined()
    await fixture.button('刷新索引状态').trigger('click'); await flushPromises()
    expect(fixture.submitted).toHaveLength(1)
    await fixture.button('重排失败或过期条目').trigger('click'); await flushPromises()
    expect(fixture.recovered).toEqual([{ version: 1, confirmed: true }])
    expect(fixture.submitted).toHaveLength(1)
  } finally { fixture.dispose() }
})
it('keeps the original request version across a later saved configuration and does not auto-post on refresh', async () => {
  const state = structuredClone(idle)
  const fixture = render(async () => { throw new TypeError('response lost') }, state)
  try {
    await flushPromises(); await fixture.consent()
    await fixture.button('建立下一条索引').trigger('click'); await flushPromises()
    const original = fixture.submitted[0]
    state.settings.version = 2
    await fixture.button('刷新索引状态').trigger('click'); await flushPromises()
    expect(fixture.submitted).toHaveLength(1)
    await fixture.button('重试同一索引请求').trigger('click'); await flushPromises()
    expect(fixture.submitted[1]).toEqual(original)
    expect(fixture.submitted[1]!.version).toBe(1)
  } finally { fixture.dispose() }
})
it('shows a running deployment generation and blocks new generation and recovery', async () => {
  const fixture = render(async () => response({ state: 'READY', entryId: 'entry' }), { ...idle, executionState: 'PROCESSING' })
  try {
    await flushPromises(); await fixture.consent()
    expect(fixture.wrapper.text()).toContain('已有生成请求处理中')
    expect(fixture.button('建立下一条索引').attributes('disabled')).toBeDefined()
    expect(fixture.button('重排失败或过期条目').attributes('disabled')).toBeDefined()
    expect(fixture.submitted).toHaveLength(0)
    expect(fixture.recovered).toHaveLength(0)
  } finally { fixture.dispose() }
})

it.each([[401, 'csrf'], [403, 'csrf'], [401, 'index'], [403, 'index']] as const)('retains an uncertain request through %s at %s and a reauthenticated panel remount', async (httpStatus, boundary) => {
  let phase: 'network' | 'unauthenticated' | 'authenticated' = 'network'
  const denied = () => response({ code: 'UNAUTHENTICATED', message: '请重新登录' }, httpStatus)
  const fixture = render(async () => {
    if (phase === 'network') throw new TypeError('accepted response lost')
    if (phase === 'unauthenticated') return denied()
    return response({ state: 'READY', entryId: 'original-entry' })
  }, structuredClone(idle), () => phase === 'unauthenticated' && boundary === 'csrf' ? denied() : response({ headerName: 'X-CSRF-TOKEN', token: 'test-csrf' }))
  try {
    await flushPromises(); await fixture.consent()
    await fixture.button('建立下一条索引').trigger('click'); await flushPromises()
    const original = fixture.submitted[0]
    phase = 'unauthenticated'
    await fixture.button('重试同一索引请求').trigger('click'); await flushPromises()
    expect(fixture.wrapper.text()).toContain('请重新登录')
    expect(fixture.button('重试同一索引请求')).toBeDefined()
    phase = 'authenticated'
    fixture.remount(); await flushPromises()
    expect(fixture.button('建立下一条索引').attributes('disabled')).toBeDefined()
    expect(fixture.button('重试同一索引请求')).toBeDefined()
    await fixture.button('重试同一索引请求').trigger('click'); await flushPromises()
    expect(fixture.submitted.at(-1)).toEqual(original)
    expect(fixture.wrapper.text()).toContain('original-entry')
  } finally { fixture.dispose() }
})
it('does not let a late response from an unmounted panel discard a newer explicitly recovered intent', async () => {
  const state = structuredClone(idle)
  const resolvers: ((response: Response) => void)[] = []
  const fixture = render(() => new Promise(resolve => { resolvers.push(resolve) }), state)
  try {
    await flushPromises(); await fixture.consent()
    await fixture.button('建立下一条索引').trigger('click'); await flushPromises()
    const first = fixture.submitted[0]!
    state.executionState = 'RETRY_REQUIRED'
    fixture.remount(); await flushPromises(); await fixture.consent()
    await fixture.button('重排失败或过期条目').trigger('click'); await flushPromises()
    await fixture.consent(); await fixture.button('建立下一条索引').trigger('click'); await flushPromises()
    const second = fixture.submitted[1]!
    expect(second.requestId).not.toBe(first.requestId)
    resolvers[0]!(response({ state: 'STALE', entryId: 'old-entry' })); await flushPromises()
    expect(fixture.wrapper.text()).toContain(String(second.requestId))
    expect(fixture.button('重试同一索引请求')).toBeDefined()
    resolvers[1]!(response({ state: 'READY', entryId: 'new-entry' })); await flushPromises()
    expect(fixture.wrapper.text()).toContain('new-entry')
  } finally { fixture.dispose() }
})

it('queries pending request status via GET without posting index-next and clears unaccepted 404 intents', async () => {
  const lookups: string[] = []
  const submitted: Record<string, unknown>[] = []
  let nextLookup: () => Response = () => response({ state: 'RUNNING', entryId: 'entry-1' })
  vi.stubGlobal('fetch', vi.fn(async (url: string, options?: RequestInit) => {
    if (url.endsWith('/session/csrf')) return response({ headerName: 'X-CSRF-TOKEN', token: 'test-csrf' })
    if (url.includes('/knowledge/embedding/requests/')) {
      lookups.push(url)
      return nextLookup()
    }
    if (url.endsWith('/index-next')) {
      submitted.push(JSON.parse(String(options?.body)))
      return response({ code: 'EMBEDDING_BUSY', message: 'busy' }, 409)
    }
    return response(idle)
  }))

  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
  const wrapper = mount(EmbeddingPanel, { global: { plugins: [createPinia(), [VueQueryPlugin, { queryClient: client }]] } })
  try {
    await flushPromises()
    await wrapper.findAll('input[type=checkbox]')[2]!.setValue(true)
    await wrapper.findAll('button').find(b => b.text() === '建立下一条索引')!.trigger('click'); await flushPromises()
    expect(submitted).toHaveLength(1)

    await wrapper.findAll('button').find(b => b.text() === '仅查询请求状态')!.trigger('click'); await flushPromises()
    expect(lookups).toHaveLength(1)
    expect(submitted).toHaveLength(1)
    expect(wrapper.text()).toContain('同一请求仍在处理中')

    nextLookup = () => response({ code: 'EMBEDDING_REQUEST_NOT_FOUND', message: '索引请求不存在' }, 404)
    await wrapper.findAll('button').find(b => b.text() === '仅查询请求状态')!.trigger('click'); await flushPromises()
    expect(lookups).toHaveLength(2)
    expect(submitted).toHaveLength(1)
    expect(wrapper.text()).toContain('从未在服务端受理')
    expect(wrapper.findAll('button').some(b => b.text() === '仅查询请求状态')).toBe(false)
  } finally {
    wrapper.unmount(); client.clear()
  }
})
