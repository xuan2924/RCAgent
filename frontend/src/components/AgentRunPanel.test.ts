import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { createRouter, createMemoryHistory } from 'vue-router'
import { beforeEach, expect, it, vi } from 'vitest'
import AgentRunPanel from './AgentRunPanel.vue'
import { agent, subscribeRun } from '../api/agent'

vi.mock('../api/agent', () => ({
  agent: { report: vi.fn(), events: vi.fn(), evidence: vi.fn(), children: vi.fn(), recovery: vi.fn() },
  evidenceNavigation: vi.fn(() => null),
  subscribeRun: vi.fn(),
}))

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(agent.recovery).mockResolvedValue({
    attempts: 1,
    recoveries: 0,
    maxAttempts: 3,
    attemptTimeoutSeconds: 600,
    sourceRun: null,
    adoptedCheckpoint: null,
    replaySafe: true,
    status: 'RUNNING',
    reason: null,
  })
  vi.mocked(agent.children).mockResolvedValue([])
  vi.mocked(agent.events).mockResolvedValue([])
  vi.mocked(agent.report).mockResolvedValue({ state: 'NOT_PUBLISHED', runId: null, report: null })
  vi.mocked(agent.evidence).mockResolvedValue([])
})

function render(status = 'COMPLETED', extraProps: { taskStart?: string; taskEnd?: string } = {}) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/:pathMatch(.*)*', component: { template: '<div />' } }],
  })
  return mount(AgentRunPanel, {
    props: { taskId: 'task1', status, ...extraProps },
    global: {
      plugins: [
        router,
        [VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }],
      ],
    },
  })
}

it('renders empty state cleanly and exposes report errors', async () => {
  const wrapper = render()
  await flushPromises()
  expect(wrapper.text()).toContain('暂无运行记录')
  expect(wrapper.text()).toContain('尚无已发布报告')
  wrapper.unmount()

  vi.mocked(agent.report).mockRejectedValue(new Error('报告不可用'))
  const failed = render()
  await flushPromises()
  expect(failed.text()).toContain('报告不可用')
  failed.unmount()
})

it('defaults to timeline tab on COMPLETED and switches back to timeline with focused evidence on chip click', async () => {
  vi.mocked(agent.report).mockResolvedValue({
    state: 'PUBLISHED',
    runId: 'run-final',
    report: {
      verdict: 'CANDIDATES',
      summary: '订单连接池耗尽导致请求超时',
      affectedServices: ['orders', 'gateway'],
      causes: [{ description: '数据库连接池等待超时', evidenceIds: ['ev-abcdef123456'] }],
      suspectedSources: [{ service: 'orders', evidenceIds: ['ev-abcdef123456'] }],
      relatedTraces: [{ traceId: '00000000000000000000000000000abc', evidenceIds: ['ev-abcdef123456'] }],
      observations: [],
      missingData: [],
      uncertainties: [],
      recommendations: [],
    },
  })
  vi.mocked(agent.evidence).mockResolvedValue([{
    id: 'ev-abcdef123456',
    runId: 'run-final',
    source: 'CLICKHOUSE_LOGS',
    content: 'HikariPool timeout',
    hasObservations: true,
    createdAt: 'now',
  }])

  const wrapper = render('COMPLETED', { taskStart: '2026-01-01T00:00:00Z', taskEnd: '2026-01-01T01:00:00Z' })
  await flushPromises()

  // Timeline is active by default, switch to report tab via button
  await wrapper.findAll('button').find(b => b.text().includes('诊断报告'))!.trigger('click')
  await flushPromises()
  const reportSection = wrapper.find('section[aria-label="诊断报告"]')
  expect(reportSection.isVisible()).toBe(true)

  // relatedTraces renders RouterLink with task window
  const traceLink = wrapper.find('a[href*="/traces?traceId=00000000000000000000000000000abc"]')
  expect(traceLink.exists()).toBe(true)
  expect(traceLink.attributes('href')).toContain('start=2026-01-01T00:00:00Z')
  expect(traceLink.attributes('href')).toContain('end=2026-01-01T01:00:00Z')

  // Clicking evidence chip switches to timeline tab and focuses target evidence in inspector
  const chip = wrapper.findAll('button').find(b => b.text().includes('证据 ev-abcde'))!
  await chip.trigger('click')
  await flushPromises()
  expect(agent.evidence).toHaveBeenCalledWith('task1', 'run-final')
  const targetDetails = wrapper.find('#evidence-ev-abcdef123456')
  expect(targetDetails.attributes('open')).toBeDefined()
  expect(targetDetails.text()).toContain('HikariPool timeout')
  wrapper.unmount()
})

