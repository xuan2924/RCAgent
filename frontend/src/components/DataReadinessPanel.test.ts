import { mount, flushPromises, type VueWrapper } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import DataReadinessPanel from './DataReadinessPanel.vue'
import { checkReadiness, type ReadinessResult } from '../api/readiness'
vi.mock('../api/readiness', async original => ({ ...await original<typeof import('../api/readiness')>(), checkReadiness: vi.fn() }))
const wrappers: VueWrapper[] = [], clients: QueryClient[] = []
const result: ReadinessResult = {
  state: 'INSUFFICIENT_DATA', target: { service: 'orders', start: '2026-01-01T00:00:00Z', end: '2026-01-01T00:01:00Z', signals: ['LOGS', 'METRICS'], metric: { name: 'log.error.count', kind: 'COUNTER' } },
  attempts: 3, elapsedMillis: 0, observations: { LOGS: 'NOT_OBSERVED', METRICS: 'OBSERVED' }, source: 'CLICKHOUSE', coverage: 'UNKNOWN', notice: '不证明证据到齐或服务健康',
}
beforeEach(() => { vi.resetAllMocks(); vi.mocked(checkReadiness).mockResolvedValue(result) })
afterEach(() => { wrappers.splice(0).forEach(wrapper => wrapper.unmount()); clients.splice(0).forEach(client => client.clear()) })
function render() {
  const client = new QueryClient({ defaultOptions: { mutations: { retry: false } } }); clients.push(client)
  const wrapper = mount(DataReadinessPanel, { props: { taskId: 'task-one' }, global: { plugins: [[VueQueryPlugin, { queryClient: client }]] } }); wrappers.push(wrapper)
  return wrapper
}
it('shows waiting and then insufficient data without turning missing observations into health', async () => {
  let resolve!: (value: ReadinessResult) => void
  vi.mocked(checkReadiness).mockImplementation(() => new Promise(done => { resolve = done }))
  const wrapper = render(); await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(wrapper.text()).toContain('正在查询并按预算等待观测')
  resolve(result); await flushPromises()
  expect(wrapper.find('.badge').text()).toBe('数据不足'); expect(wrapper.text()).toContain('尚未查到')
  expect(wrapper.text()).toContain('0 ms'); expect(wrapper.text()).toContain(result.notice)
})
it('keeps coverage unknown even when requested observations exist', async () => {
  vi.mocked(checkReadiness).mockResolvedValue({ ...result, state: 'OBSERVATIONS_AVAILABLE', observations: { LOGS: 'OBSERVED', METRICS: 'OBSERVED' } })
  const wrapper = render(); await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(wrapper.find('.badge').text()).toBe('已发现目标观测'); expect(wrapper.text()).toContain(result.notice)
  expect(checkReadiness).toHaveBeenCalledWith('task-one', { signals: ['LOGS', 'METRICS'], metric: { name: 'log.error.count', kind: 'COUNTER' } }, expect.anything())
})
it('reports a query failure and allows a new bounded check', async () => {
  vi.mocked(checkReadiness).mockRejectedValueOnce(new Error('读取失败，不能判断观测是否可见'))
  const wrapper = render(); await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(wrapper.find('[role="alert"]').text()).toContain('读取失败'); expect(wrapper.find('.badge').exists()).toBe(false)
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(checkReadiness).toHaveBeenCalledTimes(2); expect(wrapper.find('.badge').text()).toBe('数据不足')
})
it('requires at least one signal instead of treating an empty selection as ready', async () => {
  const wrapper = render()
  for (const input of wrapper.findAll('input[type="checkbox"]')) await input.setValue(false)
  await wrapper.find('form').trigger('submit')
  expect(wrapper.find('[role="alert"]').text()).toContain('至少选择一种信号'); expect(checkReadiness).not.toHaveBeenCalled()
})
it('rejects invalid metric names before requesting data', async () => {
  const wrapper = render(); await wrapper.find('input:not([type="checkbox"])').setValue('invalid metric')
  await wrapper.find('form').trigger('submit')
  expect(wrapper.find('[role="alert"]').text()).toContain('填写合法指标名'); expect(checkReadiness).not.toHaveBeenCalled()
})
it('supports log-only checks without implying a metric was queried', async () => {
  vi.mocked(checkReadiness).mockResolvedValue({ ...result, target: { ...result.target, signals: ['LOGS'], metric: null }, observations: { LOGS: 'NOT_OBSERVED' } })
  const wrapper = render(); await wrapper.find('input[value="METRICS"]').setValue(false)
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(checkReadiness).toHaveBeenCalledWith('task-one', { signals: ['LOGS'], metric: null }, expect.anything())
  expect(wrapper.find('input:not([type="checkbox"])').exists()).toBe(false)
})
it('aborts the browser request on unmount without claiming server cancellation', async () => {
  vi.mocked(checkReadiness).mockImplementation(() => new Promise(() => {}))
  const wrapper = render(); await wrapper.find('form').trigger('submit'); await flushPromises()
  const signal = vi.mocked(checkReadiness).mock.calls[0]![2]!
  wrapper.unmount(); expect(signal.aborted).toBe(true)
})
