import { mount, flushPromises, type VueWrapper } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter } from 'vue-router'
import AlertsView from './AlertsView.vue'
import { alerts, type AlertSummary, type AlertEvent } from './api'
import { discoverServices } from '../../shared/observability/discovery'

vi.mock('./api', async original => ({ ...await original<typeof import('./api')>(), alerts: { list: vi.fn(), get: vi.fn(), events: vi.fn() } }))
vi.mock('../../shared/observability/discovery', async importOriginal => ({ ...await importOriginal<typeof import('../../shared/observability/discovery')>(), discoverServices: vi.fn() }))

const wrappers: VueWrapper[] = [], clients: QueryClient[] = []
const row: AlertSummary = { id: 'a'.repeat(64), source: 'primary', service: 'orders', name: 'PoolWaiting', status: 'RESOLVED', startsAt: '2026-01-01T00:00:00Z', endsAt: '2026-01-01T00:01:00Z', createdAt: '2026-01-01T00:00:00Z', lastReceivedAt: '2026-01-01T00:01:00Z', taskId: '00000000-0000-0000-0000-000000000001', taskStatus: 'RUNNING' }
const event: AlertEvent = { id: 'b'.repeat(64), alertId: row.id, groupId: 'c'.repeat(64), status: 'FIRING', startsAt: row.startsAt, endsAt: null, annotations: { summary: '<script>unsafe()</script>' }, groupKey: 'group', receiver: 'rcagent', firstReceivedAt: row.createdAt, lastReceivedAt: row.lastReceivedAt, deliveries: 2, truncatedAlerts: 0, taskOutcome: null }

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(discoverServices).mockResolvedValue({ services: [], truncated: false, start: '2026-01-01T00:00:00.000Z', end: '2026-01-01T01:00:00.000Z', nextCursor: null })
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

it('keeps resolved alert state separate from the running diagnosis and shows safe notification details in drawer', async () => {
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('恢复通知'); expect(wrapper.text()).toContain('运行中')
  expect(wrapper.find('router-link-stub').attributes('to')).toBe(`/tasks/${row.taskId}`)
  await wrapper.findAll('button').find(button => button.text() === '查看通知')!.trigger('click'); await flushPromises()
  expect(wrapper.text()).toContain('<script>unsafe()</script>'); expect(wrapper.find('script').exists()).toBe(false)
  expect(wrapper.text()).toContain('省略 0'); expect(wrapper.text()).not.toContain('undefined')
})

it('shows clean empty archive message', async () => {
  vi.mocked(alerts.list).mockResolvedValue({ items: [], hasMore: false, nextCursor: null })
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('暂无匹配的告警事件')
})

it('shows storage failures rather than an empty list', async () => {
  vi.mocked(alerts.list).mockRejectedValue(new Error('告警存储不可用'))
  const wrapper = render(); await flushPromises()
  expect(wrapper.find('[role="alert"]').text()).toContain('告警存储不可用'); expect(wrapper.text()).not.toContain('暂无匹配的告警事件')
})

it('retries a failed identity query without hiding independently loaded history', async () => {
  vi.mocked(alerts.get).mockRejectedValueOnce(new Error('身份读取失败'))
  const wrapper = render(); await flushPromises()
  await wrapper.findAll('button').find(button => button.text() === '查看通知')!.trigger('click'); await flushPromises()
  expect(wrapper.find('[role="alert"]').text()).toContain('身份读取失败')
  expect(wrapper.text()).toContain('省略 0')
  await wrapper.findAll('button').find(button => button.text() === '重试身份查询')!.trigger('click'); await flushPromises()
  expect(alerts.get).toHaveBeenCalledTimes(2)
  expect(wrapper.find('[role="alert"]').exists()).toBe(false)
  expect(wrapper.text()).toContain('恢复通知')
})

it('retries failed history rather than showing an empty result', async () => {
  vi.mocked(alerts.events).mockRejectedValueOnce(new Error('通知读取失败'))
  const wrapper = render(); await flushPromises()
  await wrapper.findAll('button').find(button => button.text() === '查看通知')!.trigger('click'); await flushPromises()
  expect(wrapper.find('[role="alert"]').text()).toContain('通知读取失败')
  expect(wrapper.text()).not.toContain('暂无通知事件')
  await wrapper.findAll('button').find(button => button.text() === '重试通知查询')!.trigger('click'); await flushPromises()
  expect(alerts.events).toHaveBeenCalledTimes(2)
  expect(wrapper.find('[role="alert"]').exists()).toBe(false)
  expect(wrapper.text()).toContain('省略 0')
})

