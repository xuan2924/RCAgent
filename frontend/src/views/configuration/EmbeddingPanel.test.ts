import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import EmbeddingPanel from './EmbeddingPanel.vue'
import { embedding, type EmbeddingStatus } from '../../api/embedding'
vi.mock('../../api/embedding', () => ({ embedding: { status: vi.fn(), configure: vi.fn() } }))

const status: EmbeddingStatus = {
  settings: { version: 1, enabled: true, model: 'independent-embedding', dimensions: 1536, minimumScore: 0, providerIdentity: 'space' },
  keyConfigured: true,
  providerMatches: true,
  counts: { total: 70, ready: 64, pending: 6 },
  indexer: { running: false, lastErrorCode: null, lastBatchSize: 64, lastPublished: 64, lastFailed: 0, lastRunAt: '2026-01-01T00:00:00Z' },
}

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(embedding.status).mockResolvedValue(structuredClone(status))
})

function render() {
  return mount(EmbeddingPanel, {
    global: {
      plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } }) }]],
    },
  })
}

it('shows automatic batch coverage without any manual indexing trigger', async () => {
  const wrapper = render()
  await flushPromises()
  expect(wrapper.text()).toContain('后台批量索引')
  expect(wrapper.text()).toContain('每批最多 64 条')
  expect(wrapper.text()).toContain('已就绪 64 / 70')
  expect(wrapper.text()).toContain('待索引6')
  expect(wrapper.text()).toContain('最近批次：64 条')
  expect(wrapper.text()).not.toContain('建立下一条索引')
  expect(wrapper.text()).not.toContain('重排失败')
  expect(wrapper.find('input[type=password]').exists()).toBe(false)
  expect((wrapper.find('input[readonly]').element as HTMLInputElement).value).toBe('1536')
  wrapper.unmount()
})

it('binds configuration consent to exact inputs and submits an immutable payload', async () => {
  vi.mocked(embedding.configure).mockResolvedValue({ ...status, settings: { ...status.settings, version: 2, model: 'changed' } })
  const wrapper = render()
  await flushPromises()
  const confirmation = wrapper.findAll('input[type=checkbox]')[1]
  await confirmation.setValue(true)
  await wrapper.find('input[maxlength="128"]').setValue('changed')
  expect((confirmation.element as HTMLInputElement).checked).toBe(false)
  await confirmation.setValue(true)
  await wrapper.find('form').trigger('submit')
  await flushPromises()
  expect(embedding.configure).toHaveBeenCalledWith({ version: 1, enabled: true, model: 'changed', dimensions: 1536, minimumScore: 0, confirmed: true })
  expect((confirmation.element as HTMLInputElement).checked).toBe(false)
  wrapper.unmount()
})

it('explains keyword degradation when unconfigured or partially indexed', async () => {
  vi.mocked(embedding.status).mockResolvedValue({
    ...structuredClone(status),
    keyConfigured: false,
    counts: { total: 70, ready: 0, pending: 70 },
  })
  const unconfigured = render()
  await flushPromises()
  expect(unconfigured.text()).toContain('未配置')
  expect(unconfigured.text()).toContain('自动降级为关键词检索')
  unconfigured.unmount()

  vi.mocked(embedding.status).mockResolvedValue(structuredClone(status))
  const partial = render()
  await flushPromises()
  expect(partial.text()).toContain('待索引6')
  expect(partial.text()).toContain('仅按关键词召回')
  partial.unmount()
})

it('reports the latest worker error as retried in the background', async () => {
  vi.mocked(embedding.status).mockResolvedValue({
    ...structuredClone(status),
    indexer: { ...status.indexer, lastErrorCode: 'EMBEDDING_PROVIDER_FAILED', lastFailed: 2 },
  })
  const wrapper = render()
  await flushPromises()
  expect(wrapper.text()).toContain('EMBEDDING_PROVIDER_FAILED')
  expect(wrapper.text()).toContain('指数退避自动重试')
  expect(wrapper.text()).not.toContain('请显式恢复')
  wrapper.unmount()
})

it('renders configuration failures with retry', async () => {
  vi.mocked(embedding.status).mockRejectedValue(new Error('配置失败'))
  const wrapper = render()
  await flushPromises()
  expect(wrapper.text()).toContain('配置失败')
  expect(wrapper.text()).toContain('重试配置读取')
  wrapper.unmount()
})
