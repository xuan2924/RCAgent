import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import LogsView from './LogsView.vue'
import { queryLogs } from '../api/logs'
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
