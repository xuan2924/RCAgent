import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import RemediationPanel from './RemediationPanel.vue'
import { remediation, type RemediationCatalog, type RemediationAction } from '../api/remediation'
vi.mock('../api/remediation', () => ({ remediation: { catalog: vi.fn(), list: vi.fn(), restore: vi.fn() } }))
const catalog: RemediationCatalog = { configured: true, eligible: true, runId: 'run', action: 'RESTORE_MOCK_OUTPUT', target: 'mock-orders', source: { epoch: 'epoch', revision: 3, phase: 'POOL_TIMEOUT', changedAt: 'now' }, note: '模拟源，不是真实业务' }
const action: RemediationAction = { id: 'action', runId: 'run', action: 'RESTORE_MOCK_OUTPUT', target: 'mock-orders', sourceEpoch: 'epoch', expectedRevision: 3, state: 'APPLIED', actor: 'real-admin', confirmedAt: 'now', completedAt: 'now', receipt: null, failure: null }
beforeEach(() => { vi.resetAllMocks(); vi.mocked(remediation.catalog).mockResolvedValue(structuredClone(catalog)); vi.mocked(remediation.list).mockResolvedValue([]) })
function render() { return mount(RemediationPanel, { props: { taskId: 'task' }, global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } }) }]] } }) }
it('requires explicit consent and submits only the fixed action identity and source revision', async () => {
  vi.mocked(remediation.restore).mockResolvedValue(action)
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('尚无模拟修复动作')
  await wrapper.find('input[type=checkbox]').setValue(true)
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(remediation.restore).toHaveBeenCalledExactlyOnceWith('task', expect.objectContaining({ runId: 'run', sourceEpoch: 'epoch', expectedRevision: 3, confirmed: true }))
  expect(Object.keys(vi.mocked(remediation.restore).mock.calls[0][1]).sort()).toEqual(['confirmed', 'expectedRevision', 'requestId', 'runId', 'sourceEpoch'])
  expect((wrapper.find('input[type=checkbox]').element as HTMLInputElement).checked).toBe(false)
  wrapper.unmount()
})
it('resets confirmation when refreshing finds another source revision', async () => {
  const wrapper = render(); await flushPromises()
  await wrapper.find('input[type=checkbox]').setValue(true)
  vi.mocked(remediation.catalog).mockResolvedValue({ ...catalog, source: { ...catalog.source!, revision: 4 } })
  await wrapper.findAll('button').find(b => b.text() === '刷新条件与动作记录')!.trigger('click'); await flushPromises()
  expect((wrapper.find('input[type=checkbox]').element as HTMLInputElement).checked).toBe(false)
  expect(remediation.restore).not.toHaveBeenCalled()
  wrapper.unmount()
})
it('shows applied action as unverified and uncertain actions as non-replayable', async () => {
  vi.mocked(remediation.list).mockResolvedValue([action, { ...action, id: 'uncertain', state: 'UNCERTAIN' }])
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('模拟动作已执行（未校验恢复）')
  expect(wrapper.text()).toContain('不会创建重复动作')
  expect(wrapper.text()).toContain('real-admin')
  wrapper.unmount()
})
it('keeps a request id on transport failure instead of issuing a new side effect', async () => {
  vi.mocked(remediation.restore).mockRejectedValue(new Error('网络失败'))
  const wrapper = render(); await flushPromises()
  await wrapper.find('input[type=checkbox]').setValue(true); await wrapper.find('form').trigger('submit'); await flushPromises()
  const first = vi.mocked(remediation.restore).mock.calls[0][1].requestId
  expect(wrapper.text()).toContain('请求可能已持久化')
  await wrapper.find('input[type=checkbox]').setValue(true); await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(vi.mocked(remediation.restore).mock.calls[1][1].requestId).toBe(first)
  wrapper.unmount()
})
it('shows unavailable configuration honestly without firing the action', async () => {
  vi.mocked(remediation.catalog).mockResolvedValue({ ...catalog, configured: false, source: null })
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('模拟控制未配置')
  expect(remediation.restore).not.toHaveBeenCalled()
  wrapper.unmount()
})
