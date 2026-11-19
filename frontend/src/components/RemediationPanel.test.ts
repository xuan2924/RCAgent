import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import RemediationPanel from './RemediationPanel.vue'
import { ApiError } from '../api/client'
import { remediation, verification, type RemediationCatalog, type RemediationAction, type Verification } from '../api/remediation'

vi.mock('../api/remediation', () => ({
  remediation: { catalog: vi.fn(), list: vi.fn(), restore: vi.fn() },
  verification: { list: vi.fn(), recheck: vi.fn() },
}))

const catalog: RemediationCatalog = {
  configured: true,
  eligible: true,
  runId: 'run',
  action: 'RESTORE_MOCK_OUTPUT',
  target: 'mock-orders',
  source: { epoch: 'epoch', revision: 3, phase: 'POOL_TIMEOUT', changedAt: 'now' },
  note: '模拟源，不是真实业务',
}
const action: RemediationAction = {
  id: 'action',
  runId: 'run',
  action: 'RESTORE_MOCK_OUTPUT',
  target: 'mock-orders',
  sourceEpoch: 'epoch',
  expectedRevision: 3,
  state: 'APPLIED',
  actor: 'real-admin',
  confirmedAt: 'now',
  completedAt: 'now',
  receipt: '{"phase":"NORMAL"}',
  failure: null,
}
const verified: Verification = {
  actionId: 'action',
  sourceEpoch: 'epoch',
  revision: 4,
  start: '2026-01-01T00:00:00Z',
  end: '2026-01-01T00:01:00Z',
  evaluateAfter: '2026-01-01T00:01:15Z',
  criteria: '{}',
  state: 'COMPLETE',
  verdict: 'SIMULATED_RECOVERED',
  reason: 'ALL_CRITERIA_PASS',
  observations: '{"pool.peakPending":0}',
  checkedAt: '2026-01-01T00:01:20Z',
  criterionResults: [
    {
      name: '连接池等待数',
      service: 'orders',
      metricName: 'hikaricp.connections.pending',
      observedValue: 0,
      threshold: 2,
      sampleCount: 12,
      status: 'PASS',
      reason: '观测峰值 0 <= 阈值 2',
    },
    {
      name: '错误率',
      service: 'orders',
      metricName: 'http.server.error.ratio',
      observedValue: null,
      threshold: 0.05,
      sampleCount: 0,
      status: 'INSUFFICIENT',
      reason: '缺少样本',
    },
  ],
}

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(remediation.catalog).mockResolvedValue(structuredClone(catalog))
  vi.mocked(remediation.list).mockResolvedValue([])
  vi.mocked(verification.list).mockResolvedValue([])
})

function render() {
  return mount(RemediationPanel, {
    props: { taskId: 'task' },
    global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } }) }]] },
  })
}

it('requires explicit consent and submits only the fixed action identity and source revision', async () => {
  vi.mocked(remediation.restore).mockResolvedValue(action)
  const wrapper = render()
  await flushPromises()
  expect(wrapper.text()).toContain('暂无模拟恢复与校验记录')
  await wrapper.find('input[type=checkbox]').setValue(true)
  await wrapper.find('form').trigger('submit')
  await flushPromises()
  expect(remediation.restore).toHaveBeenCalledExactlyOnceWith('task', expect.objectContaining({ runId: 'run', sourceEpoch: 'epoch', expectedRevision: 3, confirmed: true }))
  expect(Object.keys(vi.mocked(remediation.restore).mock.calls[0][1]).sort()).toEqual(['confirmed', 'expectedRevision', 'requestId', 'runId', 'sourceEpoch'])
  expect((wrapper.find('input[type=checkbox]').element as HTMLInputElement).checked).toBe(false)
  wrapper.unmount()
})

it('resets confirmation when refreshing finds another source revision', async () => {
  const wrapper = render()
  await flushPromises()
  await wrapper.find('input[type=checkbox]').setValue(true)
  vi.mocked(remediation.catalog).mockResolvedValue({ ...catalog, source: { ...catalog.source!, revision: 4 } })
  await wrapper.findAll('button').find(b => b.text() === '刷新')!.trigger('click')
  await flushPromises()
  expect((wrapper.find('input[type=checkbox]').element as HTMLInputElement).checked).toBe(false)
  expect(remediation.restore).not.toHaveBeenCalled()
  wrapper.unmount()
})

it('shows applied action as unverified and uncertain actions as non-replayable', async () => {
  vi.mocked(remediation.list).mockResolvedValue([action, { ...action, id: 'uncertain', state: 'UNCERTAIN', receipt: null }])
  const wrapper = render()
  await flushPromises()
  expect(wrapper.text()).toContain('模拟动作已执行')
  expect(wrapper.text()).toContain('已锁定重复触发')
  expect(wrapper.text()).toContain('real-admin')
  wrapper.unmount()
})

