import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import { createRouter, createMemoryHistory } from 'vue-router'
import MetricsView from './MetricsView.vue'
import { queryMetrics } from './api'
import { discoverServices, discoverMetrics } from '../../shared/observability/discovery'

vi.mock('./api', () => ({ queryMetrics: vi.fn() }))
vi.mock('../../shared/observability/discovery', async importOriginal => ({
  ...await importOriginal<typeof import('../../shared/observability/discovery')>(),
  discoverServices: vi.fn(),
  discoverMetrics: vi.fn(),
}))

beforeEach(() => {
  vi.resetAllMocks()
  const window = { start: '2026-01-01T00:00:00.000Z', end: '2026-01-01T01:00:00.000Z', nextCursor: null }
  vi.mocked(discoverServices).mockResolvedValue({ services: [], truncated: false, ...window, nextCursor: null })
  vi.mocked(discoverMetrics).mockResolvedValue({ metrics: [], truncated: false, ...window, resolution: { input: '', service: '', domain: null, aliased: false } })
})

async function submit(domain: string) {
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/metrics', component: MetricsView }] })
  await router.push('/metrics')
  const wrapper = mount(MetricsView, { global: { plugins: [router, [VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  await wrapper.find('input[aria-label="服务"]').setValue('order-svc-prom')
  if (domain) await wrapper.find('input[aria-label="业务域（可选）"]').setValue(domain)
  await wrapper.find('input[aria-label="指标名称"]').setValue('cpu')
  await wrapper.find('input[aria-label="开始时间"]').setValue('2026-01-01T10:00')
  await wrapper.find('input[aria-label="结束时间"]').setValue('2026-01-01T10:10')
  await wrapper.find('form').trigger('submit'); await flushPromises()
  return wrapper
}

const result = (resolution: { input: string; service: string; domain?: string | null; aliased: boolean }) => ({
  resolution: { ...resolution, domain: resolution.domain ?? null },
  series: [], truncated: false, state: 'NO_DATA' as const, start: '2026-01-01T10:00:00.000Z', end: '2026-01-01T10:10:00.000Z',
  aggregation: 'RAW' as const, bucketSeconds: 60,
})

it('passes the chosen domain to the metric query and shows the original input with the resolved service', async () => {
  vi.mocked(queryMetrics).mockResolvedValue(result({ input: 'order-svc-prom', service: 'orders', domain: 'shop', aliased: true }))
  const wrapper = await submit('shop')
  expect(queryMetrics).toHaveBeenCalledWith(expect.objectContaining({ service: 'order-svc-prom', domain: 'shop' }), expect.anything())
  expect(wrapper.get('[data-testid="service-resolution"]').text()).toContain('order-svc-prom')
  expect(wrapper.get('[data-testid="service-resolution"]').text()).toContain('orders')
  wrapper.unmount()
})

it('omits domain when blank and shows no resolution notice for a non-alias input', async () => {
  vi.mocked(queryMetrics).mockResolvedValue(result({ input: 'order-svc-prom', service: 'order-svc-prom', aliased: false }))
  const wrapper = await submit('')
  expect(vi.mocked(queryMetrics).mock.calls[0]![0].domain).toBeUndefined()
  expect(wrapper.find('[data-testid="service-resolution"]').exists()).toBe(false)
  wrapper.unmount()
})
