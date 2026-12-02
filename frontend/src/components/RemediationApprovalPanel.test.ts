import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, expect, it, vi } from 'vitest'
import RemediationApprovalPanel from './RemediationApprovalPanel.vue'
import { remediation, type RemediationCatalog, type RemediationRequest } from '../api/remediation'
import { useSession } from '../stores/session'

vi.mock('../api/remediation', async importOriginal => ({
  ...await importOriginal<typeof import('../api/remediation')>(),
  remediation: { catalog: vi.fn(), list: vi.fn(), create: vi.fn(), decide: vi.fn(), dispatch: vi.fn(), verifications: vi.fn() },
}))

const fingerprint = 'f'.repeat(64)
const catalog: RemediationCatalog = {
  configured: true,
  eligible: true,
  runId: 'run',
  service: 'orders',
  actions: [
    { code: 'EXPAND_DB_POOL', label: '扩容/重置数据库连接池', description: '释放连接池阻塞' },
    { code: 'RESTORE_MOCK_OUTPUT', label: '通用模拟源复位', description: '兜底复位' },
  ],
}
function request(overrides: Partial<RemediationRequest> = {}): RemediationRequest {
  return {
    id: 'req-1',
    taskId: 'task',
    runId: 'run',
    action: 'EXPAND_DB_POOL',
    parameters: { service: 'orders' },
    fingerprint,
    state: 'PENDING',
    version: 0,
    requestedBy: 'operator',
    requestedAt: '2026-12-03T00:00:00Z',
    deadlineAt: '2099-12-03T00:15:00Z',
    decidedBy: null,
    decidedAt: null,
    consumedAt: null,
    receipt: null,
    failure: null,
    ...overrides,
  }
}

beforeEach(() => vi.resetAllMocks())

function render(username: string, roles: string[]) {
  const pinia = createPinia()
  setActivePinia(pinia)
  const session = useSession()
  session.username = username
  session.roles = roles
  return mount(RemediationApprovalPanel, {
    props: { taskId: 'task' },
    global: {
      plugins: [
        pinia,
        [VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } }) }],
      ],
    },
  })
}

function button(wrapper: ReturnType<typeof render>, text: string) {
  return wrapper.findAll('button').find(candidate => candidate.text().includes(text))
}

it('an operator creates a request bound to the published report and its service', async () => {
  vi.mocked(remediation.catalog).mockResolvedValue(catalog)
  vi.mocked(remediation.list).mockResolvedValue([])
  vi.mocked(remediation.create).mockResolvedValue(request())
  const wrapper = render('operator', ['OPERATOR'])
  await flushPromises()

  expect(wrapper.text()).toContain('双人审批')
  expect(wrapper.text()).toContain('orders')
  await wrapper.get('select').setValue('EXPAND_DB_POOL')
  await wrapper.get('input[type="checkbox"]').setValue(true)
  await wrapper.get('form[aria-label="发起处突申请"]').trigger('submit')
  await flushPromises()

  expect(remediation.create).toHaveBeenCalledExactlyOnceWith('task', {
    requestId: expect.any(String),
    action: 'EXPAND_DB_POOL',
    parameters: { service: 'orders' },
  })
  expect(button(wrapper, '审批通过')).toBeUndefined()
  wrapper.unmount()
})

it('an approver reviews the fingerprint and approves or rejects a pending request', async () => {
  vi.mocked(remediation.catalog).mockResolvedValue(catalog)
  vi.mocked(remediation.list).mockResolvedValue([request()])
  vi.mocked(remediation.decide).mockResolvedValue(request({ state: 'DISPATCHED', decidedBy: 'approver' }))
  const wrapper = render('approver', ['APPROVER'])
  await flushPromises()

  expect(wrapper.text()).toContain(fingerprint)
  expect(wrapper.text()).toContain('operator')
  await wrapper.findAll('input[type="checkbox"]').at(-1)!.setValue(true)
  await button(wrapper, '审批通过')!.trigger('click')
  await flushPromises()
  expect(remediation.decide).toHaveBeenCalledWith('task', 'req-1', { decision: 'APPROVE', fingerprint })

  await wrapper.findAll('input[type="checkbox"]').at(-1)!.setValue(true)
  await button(wrapper, '拒绝申请')!.trigger('click')
  await flushPromises()
  expect(remediation.decide).toHaveBeenCalledWith('task', 'req-1', { decision: 'REJECT', fingerprint })
  wrapper.unmount()
})

