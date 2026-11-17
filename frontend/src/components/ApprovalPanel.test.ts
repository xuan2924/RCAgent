import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import ApprovalPanel from './ApprovalPanel.vue'
import { approvals, type Approval } from '../api/approvals'
vi.mock('../api/approvals', () => ({ approvals: { list: vi.fn(), decide: vi.fn() } }))
const item: Approval = { id: 'approval', runId: 'run', tool: 'query_logs', parameters: '<script>untrusted()</script>', fingerprint: 'a'.repeat(64), state: 'PENDING', requestedAt: 'now', expiresAt: 'later', decidedBy: null, decidedAt: null, consumedAt: null }
beforeEach(() => vi.resetAllMocks())
function render() { return mount(ApprovalPanel, { props: { taskId: 'task', status: 'WAITING_APPROVAL' }, global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } }) }]] } }) }
it('waits for server confirmation, binds original fingerprint and does not optimistically approve', async () => {
  vi.mocked(approvals.list).mockResolvedValue([item])
  let finish!: (item: Approval) => void
  vi.mocked(approvals.decide).mockReturnValue(new Promise(resolve => { finish = resolve }))
  const wrapper = render(); await flushPromises()
  expect(wrapper.find('script').exists()).toBe(false)
  await wrapper.findAll('button').find(button => button.text() === '批准此操作')!.trigger('click'); await flushPromises()
  expect(approvals.decide).toHaveBeenCalledWith('task', 'approval', item.fingerprint, true)
  expect(wrapper.text()).toContain('待人工确认'); expect(wrapper.text()).toContain('审批剩余有效期'); expect(wrapper.find('button').attributes('disabled')).toBeDefined()
  const approved = { ...item, state: 'APPROVED' as const, decidedBy: 'actual-admin' }
  vi.mocked(approvals.list).mockResolvedValue([approved]); finish(approved); await flushPromises()
  expect(wrapper.text()).toContain('actual-admin'); expect(wrapper.text()).toContain('已批准（待消费）')
  expect(wrapper.findAll('button').some(button => button.text() === '批准此操作')).toBe(false)
  wrapper.unmount()
})
it('shows rejection errors and refreshes stale expired approvals without granting them', async () => {
  vi.mocked(approvals.list).mockResolvedValue([item]); vi.mocked(approvals.decide).mockRejectedValue(new Error('审批已过期'))
  const wrapper = render(); await flushPromises()
  vi.mocked(approvals.list).mockResolvedValue([{ ...item, state: 'EXPIRED' }])
  await wrapper.findAll('button').find(button => button.text() === '拒绝此操作')!.trigger('click'); await flushPromises()
  expect(approvals.decide).toHaveBeenCalledWith('task', 'approval', item.fingerprint, false)
  expect(wrapper.text()).toContain('审批已过期'); expect(wrapper.text()).toContain('已过期')
  expect(wrapper.findAll('button').some(button => button.text() === '批准此操作')).toBe(false)
  wrapper.unmount()
})
it('handles empty and failed fetches explicitly', async () => {
  vi.mocked(approvals.list).mockResolvedValue([])
  const empty = render(); await flushPromises(); expect(empty.text()).toContain('暂无需要人工确认的工具审批请求'); empty.unmount()
  vi.mocked(approvals.list).mockRejectedValue(new Error('记录不可读取'))
  const failed = render(); await flushPromises(); expect(failed.text()).toContain('记录不可读取'); expect(failed.text()).toContain('重试'); failed.unmount()
})
it.each(['NEEDS_ATTENTION', 'FUTURE_STATE'])('does not authorize pending approvals for task status %s', async status => {
  vi.mocked(approvals.list).mockResolvedValue([item])
  const wrapper = render(); await wrapper.setProps({ status }); await flushPromises()
  expect(wrapper.text()).toContain('待人工确认')
  expect(wrapper.findAll('button').some(button => button.text() === '批准此操作')).toBe(false)
  expect(approvals.decide).not.toHaveBeenCalled()
  wrapper.unmount()
})
