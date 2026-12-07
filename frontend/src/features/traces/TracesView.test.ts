import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import TracesView from './TracesView.vue'
import { createRouter, createMemoryHistory } from 'vue-router'
import { queryTrace, queryTraces, type TraceView } from './api'
import { discoverServices } from '../../shared/observability/discovery'
const unknownCoverage = { populationCoverage: 'UNKNOWN', historicalPolicy: 'UNKNOWN', samplingPossible: true, requestTotalsAvailable: false, notice: '采样覆盖未知' } as const
const noAlias = { input: 'orders', service: 'orders', domain: null, aliased: false }
const traceSearchDefaults = { resolution: noAlias, traceCoverage: unknownCoverage }

vi.mock('./api', async importOriginal => ({ ...await importOriginal<typeof import('./api')>(), queryTrace: vi.fn(), queryTraces: vi.fn() }))
vi.mock('../../shared/observability/discovery', async importOriginal => ({
  ...await importOriginal<typeof import('../../shared/observability/discovery')>(),
  discoverServices: vi.fn(),
}))

beforeEach(() => {
  vi.clearAllMocks()
  vi.mocked(discoverServices).mockResolvedValue({ services: [], truncated: false, start: '2026-01-01T00:00:00.000Z', end: '2026-01-01T01:00:00.000Z', nextCursor: null })
})

const empty: TraceView = { traceId: '00000000000000000000000000000001', start: '2026-01-01T00:00:00Z', end: '2026-01-01T00:01:00Z', nodes: [], missingParentIds: [], warnings: [], truncated: false, source: 'CLICKHOUSE', state: 'NO_DATA', completeness: 'UNKNOWN', traceCoverage: unknownCoverage }

