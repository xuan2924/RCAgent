import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { createRouter, createMemoryHistory } from 'vue-router'
import { beforeEach, expect, it, vi } from 'vitest'
import TaskDetailView from './TaskDetailView.vue'
import { tasks } from '../api/tasks'
vi.mock('../api/tasks', () => ({ tasks: { get: vi.fn(), cancel: vi.fn() }, statusLabel: (s: string) => s }))
beforeEach(() => vi.resetAllMocks())
async function render() {
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/tasks/:id', component: TaskDetailView }] })
  await router.push('/tasks/task-1')
  return mount(TaskDetailView, { global: { plugins: [router, [VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
}
it('cancel waits for server confirmation then refreshes durable state', async () => {
  vi.mocked(tasks.get).mockResolvedValue({ id: 'task-1', status: 'RUNNING', service: 'orders' } as Awaited<ReturnType<typeof tasks.get>>)
  vi.mocked(tasks.cancel).mockRejectedValue(new Error('任务已结束'))
  const wrapper = await render(); await flushPromises()
  const cancel = wrapper.findAll('button').find(b => b.text() === '取消任务')
  expect(cancel).toBeDefined(); await cancel!.trigger('click'); await flushPromises()
  expect(tasks.cancel).toHaveBeenCalledWith('task-1')
  expect(wrapper.text()).toContain('任务已结束')
  expect(wrapper.text()).toContain('RUNNING'); wrapper.unmount()
})
