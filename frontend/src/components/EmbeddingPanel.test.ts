import { createPinia } from 'pinia'
import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import EmbeddingPanel from './EmbeddingPanel.vue'
import { embedding, type EmbeddingStatus } from '../api/embedding'
vi.mock('../api/embedding', () => ({ embedding: { status: vi.fn(), requestStatus: vi.fn(), configure: vi.fn(), index: vi.fn(), retry: vi.fn() } }))
const status: EmbeddingStatus = { settings: { version: 1, enabled: true, model: 'independent-embedding', dimensions: 2, minimumScore: 0, providerIdentity: 'space' }, keyConfigured: true, providerMatches: true, executionState: 'IDLE', counts: { pending: 0, indexing: 0, ready: 0, failed: 0 } }
beforeEach(() => { vi.resetAllMocks(); vi.mocked(embedding.status).mockResolvedValue(structuredClone(status)) })
function render() { return mount(EmbeddingPanel, { global: { plugins: [createPinia(), [VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } }) }]] } }) }
it('shows zero counts and empty library without exposing a credential field', async () => {
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('暂无知识条目'); expect(wrapper.text()).toContain('就绪0')
  expect(wrapper.find('input[type=password]').exists()).toBe(false)
  expect((wrapper.findAll('input[type=number]')[1].element as HTMLInputElement).value).toBe('0')
  wrapper.unmount()
})
it('binds config consent to exact inputs and submits an immutable payload', async () => {
  vi.mocked(embedding.configure).mockResolvedValue({ ...status, settings: { ...status.settings, version: 2, model: 'changed' } })
  const wrapper = render(); await flushPromises()
  const confirmation = wrapper.findAll('input[type=checkbox]')[1]
  await confirmation.setValue(true)
  await wrapper.find('input[maxlength="128"]').setValue('changed')
  expect((confirmation.element as HTMLInputElement).checked).toBe(false)
  await confirmation.setValue(true); await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(embedding.configure).toHaveBeenCalledWith({ version: 1, enabled: true, model: 'changed', dimensions: 2, minimumScore: 0, confirmed: true })
  expect((confirmation.element as HTMLInputElement).checked).toBe(false)
  wrapper.unmount()
})
it('indexes one entry only and clears consent after completion', async () => {
  vi.mocked(embedding.index).mockResolvedValue({ state: 'STALE', entryId: 'entry-id' })
  const wrapper = render(); await flushPromises()
  const confirmation = wrapper.findAll('input[type=checkbox]')[2]
  await confirmation.setValue(true)
  await wrapper.findAll('button').find(button => button.text() === '建立下一条索引')!.trigger('click'); await flushPromises()
  expect(embedding.index).toHaveBeenCalledExactlyOnceWith({ version: 1, confirmed: true, requestId: expect.any(String) })
  expect(wrapper.text()).toContain('未发布旧结果')
  expect((confirmation.element as HTMLInputElement).checked).toBe(false)
  wrapper.unmount()
})
it('renders configuration failures with retry', async () => {
  vi.mocked(embedding.status).mockRejectedValue(new Error('配置失败'))
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('配置失败'); expect(wrapper.text()).toContain('重试配置读取')
  wrapper.unmount()
})
it('shows provider failure instead of a successful index result', async () => {
  vi.mocked(embedding.index).mockRejectedValue(new Error('Embedding生成失败'))
  const wrapper = render(); await flushPromises()
  await wrapper.findAll('input[type=checkbox]')[2].setValue(true)
  await wrapper.findAll('button').find(button => button.text() === '建立下一条索引')!.trigger('click'); await flushPromises()
  expect(wrapper.text()).toContain('Embedding生成失败'); expect(wrapper.text()).not.toContain('索引已发布')
  wrapper.unmount()
})
