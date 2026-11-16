import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import KnowledgePanel from './KnowledgePanel.vue'
import { knowledge, type KnowledgeEntry } from '../api/knowledge'

vi.mock('../api/knowledge', () => ({ knowledge: { list: vi.fn(), create: vi.fn(), update: vi.fn(), remove: vi.fn() } }))
const entry: KnowledgeEntry = { id: 'entry', title: '手册', content: '<script>untrusted()</script>', source: 'runbook', version: 1, reportTask: null, reportRun: null, createdBy: 'admin', updatedBy: 'admin', createdAt: 'now', updatedAt: 'now' }

beforeEach(() => vi.resetAllMocks())

function render() {
  return mount(KnowledgePanel, {
    global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] },
  })
}

async function openImportDrawer(wrapper: ReturnType<typeof render>) {
  await wrapper.findAll('button').find(b => b.text().includes('导入知识'))!.trigger('click')
  await flushPromises()
  return wrapper.findAll('form').find(f => f.text().includes('标题'))!
}

it('empty library is normal and import requires an explicit checked confirmation in drawer', async () => {
  vi.mocked(knowledge.list).mockResolvedValue({ entries: [], hasMore: false, nextOffset: null })
  vi.mocked(knowledge.create).mockResolvedValue(entry)
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('空库是正常状态'); expect(knowledge.create).not.toHaveBeenCalled()
  const form = await openImportDrawer(wrapper)
  expect(form.find('button').attributes('disabled')).toBeDefined()
  const inputs = form.findAll('input')
  await inputs[0]!.setValue('手册')
  await inputs[1]!.setValue('runbook')
  await form.find('textarea').setValue('检查步骤')
  await form.find('input[type=checkbox]').setValue(true)
  await form.trigger('submit'); await flushPromises()
  expect(knowledge.create).toHaveBeenCalledWith({ title: '手册', content: '检查步骤', source: 'runbook', version: null, confirmed: true })
  wrapper.unmount()
})

it('clears confirmation whenever the locally reviewed payload changes', async () => {
  vi.mocked(knowledge.list).mockResolvedValue({ entries: [], hasMore: false, nextOffset: null })
  const wrapper = render(); await flushPromises()
  const form = await openImportDrawer(wrapper)
  for (const control of [form.findAll('input')[0]!, form.findAll('input')[1]!, form.find('textarea')]) {
    await form.find('input[type=checkbox]').setValue(true)
    expect(form.find('button').attributes('disabled')).toBeUndefined()
    await control.setValue('changed payload')
    expect(form.find('button').attributes('disabled')).toBeDefined()
    expect((form.find('input[type=checkbox]').element as HTMLInputElement).checked).toBe(false)
  }
  expect(knowledge.create).not.toHaveBeenCalled(); wrapper.unmount()
})

it('edits a draft in drawer and deletes only the explicitly confirmed displayed version', async () => {
  vi.mocked(knowledge.list).mockResolvedValue({ entries: [entry], hasMore: false, nextOffset: null })
  vi.mocked(knowledge.update).mockResolvedValue({ ...entry, title: '更新手册', version: 2 })
  vi.mocked(knowledge.remove).mockResolvedValue(undefined)
  const wrapper = render(); await flushPromises()
  expect(wrapper.find('script').exists()).toBe(false)
  await wrapper.findAll('button').find(button => button.text() === '编辑此条')!.trigger('click')
  await flushPromises()
  const form = wrapper.findAll('form').find(f => f.text().includes('标题'))!
  await form.find('input').setValue('更新手册')
  expect(entry.title).toBe('手册')
  await form.find('input[type=checkbox]').setValue(true)
  vi.mocked(knowledge.list).mockResolvedValue({ entries: [{ ...entry, title: '更新手册', version: 2 }], hasMore: false, nextOffset: null })
  await form.trigger('submit'); await flushPromises()
  expect(knowledge.update).toHaveBeenCalledWith('entry', expect.objectContaining({ title: '更新手册', version: 1, confirmed: true }))
  const article = wrapper.find('article')
  expect(article.findAll('button').find(button => button.text() === '删除此条')!.attributes('disabled')).toBeDefined()
  await article.find('input[type=checkbox]').setValue(true)
  await article.findAll('button').find(button => button.text() === '删除此条')!.trigger('click'); await flushPromises()
  expect(knowledge.remove).toHaveBeenCalledWith('entry', 2, true); wrapper.unmount()
})

it('does not reuse deletion consent when a refreshed entry has a different version', async () => {
  vi.mocked(knowledge.list).mockResolvedValue({ entries: [entry], hasMore: false, nextOffset: null })
  const wrapper = render(); await flushPromises()
  await wrapper.find('article input[type=checkbox]').setValue(true)
  vi.mocked(knowledge.list).mockResolvedValue({ entries: [{ ...entry, version: 2 }], hasMore: false, nextOffset: null })
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(wrapper.findAll('button').find(button => button.text() === '删除此条')!.attributes('disabled')).toBeDefined()
  expect(knowledge.remove).not.toHaveBeenCalled(); wrapper.unmount()
})

it('shows fetch and version-conflict errors without pretending a change succeeded', async () => {
  vi.mocked(knowledge.list).mockRejectedValue(new Error('知识不可读取'))
  const failed = render(); await flushPromises(); expect(failed.text()).toContain('知识不可读取'); failed.unmount()
  vi.mocked(knowledge.list).mockResolvedValue({ entries: [entry], hasMore: false, nextOffset: null })
  vi.mocked(knowledge.remove).mockRejectedValue(new Error('条目版本已变化'))
  const wrapper = render(); await flushPromises(); const article = wrapper.find('article')
  await article.find('input[type=checkbox]').setValue(true)
  await article.findAll('button').find(button => button.text() === '删除此条')!.trigger('click'); await flushPromises()
  expect(wrapper.text()).toContain('条目版本已变化'); expect(wrapper.find('article').exists()).toBe(true); wrapper.unmount()
})
