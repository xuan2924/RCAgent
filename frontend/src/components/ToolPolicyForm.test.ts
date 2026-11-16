import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import ToolPolicyForm from './ToolPolicyForm.vue'
import { approvals, type ToolPolicy } from '../api/approvals'

vi.mock('../api/approvals', () => ({ approvals: { policy: vi.fn(), configure: vi.fn() } }))
beforeEach(() => vi.resetAllMocks())

function render() {
  return mount(ToolPolicyForm, {
    global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] },
  })
}

it('configures confirmation via segmented control without mutating server state before save', async () => {
  const policy: ToolPolicy = { tools: { query_logs: 'AUTO' }, approvalSeconds: 120 }
  vi.mocked(approvals.policy).mockResolvedValue(policy)
  vi.mocked(approvals.configure).mockResolvedValue({ ...policy, tools: { query_logs: 'CONFIRM' } })
  const wrapper = render(); await flushPromises()
  const confirmBtn = wrapper.findAll('button[role="radio"]').find(b => b.text() === '人工审批')!
  await confirmBtn.trigger('click')
  expect(policy.tools.query_logs).toBe('AUTO')
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(approvals.configure).toHaveBeenCalledWith({ tools: { query_logs: 'CONFIRM' }, approvalSeconds: 120 })
  expect(wrapper.text()).toContain('下次运行生效')
  wrapper.unmount()
})

it('shows fetch and save errors', async () => {
  vi.mocked(approvals.policy).mockRejectedValue(new Error('策略不可读取'))
  const failed = render(); await flushPromises(); expect(failed.text()).toContain('策略不可读取'); failed.unmount()
  vi.mocked(approvals.policy).mockResolvedValue({ tools: { query_logs: 'DENY' }, approvalSeconds: 120 })
  vi.mocked(approvals.configure).mockRejectedValue(new Error('保存失败'))
  const wrapper = render(); await flushPromises(); await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(wrapper.text()).toContain('保存失败'); wrapper.unmount()
})
it('keeps workspace policy at explicit confirmation rather than allowing automatic execution', async () => {
  vi.mocked(approvals.policy).mockResolvedValue({ tools: { workspace: 'CONFIRM' }, approvalSeconds: 120 })
  vi.mocked(approvals.configure).mockResolvedValue({ tools: { workspace: 'CONFIRM' }, approvalSeconds: 120 })
  const wrapper = render(); await flushPromises()
  const auto = wrapper.findAll('button[role="radio"]').find(button => button.text() === '自动允许')!
  expect(auto.attributes('disabled')).toBeDefined()
  await auto.trigger('click')
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(approvals.configure).toHaveBeenCalledWith({ tools: { workspace: 'CONFIRM' }, approvalSeconds: 120 })
  wrapper.unmount()
})
