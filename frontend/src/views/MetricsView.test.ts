import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import MetricsView from './MetricsView.vue'
import { queryMetrics, type MetricResult } from '../api/metrics'
import { discoverMetrics, discoverServices } from '../api/discovery'

vi.mock('../api/metrics', () => ({ queryMetrics: vi.fn() }))
vi.mock('../api/discovery', async importOriginal => ({
  ...await importOriginal<typeof import('../api/discovery')>(),
  discoverServices: vi.fn(),
  discoverMetrics: vi.fn(),
}))

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(discoverServices).mockResolvedValue({ services: [], truncated: false, start: '2026-01-01T00:00:00.000Z', end: '2026-01-01T01:00:00.000Z' })
  vi.mocked(discoverMetrics).mockResolvedValue({ metrics: [], truncated: false, start: '2026-01-01T00:00:00.000Z', end: '2026-01-01T01:00:00.000Z' })
})

const empty: MetricResult = { series: [], truncated: false, state: 'NO_DATA', start: '2026-01-01T00:00:00Z', end: '2026-01-01T01:00:00Z', aggregation: 'RAW', bucketSeconds: 60 }

async function search() {
  const wrapper = mount(MetricsView, { global: { stubs: { MetricChart: true }, plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  await wrapper.find('input[aria-label="服务"]').setValue('orders')
  await wrapper.find('input[aria-label="指标名称"]').setValue('latency')
  await wrapper.find('input[aria-label="开始时间"]').setValue('2026-01-01T10:00')
  await wrapper.find('input[aria-label="结束时间"]').setValue('2026-01-01T10:10')
  await wrapper.find('form').trigger('submit'); await flushPromises()
  return wrapper
}

it('keeps valid zero visible, parses labels into tag badges, and labels units', async () => {
  vi.mocked(queryMetrics).mockResolvedValue({
    ...empty,
    state: 'READY',
    series: [{
      identity: { service: 'orders', instance: 'one', name: 'latency', kind: 'GAUGE', unit: 'ms', labels: { route: '/checkout' } },
      points: [{ timestamp: '2026-01-01T00:00:00Z', value: 0, sampleCount: 1, partial: false }],
    }],
  })
  const wrapper = await search()
  expect(wrapper.findAll('td')[1]!.text()).toBe('0')
  expect(wrapper.find('caption').text()).toContain('ms')
  expect(wrapper.text()).toContain('route=/checkout')
  expect(queryMetrics).toHaveBeenCalledTimes(1)
  wrapper.unmount()
})

it('shows clean empty state for missing samples', async () => {
  vi.mocked(queryMetrics).mockResolvedValue(empty)
  const wrapper = await search()
  expect(wrapper.text()).toContain('该窗口暂无指标样本')
  wrapper.unmount()
})

it('renders storage errors separately from empty samples', async () => {
  vi.mocked(queryMetrics).mockRejectedValue(new Error('指标存储不可用'))
  const wrapper = await search()
  expect(wrapper.find('[role="alert"]').text()).toContain('指标存储不可用')
  wrapper.unmount()
})

it('discovers service metrics and applies metric name and kind on chip click', async () => {
  vi.mocked(discoverServices).mockResolvedValue({
    services: ['inventory-svc'],
    truncated: false,
    start: '2026-01-01T00:00:00.000Z',
    end: '2026-01-01T01:00:00.000Z',
  })
  vi.mocked(discoverMetrics).mockResolvedValue({
    metrics: [{ name: 'http_requests_total', kind: 'COUNTER', unit: '1', labelKeys: ['code'], labelsTruncated: false }],
    truncated: false,
    start: '2026-01-01T00:00:00.000Z',
    end: '2026-01-01T01:00:00.000Z',
  })
  vi.mocked(queryMetrics).mockResolvedValue(empty)

  const wrapper = mount(MetricsView, { global: { stubs: { MetricChart: true }, plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  await flushPromises()
  const svcChip = wrapper.findAll('[data-slot="service-discovery"] button').find(btn => btn.text() === 'inventory-svc')
  expect(svcChip).toBeDefined()
  await svcChip!.trigger('click'); await flushPromises()

  expect(discoverMetrics).toHaveBeenCalledWith('inventory-svc', expect.objectContaining({ start: expect.any(String), end: expect.any(String) }), expect.anything())
  const metricChip = wrapper.findAll('[data-slot="metric-discovery"] button').find(btn => btn.text().includes('http_requests_total'))
  expect(metricChip).toBeDefined()
  expect(metricChip!.text()).toContain('COUNTER')

  await wrapper.find('select[aria-label="聚合方式"]').setValue('AVG')
  await metricChip!.trigger('click'); await flushPromises()

  expect(queryMetrics).toHaveBeenCalledWith(expect.objectContaining({
    service: 'inventory-svc',
    name: 'http_requests_total',
    kind: 'COUNTER',
    aggregation: 'RAW',
  }))
  wrapper.unmount()
})

it('shows honest empty metric discovery state without fake presets', async () => {
  vi.mocked(discoverServices).mockResolvedValue({
    services: ['empty-svc'],
    truncated: false,
    start: '2026-01-01T00:00:00.000Z',
    end: '2026-01-01T01:00:00.000Z',
  })
  const wrapper = mount(MetricsView, { global: { stubs: { MetricChart: true }, plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  await flushPromises()
  await wrapper.findAll('[data-slot="service-discovery"] button').find(btn => btn.text() === 'empty-svc')!.trigger('click')
  await flushPromises()
  expect(wrapper.text()).toContain('服务 empty-svc 在当前窗口暂无已入库指标')
  expect(wrapper.text()).not.toContain('pool_active_connections')
  wrapper.unmount()
})
