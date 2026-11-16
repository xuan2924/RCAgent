import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import AgentRunPanel from './AgentRunPanel.vue'
import { agent, subscribeRun } from '../api/agent'
vi.mock('../api/agent', () => ({ agent: { report: vi.fn(), events: vi.fn(), evidence: vi.fn() }, subscribeRun: vi.fn() }))
beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(agent.events).mockResolvedValue([])
  vi.mocked(agent.report).mockResolvedValue({ state: 'NOT_PUBLISHED', runId: null, report: null })
  vi.mocked(agent.evidence).mockResolvedValue([])
})
function render(status = 'COMPLETED') {
  return mount(AgentRunPanel, { props: { taskId: 'task1', status }, global: { plugins: [[VueQueryPlugin,
    { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
}
it('empty evidence is not a healthy diagnosis and errors are visible', async () => {
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('暂无运行记录'); expect(wrapper.text()).toContain('均不代表服务健康')
  wrapper.unmount()
  vi.mocked(agent.report).mockRejectedValue(new Error('报告不可用'))
  const failed = render(); await flushPromises()
  expect(failed.text()).toContain('报告不可用'); failed.unmount()
})
it('releases the live subscription on unmount without interpreting a disconnect as completion', async () => {
  vi.stubGlobal('EventSource', class {})
  const close = vi.fn()
  vi.mocked(subscribeRun).mockImplementation((_id, _receive, state) => { state('reconnecting'); return close })
  const wrapper = render('RUNNING'); await flushPromises()
  expect(wrapper.text()).toContain('任务状态以服务器为准')
  wrapper.unmount(); expect(close).toHaveBeenCalledOnce(); vi.unstubAllGlobals()
})
it('preserves live events when an older history response arrives later', async () => {
  vi.stubGlobal('EventSource', class {})
  let resolveHistory!: (value: never[]) => void
  vi.mocked(agent.events).mockReturnValue(new Promise(resolve => { resolveHistory = resolve }))
  let receive!: Parameters<typeof subscribeRun>[1]
  vi.mocked(subscribeRun).mockImplementation((_id, handler) => { receive = handler; return vi.fn() })
  const wrapper = render('RUNNING'); await flushPromises()
  receive({ id: '7', runId: 'run2', type: 'EVIDENCE_SAVED', summary: '实时证据不可被旧响应删除', createdAt: 'now' })
  resolveHistory([]); await flushPromises()
  expect(wrapper.text()).toContain('实时证据不可被旧响应删除')
  wrapper.unmount(); vi.unstubAllGlobals()
})
it('offers an explicit retry after EventSource permanently closes', async () => {
  vi.stubGlobal('EventSource', class {})
  const close = vi.fn()
  vi.mocked(subscribeRun).mockImplementation((_id, _handler, state) => { state('failed'); return close })
  const wrapper = render('RUNNING'); await flushPromises()
  await wrapper.findAll('button').find(button => button.text() === '重新连接事件流')!.trigger('click'); await flushPromises()
  expect(close).toHaveBeenCalledOnce(); expect(subscribeRun).toHaveBeenCalledTimes(2)
  wrapper.unmount(); vi.unstubAllGlobals()
})
it('renders the published report and loads evidence from its exact run', async () => {
  vi.mocked(agent.report).mockResolvedValue({ state: 'PUBLISHED', runId: 'run2', report: {
    verdict: 'INSUFFICIENT_EVIDENCE', summary: '无法确定', affectedServices: [], causes: [], observations: [],
    missingData: ['未获得日志'], uncertainties: ['覆盖未知'], recommendations: [{ action: '检查采集', risk: '避免直接操作业务' }],
  } })
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('未获得日志')
  await wrapper.findAll('button').find(button => button.text() === '查看报告引用的证据')!.trigger('click'); await flushPromises()
  expect(agent.evidence).toHaveBeenCalledWith('task1', 'run2'); wrapper.unmount()
})
