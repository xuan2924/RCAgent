import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import ToolPolicyForm from './ToolPolicyForm.vue'
import { toolPolicy, type ToolPolicy } from '../../api/tool-policy'

vi.mock('../../api/tool-policy', () => ({ toolPolicy: { get: vi.fn(), update: vi.fn() } }))
beforeEach(() => vi.resetAllMocks())

function render() {
  return mount(ToolPolicyForm, {
    global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] },
  })
}

it('configures automatic or denied execution without mutating server state before save', async () => {
  const policy: ToolPolicy = { tools: { query_logs: 'AUTO' } }
  vi.mocked(toolPolicy.get).mockResolvedValue(policy)
  vi.mocked(toolPolicy.update).mockResolvedValue({ tools: { query_logs: 'DENY' } })
  const wrapper = render(); await flushPromises()
  expect(wrapper.findAll('button[role="radio"]').map(b => b.text())).toEqual(['自动允许', '拒绝'])
  const deny = wrapper.findAll('button[role="radio"]').find(b => b.text() === '拒绝')!
  await deny.trigger('click')
  expect(policy.tools.query_logs).toBe('AUTO')
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(toolPolicy.update).toHaveBeenCalledWith({ tools: { query_logs: 'DENY' } })
  expect(wrapper.text()).toContain('下次运行生效')
  wrapper.unmount()
})

it('never exposes the runtime-internal submit_report as a user policy decision', async () => {
  const policy: ToolPolicy = { tools: { query_logs: 'AUTO', submit_report: 'AUTO' } }
  vi.mocked(toolPolicy.get).mockResolvedValue(policy)
  const wrapper = render(); await flushPromises()

  expect(wrapper.text()).toContain('query_logs')
  expect(wrapper.text()).not.toContain('submit_report')
  expect(wrapper.find('form').text()).not.toContain('submit_report')
  wrapper.unmount()
})

it('shows fetch and save errors', async () => {
  vi.mocked(toolPolicy.get).mockRejectedValue(new Error('策略不可读取'))
  const failed = render(); await flushPromises(); expect(failed.text()).toContain('策略不可读取'); failed.unmount()
  vi.mocked(toolPolicy.get).mockResolvedValue({ tools: { query_logs: 'DENY' } })
  vi.mocked(toolPolicy.update).mockRejectedValue(new Error('保存失败'))
  const wrapper = render(); await flushPromises(); await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(wrapper.text()).toContain('保存失败'); wrapper.unmount()
})