async function search(direct = true) {
  const wrapper = mount(TracesView, { global: { stubs: { TraceChart: true, RouterLink: true }, plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  if (direct) await wrapper.find('input[aria-label="Trace ID"]').setValue(empty.traceId)
  else await wrapper.find('input[aria-label="服务"]').setValue('orders')
  await wrapper.find('input[aria-label="开始时间"]').setValue('2026-01-01T10:00')
  await wrapper.find('input[aria-label="结束时间"]').setValue('2026-01-01T10:10')
  await wrapper.find('form').trigger('submit'); await flushPromises()
  return wrapper
}

it('loads a linked Trace using its exact window without rounding the query to the form display', async () => {
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/traces', component: TracesView }] })
  const start = '2026-01-01T00:00:00.000000001Z', end = '2026-01-01T01:00:00.000000001Z'
  await router.push({ path: '/traces', query: { traceId: empty.traceId, start, end } }); await router.isReady()
  vi.mocked(queryTrace).mockResolvedValue(empty)
  const wrapper = mount(TracesView, { global: { stubs: { TraceChart: true }, plugins: [router, [VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  await flushPromises(); expect(queryTrace).toHaveBeenCalledWith({ traceId: empty.traceId, start, end }, expect.anything())
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(queryTrace).toHaveBeenLastCalledWith({ traceId: empty.traceId, start, end }, expect.anything()); wrapper.unmount()
})

it('shows real zero duration, errors, and missing-parent warnings', async () => {
  vi.mocked(queryTrace).mockResolvedValue({
    ...empty,
    state: 'READY',
    completeness: 'INCOMPLETE',
    missingParentIds: ['0000000000000002'],
    warnings: ['MISSING_PARENT'],
    nodes: [{
      span: { traceId: empty.traceId, spanId: '0000000000000001', parentSpanId: '0000000000000002', service: 'orders', instance: 'one', name: 'checkout', kind: 'SERVER', start: empty.start, end: empty.start, status: 'ERROR', statusMessage: 'timeout', attributes: {} },
      conflictingVariants: [],
      depth: 0,
      offsetMillis: 0,
      durationMillis: 0,
      warnings: ['MISSING_PARENT'],
    }],
  })
  const wrapper = await search()
  expect(wrapper.text()).toContain('当前结果未包含父 Span')
  expect(wrapper.find('[aria-label="Span 属性检视"]').text()).toContain('0ms')
  expect(wrapper.find('[data-slot="status-badge"]').text()).toBe('ERROR')
  wrapper.unmount()
})

it('shows clean empty detail message', async () => {
  vi.mocked(queryTrace).mockResolvedValue(empty)
  const wrapper = await search()
  expect(wrapper.text()).toContain('当前窗口未检索到该 Trace 的 Span')
  wrapper.unmount()
})

it('exposes sampling boundaries in compact notice chip for empty search and detail responses', async () => {
  const traceCoverage = { populationCoverage: 'UNKNOWN', historicalPolicy: 'UNKNOWN', samplingPossible: true, requestTotalsAvailable: false, notice: '采样策略未确认；空结果不能证明没有请求' } as const
  vi.mocked(queryTraces).mockResolvedValue({ ...traceSearchDefaults, traces: [], truncated: false, state: 'NO_DATA', source: 'CLICKHOUSE', start: empty.start, end: empty.end, traceCoverage })
  vi.mocked(queryTrace).mockResolvedValue({ ...empty, traceCoverage })
  for (const direct of [false, true]) {
    const wrapper = await search(direct)
    const chip = wrapper.find('[aria-live="polite"] button[aria-label*="采样"]')
    expect(chip.attributes('aria-label')).toContain(traceCoverage.notice)
    await chip.trigger('click')
    expect(wrapper.find('[aria-live="polite"]').text()).toContain(traceCoverage.notice)
    wrapper.unmount()
  }
})

it('keeps storage errors distinct from missing spans', async () => {
  vi.mocked(queryTrace).mockRejectedValue(new Error('链路存储不可用'))
  const wrapper = await search(); expect(wrapper.find('[role="alert"]').text()).toContain('链路存储不可用'); wrapper.unmount()
})

it('selects a search match using the submitted window rather than its filtered subset', async () => {
  vi.mocked(queryTraces).mockResolvedValue({ ...traceSearchDefaults, traces: [{ traceId: empty.traceId, firstSeen: empty.start, lastSeen: empty.end, matchedSpanCount: 1, matchedErrorCount: 0 }], truncated: false, state: 'READY', source: 'CLICKHOUSE', start: empty.start, end: empty.end })
  vi.mocked(queryTrace).mockResolvedValue(empty)
  const wrapper = await search(false)
  await wrapper.findAll('button').find(button => button.text() === '查看调用链')!.trigger('click'); await flushPromises()
  expect(queryTrace).toHaveBeenCalledWith(expect.objectContaining({ traceId: empty.traceId }), expect.anything())
  expect(queryTrace).not.toHaveBeenCalledWith(expect.objectContaining({ service: 'orders' }), expect.anything()); wrapper.unmount()
})

it('syncs selected traceId and window to router query for refresh and sharing', async () => {
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/traces', component: TracesView }] })
  await router.push('/traces'); await router.isReady()
  vi.mocked(queryTraces).mockResolvedValue({ ...traceSearchDefaults,
    traces: [{ traceId: empty.traceId, firstSeen: empty.start, lastSeen: empty.end, matchedSpanCount: 2, matchedErrorCount: 0 }],
    truncated: false,
    state: 'READY',
    source: 'CLICKHOUSE',
    start: empty.start,
    end: empty.end,
  })
  vi.mocked(queryTrace).mockResolvedValue(empty)

  const wrapper = mount(TracesView, { global: { stubs: { TraceChart: true }, plugins: [router, [VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  await wrapper.find('input[aria-label="服务"]').setValue('checkout')
  await wrapper.find('input[aria-label="开始时间"]').setValue('2026-01-01T10:00')
  await wrapper.find('input[aria-label="结束时间"]').setValue('2026-01-01T10:10')
  await wrapper.find('form').trigger('submit'); await flushPromises()

  await wrapper.findAll('button').find(button => button.text() === '查看调用链')!.trigger('click'); await flushPromises()
  expect(router.currentRoute.value.query.traceId).toBe(empty.traceId)
  expect(router.currentRoute.value.query.start).toBeTruthy()
  expect(router.currentRoute.value.query.end).toBeTruthy()
  expect(wrapper.text()).toContain('匹配的 Trace')
  wrapper.unmount()
})

it('disables service, instance, and keyword inputs when Trace ID is filled', async () => {
  vi.mocked(discoverServices).mockResolvedValue({ services: ['checkout'], truncated: false, start: '2026-01-01T00:00:00.000Z', end: '2026-01-01T01:00:00.000Z', nextCursor: null })
  const wrapper = mount(TracesView, { global: { stubs: { TraceChart: true, RouterLink: true }, plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  await flushPromises()

  expect(wrapper.findAll('[data-slot="service-discovery"] button').some(btn => btn.text() === 'checkout')).toBe(true)

  const svcInput = wrapper.find('input[aria-label="服务"]')
  const instInput = wrapper.find('input[aria-label="实例（可选）"]')
  const kwInput = wrapper.find('input[aria-label="操作关键字（可选）"]')
  const traceInput = wrapper.find('input[aria-label="Trace ID"]')

  expect(svcInput.attributes('disabled')).toBeUndefined()
  expect(instInput.attributes('disabled')).toBeUndefined()
  expect(kwInput.attributes('disabled')).toBeUndefined()

  await traceInput.setValue(empty.traceId)
  expect(svcInput.attributes('disabled')).toBeDefined()
  expect(instInput.attributes('disabled')).toBeDefined()
  expect(kwInput.attributes('disabled')).toBeDefined()

  await traceInput.setValue('')
  expect(svcInput.attributes('disabled')).toBeUndefined()
  expect(instInput.attributes('disabled')).toBeUndefined()
  expect(kwInput.attributes('disabled')).toBeUndefined()
  wrapper.unmount()
})

it('shows trace duration, error status, and populates root operation after inspecting waterfall', async () => {
  vi.mocked(queryTraces).mockResolvedValue({ ...traceSearchDefaults,
    traces: [{
      traceId: empty.traceId,
      firstSeen: '2026-01-01T00:00:00.000Z',
      lastSeen: '2026-01-01T00:00:00.080Z',
      matchedSpanCount: 4,
      matchedErrorCount: 1,
    }],
    truncated: false,
    state: 'READY',
    source: 'CLICKHOUSE',
    start: empty.start,
    end: empty.end,
  })
  vi.mocked(queryTrace).mockResolvedValue({
    ...empty,
    state: 'READY',
    nodes: [{
      span: { traceId: empty.traceId, spanId: '0000000000000001', parentSpanId: null, service: 'mock-gateway', instance: 'gw-1', name: 'POST /orders', kind: 'SERVER', start: '2026-01-01T00:00:00.000Z', end: '2026-01-01T00:00:00.080Z', status: 'ERROR', statusMessage: 'HTTP 504', attributes: { 'http.status_code': '504' } },
      conflictingVariants: [],
      depth: 0,
      offsetMillis: 0,
      durationMillis: 80,
      warnings: [],
    }],
  })
  const wrapper = await search(false)
  expect(wrapper.text()).toContain('80ms')
  expect(wrapper.text()).toContain('4 spans')
  expect(wrapper.text()).toContain('1 errors')

  await wrapper.findAll('button').find(button => button.text() === '查看调用链')!.trigger('click'); await flushPromises()
  expect(wrapper.text()).toContain('mock-gateway')
  expect(wrapper.text()).toContain('POST /orders')
  expect(wrapper.find('[aria-label="Span 属性检视"]').text()).toContain('http.status_code')
  wrapper.unmount()
})
