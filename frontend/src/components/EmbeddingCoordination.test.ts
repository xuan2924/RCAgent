import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { afterEach, expect, it, vi } from 'vitest'
import EmbeddingPanel from './EmbeddingPanel.vue'

const idle = { settings: { version: 1, enabled: true, model: 'embedding', dimensions: 2, minimumScore: 0, providerIdentity: 'space' }, keyConfigured: true, providerMatches: true, executionState: 'IDLE', counts: { pending: 2, indexing: 0, ready: 0, failed: 0 } }
const response = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status })
afterEach(() => vi.unstubAllGlobals())
function render(post: (input: Record<string, unknown>) => Promise<Response>, state = idle) {
  const submitted: Record<string, unknown>[] = [], recovered: Record<string, unknown>[] = []
  vi.stubGlobal('fetch', vi.fn(async (url: string, options?: RequestInit) => {
    if (url.endsWith('/session/csrf')) return response({ headerName: 'X-CSRF-TOKEN', token: 'test-csrf' })
    if (url.endsWith('/index-next')) { const input = JSON.parse(String(options?.body)); submitted.push(input); return post(input) }
    if (url.endsWith('/retry-failed')) { recovered.push(JSON.parse(String(options?.body))); state.executionState = 'IDLE'; return new Response(null, { status: 204 }) }
    return response(state)
  }))
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
  const wrapper = mount(EmbeddingPanel, { global: { plugins: [[VueQueryPlugin, { queryClient: client }]] } })
  const button = (label: string) => wrapper.findAll('button').find(button => button.text() === label)!
  const consent = async () => { await wrapper.findAll('input[type=checkbox]')[2]!.setValue(true) }
  return { wrapper, submitted, recovered, button, consent, dispose: () => { wrapper.unmount(); client.clear() } }
}
it.each(['NETWORK', 'EMBEDDING_COORDINATION_UNAVAILABLE', 'EMBEDDING_BUSY'])('retries %s and PROCESSING with one request ID; only a new confirmed action advances', async code => {
  let calls = 0
  const fixture = render(async () => {
    calls++
    if (calls === 1) {
      if (code === 'NETWORK') throw new TypeError('offline')
      return response({ code, message: '生成暂不可用' }, code === 'EMBEDDING_BUSY' ? 409 : 503)
    }
    return response({ state: calls === 2 ? 'PROCESSING' : 'READY', entryId: 'entry' })
  })
  try {
    await flushPromises(); expect(fixture.submitted).toHaveLength(0)
    await fixture.consent(); await fixture.button('建立下一条索引').trigger('click'); await flushPromises()
    const first = fixture.submitted[0]!
    expect(first.requestId).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i)
    for (let i = 0; i < 2; i++) {
      await fixture.button('重试同一索引请求').trigger('click'); await flushPromises()
      expect(fixture.submitted.at(-1)).toEqual(first)
    }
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
it.each(['FAILED', 'RETRY_REQUIRED', 'EMBEDDING_GENERATION_FAILED', 'EMBEDDING_RETRY_REQUIRED'])('shows %s without authorizing another generation until recovery', async state => {
  const fixture = render(async () => state.startsWith('EMBEDDING_')
    ? response({ code: state, message: '生成结果需核对' }, 409)
    : response({ state, entryId: 'entry' }))
  try {
    await flushPromises(); await fixture.consent()
    await fixture.button('建立下一条索引').trigger('click'); await flushPromises()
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
