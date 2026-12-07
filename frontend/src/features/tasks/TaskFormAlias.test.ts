import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import TaskForm from './TaskForm.vue'
import { tasks } from './api'
import { discoverServices } from '../../shared/observability/discovery'

vi.mock('./api', () => ({ tasks: { create: vi.fn() } }))
vi.mock('../../shared/observability/discovery', async importOriginal => ({
  ...await importOriginal<typeof import('../../shared/observability/discovery')>(),
  discoverServices: vi.fn(),
}))

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(discoverServices).mockResolvedValue({ services: [], truncated: false, start: '2026-01-01T00:00:00.000Z', end: '2026-01-01T01:00:00.000Z', nextCursor: null })
})

async function submit(domain: string) {
  const wrapper = mount(TaskForm, { global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { mutations: { retry: false } } }) }]] } })
  await wrapper.find('input').setValue('order-svc-prom')
  if (domain) await wrapper.get('input[aria-label="业务域（可选）"]').setValue(domain)
  await wrapper.find('textarea').setValue('timeout')
  const times = wrapper.findAll('input[type="datetime-local"]')
  await times[0]!.setValue('2026-01-01T10:00')
  await times[1]!.setValue('2026-01-01T10:10')
  await wrapper.find('form').trigger('submit'); await flushPromises()
  return wrapper
}

it('sends the domain and shows the original input with the resolved service after creation', async () => {
  vi.mocked(tasks.create).mockResolvedValue({
    id: 'task-1', service: 'orders',
    resolution: { input: 'order-svc-prom', service: 'orders', domain: 'shop', aliased: true },
  } as Awaited<ReturnType<typeof tasks.create>>)
  const wrapper = await submit('shop')
  expect(tasks.create).toHaveBeenCalledWith(expect.objectContaining({ service: 'order-svc-prom', domain: 'shop' }))
  expect(wrapper.get('[data-testid="service-resolution"]').text()).toContain('order-svc-prom')
  expect(wrapper.get('[data-testid="service-resolution"]').text()).toContain('orders')
  wrapper.unmount()
})

it('omits a blank domain and shows no notice for a non-alias input', async () => {
  vi.mocked(tasks.create).mockResolvedValue({
    id: 'task-2', service: 'order-svc-prom',
    resolution: { input: 'order-svc-prom', service: 'order-svc-prom', domain: null, aliased: false },
  } as Awaited<ReturnType<typeof tasks.create>>)
  const wrapper = await submit('')
  expect(vi.mocked(tasks.create).mock.calls[0]![0].domain).toBeUndefined()
  expect(wrapper.find('[data-testid="service-resolution"]').exists()).toBe(false)
  wrapper.unmount()
})

it('rotates the idempotency key when the domain changes', async () => {
  vi.mocked(tasks.create).mockRejectedValue(new Error('response lost'))
  const wrapper = await submit('shop')
  const first = vi.mocked(tasks.create).mock.calls.at(-1)![0].requestId
  await wrapper.get('input[aria-label="业务域（可选）"]').setValue('finance')
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(vi.mocked(tasks.create).mock.calls.at(-1)![0].requestId).not.toBe(first)
  wrapper.unmount()
})