it('renders unified action-to-verification timeline with criterion table and readonly recheck including 409 conflict', async () => {
  vi.mocked(remediation.list).mockResolvedValue([action])
  vi.mocked(verification.list).mockResolvedValue([verified])
  const wrapper = render()
  await flushPromises()
  expect(wrapper.text()).toContain('2. 模拟回执')
  expect(wrapper.text()).toContain('模拟恢复成功')
  expect(wrapper.text()).toContain('hikaricp.connections.pending')
  expect(wrapper.text()).toContain('观测峰值 0 <= 阈值 2')
  expect(wrapper.text()).toContain('样本不足')
  expect(wrapper.text()).not.toContain('undefined')
  expect(wrapper.text()).not.toContain('null')

  vi.mocked(verification.recheck).mockRejectedValueOnce(new ApiError(409, 'VERIFICATION_NOT_READY', '宽限期未到'))
  await wrapper.findAll('button').find(b => b.text().includes('只读重查此窗口'))!.trigger('click')
  await flushPromises()
  expect(verification.recheck).toHaveBeenCalledWith('task', 'action')
  expect(wrapper.text()).toContain('409 冲突')
  expect(wrapper.text()).toContain('宽限期未到')

  vi.mocked(verification.recheck).mockResolvedValueOnce([{ ...verified, verdict: 'NOT_RECOVERED', reason: 'POOL_STILL_HIGH' }])
  await wrapper.findAll('button').find(b => b.text().includes('只读重查此窗口'))!.trigger('click')
  await flushPromises()
  expect(wrapper.text()).toContain('未恢复')
  expect(wrapper.text()).toContain('POOL_STILL_HIGH')
  wrapper.unmount()
})

it('keeps a request id on transport failure instead of issuing a new side effect', async () => {
  vi.mocked(remediation.restore).mockRejectedValue(new Error('网络失败'))
  const wrapper = render()
  await flushPromises()
  await wrapper.find('input[type=checkbox]').setValue(true)
  await wrapper.find('form').trigger('submit')
  await flushPromises()
  const first = vi.mocked(remediation.restore).mock.calls[0][1].requestId
  expect(wrapper.text()).toContain('网络失败')
  await wrapper.find('input[type=checkbox]').setValue(true)
  await wrapper.find('form').trigger('submit')
  await flushPromises()
  expect(vi.mocked(remediation.restore).mock.calls[1][1].requestId).toBe(first)
  wrapper.unmount()
})

it('shows unavailable configuration honestly without firing the action', async () => {
  vi.mocked(remediation.catalog).mockResolvedValue({ ...catalog, configured: false, source: null })
  const wrapper = render()
  await flushPromises()
  expect(wrapper.text()).toContain('未配置模拟控制地址与凭证')
  expect(remediation.restore).not.toHaveBeenCalled()
  wrapper.unmount()
})

it('allows restoring any non-NORMAL simulated fault phase', async () => {
  vi.mocked(remediation.catalog).mockResolvedValue({
    ...catalog,
    source: { ...catalog.source!, phase: 'CPU_THROTTLE_PRESSURE' },
  })
  vi.mocked(remediation.restore).mockResolvedValue(action)
  const wrapper = render()
  await flushPromises()
  await wrapper.find('input[type=checkbox]').setValue(true)
  await wrapper.find('form').trigger('submit')
  await flushPromises()
  expect(remediation.restore).toHaveBeenCalledTimes(1)
  wrapper.unmount()
})

it('lets the operator select a targeted remediation action when catalog exposes predefined actions', async () => {
  vi.mocked(remediation.catalog).mockResolvedValue({
    ...catalog,
    actions: [
      { code: 'EXPAND_DB_POOL', label: '扩容连接池', description: '针对连接池耗尽' },
      { code: 'ISOLATE_SLOW_DOWNSTREAM', label: '隔离慢下游', description: '针对下游慢级联' },
    ],
  })
  vi.mocked(remediation.restore).mockResolvedValue({ ...action, action: 'ISOLATE_SLOW_DOWNSTREAM' })
  const wrapper = render()
  await flushPromises()
  await wrapper.find('select').setValue('ISOLATE_SLOW_DOWNSTREAM')
  await wrapper.find('input[type=checkbox]').setValue(true)
  await wrapper.find('form').trigger('submit')
  await flushPromises()
  expect(remediation.restore).toHaveBeenCalledExactlyOnceWith(
    'task',
    expect.objectContaining({ action: 'ISOLATE_SLOW_DOWNSTREAM', confirmed: true }),
  )
  wrapper.unmount()
})
