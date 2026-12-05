import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import ReportKnowledgeImport from './ReportKnowledgeImport.vue'
import { knowledge } from '../../api/knowledge'
vi.mock('../../api/knowledge', () => ({ knowledge: { report: vi.fn() } }))
beforeEach(() => vi.resetAllMocks())
function render() { return mount(ReportKnowledgeImport, { props: { taskId: 'task', runId: 'published-run' }, global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient() }]] } }) }
it('never imports automatically and binds the administrator confirmation to the displayed run', async () => {
  vi.mocked(knowledge.report).mockResolvedValue({ id: 'entry', title: '案例', content: 'report', source: 'diagnosis', version: 1, reportTask: 'task', reportRun: 'published-run', createdBy: 'admin', updatedBy: 'admin', createdAt: 'now', updatedAt: 'now' })
  const wrapper = render(); await flushPromises(); expect(knowledge.report).not.toHaveBeenCalled()
  expect(wrapper.find('button').attributes('disabled')).toBeDefined()
  await wrapper.find('input').setValue('案例'); await wrapper.find('input[type=checkbox]').setValue(true)
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(knowledge.report).toHaveBeenCalledWith('task', 'published-run', '案例', true)
  expect(wrapper.text()).toContain('已存入知识库'); wrapper.unmount()
})
it('requires renewed confirmation after changing the import title or report run', async () => {
  const wrapper = render(); await wrapper.find('input[type=checkbox]').setValue(true)
  await wrapper.find('input').setValue('changed title'); expect(wrapper.find('button').attributes('disabled')).toBeDefined()
  await wrapper.find('input[type=checkbox]').setValue(true); await wrapper.setProps({ runId: 'new-run' })
  expect(wrapper.find('button').attributes('disabled')).toBeDefined(); expect(knowledge.report).not.toHaveBeenCalled(); wrapper.unmount()
})
it('exposes a changed or unpublished report instead of reporting import success', async () => {
  vi.mocked(knowledge.report).mockRejectedValue(new Error('报告运行已变化'))
  const wrapper = render(); await wrapper.find('input').setValue('案例'); await wrapper.find('input[type=checkbox]').setValue(true)
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(wrapper.text()).toContain('报告运行已变化'); expect(wrapper.text()).not.toContain('已存入知识库'); wrapper.unmount()
})
