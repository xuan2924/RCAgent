import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import { createRouter, createMemoryHistory } from 'vue-router'
import TracesView from './TracesView.vue'
import { queryTraces } from './api'
import { discoverServices } from '../../shared/observability/discovery'
const unknownCoverage = { populationCoverage: 'UNKNOWN', historicalPolicy: 'UNKNOWN', samplingPossible: true, requestTotalsAvailable: false, notice: '采样覆盖未知' } as const

vi.mock('./api', async importOriginal => ({
  ...await importOriginal<typeof import('./api')>(),
  queryTraces: vi.fn(),
  queryTrace: vi.fn(),
}))
vi.mock('../../shared/observability/discovery', async importOriginal => ({
  ...await importOriginal<typeof import('../../shared/observability/discovery')>(),
  discoverServices: vi.fn(),
}))

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(discoverServices).mockResolvedValue({ services: [], truncated: false, start: '2026-01-01T00:00:00.000Z', end: '2026-01-01T01:00:00.000Z', nextCursor: null })
})

async function submit(domain: string) {
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/traces', component: TracesView }] })
  await router.push('/traces')
  const wrapper = mount(TracesView, { global: { plugins: [router, [VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  await wrapper.find('input[aria-label="服务"]').setValue('order-svc-prom')
  if (domain) await wrapper.find('input[aria-label="业务域（可选）"]').setValue(domain)
  await wrapper.find('input[aria-label="开始时间"]').setValue('2026-01-01T10:00')
  await wrapper.find('input[aria-label="结束时间"]').setValue('2026-01-01T10:10')
  await wrapper.find('form').trigger('submit'); await flushPromises()
  return wrapper
}

const result = (resolution: { input: string; service: string; domain?: string | null; aliased: boolean }) => ({
  resolution: { ...resolution, domain: resolution.domain ?? null },
  traces: [], truncated: false, state: 'NO_DATA' as const, start: '2026-01-01T10:00:00.000Z', end: '2026-01-01T10:10:00.000Z',
  source: 'clickhouse', traceCoverage: unknownCoverage,
})

it('passes the chosen domain to the trace search and shows the original input with the resolved service', async () => {
  vi.mocked(queryTraces).mockResolvedValue(result({ input: 'order-svc-prom', service: 'orders', domain: 'shop', aliased: true }))
  const wrapper = await submit('shop')
  expect(queryTraces).toHaveBeenCalledWith(expect.objectContaining({ service: 'order-svc-prom', domain: 'shop' }), expect.anything())
  expect(wrapper.get('[data-testid="service-resolution"]').text()).toContain('order-svc-prom')
  expect(wrapper.get('[data-testid="service-resolution"]').text()).toContain('orders')
  wrapper.unmount()
})

it('omits domain when blank and shows no resolution notice for a non-alias input', async () => {
  vi.mocked(queryTraces).mockResolvedValue(result({ input: 'order-svc-prom', service: 'order-svc-prom', aliased: false }))
  const wrapper = await submit('')
  expect(vi.mocked(queryTraces).mock.calls[0]![0].domain).toBeUndefined()
  expect(wrapper.find('[data-testid="service-resolution"]').exists()).toBe(false)
  wrapper.unmount()
})
