import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { createRouter, createMemoryHistory } from 'vue-router'
import { beforeEach, expect, it, vi } from 'vitest'
import TaskDetailView from './TaskDetailView.vue'
import { tasks } from '../api/tasks'
vi.mock('../api/tasks', async importOriginal => ({ ...await importOriginal<typeof import('../api/tasks')>(), tasks: { get: vi.fn(), cancel: vi.fn() } }))
beforeEach(() => vi.resetAllMocks())
async function render() {
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/tasks/:id', component: TaskDetailView }] })
  await router.push('/tasks/task-1')
  return mount(TaskDetailView, { global: { plugins: [router, [VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
}
it('failed cancellation does not overwrite the persisted running state', async () => {
  vi.mocked(tasks.get).mockResolvedValue({ id: 'task-1', status: 'RUNNING', service: 'orders' } as Awaited<ReturnType<typeof tasks.get>>)
  vi.mocked(tasks.cancel).mockRejectedValue(new Error('任务已结束'))
  const wrapper = await render(); await flushPromises()
  const cancel = wrapper.findAll('button').find(b => b.text() === '取消任务')
  expect(cancel).toBeDefined(); await cancel!.trigger('click'); await flushPromises()
  expect(tasks.cancel).toHaveBeenCalledWith('task-1')
  expect(wrapper.text()).toContain('任务已结束')
  expect(wrapper.text()).toContain('运行中'); wrapper.unmount()
})
it('shows pending until cancellation is confirmed and reads the terminal state', async () => {
  const running = { id: 'task-1', status: 'RUNNING', service: 'orders' } as Awaited<ReturnType<typeof tasks.get>>
  vi.mocked(tasks.get).mockResolvedValueOnce(running).mockResolvedValue({ ...running, status: 'CANCELLED' })
  let confirm!: () => void
  vi.mocked(tasks.cancel).mockReturnValue(new Promise<void>(resolve => { confirm = resolve }))
  const wrapper = await render(); await flushPromises()
  const cancel = wrapper.findAll('button').find(b => b.text() === '取消任务')!
  await cancel.trigger('click'); await flushPromises()
  expect(cancel.attributes('disabled')).toBeDefined()
  expect(wrapper.text()).toContain('运行中')
  confirm(); await flushPromises()
  expect(wrapper.text()).toContain('已取消')
  expect(wrapper.findAll('button').some(b => b.text() === '取消任务')).toBe(false)
  wrapper.unmount()
})

it.each([['NEEDS_ATTENTION', '需人工处理'], ['FUTURE_STATE', '未知任务状态（FUTURE_STATE）']])('renders %s without granting cancellation or execution', async (status, label) => {
  vi.mocked(tasks.get).mockResolvedValue({ id: 'task-1', status, service: 'orders' } as Awaited<ReturnType<typeof tasks.get>>)
  const wrapper = await render(); await flushPromises()
  expect(wrapper.text()).toContain(label)
  expect(wrapper.findAll('button').some(button => ['取消任务', '执行修复', '恢复任务'].includes(button.text()))).toBe(false)
  wrapper.unmount()
})
