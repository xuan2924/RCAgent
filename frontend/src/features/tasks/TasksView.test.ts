import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { createMemoryHistory, createRouter } from 'vue-router'
import { beforeEach, expect, it, vi } from 'vitest'
import TasksView from './TasksView.vue'
import { tasks } from './api'
import { discoverServices } from '../../shared/observability/discovery'

vi.mock('./api', async importOriginal => ({
  ...await importOriginal<typeof import('./api')>(),
  tasks: { list: vi.fn(), create: vi.fn() },
}))
vi.mock('../../shared/observability/discovery', async importOriginal => ({
  ...await importOriginal<typeof import('../../shared/observability/discovery')>(),
  discoverServices: vi.fn(),
}))

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(tasks.list).mockResolvedValue([])
  vi.mocked(discoverServices).mockResolvedValue({
    services: [],
    truncated: false,
    start: '2026-01-01T00:00:00.000Z',
    end: '2026-01-01T01:00:00.000Z', nextCursor: null,
  })
})

it('renders real discovered services without hardcoded scenario presets and shows honest empty state', async () => {
  vi.mocked(discoverServices).mockResolvedValueOnce({
    services: ['search-api'],
    truncated: false,
    start: '2026-01-01T00:00:00.000Z',
    end: '2026-01-01T01:00:00.000Z', nextCursor: null,
  })
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/tasks', component: TasksView }] })
  await router.push('/tasks'); await router.isReady()
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const wrapper = mount(TasksView, {
    global: {
      stubs: { DialogRoot: true, DialogOverlay: true, DialogContent: true, DialogTitle: true, DialogDescription: true, DialogClose: true },
      plugins: [router, [VueQueryPlugin, { queryClient: client }]],
    },
  })
  await flushPromises()
  expect(wrapper.findAll('[data-slot="service-discovery"] button').some(btn => btn.text() === 'search-api')).toBe(true)
  expect(wrapper.text()).not.toContain('order-service')
  expect(wrapper.text()).not.toContain('gateway-service')
  expect(wrapper.text()).not.toContain('payment-service')
  wrapper.unmount(); client.clear()
})

it('does not surface an intentionally cancelled query as a user-facing error', async () => {
  vi.mocked(tasks.list).mockRejectedValue(new DOMException('The operation was aborted.', 'AbortError'))
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/tasks', component: TasksView }] })
  await router.push('/tasks'); await router.isReady()
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const wrapper = mount(TasksView, {
    global: { plugins: [router, [VueQueryPlugin, { queryClient: client }]] },
  })
  await flushPromises()
  expect(wrapper.find('[role="alert"]').exists()).toBe(false)
  expect(wrapper.text()).not.toContain('aborted')
  wrapper.unmount(); client.clear()
})

it('opens the create modal prefilled when navigated with create=1 query parameters', async () => {
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/tasks', component: TasksView }] })
  await router.push({
    path: '/tasks',
    query: {
      create: '1',
      service: 'billing-api',
      symptom: '告警「HighErrorRate」',
      start: '2026-01-01T00:05:00.000Z',
      end: '2026-01-01T00:25:00.000Z',
    },
  })
  await router.isReady()
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const wrapper = mount(TasksView, {
    global: {
      plugins: [router, [VueQueryPlugin, { queryClient: client }]],
    },
  })
  await flushPromises()

  expect(wrapper.text()).toContain('新建诊断任务')
  const serviceInput = wrapper.find('input[required]').element as HTMLInputElement
  const symptomInput = wrapper.find('textarea').element as HTMLTextAreaElement
  expect(serviceInput.value).toBe('billing-api')
  expect(symptomInput.value).toBe('告警「HighErrorRate」')
  wrapper.unmount(); client.clear()
})

it('uses limit+1 probing so an exact 20-item final page does not link to an empty page', async () => {
  const makeTask = (idx: number) => ({
    id: `task-${idx}`,
    symptom: `symptom-${idx}`,
    service: 'orders',
    start: '2026-01-01T00:00:00Z',
    end: '2026-01-01T01:00:00Z',
    status: 'COMPLETED' as const,
    createdBy: 'admin',
    createdAt: '2026-01-01T01:00:00Z',
    failure: null,
  })
  vi.mocked(tasks.list).mockResolvedValueOnce(Array.from({ length: 20 }, (_, i) => makeTask(i)))
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/tasks', component: TasksView }] })
  await router.push('/tasks'); await router.isReady()
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const wrapper = mount(TasksView, {
    global: {
      stubs: { DialogRoot: true, DialogOverlay: true, DialogContent: true, DialogTitle: true, DialogDescription: true, DialogClose: true },
      plugins: [router, [VueQueryPlugin, { queryClient: client }]],
    },
  })
  await flushPromises()
  expect(tasks.list).toHaveBeenCalledWith(undefined, 21, expect.anything())
  expect(wrapper.findAll('button').some(b => b.text() === '更早任务')).toBe(false)
  wrapper.unmount(); client.clear()
})
