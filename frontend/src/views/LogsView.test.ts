import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import { createRouter, createMemoryHistory } from 'vue-router'
import LogsView from './LogsView.vue'
import { queryLogs } from '../api/logs'
import { localInputTime } from '../observation-navigation'
vi.mock('../observation-navigation', async importOriginal => {
  const actual = await importOriginal<typeof import('../observation-navigation')>()
  return { ...actual, localInputTime: vi.fn(actual.localInputTime) }
})
vi.mock('../api/logs', () => ({ queryLogs: vi.fn() }))
beforeEach(() => vi.resetAllMocks())
async function search() {
  const wrapper = mount(LogsView, { global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  const inputs = wrapper.findAll('input')
  await inputs[0]!.setValue('orders')
  await inputs[2]!.setValue('2026-01-01T10:00')
  await inputs[3]!.setValue('2026-01-01T10:10')
  await wrapper.find('form').trigger('submit'); await flushPromises()
  return wrapper
}
it('loads the saved evidence service and UTC window from navigation', async () => {
  vi.mocked(queryLogs).mockResolvedValue({ rows: [], hasMore: false, nextOffset: null, state: 'NO_DATA' })
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/logs', component: LogsView }] })
  await router.push({ path: '/logs', query: { service: 'orders', start: '2026-01-01T00:00:00.123Z', end: '2026-01-01T00:01:00.456Z' } })
  const wrapper = mount(LogsView, { global: { plugins: [router, [VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  await flushPromises()
  expect(queryLogs).toHaveBeenCalledWith(expect.objectContaining({ service: 'orders', start: '2026-01-01T00:00:00.123Z', end: '2026-01-01T00:01:00.456Z', offset: 0 }))
  expect(wrapper.find('input').element.value).toBe('orders')
  await router.push({ path: '/logs', query: { service: 'orders', start: 'invalid', end: '2026-01-01T00:01:00.456Z' } }); await flushPromises()
  expect(queryLogs).toHaveBeenCalledTimes(1); expect(wrapper.text()).toContain('时间范围须递增')
  wrapper.unmount()
})
it('never reparses a saved UTC instant through an ambiguous DST display hour', async () => {
  vi.mocked(queryLogs).mockResolvedValue({ rows: [], hasMore: false, nextOffset: null, state: 'NO_DATA' })
  // Deterministic display seam models New York's repeated 01:30 hour, independently of test-host timezone.
  vi.mocked(localInputTime).mockImplementation(value => String(value).includes('06:30') ? '2026-11-01T01:30:00.000' : '2026-11-01T01:31:00.000')
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/logs', component: LogsView }] })
  await router.push({ path: '/logs', query: { service: 'orders', start: '2026-11-01T06:30:00.000Z', end: '2026-11-01T06:31:00.000Z' } })
  const wrapper = mount(LogsView, { global: { plugins: [router, [VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  await flushPromises()
  expect(queryLogs).toHaveBeenLastCalledWith(expect.objectContaining({ start: '2026-11-01T06:30:00.000Z', end: '2026-11-01T06:31:00.000Z' }))
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(queryLogs).toHaveBeenLastCalledWith(expect.objectContaining({ start: '2026-11-01T06:30:00.000Z', end: '2026-11-01T06:31:00.000Z' }))
  wrapper.unmount()
})
it('renders stored messages as text with missing correlation clearly marked', async () => {
  vi.mocked(queryLogs).mockResolvedValue({ rows: [{ eventId: 'id', timestamp: '1970-01-01T00:00:00Z', service: 'orders', instance: 'one', severity: 'INFO', message: '<script>untrusted()</script>', traceId: null, spanId: null }], hasMore: false, nextOffset: null, state: 'READY' })
  const wrapper = await search()
  expect(wrapper.find('pre').text()).toBe('<script>untrusted()</script>')
  expect(wrapper.find('script').exists()).toBe(false)
  expect(wrapper.text()).toContain('未关联'); expect(queryLogs).toHaveBeenCalledTimes(1)
  wrapper.unmount()
})
it('empty data is a normal result, not proof of recovery', async () => {
  vi.mocked(queryLogs).mockResolvedValue({ rows: [], hasMore: false, nextOffset: null, state: 'NO_DATA' })
  const wrapper = await search(); expect(wrapper.text()).toContain('该窗口暂无日志'); wrapper.unmount()
})
it('query failures show a retry rather than an empty result', async () => {
  vi.mocked(queryLogs).mockRejectedValue(new Error('数据存储不可用'))
  const wrapper = await search(); expect(wrapper.find('[role="alert"]').text()).toContain('数据存储不可用'); wrapper.unmount()
})
