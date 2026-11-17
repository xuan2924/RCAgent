import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { it, vi, expect, beforeEach } from 'vitest'
import { verification } from '../api/remediation'
import VerificationPanel from './VerificationPanel.vue'

vi.mock('../api/remediation', () => ({ verification: { list: vi.fn(), recheck: vi.fn() } }))
beforeEach(() => vi.resetAllMocks())

function render() {
  return mount(VerificationPanel, {
    props: { taskId: 'task' },
    global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } }) }]] },
  })
}

it('distinguishes empty, query failure and simulated recovery with observed zero and criterion results', async () => {
  vi.mocked(verification.list).mockResolvedValue([])
  let wrapper = render()
  await flushPromises()
  expect(wrapper.text()).toContain('暂无恢复校验')
  wrapper.unmount()

  vi.mocked(verification.list).mockRejectedValue(new Error('记录不可用'))
  wrapper = render()
  await flushPromises()
  expect(wrapper.text()).toContain('记录不可用')
  wrapper.unmount()

  vi.mocked(verification.list).mockResolvedValue([{
    actionId: 'action',
    sourceEpoch: 'epoch',
    revision: 2,
    start: 'start',
    end: 'end',
    evaluateAfter: 'after',
    criteria: '{}',
    state: 'COMPLETE',
    verdict: 'SIMULATED_RECOVERED',
    reason: 'OBSERVED_REQUESTS_AND_POOL_WITHIN_LIMITS',
    observations: '{"pool.peakPending":0}',
    checkedAt: null,
    criterionResults: [{
      name: '连接池挂起',
      service: 'orders',
      metricName: 'pool.peakPending',
      observedValue: 0,
      threshold: 2,
      sampleCount: 5,
      status: 'PASS',
      reason: '实测 0',
    }],
  }])
  wrapper = render()
  await flushPromises()
  expect(wrapper.text()).toContain('模拟恢复成功')
  expect(wrapper.text()).toContain('"pool.peakPending":0')
  expect(wrapper.text()).toContain('pool.peakPending')
  expect(wrapper.text()).toContain('通过')
  expect(wrapper.text()).toContain('不证明真实环境修复')
  expect(wrapper.text()).toContain('完成：暂无')

  vi.mocked(verification.recheck).mockResolvedValue([])
  await wrapper.findAll('button').find(b => b.text().includes('只读重查此窗口'))!.trigger('click')
  await flushPromises()
  expect(verification.recheck).toHaveBeenCalledWith('task', 'action')
  wrapper.unmount()
})