it('renders partial child outcomes without publishing them as the task report', async () => {
  vi.mocked(agent.children).mockResolvedValue([
    { id: 'child1', runId: 'run2', role: 'LOGS', goal: '<script>untrusted</script>', status: 'FAILED', report: null, failure: 'AGENT_TOOL_DENIED', createdAt: 'now', completedAt: null },
    {
      id: 'child2',
      runId: 'run2',
      role: 'METRICS',
      goal: '指标分析',
      status: 'COMPLETED',
      failure: null,
      createdAt: 'now',
      completedAt: 'later',
      report: {
        verdict: 'INSUFFICIENT_EVIDENCE',
        summary: '子分析缺少样本',
        affectedServices: [],
        causes: [],
        observations: [],
        missingData: ['样本不足'],
        uncertainties: [],
        recommendations: [],
      },
    },
  ])
  const wrapper = render()
  await flushPromises()
  expect(wrapper.text()).toContain('AGENT_TOOL_DENIED')
  expect(wrapper.text()).toContain('子分析缺少样本')
  expect(wrapper.text()).toContain('尚无已发布报告')
  expect(wrapper.find('script').exists()).toBe(false)
  await wrapper.findAll('button').find(button => button.text() === '查看共享证据')!.trigger('click')
  await flushPromises()
  expect(agent.evidence).toHaveBeenCalledWith('task1', 'run2')
  wrapper.unmount()
})

it('reconciles child state on streamed lifecycle events and exposes fetch errors', async () => {
  vi.stubGlobal('EventSource', class {})
  let receive!: Parameters<typeof subscribeRun>[1]
  vi.mocked(subscribeRun).mockImplementation((_id, handler) => { receive = handler; return vi.fn() })
  const wrapper = render('RUNNING')
  await flushPromises()
  expect(wrapper.text()).toContain('暂无子角色委派记录')
  vi.mocked(agent.children).mockRejectedValue(new Error('子记录不可读取'))
  receive({ id: '10', runId: 'run2', type: 'CHILD_FAILED', summary: '失败', createdAt: 'now' })
  await flushPromises()
  expect(wrapper.text()).toContain('子记录不可读取')
  wrapper.unmount()
  vi.unstubAllGlobals()
})

it('releases the live subscription on unmount without interpreting a disconnect as completion', async () => {
  vi.stubGlobal('EventSource', class {})
  const close = vi.fn()
  vi.mocked(subscribeRun).mockImplementation((_id, _receive, state) => { state('reconnecting'); return close })
  const wrapper = render('RUNNING')
  await flushPromises()
  expect(wrapper.text()).toContain('任务状态以服务器为准')
  wrapper.unmount()
  expect(close).toHaveBeenCalledOnce()
  vi.unstubAllGlobals()
})

it('preserves live events when an older history response arrives later', async () => {
  vi.stubGlobal('EventSource', class {})
  let resolveHistory!: (value: never[]) => void
  vi.mocked(agent.events).mockReturnValue(new Promise(resolve => { resolveHistory = resolve }))
  let receive!: Parameters<typeof subscribeRun>[1]
  vi.mocked(subscribeRun).mockImplementation((_id, handler) => { receive = handler; return vi.fn() })
  const wrapper = render('RUNNING')
  await flushPromises()
  receive({ id: '7', runId: 'run2', type: 'EVIDENCE_SAVED', summary: '实时证据不可被旧响应删除', createdAt: 'now' })
  resolveHistory([])
  await flushPromises()
  expect(wrapper.text()).toContain('实时证据不可被旧响应删除')
  wrapper.unmount()
  vi.unstubAllGlobals()
})

it('offers an explicit retry after EventSource permanently closes', async () => {
  vi.stubGlobal('EventSource', class {})
  const close = vi.fn()
  vi.mocked(subscribeRun).mockImplementation((_id, _handler, state) => { state('failed'); return close })
  const wrapper = render('RUNNING')
  await flushPromises()
  await wrapper.findAll('button').find(button => button.text() === '重新连接事件流')!.trigger('click')
  await flushPromises()
  expect(close).toHaveBeenCalledOnce()
  expect(subscribeRun).toHaveBeenCalledTimes(2)
  wrapper.unmount()
  vi.unstubAllGlobals()
})

