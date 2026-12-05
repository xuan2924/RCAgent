import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import ReportFeedbackPanel from './ReportFeedbackPanel.vue'
import { reportFeedback } from '../../api/report-feedback'

vi.mock('../../api/report-feedback', () => ({ reportFeedback: { list: vi.fn(), submit: vi.fn() } }))
vi.mock('../../stores/session', () => ({ useSession: () => ({ username: 'operator' }) }))

beforeEach(() => vi.resetAllMocks())

function render() {
  return mount(ReportFeedbackPanel, {
    props: { taskId: 'task-1' },
    global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } }) }]] },
  })
}

const own = {
  id: 'f1', runId: 'run-final', taskId: 'task-1', accurate: false,
  actualRootCause: '连接池配置遗漏', note: '已人工确认', submittedBy: 'operator',
  submittedAt: '2026-12-03T01:00:00Z', updatedAt: '2026-12-03T02:00:00Z',
}
const other = {
  id: 'f2', runId: 'run-final', taskId: 'task-1', accurate: true,
  actualRootCause: null, note: null, submittedBy: 'alice',
  submittedAt: '2026-12-03T01:30:00Z', updatedAt: '2026-12-03T01:30:00Z',
}

it('shows persisted feedback with submitter and time, and pre-fills the current user entry', async () => {
  vi.mocked(reportFeedback.list).mockResolvedValue([own, other])
  const wrapper = render()
  await flushPromises()

  expect(wrapper.text()).toContain('不准确')
  expect(wrapper.text()).toContain('连接池配置遗漏')
  expect(wrapper.text()).toContain('已人工确认')
  expect(wrapper.text()).toContain('operator')
  expect(wrapper.text()).toContain('alice')
  expect(wrapper.text()).toContain('我的反馈')
  expect(wrapper.findAll('textarea').map(node => (node.element as HTMLTextAreaElement).value))
    .toEqual(['连接池配置遗漏', '已人工确认'])
  expect((wrapper.findAll('input[type="radio"]')[1]!.element as HTMLInputElement).checked).toBe(true)
  wrapper.unmount()
})

it('shows an explicit empty state without hiding the form', async () => {
  vi.mocked(reportFeedback.list).mockResolvedValue([])
  const wrapper = render()
  await flushPromises()

  expect(wrapper.text()).toContain('暂无反馈')
  expect(wrapper.find('form').exists()).toBe(true)
  expect(wrapper.text()).toContain('提交反馈')
  wrapper.unmount()
})

it('submits the current user feedback and refreshes the displayed entry', async () => {
  vi.mocked(reportFeedback.list)
    .mockResolvedValueOnce([])
    .mockResolvedValueOnce([{ ...own, accurate: true, actualRootCause: '配置遗漏', note: '已确认' }])
  vi.mocked(reportFeedback.submit).mockResolvedValue({ ...own, accurate: true, actualRootCause: '配置遗漏', note: '已确认' })
  const wrapper = render()
  await flushPromises()

  await wrapper.findAll('input[type="radio"]')[0]!.setValue(true)
  await wrapper.findAll('textarea')[0]!.setValue('配置遗漏')
  await wrapper.findAll('textarea')[1]!.setValue('已确认')
  await wrapper.find('form').trigger('submit')
  await flushPromises()

  expect(reportFeedback.submit).toHaveBeenCalledWith('task-1', { accurate: true, actualRootCause: '配置遗漏', note: '已确认' })
  expect(vi.mocked(reportFeedback.list).mock.calls.length).toBeGreaterThan(1)
  expect(wrapper.text()).toContain('反馈已保存')
  expect(wrapper.text()).toContain('更新反馈')
  expect(wrapper.text()).toContain('配置遗漏')
  wrapper.unmount()
})

it('surfaces the backend rejection instead of claiming success', async () => {
  vi.mocked(reportFeedback.list).mockResolvedValue([])
  vi.mocked(reportFeedback.submit).mockRejectedValue(new Error('报告尚未发布，无法提交反馈'))
  const wrapper = render()
  await flushPromises()

  await wrapper.find('form').trigger('submit')
  await flushPromises()

  expect(wrapper.text()).toContain('报告尚未发布，无法提交反馈')
  expect(wrapper.text()).not.toContain('反馈已保存')
  wrapper.unmount()
})
