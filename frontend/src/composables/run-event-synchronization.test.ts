import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { afterEach, expect, it, vi } from 'vitest'
import AgentRunPanel from '../views/task-detail/AgentRunPanel.vue'

class TestEventSource {
  static instances: TestEventSource[] = []
  readyState = 1
  onopen: (() => void) | null = null
  onerror: (() => void) | null = null
  receive: ((event: { data: string }) => void) | null = null
  close = vi.fn()
  constructor(readonly url: string) { TestEventSource.instances.push(this) }
  addEventListener(_name: string, handler: (event: { data: string }) => void) { this.receive = handler }
  send(id: string, summary: string, type = 'TOOL_COMPLETED') {
    this.receive?.({ data: JSON.stringify({ id, summary, type, runId: 'run', createdAt: '2026-01-01T00:00:00Z' }) })
  }
}
afterEach(() => { vi.unstubAllGlobals(); TestEventSource.instances = [] })
function render(history?: (url: string) => Promise<Response>) {
  vi.stubGlobal('EventSource', TestEventSource)
  const fetcher = vi.fn(async (url: string) => {
    if (String(url).includes('/events?') && history) return history(String(url))
    const body = String(url).endsWith('/report') ? { state: 'NOT_PUBLISHED', report: null, runId: null }
      : String(url).endsWith('/attempts') ? { status: 'RUNNING', attempts: 1, retries: 0, maxAttempts: 3, replaySafe: true } : []
    return new Response(JSON.stringify(body), { status: 200 })
  })
  vi.stubGlobal('fetch', fetcher)
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const wrapper = mount(AgentRunPanel, { props: { taskId: 'first', status: 'RUNNING' }, global: { plugins: [[VueQueryPlugin, { queryClient: client }]] } })
  return { wrapper, client, fetcher, dispose: () => { wrapper.unmount(); client.clear() } }
}
it('renders out-of-order and duplicate deliveries once in ID order, retaining live records across late history', async () => {
  let resolve!: (response: Response) => void
  const { wrapper, dispose } = render(() => new Promise(done => { resolve = done }))
  try {
    await flushPromises()
    const source = TestEventSource.instances[0]!
    source.send('9007199254740995', '后到记录')
    source.send('9007199254740993', '较早记录')
    source.send('9007199254740995', '后到记录')
    resolve(new Response(JSON.stringify([{ id: '1', runId: 'run', type: 'STARTED', summary: '历史记录', createdAt: 'now' }])))
    await flushPromises()
    const summaries = wrapper.findAll('[data-slot="timeline-step-summary"]').map(row => row.text())
    expect(summaries).toEqual(['历史记录', '较早记录', '后到记录'])
  } finally { dispose() }
})
it('reconciles reconnects, retries permanent closure from the cached cursor and releases old task subscriptions', async () => {
  const { wrapper, fetcher, dispose } = render()
  try {
    await flushPromises()
    const first = TestEventSource.instances[0]!
    first.send('7', '原任务实时事件'); await flushPromises()
    first.onerror?.(); await flushPromises()
    expect(wrapper.text()).toContain('任务状态以服务器为准')
    const before = fetcher.mock.calls.length
    first.onopen?.(); await flushPromises()
    expect(fetcher.mock.calls.length).toBeGreaterThan(before)
    first.readyState = 2; first.onerror?.(); await flushPromises()
    expect(wrapper.text()).toContain('事件连接失败')
    first.send('8', '永久关闭后迟到事件'); await flushPromises()
    expect(wrapper.text()).not.toContain('永久关闭后迟到事件')
    await wrapper.findAll('button').find(button => button.text() === '重新连接事件流')!.trigger('click'); await flushPromises()
    expect(first.close).toHaveBeenCalledOnce()
    const second = TestEventSource.instances[1]!
    expect(second.url).toBe('/api/tasks/first/stream?after=7')
    await wrapper.setProps({ taskId: 'second' }); await flushPromises()
    expect(second.close).toHaveBeenCalledOnce()
    first.send('8', '已释放连接迟到事件'); second.send('9', '切换前的事件'); await flushPromises()
    expect(wrapper.text()).not.toContain('已释放连接迟到事件')
    expect(wrapper.text()).not.toContain('切换前的事件')
    expect(wrapper.text()).not.toContain('原任务实时事件')
  } finally { dispose() }
  expect(TestEventSource.instances.at(-1)!.close).toHaveBeenCalledOnce()
})

it('pages durable history with its task identity and ignores an aborted task response', async () => {
  let resolveOld!: (response: Response) => void
  const { wrapper, fetcher, dispose } = render(url => {
    if (url.includes('/first/')) return new Promise(done => { resolveOld = done })
    const rows = url.endsWith('after=0') ? Array.from({ length: 100 }, (_, index) => ({ id: String(index + 1), runId: 'second-run', type: 'HISTORY', summary: `新任务历史${index + 1}`, createdAt: 'now' })) : []
    return Promise.resolve(new Response(JSON.stringify(rows)))
  })
  try {
    await flushPromises()
    await wrapper.setProps({ taskId: 'second' }); await flushPromises()
    resolveOld(new Response(JSON.stringify([{ id: '999', runId: 'old-run', type: 'HISTORY', summary: '旧任务迟到历史', createdAt: 'now' }])))
    await flushPromises()
    expect(fetcher.mock.calls.some(([url]) => url === '/api/tasks/second/events?after=100')).toBe(true)
    const renderedSteps = wrapper.findAll('[data-slot="timeline-step"]')
    expect(renderedSteps.length).toBeGreaterThan(0)
    expect(renderedSteps.length).toBeLessThan(100)
    expect(wrapper.text()).toContain('新任务历史1')
    expect(wrapper.text()).not.toContain('旧任务迟到历史')
  } finally { dispose() }
})
