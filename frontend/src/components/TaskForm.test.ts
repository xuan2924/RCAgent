import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import TaskForm from './TaskForm.vue'
import { tasks } from '../api/tasks'
import { discoverServices } from '../api/discovery'
vi.mock('../api/tasks', () => ({ tasks: { create: vi.fn() } }))
vi.mock('../api/discovery', async importOriginal => ({
  ...await importOriginal<typeof import('../api/discovery')>(),
  discoverServices: vi.fn(),
}))
beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(discoverServices).mockResolvedValue({ services: [], truncated: false, start: '2026-01-01T00:00:00.000Z', end: '2026-01-01T01:00:00.000Z' })
})
function render() {
  return mount(TaskForm, { global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { mutations: { retry: false } } }) }]] } })
}
async function fill(wrapper: ReturnType<typeof render>) {
  await wrapper.find('input').setValue('orders')
  await wrapper.find('textarea').setValue('timeout')
  const times = wrapper.findAll('input[type="datetime-local"]')
  await times[0]!.setValue('2026-01-01T10:00')
  await times[1]!.setValue('2026-01-01T10:10')
}
it('creates a task through the API and navigates only after success', async () => {
  vi.mocked(tasks.create).mockResolvedValue({ id: 'task-1' } as Awaited<ReturnType<typeof tasks.create>>)
  const wrapper = render(); await fill(wrapper); await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(tasks.create).toHaveBeenCalledWith(expect.objectContaining({ service: 'orders', symptom: 'timeout' }))
  expect(wrapper.emitted('created')).toEqual([['task-1']]); wrapper.unmount()
})
it('shows failed persistence without emitting a created task', async () => {
  vi.mocked(tasks.create).mockRejectedValue(new Error('存储不可用'))
  const wrapper = render(); await fill(wrapper); await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(wrapper.find('[role="alert"]').text()).toBe('存储不可用')
  expect(wrapper.emitted('created')).toBeUndefined(); wrapper.unmount()
})
it('rejects missing or reversed time windows before submitting', async () => {
  const wrapper = render(); await wrapper.find('form').trigger('submit')
  expect(wrapper.find('[role="alert"]').text()).toContain('时间范围')
  expect(tasks.create).not.toHaveBeenCalled(); wrapper.unmount()
})

it('prefills initial service, symptom, and UTC window and allows picking a discovered service', async () => {
  vi.mocked(discoverServices).mockResolvedValue({ services: ['auth-api'], truncated: false, start: '2026-01-01T00:00:00.000Z', end: '2026-01-01T01:00:00.000Z' })
  vi.mocked(tasks.create).mockResolvedValue({ id: 'task-2' } as Awaited<ReturnType<typeof tasks.create>>)
  const wrapper = mount(TaskForm, {
    props: {
      initialService: 'billing-api',
      initialSymptom: '告警「HighErrorRate」',
      initialStart: '2026-01-01T00:05:00.000Z',
      initialEnd: '2026-01-01T00:25:00.000Z',
    },
    global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { mutations: { retry: false } } }) }]] },
  })
  await flushPromises()
  expect(wrapper.find('input').element.value).toBe('billing-api')
  expect(wrapper.find('textarea').element.value).toBe('告警「HighErrorRate」')
  await wrapper.findAll('[data-slot="service-discovery"] button').find(btn => btn.text() === 'auth-api')!.trigger('click')
  expect(wrapper.find('input').element.value).toBe('auth-api')
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(tasks.create).toHaveBeenCalledWith({
    service: 'auth-api',
    symptom: '告警「HighErrorRate」',
    start: '2026-01-01T00:05:00.000Z',
    end: '2026-01-01T00:25:00.000Z',
  })
  wrapper.unmount()
})
