import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { createRouter, createMemoryHistory } from 'vue-router'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import TaskDetailView from './TaskDetailView.vue'
import { tasks } from '../api/tasks'
import { approvals } from '../api/approvals'
import { agent, subscribeRun } from '../api/agent'
import { attachments } from '../api/attachments'
import { remediation, verification } from '../api/remediation'

vi.mock('../api/tasks', async importOriginal => ({
  ...await importOriginal<typeof import('../api/tasks')>(),
  tasks: { get: vi.fn(), cancel: vi.fn() },
}))
vi.mock('../api/approvals', () => ({ approvals: { list: vi.fn(), decide: vi.fn() } }))
vi.mock('../api/agent', async importOriginal => ({
  ...await importOriginal<typeof import('../api/agent')>(),
  agent: {
    report: vi.fn(),
    events: vi.fn(),
    evidence: vi.fn(),
    children: vi.fn(),
    recovery: vi.fn(),
  },
  subscribeRun: vi.fn(() => vi.fn()),
}))
vi.mock('../api/attachments', async importOriginal => ({
  ...await importOriginal<typeof import('../api/attachments')>(),
  attachments: { list: vi.fn(), upload: vi.fn() },
}))
vi.mock('../api/remediation', () => ({
  remediation: { catalog: vi.fn(), list: vi.fn(), restore: vi.fn() },
  verification: { list: vi.fn(), recheck: vi.fn() },
}))

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(approvals.list).mockResolvedValue([])
  vi.mocked(agent.report).mockResolvedValue({ state: 'NOT_PUBLISHED', runId: null, report: null })
  vi.mocked(agent.events).mockResolvedValue([])
  vi.mocked(agent.children).mockResolvedValue([])
  vi.mocked(agent.evidence).mockResolvedValue([])
  vi.mocked(agent.recovery).mockResolvedValue({
    attempts: 1, recoveries: 0, maxAttempts: 3, attemptTimeoutSeconds: 600,
    sourceRun: null, adoptedCheckpoint: null, replaySafe: true, status: 'COMPLETED', reason: null,
  })
  vi.mocked(attachments.list).mockResolvedValue([])
  vi.mocked(remediation.catalog).mockResolvedValue({
    configured: false, eligible: false, runId: null, action: 'RESTORE_MOCK_OUTPUT',
    target: 'mock-orders', source: null, note: 'mock',
  })
  vi.mocked(remediation.list).mockResolvedValue([])
  vi.mocked(verification.list).mockResolvedValue([])
})

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

async function render() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/tasks/:id', component: TaskDetailView },
      { path: '/:pathMatch(.*)*', component: { template: '<div />' } },
    ],
  })
  await router.push('/tasks/task-1')
  return mount(TaskDetailView, {
    global: {
      plugins: [router, [VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]],
    },
  })
}

it('failed cancellation does not overwrite the persisted running state', async () => {
  vi.mocked(tasks.get).mockResolvedValue({ id: 'task-1', status: 'RUNNING', service: 'orders' } as Awaited<ReturnType<typeof tasks.get>>)
  vi.mocked(tasks.cancel).mockRejectedValue(new Error('任务已结束'))
  const wrapper = await render()
  await flushPromises()
  const cancel = wrapper.findAll('button').find(b => b.text() === '取消任务')
  expect(cancel).toBeDefined()
  await cancel!.trigger('click')
  await flushPromises()
  expect(tasks.cancel).toHaveBeenCalledWith('task-1')
  expect(wrapper.text()).toContain('任务已结束')
  expect(wrapper.text()).toContain('运行中')
  wrapper.unmount()
})

