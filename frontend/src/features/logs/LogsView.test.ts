import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import { createRouter, createMemoryHistory } from 'vue-router'
import LogsView from './LogsView.vue'
import { queryLogs } from './api'
import { discoverServices } from '../../shared/observability/discovery'
import { localInputTime } from '../../shared/observability/observation-navigation'
const noAlias = { input: 'orders', service: 'orders', domain: null, aliased: false }

vi.mock('../../shared/observability/observation-navigation', async importOriginal => {
  const actual = await importOriginal<typeof import('../../shared/observability/observation-navigation')>()
  return { ...actual, localInputTime: vi.fn(actual.localInputTime) }
})
vi.mock('./api', () => ({ queryLogs: vi.fn() }))
vi.mock('../../shared/observability/discovery', async importOriginal => ({
  ...await importOriginal<typeof import('../../shared/observability/discovery')>(),
  discoverServices: vi.fn(),
}))

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(discoverServices).mockResolvedValue({ services: [], truncated: false, start: '2026-01-01T00:00:00.000Z', end: '2026-01-01T01:00:00.000Z', nextCursor: null })
})

async function search() {
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/logs', component: LogsView }, { path: '/traces', component: { template: '<div />' } }] })
  await router.push('/logs')
  const wrapper = mount(LogsView, { global: { plugins: [router, [VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  await wrapper.find('input[aria-label="服务"]').setValue('orders')
  await wrapper.find('input[aria-label="开始时间"]').setValue('2026-01-01T10:00')
  await wrapper.find('input[aria-label="结束时间"]').setValue('2026-01-01T10:10')
  await wrapper.find('form').trigger('submit'); await flushPromises()
  return wrapper
}

it('loads the saved evidence service and UTC window from navigation', async () => {
  vi.mocked(queryLogs).mockResolvedValue({ resolution: noAlias, rows: [], hasMore: false, nextOffset: null, state: 'NO_DATA' })
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/logs', component: LogsView }] })
  await router.push({ path: '/logs', query: { service: 'orders', severity: 'error', start: '2026-01-01T00:00:00.123Z', end: '2026-01-01T00:01:00.456Z' } })
  const wrapper = mount(LogsView, { global: { plugins: [router, [VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  await flushPromises()
  expect(queryLogs).toHaveBeenCalledWith(expect.objectContaining({ service: 'orders', severity: 'ERROR', start: '2026-01-01T00:00:00.123Z', end: '2026-01-01T00:01:00.456Z', offset: 0 }), expect.anything())
  expect((wrapper.find('input[aria-label="服务"]').element as HTMLInputElement).value).toBe('orders')
  const level = wrapper.get('select[aria-label="日志级别"]')
  expect((level.element as HTMLSelectElement).value).toBe('ERROR')
  await level.setValue(''); await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(queryLogs).toHaveBeenLastCalledWith(expect.objectContaining({ severity: undefined }), expect.anything())
  await router.push({ path: '/logs', query: { ...router.currentRoute.value.query, severity: 'bogus' } }); await flushPromises()
  expect(wrapper.text()).toContain('级别无效')
  await router.push({ path: '/logs', query: { service: 'orders', start: 'invalid', end: '2026-01-01T00:01:00.456Z' } }); await flushPromises()
  expect(queryLogs).toHaveBeenCalledTimes(2); expect(wrapper.text()).toContain('时间范围须递增')
  wrapper.unmount()
})

it('never reparses a saved UTC instant through an ambiguous DST display hour', async () => {
  vi.mocked(queryLogs).mockResolvedValue({ resolution: noAlias, rows: [], hasMore: false, nextOffset: null, state: 'NO_DATA' })
  vi.mocked(localInputTime).mockImplementation(value => String(value).includes('06:30') ? '2026-11-01T01:30:00.000' : '2026-11-01T01:31:00.000')
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/logs', component: LogsView }] })
  await router.push({ path: '/logs', query: { service: 'orders', start: '2026-11-01T06:30:00.000Z', end: '2026-11-01T06:31:00.000Z' } })
  const wrapper = mount(LogsView, { global: { plugins: [router, [VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  await flushPromises()
  expect(queryLogs).toHaveBeenLastCalledWith(expect.objectContaining({ start: '2026-11-01T06:30:00.000Z', end: '2026-11-01T06:31:00.000Z' }), expect.anything())
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(queryLogs).toHaveBeenLastCalledWith(expect.objectContaining({ start: '2026-11-01T06:30:00.000Z', end: '2026-11-01T06:31:00.000Z' }), expect.anything())
  wrapper.unmount()
})

it('renders stored messages as text with missing correlation clearly marked and opens drawer on click', async () => {
  vi.mocked(queryLogs).mockResolvedValue({ resolution: noAlias,
    rows: [{ eventId: 'id', timestamp: '1970-01-01T00:00:00Z', service: 'orders', instance: 'one', severity: 'INFO', message: '<script>untrusted()</script>', body: '<script>untrusted()</script>', attributes: [], protocol: [], structured: false, traceId: null, spanId: null }],
    hasMore: false,
    nextOffset: null,
    state: 'READY',
  })
  const wrapper = await search()
  expect(wrapper.text()).toContain('<script>untrusted()</script>')
  expect(wrapper.find('script').exists()).toBe(false)
  expect(wrapper.text()).toContain('未关联')
  await wrapper.find('[data-slot="log-row"]').trigger('click'); await flushPromises()
  expect(wrapper.find('pre').text()).toBe('<script>untrusted()</script>')
  wrapper.unmount()
})

it('renders only a bounded window of log rows for a large result set', async () => {
  vi.mocked(queryLogs).mockResolvedValue({
    resolution: noAlias,
    rows: Array.from({ length: 500 }, (_, index) => ({
      eventId: `event-${index}`, timestamp: `2026-01-01T00:00:${String(index % 60).padStart(2, '0')}Z`,
      service: 'orders', instance: 'one', severity: 'INFO', message: `message ${index}`, body: `message ${index}`,
      attributes: [], protocol: [], structured: false, traceId: null, spanId: null,
    })),
    hasMore: false,
    nextOffset: null,
    state: 'READY',
  })
  const wrapper = await search()
  const rendered = wrapper.findAll('[data-slot="log-row"]')
  expect(rendered.length).toBeGreaterThan(0)
  expect(rendered.length).toBeLessThan(50)
  expect(wrapper.text()).toContain('message 0')
  expect(wrapper.text()).not.toContain('message 499')
  wrapper.unmount()
})

it('shows clean empty state without fabricated status', async () => {
  vi.mocked(queryLogs).mockResolvedValue({ resolution: noAlias, rows: [], hasMore: false, nextOffset: null, state: 'NO_DATA' })
  const wrapper = await search()
  expect(wrapper.text()).toContain('该窗口暂无日志记录')
  wrapper.unmount()
})

it('query failures show a retry rather than an empty result', async () => {
  vi.mocked(queryLogs).mockRejectedValue(new Error('数据存储不可用'))
  const wrapper = await search()
  expect(wrapper.find('[role="alert"]').text()).toContain('数据存储不可用')
  wrapper.unmount()
})

it('renders discovered service chips, queries on click, and shows honest empty and truncated discovery states', async () => {
  vi.mocked(discoverServices).mockResolvedValueOnce({
    services: ['checkout-api', 'billing-worker'],
    truncated: true,
    start: '2026-01-01T00:00:00.000Z',
    end: '2026-01-01T01:00:00.000Z', nextCursor: null,
  })
  vi.mocked(queryLogs).mockResolvedValue({ resolution: noAlias, rows: [], hasMore: false, nextOffset: null, state: 'NO_DATA' })
  const wrapper = mount(LogsView, { global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  await flushPromises()
  const chip = wrapper.findAll('[data-slot="service-discovery"] button').find(btn => btn.text() === 'checkout-api')
  expect(chip).toBeDefined()
  expect(wrapper.text()).toContain('已截断（最多 100 个）')
  await chip!.trigger('click'); await flushPromises()
  expect((wrapper.find('input[aria-label="服务"]').element as HTMLInputElement).value).toBe('checkout-api')
  expect(queryLogs).toHaveBeenCalledWith(expect.objectContaining({ service: 'checkout-api' }), expect.anything())
  wrapper.unmount()

  vi.mocked(discoverServices).mockResolvedValueOnce({
    services: [],
    truncated: false,
    start: '2026-01-01T00:00:00.000Z',
    end: '2026-01-01T01:00:00.000Z', nextCursor: null,
  })
  const emptyWrapper = mount(LogsView, { global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  await flushPromises()
  expect(emptyWrapper.text()).toContain('当前窗口暂无已入库服务')
  emptyWrapper.unmount()
})

it('parses OTel JSON log envelopes in table rows and provides structured vs JSON tree tabs in drawer', async () => {
  vi.mocked(queryLogs).mockResolvedValue({ resolution: noAlias,
    rows: [{
      eventId: 'evt-otel',
      timestamp: '2026-01-01T00:00:00.123Z',
      service: 'mock-gateway',
      instance: 'gw-1',
      severity: 'ERROR',
      traceId: '1234567890abcdef1234567890abcdef',
      spanId: '1234567890abcdef',
      message: JSON.stringify({
        body: 'simulated gateway returned HTTP 504 waiting for mock-orders',
        attributes: { 'mock.epoch': '9', 'rcagent.source': 'mock' },
        scope: 'gateway',
        scopeSchemaUrl: '',
        droppedAttributes: 0,
      }),
      body: 'simulated gateway returned HTTP 504 waiting for mock-orders',
      attributes: [
        { key: 'mock.epoch', value: '9', empty: false },
        { key: 'rcagent.source', value: 'mock', empty: false },
      ],
      protocol: [
        { key: 'scope', value: 'gateway', empty: false },
        { key: 'scopeSchemaUrl', value: '', empty: true },
        { key: 'droppedAttributes', value: '0', empty: true },
      ],
      structured: true,
    }],
    hasMore: false,
    nextOffset: null,
    state: 'READY',
  })

  const wrapper = await search()
  const rowText = wrapper.text()
  expect(rowText).toContain('simulated gateway returned HTTP 504 waiting for mock-orders')
  expect(rowText).toContain('mock.epoch=9')
  expect(rowText).not.toContain('scopeSchemaUrl')

  await wrapper.find('[data-slot="log-row"]').trigger('click'); await flushPromises()
  expect(wrapper.find('pre').text()).toBe('simulated gateway returned HTTP 504 waiting for mock-orders')
  expect(wrapper.text()).toContain('显示 2 个空字段')

  const rawTab = wrapper.findAll('[role="tab"]').find(t => t.text().includes('原始 JSON'))!
  await rawTab.trigger('click'); await flushPromises()
  expect(wrapper.text()).toContain('scopeSchemaUrl')
  wrapper.unmount()
})
