import { mount, flushPromises, type VueWrapper } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import AlertsView from './AlertsView.vue'
import { alerts, type AlertSummary, type AlertEvent } from '../api/alerts'
vi.mock('../api/alerts', async original => ({ ...await original<typeof import('../api/alerts')>(), alerts: { list: vi.fn(), get: vi.fn(), events: vi.fn() } }))
const wrappers: VueWrapper[] = [], clients: QueryClient[] = []
const row: AlertSummary = { id: 'a'.repeat(64), source: 'primary', service: 'orders', name: 'PoolWaiting', status: 'RESOLVED', startsAt: '2026-01-01T00:00:00Z', endsAt: '2026-01-01T00:01:00Z', createdAt: '2026-01-01T00:00:00Z', lastReceivedAt: '2026-01-01T00:01:00Z', taskId: '00000000-0000-0000-0000-000000000001', taskStatus: 'RUNNING' }
const event: AlertEvent = { id: 'b'.repeat(64), alertId: row.id, groupId: 'c'.repeat(64), status: 'FIRING', startsAt: row.startsAt, endsAt: null, annotations: { summary: '<script>unsafe()</script>' }, groupKey: 'group', receiver: 'rcagent', firstReceivedAt: row.createdAt, lastReceivedAt: row.lastReceivedAt, deliveries: 2, truncatedAlerts: 0 }
beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(alerts.list).mockResolvedValue({ items: [row], hasMore: false, nextCursor: null })
  vi.mocked(alerts.get).mockResolvedValue({ alert: row, labels: { service_name: 'orders' } })
  vi.mocked(alerts.events).mockResolvedValue({ items: [event], hasMore: false, nextCursor: null })
})
afterEach(() => { wrappers.splice(0).forEach(wrapper => wrapper.unmount()); clients.splice(0).forEach(client => client.clear()) })
function render() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } }); clients.push(client)
  const wrapper = mount(AlertsView, { global: { stubs: { RouterLink: true }, plugins: [[VueQueryPlugin, { queryClient: client }]] } }); wrappers.push(wrapper)
  return wrapper
}
it('keeps resolved alert state separate from the running diagnosis and shows safe notification details', async () => {
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('恢复通知'); expect(wrapper.text()).toContain('运行中')
  expect(wrapper.find('router-link-stub').attributes('to')).toBe(`/tasks/${row.taskId}`)
  await wrapper.findAll('button').find(button => button.text() === '查看通知')!.trigger('click'); await flushPromises()
  expect(wrapper.text()).toContain('<script>unsafe()</script>'); expect(wrapper.find('script').exists()).toBe(false)
  expect(wrapper.text()).toContain('最大省略数：0'); expect(wrapper.text()).not.toContain('undefined')
})
it('distinguishes an empty archive from healthy services', async () => {
  vi.mocked(alerts.list).mockResolvedValue({ items: [], hasMore: false, nextCursor: null })
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('暂无匹配的告警归档'); expect(wrapper.text()).toContain('不表示服务没有异常')
})
it('shows storage failures rather than an empty list', async () => {
  vi.mocked(alerts.list).mockRejectedValue(new Error('告警存储不可用'))
  const wrapper = render(); await flushPromises()
  expect(wrapper.find('[role="alert"]').text()).toContain('告警存储不可用'); expect(wrapper.text()).not.toContain('暂无匹配的告警归档')
})
it('retries a failed identity query without hiding independently loaded history', async () => {
  vi.mocked(alerts.get).mockRejectedValueOnce(new Error('身份读取失败'))
  const wrapper = render(); await flushPromises()
  await wrapper.findAll('button').find(button => button.text() === '查看通知')!.trigger('click'); await flushPromises()
  expect(wrapper.find('[role="alert"]').text()).toContain('身份读取失败')
  expect(wrapper.text()).toContain('最大省略数：0')
  await wrapper.findAll('button').find(button => button.text() === '重试身份查询')!.trigger('click'); await flushPromises()
  expect(alerts.get).toHaveBeenCalledTimes(2)
  expect(wrapper.find('[role="alert"]').exists()).toBe(false)
  expect(wrapper.text()).toContain('当前归档状态：恢复通知')
})
it('retries failed history rather than showing an empty result', async () => {
  vi.mocked(alerts.events).mockRejectedValueOnce(new Error('通知读取失败'))
  const wrapper = render(); await flushPromises()
  await wrapper.findAll('button').find(button => button.text() === '查看通知')!.trigger('click'); await flushPromises()
  expect(wrapper.find('[role="alert"]').text()).toContain('通知读取失败')
  expect(wrapper.text()).not.toContain('暂无可读取的通知事件')
  await wrapper.findAll('button').find(button => button.text() === '重试通知查询')!.trigger('click'); await flushPromises()
  expect(alerts.events).toHaveBeenCalledTimes(2)
  expect(wrapper.find('[role="alert"]').exists()).toBe(false)
  expect(wrapper.text()).toContain('最大省略数：0')
})
it('shows empty history separately and can refresh it', async () => {
  vi.mocked(alerts.events).mockResolvedValueOnce({ items: [], hasMore: false, nextCursor: null })
  const wrapper = render(); await flushPromises()
  await wrapper.findAll('button').find(button => button.text() === '查看通知')!.trigger('click'); await flushPromises()
  expect(wrapper.text()).toContain('暂无可读取的通知事件')
  expect(wrapper.find('[role="alert"]').exists()).toBe(false)
  await wrapper.findAll('button').find(button => button.text() === '刷新通知')!.trigger('click'); await flushPromises()
  expect(alerts.events).toHaveBeenCalledTimes(2)
  expect(wrapper.text()).not.toContain('暂无可读取的通知事件')
  expect(wrapper.text()).toContain('最大省略数：0')
})
it('preserves long names and missing fields without exposing null text', async () => {
  const name = '连接获取等待'.repeat(100)
  vi.mocked(alerts.list).mockResolvedValue({ items: [{ ...row, name, service: null, taskId: null, taskStatus: null }], hasMore: false, nextCursor: null })
  const wrapper = render(); await flushPromises()
  expect(wrapper.find('details').text()).toContain(name); expect(wrapper.text()).toContain('未指定服务'); expect(wrapper.text()).toContain('未关联任务')
  expect(wrapper.text()).not.toContain('null'); expect(wrapper.find('summary').classes()).toContain('trace-name')
})
it('uses the page cursor and clears it when a new service filter is submitted', async () => {
  vi.mocked(alerts.list).mockResolvedValue({ items: [row], hasMore: true, nextCursor: row.id })
  const wrapper = render(); await flushPromises()
  await wrapper.findAll('button').find(button => button.text() === '更早的归档')!.trigger('click'); await flushPromises()
  expect(alerts.list).toHaveBeenLastCalledWith(expect.objectContaining({ before: row.id }), expect.anything())
  await wrapper.find('input').setValue('orders'); await wrapper.find('select').setValue('FIRING')
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(alerts.list).toHaveBeenLastCalledWith({ service: 'orders', status: 'FIRING', before: undefined }, expect.anything())
})
it('shows loading independently and reports notification truncation after selection', async () => {
  let resolve!: (value: Awaited<ReturnType<typeof alerts.list>>) => void
  vi.mocked(alerts.list).mockImplementation(() => new Promise(done => { resolve = done }))
  vi.mocked(alerts.events).mockResolvedValue({ items: [{ ...event, truncatedAlerts: 3 }], hasMore: false, nextCursor: null })
  const wrapper = render(); expect(wrapper.text()).toContain('正在读取告警')
  resolve({ items: [row], hasMore: false, nextCursor: null }); await flushPromises()
  await wrapper.findAll('button').find(button => button.text() === '查看通知')!.trigger('click'); await flushPromises()
  expect(wrapper.text()).toContain('曾报告省略告警，不能将缺失项视为恢复')
})
