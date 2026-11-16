import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { it, expect, vi } from 'vitest'
import { agent } from '../api/agent'
import RecoveryPanel from './RecoveryPanel.vue'
vi.mock('../api/agent', () => ({ agent: { recovery: vi.fn() } }))
function render() { return mount(RecoveryPanel, { props: { taskId: 'task' }, global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } }) }
it('renders valid zero, adopted provenance and original evidence navigation', async () => {
  vi.mocked(agent.recovery).mockResolvedValue({ attempts: 0, recoveries: 0, maxAttempts: 3, attemptTimeoutSeconds: 600, sourceRun: 'prior', adoptedCheckpoint: 'prior', replaySafe: true, status: 'RUNNING', reason: null })
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('已执行 0 次'); expect(wrapper.text()).toContain('已采用检查点：prior')
  await wrapper.get('button').trigger('click')
  expect(wrapper.emitted('evidence')).toEqual([['prior']]); wrapper.unmount()
})
it('shows attention reason without a replay button and handles failure', async () => {
  vi.mocked(agent.recovery).mockResolvedValue({ attempts: 2, recoveries: 1, maxAttempts: 3, attemptTimeoutSeconds: 600, sourceRun: null, adoptedCheckpoint: null, replaySafe: false, status: 'NEEDS_ATTENTION', reason: 'SIDE_EFFECT_UNCERTAIN' })
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('SIDE_EFFECT_UNCERTAIN'); expect(wrapper.text()).toContain('不会自动重放')
  expect(wrapper.find('button').exists()).toBe(false); wrapper.unmount()
  vi.mocked(agent.recovery).mockRejectedValue(new Error('恢复记录不可读'))
  const failed = render(); await flushPromises()
  expect(failed.text()).toContain('恢复记录不可读'); expect(failed.get('button').text()).toBe('重试'); failed.unmount()
})
it('shows an unknown task state as read-only rather than granting recovery', async () => {
  vi.mocked(agent.recovery).mockResolvedValue({ attempts: 0, recoveries: 0, maxAttempts: 3, attemptTimeoutSeconds: 600, sourceRun: null, adoptedCheckpoint: null, replaySafe: true, status: 'FUTURE_STATE', reason: null })
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('未知任务状态（FUTURE_STATE）')
  expect(wrapper.text()).toContain('不授权执行或恢复')
  expect(wrapper.find('button').exists()).toBe(false)
  wrapper.unmount()
})
