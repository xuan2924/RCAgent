import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import { createRouter, createMemoryHistory } from 'vue-router'
import LogsView from './LogsView.vue'
import { queryLogs } from './api'
import { discoverServices } from '../../shared/observability/discovery'

vi.mock('./api', () => ({ queryLogs: vi.fn() }))
vi.mock('../../shared/observability/discovery', async importOriginal => ({
  ...await importOriginal<typeof import('../../shared/observability/discovery')>(),
  discoverServices: vi.fn(),
}))

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(discoverServices).mockResolvedValue({ services: [], truncated: false, start: '2026-01-01T00:00:00.000Z', end: '2026-01-01T01:00:00.000Z', nextCursor: null })
})

async function submit(domain: string) {
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/logs', component: LogsView }, { path: '/traces', component: { template: '<div />' } }] })
  await router.push('/logs')
  const wrapper = mount(LogsView, { global: { plugins: [router, [VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  await wrapper.find('input[aria-label="服务"]').setValue('order-svc-prom')
  if (domain) await wrapper.find('input[aria-label="业务域（可选）"]').setValue(domain)
  await wrapper.find('input[aria-label="开始时间"]').setValue('2026-01-01T10:00')
  await wrapper.find('input[aria-label="结束时间"]').setValue('2026-01-01T10:10')
  await wrapper.find('form').trigger('submit'); await flushPromises()
  return wrapper
}

it('passes the chosen domain to the log query and shows the original input with the resolved service', async () => {
  vi.mocked(queryLogs).mockResolvedValue({
    rows: [], hasMore: false, nextOffset: null, state: 'NO_DATA',
    resolution: { input: 'order-svc-prom', service: 'orders', domain: 'shop', aliased: true },
  })
  const wrapper = await submit('shop')
  expect(queryLogs).toHaveBeenCalledWith(expect.objectContaining({ service: 'order-svc-prom', domain: 'shop' }), expect.anything())
  expect(wrapper.get('[data-testid="service-resolution"]').text()).toContain('order-svc-prom')
  expect(wrapper.get('[data-testid="service-resolution"]').text()).toContain('orders')
  wrapper.unmount()
})

it('omits domain when blank and shows no resolution notice for a non-alias input', async () => {
  vi.mocked(queryLogs).mockResolvedValue({
    rows: [], hasMore: false, nextOffset: null, state: 'NO_DATA',
    resolution: { input: 'order-svc-prom', service: 'order-svc-prom', domain: null, aliased: false },
  })
  const wrapper = await submit('')
  expect(vi.mocked(queryLogs).mock.calls[0]![0].domain).toBeUndefined()
  expect(wrapper.find('[data-testid="service-resolution"]').exists()).toBe(false)
  wrapper.unmount()
})
