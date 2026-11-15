import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import MetricsView from './MetricsView.vue'
import { queryMetrics, type MetricResult } from '../api/metrics'
vi.mock('../api/metrics', () => ({ queryMetrics: vi.fn() }))
beforeEach(() => vi.resetAllMocks())
const empty: MetricResult = { series: [], truncated: false, state: 'NO_DATA', start: '2026-01-01T00:00:00Z', end: '2026-01-01T01:00:00Z', aggregation: 'RAW', bucketSeconds: 60 }
async function search() {
  const wrapper = mount(MetricsView, { global: { stubs: { MetricChart: true }, plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  const inputs = wrapper.findAll('input')
  await inputs[0]!.setValue('orders'); await inputs[2]!.setValue('latency')
  await inputs[3]!.setValue('2026-01-01T10:00'); await inputs[4]!.setValue('2026-01-01T10:10')
  await wrapper.find('form').trigger('submit'); await flushPromises()
  return wrapper
}
it('keeps valid zero visible and labels units instead of showing missing data', async () => {
  vi.mocked(queryMetrics).mockResolvedValue({ ...empty, state: 'READY', series: [{ identity: { service: 'orders', instance: 'one', name: 'latency', kind: 'GAUGE', unit: 'ms', labels: {} }, points: [{ timestamp: '2026-01-01T00:00:00Z', value: 0, sampleCount: 1, partial: false }] }] })
  const wrapper = await search()
  expect(wrapper.findAll('td')[1]!.text()).toBe('0'); expect(wrapper.find('caption').text()).toContain('ms')
  expect(queryMetrics).toHaveBeenCalledTimes(1); wrapper.unmount()
})
it('shows empty samples without claiming recovery', async () => {
  vi.mocked(queryMetrics).mockResolvedValue(empty)
  const wrapper = await search(); expect(wrapper.text()).toContain('暂无指标样本，不能判断是否正常'); wrapper.unmount()
})
it('renders storage errors separately from empty samples', async () => {
  vi.mocked(queryMetrics).mockRejectedValue(new Error('指标存储不可用'))
  const wrapper = await search(); expect(wrapper.find('[role="alert"]').text()).toContain('指标存储不可用'); wrapper.unmount()
})