it('shows pending until cancellation is confirmed and reads the terminal state', async () => {
  const running = { id: 'task-1', status: 'RUNNING', service: 'orders' } as Awaited<ReturnType<typeof tasks.get>>
  vi.mocked(tasks.get).mockResolvedValueOnce(running).mockResolvedValue({ ...running, status: 'CANCELLED' })
  let confirm!: () => void
  vi.mocked(tasks.cancel).mockReturnValue(new Promise<void>(resolve => { confirm = resolve }))
  const wrapper = await render()
  await flushPromises()
  const cancel = wrapper.findAll('button').find(b => b.text() === '取消任务')!
  await cancel.trigger('click')
  await flushPromises()
  expect(cancel.attributes('disabled')).toBeDefined()
  expect(wrapper.text()).toContain('运行中')
  confirm()
  await flushPromises()
  expect(wrapper.text()).toContain('已取消')
  expect(wrapper.findAll('button').some(b => b.text() === '取消任务')).toBe(false)
  wrapper.unmount()
})

it.each([['NEEDS_ATTENTION', '需人工处理'], ['FUTURE_STATE', '未知任务状态（FUTURE_STATE）']])('renders %s without granting cancellation or execution', async (status, label) => {
  vi.mocked(tasks.get).mockResolvedValue({ id: 'task-1', status, service: 'orders' } as Awaited<ReturnType<typeof tasks.get>>)
  const wrapper = await render()
  await flushPromises()
  expect(wrapper.text()).toContain(label)
  expect(wrapper.findAll('button').some(button => ['取消任务', '执行修复', '恢复任务'].includes(button.text()))).toBe(false)
  wrapper.unmount()
})

it('pins approval panel to the top when status is WAITING_APPROVAL', async () => {
  vi.mocked(tasks.get).mockResolvedValue({
    id: 'task-1', status: 'WAITING_APPROVAL', service: 'orders',
    symptom: 'timeout', start: '2026-01-01T00:00:00Z', end: '2026-01-01T01:00:00Z',
    createdBy: 'admin', createdAt: 'now', failure: null,
  })
  vi.mocked(approvals.list).mockResolvedValue([{
    id: 'appr-1', runId: 'run-1', tool: 'query_logs', parameters: '{"offset":2000}',
    fingerprint: 'f'.repeat(64), state: 'PENDING', requestedAt: 'now',
    expiresAt: '2026-01-01T00:05:00Z', decidedBy: null, decidedAt: null, consumedAt: null,
  }])
  const wrapper = await render()
  await flushPromises()
  const sections = wrapper.findAll('section')
  const approvalIndex = sections.findIndex(s => s.attributes('aria-label') === '任务内审批')
  const reportIndex = sections.findIndex(s => s.attributes('aria-label') === '诊断报告')
  expect(approvalIndex).toBeGreaterThan(-1)
  expect(approvalIndex).toBeLessThan(reportIndex)
  expect(wrapper.text()).toContain('当前有待人工审批的操作')
  expect(wrapper.text()).toContain('审批剩余有效期')
  wrapper.unmount()
})

it('shows readable failure explanation and next steps on FAILED without polling repeatedly', async () => {
  vi.useFakeTimers()
  vi.mocked(tasks.get).mockResolvedValue({
    id: 'task-1', status: 'FAILED', service: 'orders',
    symptom: 'timeout', start: '2026-01-01T00:00:00Z', end: '2026-01-01T01:00:00Z',
    createdBy: 'admin', createdAt: 'now', failure: 'AGENT_BUDGET_EXHAUSTED',
  })
  const wrapper = await render()
  await flushPromises()
  expect(wrapper.text()).toContain('诊断任务执行失败')
  expect(wrapper.text()).toContain('AGENT_BUDGET_EXHAUSTED')
  expect(wrapper.text()).not.toContain('观测预检')

  const callsAfterMount = vi.mocked(tasks.get).mock.calls.length
  const reportCallsAfterMount = vi.mocked(agent.report).mock.calls.length
  await vi.advanceTimersByTimeAsync(10000)
  await flushPromises()
  expect(vi.mocked(tasks.get).mock.calls.length).toBe(callsAfterMount)
  expect(vi.mocked(agent.report).mock.calls.length).toBe(reportCallsAfterMount)
  wrapper.unmount()
})