it('the requester cannot approve their own request even with approver rights', async () => {
  vi.mocked(remediation.catalog).mockResolvedValue(catalog)
  vi.mocked(remediation.list).mockResolvedValue([request({ requestedBy: 'operator' })])
  const wrapper = render('operator', ['APPROVER'])
  await flushPromises()

  expect(wrapper.text()).toContain('审批人不能是申请人本人')
  expect(button(wrapper, '审批通过')).toBeUndefined()
  expect(remediation.decide).not.toHaveBeenCalled()
  wrapper.unmount()
})

it('an approved but undispatched request can be dispatched manually once', async () => {
  vi.mocked(remediation.catalog).mockResolvedValue(catalog)
  vi.mocked(remediation.list).mockResolvedValue([request({ state: 'APPROVED', decidedBy: 'approver' })])
  vi.mocked(remediation.dispatch).mockResolvedValue(request({ state: 'DISPATCHED', decidedBy: 'approver' }))
  const wrapper = render('approver', ['APPROVER'])
  await flushPromises()

  await button(wrapper, '立即下发')!.trigger('click')
  await flushPromises()
  expect(remediation.dispatch).toHaveBeenCalledExactlyOnceWith('task', 'req-1')
  wrapper.unmount()
})

it('a dispatched request shows the versioned recovery verification timeline', async () => {
  vi.mocked(remediation.catalog).mockResolvedValue(catalog)
  vi.mocked(remediation.list).mockResolvedValue([
    request({ state: 'DISPATCHED', decidedBy: 'approver', receipt: '{"status":"APPLIED"}' }),
  ])
  vi.mocked(remediation.verifications).mockResolvedValue([{
    requestId: 'req-1', version: 1, taskId: 'task', ruleKey: 'baseline-health-v1',
    windowStart: '2026-12-03T00:00:00Z', windowEnd: '2026-12-03T00:01:00Z',
    verdict: 'SIMULATED_RECOVERED', reason: 'ALL_RULES_MET',
    observations: { rules: [] }, checkedAt: '2026-12-03T00:01:01Z',
  }])
  const wrapper = render('viewer', ['VIEWER'])
  await flushPromises()

  expect(wrapper.text()).toContain('恢复校验时间线')
  expect(wrapper.text()).toContain('第 1 次校验')
  expect(wrapper.text()).toContain('模拟恢复')
  expect(remediation.verifications).toHaveBeenCalledWith('task', 'req-1')
  wrapper.unmount()
})

it('an uncertain dispatch is terminal, queryable and never offered for replay', async () => {
  vi.mocked(remediation.catalog).mockResolvedValue(catalog)
  vi.mocked(remediation.list).mockResolvedValue([
    request({ state: 'UNCERTAIN', decidedBy: 'approver', failure: 'DISPATCH_TIMEOUT', receipt: undefined }),
  ])
  const wrapper = render('approver', ['APPROVER'])
  await flushPromises()

  expect(wrapper.text()).toContain('UNCERTAIN')
  expect(wrapper.text()).toContain('不会自动重放')
  expect(button(wrapper, '立即下发')).toBeUndefined()
  expect(button(wrapper, '审批通过')).toBeUndefined()
  expect(remediation.dispatch).not.toHaveBeenCalled()
  wrapper.unmount()
})

it('an unconfigured dispatcher blocks request creation with an explicit notice', async () => {
  vi.mocked(remediation.catalog).mockResolvedValue({ ...catalog, configured: false })
  vi.mocked(remediation.list).mockResolvedValue([])
  const wrapper = render('operator', ['OPERATOR'])
  await flushPromises()

  expect(wrapper.text()).toContain('未配置动作下发端点')
  expect(wrapper.find('form[aria-label="发起处突申请"]').exists()).toBe(false)
  wrapper.unmount()
})

it('shows an explicit empty state without a published report', async () => {
  vi.mocked(remediation.catalog).mockResolvedValue({ ...catalog, eligible: false, runId: null })
  vi.mocked(remediation.list).mockResolvedValue([])
  const wrapper = render('operator', ['OPERATOR'])
  await flushPromises()

  expect(wrapper.text()).toContain('仅已发布报告的任务可发起处突申请')
  expect(wrapper.text()).toContain('暂无处突申请')
  wrapper.unmount()
})
