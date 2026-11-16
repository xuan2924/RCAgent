import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import TracesView from './TracesView.vue'
import { createRouter, createMemoryHistory } from 'vue-router'
import { queryTrace, queryTraces, type TraceView } from '../api/traces'
vi.mock('../api/traces', async importOriginal => ({ ...await importOriginal<typeof import('../api/traces')>(), queryTrace: vi.fn(), queryTraces: vi.fn() }))
beforeEach(() => vi.clearAllMocks())
const empty: TraceView = { traceId: '00000000000000000000000000000001', start: '2026-01-01T00:00:00Z', end: '2026-01-01T00:01:00Z', nodes: [], missingParentIds: [], warnings: [], truncated: false, source: 'CLICKHOUSE', state: 'NO_DATA', completeness: 'UNKNOWN' }
async function search(direct = true) {
  const wrapper = mount(TracesView, { global: { stubs: { TraceChart: true, RouterLink: true }, plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  const inputs = wrapper.findAll('input')
  if (direct) await inputs[3]!.setValue(empty.traceId)
  else await inputs[0]!.setValue('orders')
  await inputs[4]!.setValue('2026-01-01T10:00'); await inputs[5]!.setValue('2026-01-01T10:10')
  await wrapper.find('form').trigger('submit'); await flushPromises()
  return wrapper
}
it('loads a linked Trace using its exact window without rounding the query to the form display', async () => {
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/traces', component: TracesView }] })
  const start = '2026-01-01T00:00:00.000000001Z', end = '2026-01-01T01:00:00.000000001Z'
  await router.push({ path: '/traces', query: { traceId: empty.traceId, start, end } }); await router.isReady()
  vi.mocked(queryTrace).mockResolvedValue(empty)
  const wrapper = mount(TracesView, { global: { stubs: { TraceChart: true }, plugins: [router, [VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  await flushPromises(); expect(queryTrace).toHaveBeenCalledWith({ traceId: empty.traceId, start, end })
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(queryTrace).toHaveBeenLastCalledWith({ traceId: empty.traceId, start, end }); wrapper.unmount()
})
it('shows real zero duration, errors, and missing-parent warnings', async () => {
  vi.mocked(queryTrace).mockResolvedValue({ ...empty, state: 'READY', completeness: 'INCOMPLETE', missingParentIds: ['0000000000000002'], warnings: ['MISSING_PARENT'], nodes: [{ span: { traceId: empty.traceId, spanId: '0000000000000001', parentSpanId: '0000000000000002', service: 'orders', instance: 'one', name: 'checkout', kind: 'SERVER', start: empty.start, end: empty.start, status: 'ERROR', statusMessage: 'timeout', attributes: {} }, conflictingVariants: [], depth: 0, offsetMillis: 0, durationMillis: 0, warnings: ['MISSING_PARENT'] }] })
  const wrapper = await search()
  expect(wrapper.text()).toContain('当前结果未包含父 Span'); expect(wrapper.findAll('td')[4]!.text()).toBe('0')
  expect(wrapper.find('[data-slot="status-badge"]').text()).toBe('ERROR'); wrapper.unmount()
})
it('does not interpret an empty detail as healthy', async () => {
  vi.mocked(queryTrace).mockResolvedValue(empty)
  const wrapper = await search(); expect(wrapper.text()).toContain('不能判断服务正常'); wrapper.unmount()
})
it('keeps sampling boundaries visible for empty search and detail responses', async () => {
  const traceCoverage = { populationCoverage: 'UNKNOWN', historicalPolicy: 'UNKNOWN', samplingPossible: true, requestTotalsAvailable: false, notice: '采样策略未确认；空结果不能证明没有请求' } as const
  vi.mocked(queryTraces).mockResolvedValue({ traces: [], truncated: false, state: 'NO_DATA', source: 'CLICKHOUSE', start: empty.start, end: empty.end, traceCoverage })
  vi.mocked(queryTrace).mockResolvedValue({ ...empty, traceCoverage })
  for (const direct of [false, true]) {
    const wrapper = await search(direct)
    expect(wrapper.find('[aria-live="polite"]').text()).toContain(traceCoverage.notice)
    wrapper.unmount()
  }
})
it('keeps storage errors distinct from missing spans', async () => {
  vi.mocked(queryTrace).mockRejectedValue(new Error('链路存储不可用'))
  const wrapper = await search(); expect(wrapper.find('[role="alert"]').text()).toContain('链路存储不可用'); wrapper.unmount()
})
it('selects a search match using the submitted window rather than its filtered subset', async () => {
  vi.mocked(queryTraces).mockResolvedValue({ traces: [{ traceId: empty.traceId, firstSeen: empty.start, lastSeen: empty.end, matchedSpanCount: 1, matchedErrorCount: 0 }], truncated: false, state: 'READY', source: 'CLICKHOUSE', start: empty.start, end: empty.end })
  vi.mocked(queryTrace).mockResolvedValue(empty)
  const wrapper = await search(false)
  await wrapper.findAll('button').find(button => button.text() === '查看调用链')!.trigger('click'); await flushPromises()
  expect(queryTrace).toHaveBeenCalledWith(expect.objectContaining({ traceId: empty.traceId }))
  expect(queryTrace).not.toHaveBeenCalledWith(expect.objectContaining({ service: 'orders' })); wrapper.unmount()
})