it('renders unified remediation timeline on COMPLETED without duplicate verification panel', async () => {
  vi.mocked(tasks.get).mockResolvedValue({
    id: 'task-1', status: 'COMPLETED', service: 'orders',
    symptom: 'timeout', start: '2026-01-01T00:00:00Z', end: '2026-01-01T01:00:00Z',
    createdBy: 'admin', createdAt: 'now', failure: null,
  })
  const wrapper = await render()
  await flushPromises()
  expect(wrapper.find('section[aria-label="模拟恢复与校验时间线"]').exists()).toBe(true)
  expect(wrapper.find('section[aria-label="模拟恢复校验"]').exists()).toBe(false)
  wrapper.unmount()
})

it('maps REPORT_OBSERVATION_REFERENCE_INVALID to a friendly Chinese diagnostic conclusion banner', async () => {
  vi.mocked(tasks.get).mockResolvedValue({
    id: 'task-1', status: 'FAILED', service: 'mock-gateway',
    symptom: 'HTTP 504', start: '2026-01-01T00:00:00Z', end: '2026-01-01T01:00:00Z',
    createdBy: 'admin', createdAt: 'now', failure: 'REPORT_OBSERVATION_REFERENCE_INVALID',
  })
  const wrapper = await render()
  await flushPromises()
  expect(wrapper.text()).toContain('缺少有效的观测数据引用')
  expect(wrapper.text()).toContain('REPORT_OBSERVATION_REFERENCE_INVALID')
  wrapper.unmount()
})

const runningTask = { id: 'task-1', status: 'RUNNING', service: 'orders', symptom: 'timeout', start: '2026-01-01T00:00:00Z', end: '2026-01-01T01:00:00Z', createdBy: 'admin', createdAt: 'now', failure: null } as Awaited<ReturnType<typeof tasks.get>>

it('stops polling every task query while the SSE stream is connected', async () => {
  vi.useFakeTimers()
  vi.stubGlobal('EventSource', class {})
  vi.mocked(subscribeRun).mockImplementation((_id, _receive, state) => { state('connected'); return vi.fn() })
  vi.mocked(tasks.get).mockResolvedValue(runningTask)
  const wrapper = await render()
  await flushPromises()
  const before = {
    task: vi.mocked(tasks.get).mock.calls.length,
    report: vi.mocked(agent.report).mock.calls.length,
    children: vi.mocked(agent.children).mock.calls.length,
    recovery: vi.mocked(agent.recovery).mock.calls.length,
    approvals: vi.mocked(approvals.list).mock.calls.length,
  }
  await vi.advanceTimersByTimeAsync(10000)
  await flushPromises()
  expect(vi.mocked(tasks.get).mock.calls.length).toBe(before.task)
  expect(vi.mocked(agent.report).mock.calls.length).toBe(before.report)
  expect(vi.mocked(agent.children).mock.calls.length).toBe(before.children)
  expect(vi.mocked(agent.recovery).mock.calls.length).toBe(before.recovery)
  expect(vi.mocked(approvals.list).mock.calls.length).toBe(before.approvals)
  wrapper.unmount()
})

it('keeps polling while the SSE stream is not connected', async () => {
  vi.useFakeTimers()
  vi.stubGlobal('EventSource', class {})
  vi.mocked(subscribeRun).mockImplementation((_id, _receive, state) => { state('reconnecting'); return vi.fn() })
  vi.mocked(tasks.get).mockResolvedValue(runningTask)
  const wrapper = await render()
  await flushPromises()
  const before = vi.mocked(tasks.get).mock.calls.length
  await vi.advanceTimersByTimeAsync(10000)
  await flushPromises()
  expect(vi.mocked(tasks.get).mock.calls.length).toBeGreaterThan(before)
  wrapper.unmount()
})
