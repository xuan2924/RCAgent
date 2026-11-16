import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { it, vi, expect } from 'vitest'
import { verification } from '../api/remediation'
import VerificationPanel from './VerificationPanel.vue'
vi.mock('../api/remediation', () => ({ verification: { list: vi.fn() } }))
function render() { return mount(VerificationPanel, { props: { taskId: 'task' }, global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } }) }
it('distinguishes empty, query failure and simulated recovery with observed zero', async () => {
  vi.mocked(verification.list).mockResolvedValue([])
  let wrapper = render(); await flushPromises(); expect(wrapper.text()).toContain('暂无恢复校验'); wrapper.unmount()
  vi.mocked(verification.list).mockRejectedValue(new Error('记录不可用'))
  wrapper = render(); await flushPromises(); expect(wrapper.text()).toContain('记录不可用'); wrapper.unmount()
  vi.mocked(verification.list).mockResolvedValue([{ actionId: 'action', sourceEpoch: 'epoch', revision: 2, start: 'start', end: 'end', evaluateAfter: 'after', criteria: '{}', state: 'COMPLETE', verdict: 'SIMULATED_RECOVERED', reason: 'OBSERVED_REQUESTS_AND_POOL_WITHIN_LIMITS', observations: '{"pool.peakPending":0}', checkedAt: null }])
  wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('模拟恢复成功'); expect(wrapper.text()).toContain('"pool.peakPending":0')
  expect(wrapper.text()).toContain('不证明真实环境修复'); expect(wrapper.text()).toContain('完成：暂无'); wrapper.unmount()
})