it('keeps a fresh report reference visible beyond 64 adopted records', async () => {
  vi.mocked(agent.report).mockResolvedValue({
    state: 'PUBLISHED',
    runId: 'resumed',
    report: {
      verdict: 'INSUFFICIENT_EVIDENCE',
      summary: '续作报告',
      affectedServices: [],
      causes: [],
      observations: [{ description: '新增观测', evidenceIds: ['fresh-65'] }],
      missingData: [],
      uncertainties: [],
      recommendations: [],
    },
  })
  vi.mocked(agent.evidence).mockResolvedValue(Array.from({ length: 65 }, (_, index) => ({
    id: index === 64 ? 'fresh-65' : `adopted-${index}`,
    runId: 'resumed',
    source: 'CLICKHOUSE_LOGS',
    content: index === 64 ? '恢复后新增观测内容' : '保留观测',
    hasObservations: true,
    createdAt: 'now',
  })))
  const wrapper = render()
  await flushPromises()
  await wrapper.findAll('button').find(button => button.text() === '查看报告引用的证据')!.trigger('click')
  await flushPromises()
  expect(wrapper.find('#evidence-fresh-65').text()).toContain('恢复后新增观测内容')
  wrapper.unmount()
})

it('renders the published report and loads evidence from its exact run', async () => {
  vi.mocked(agent.report).mockResolvedValue({
    state: 'PUBLISHED',
    runId: 'run2',
    report: {
      verdict: 'INSUFFICIENT_EVIDENCE',
      summary: '无法确定',
      affectedServices: [],
      causes: [],
      observations: [],
      missingData: ['未获得日志'],
      uncertainties: ['覆盖未知'],
      recommendations: [{ action: '检查采集', risk: '避免直接操作业务' }],
    },
  })
  const wrapper = render()
  await flushPromises()
  expect(wrapper.text()).toContain('未获得日志')
  await wrapper.findAll('button').find(button => button.text() === '查看报告引用的证据')!.trigger('click')
  await flushPromises()
  expect(agent.evidence).toHaveBeenCalledWith('task1', 'run2')
  wrapper.unmount()
})

it('collapses consecutive empty probes and renders semantic cards for KNOWLEDGE evidence', async () => {
  vi.mocked(agent.events).mockResolvedValue([
    { id: '1', runId: 'r1', type: 'TOOL_STARTED', summary: '请求受控工具；服务端校验权限', createdAt: '2026-01-01T00:00:01.000Z' },
    { id: '2', runId: 'r1', type: 'EVIDENCE_SAVED', summary: 'ev-empty-1: CLICKHOUSE_LIST_METRICS 未获得观测', createdAt: '2026-01-01T00:00:01.050Z' },
    { id: '3', runId: 'r1', type: 'TOOL_STARTED', summary: '请求受控工具；服务端校验权限', createdAt: '2026-01-01T00:00:02.000Z' },
    { id: '4', runId: 'r1', type: 'EVIDENCE_SAVED', summary: 'ev-know-2: KNOWLEDGE 未获得观测', createdAt: '2026-01-01T00:00:02.050Z' },
  ])
  vi.mocked(agent.evidence).mockResolvedValue([
    {
      id: 'ev-know-2',
      runId: 'r1',
      source: 'KNOWLEDGE',
      hasObservations: false,
      createdAt: '2026-01-01T00:00:02.050Z',
      content: JSON.stringify({
        mode: 'KEYWORD',
        query: 'mock-orders 504',
        matches: [],
        degradedReason: 'EMBEDDING_NOT_CONFIGURED',
      }),
    },
  ])
  const wrapper = render('COMPLETED')
  await flushPromises()
  const emptyGroup = wrapper.find('[data-slot="timeline-empty-group"]')
  expect(emptyGroup.exists()).toBe(true)
  expect(emptyGroup.text()).toContain('2 项未命中')

  await emptyGroup.trigger('click'); await flushPromises()
  expect(wrapper.text()).toContain('指标枚举')
  expect(wrapper.text()).toContain('知识库匹配')
  expect(wrapper.text()).toContain('未配置向量检索模型')
  wrapper.unmount()
})
