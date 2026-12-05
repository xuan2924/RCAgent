import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { it, expect, vi } from 'vitest'
import { agent } from '../../api/agent'
import TaskAttemptsPanel from './TaskAttemptsPanel.vue'
vi.mock('../../api/agent', () => ({ agent: { attempts: vi.fn() } }))
function render() { return mount(TaskAttemptsPanel, { props: { taskId: 'task' }, global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } }) }
it('renders valid zero attempt values without inventing checkpoint state', async () => {
  vi.mocked(agent.attempts).mockResolvedValue({ attempts: 0, retries: 0, maxAttempts: 3, attemptTimeoutSeconds: 600, replaySafe: true, status: 'RUNNING', reason: null })
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('执行 0/3 次')
  expect(wrapper.find('button').exists()).toBe(false)
  wrapper.unmount()
})
it('shows attention reason without a replay button and handles failure', async () => {
  vi.mocked(agent.attempts).mockResolvedValue({ attempts: 2, retries: 1, maxAttempts: 3, attemptTimeoutSeconds: 600, replaySafe: false, status: 'NEEDS_ATTENTION', reason: 'SIDE_EFFECT_UNCERTAIN' })
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('SIDE_EFFECT_UNCERTAIN'); expect(wrapper.text()).toContain('已禁止自动重放')
  expect(wrapper.find('button').exists()).toBe(false); wrapper.unmount()
  vi.mocked(agent.attempts).mockRejectedValue(new Error('运行记录不可读'))
  const failed = render(); await flushPromises()
  expect(failed.text()).toContain('运行记录不可读'); expect(failed.get('button').text()).toBe('重试'); failed.unmount()
})
it('shows an unknown task state as read-only rather than granting retries', async () => {
  vi.mocked(agent.attempts).mockResolvedValue({ attempts: 0, retries: 0, maxAttempts: 3, attemptTimeoutSeconds: 600, replaySafe: true, status: 'FUTURE_STATE', reason: null })
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('未知任务状态（FUTURE_STATE）')
  expect(wrapper.find('button').exists()).toBe(false)
  wrapper.unmount()
})