it('shows empty history separately and can refresh it', async () => {
  vi.mocked(alerts.events).mockResolvedValueOnce({ items: [], hasMore: false, nextCursor: null })
  const wrapper = render(); await flushPromises()
  await wrapper.findAll('button').find(button => button.text() === '查看通知')!.trigger('click'); await flushPromises()
  expect(wrapper.text()).toContain('暂无通知事件')
  expect(wrapper.find('[role="alert"]').exists()).toBe(false)
  await wrapper.findAll('button').find(button => button.text() === '刷新通知')!.trigger('click'); await flushPromises()
  expect(alerts.events).toHaveBeenCalledTimes(2)
  expect(wrapper.text()).not.toContain('暂无通知事件')
  expect(wrapper.text()).toContain('省略 0')
})

it('preserves long names and missing fields without exposing null text', async () => {
  const name = '连接获取等待'.repeat(100)
  vi.mocked(alerts.list).mockResolvedValue({ items: [{ ...row, name, service: null, taskId: null, taskStatus: null }], hasMore: false, nextCursor: null })
  const wrapper = render(); await flushPromises()
  expect(wrapper.find('details').text()).toContain(name); expect(wrapper.text()).toContain('未指定服务'); expect(wrapper.text()).toContain('未关联')
  expect(wrapper.text()).not.toContain('null'); expect(wrapper.find('summary').text()).toContain(name)
})

it('uses the page cursor and clears it when a new service filter is submitted', async () => {
  vi.mocked(alerts.list).mockResolvedValue({ items: [row], hasMore: true, nextCursor: row.id })
  const wrapper = render(); await flushPromises()
  await wrapper.findAll('button').find(button => button.text() === '更早归档')!.trigger('click'); await flushPromises()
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
  expect(wrapper.text()).toContain('曾省略 3 条告警')
})

it('deduplicates active diagnosis task counts by taskId across alert rows', async () => {
  vi.mocked(alerts.list).mockResolvedValue({
    items: [
      { ...row, id: '1'.repeat(64), taskId: 'task-shared', taskStatus: 'RUNNING' },
      { ...row, id: '2'.repeat(64), taskId: 'task-shared', taskStatus: 'RUNNING' },
      { ...row, id: '3'.repeat(64), taskId: 'task-second', taskStatus: 'QUEUED' },
      { ...row, id: '4'.repeat(64), taskId: 'task-done', taskStatus: 'COMPLETED' },
      { ...row, id: '5'.repeat(64), taskId: null, taskStatus: null },
    ],
    hasMore: false,
    nextCursor: null,
  })
  const wrapper = render(); await flushPromises()
  const filterBar = wrapper.find('[aria-label="告警状态筛选"]')
  expect(filterBar.text()).toContain('诊断中 2')
})

it('allows launching diagnosis for unlinked alerts with prefilled service, symptom, and bounded window', async () => {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/alerts', component: AlertsView },
      { path: '/tasks', component: { template: '<div />' } },
    ],
  })
  await router.push('/alerts'); await router.isReady()
  vi.mocked(discoverServices).mockResolvedValue({
    services: ['billing-api'],
    truncated: false,
    start: '2026-01-01T00:00:00.000Z',
    end: '2026-01-01T01:00:00.000Z', nextCursor: null,
  })
  vi.mocked(alerts.list).mockResolvedValue({
    items: [{
      ...row,
      id: '9'.repeat(64),
      service: 'billing-api',
      name: 'HighErrorRate',
      status: 'FIRING',
      startsAt: '2026-01-01T00:10:00.000Z',
      lastReceivedAt: '2026-01-01T00:20:00.000Z',
      endsAt: null,
      taskId: null,
      taskStatus: null,
    }],
    hasMore: false,
    nextCursor: null,
  })

  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } }); clients.push(client)
  const wrapper = mount(AlertsView, { global: { plugins: [router, [VueQueryPlugin, { queryClient: client }]] } }); wrappers.push(wrapper)
  await flushPromises()

  expect(wrapper.findAll('[data-slot="service-discovery"] button').some(btn => btn.text() === 'billing-api')).toBe(true)
  expect(wrapper.text()).not.toContain('order-service')

  await wrapper.findAll('button').find(btn => btn.text().includes('发起诊断'))!.trigger('click')
  await flushPromises()

  expect(router.currentRoute.value.path).toBe('/tasks')
  expect(router.currentRoute.value.query.create).toBe('1')
  expect(router.currentRoute.value.query.service).toBe('billing-api')
  expect(String(router.currentRoute.value.query.symptom)).toContain('HighErrorRate')
  const qStart = String(router.currentRoute.value.query.start)
  const qEnd = String(router.currentRoute.value.query.end)
  expect(qStart).toMatch(/\.\d{3}Z$/)
  expect(qEnd).toMatch(/\.\d{3}Z$/)
  expect(Date.parse(qEnd) - Date.parse(qStart)).toBeGreaterThan(0)
  expect(Date.parse(qEnd) - Date.parse(qStart)).toBeLessThanOrEqual(86400000)
})
