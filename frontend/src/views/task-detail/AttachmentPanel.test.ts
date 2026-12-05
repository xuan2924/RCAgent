import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { it, expect, vi, beforeEach } from 'vitest'
import AttachmentPanel from './AttachmentPanel.vue'
import { attachments } from '../../api/attachments'

vi.mock('../../api/attachments', async importOriginal => ({
  ...await importOriginal<typeof import('../../api/attachments')>(),
  attachments: { list: vi.fn(), upload: vi.fn() },
}))

beforeEach(() => vi.resetAllMocks())

function render() {
  return mount(AttachmentPanel, {
    props: { taskId: 'task' },
    global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] },
  })
}

function pick(wrapper: ReturnType<typeof render>, file: File) {
  const input = wrapper.get('input[type="file"]')
  Object.defineProperty(input.element, 'files', { value: [file], configurable: true })
  return input.trigger('change')
}

it('lists uploaded attachments with size and uploader', async () => {
  vi.mocked(attachments.list).mockResolvedValue([
    { id: 'a1', filename: 'app.log', mediaType: 'text/plain', byteLength: 2048, uploadedBy: 'admin', uploadedAt: '2026-12-02T00:00:00Z' },
  ])
  const wrapper = render()
  await flushPromises()
  expect(wrapper.text()).toContain('app.log')
  expect(wrapper.text()).toContain('2048')
  expect(wrapper.text()).toContain('admin')
  wrapper.unmount()
})

it('shows an explicit empty state', async () => {
  vi.mocked(attachments.list).mockResolvedValue([])
  const wrapper = render()
  await flushPromises()
  expect(wrapper.text()).toContain('暂无附件')
  wrapper.unmount()
})

it('uploads the chosen text file and refreshes the list', async () => {
  vi.mocked(attachments.list).mockResolvedValue([])
  vi.mocked(attachments.upload).mockResolvedValue(undefined)
  const wrapper = render()
  await flushPromises()
  const file = new File(['hello'], 'notes.txt', { type: 'text/plain' })
  await pick(wrapper, file)
  await flushPromises()
  expect(attachments.upload).toHaveBeenCalledWith('task', file)
  expect(vi.mocked(attachments.list).mock.calls.length).toBeGreaterThan(1)
  wrapper.unmount()
})

it('rejects an oversized file locally without calling the backend', async () => {
  vi.mocked(attachments.list).mockResolvedValue([])
  const wrapper = render()
  await flushPromises()
  const big = new File([new Uint8Array(1048577)], 'big.log', { type: 'text/plain' })
  await pick(wrapper, big)
  await flushPromises()
  expect(attachments.upload).not.toHaveBeenCalled()
  expect(wrapper.text()).toContain('1 MiB')
  wrapper.unmount()
})

it('surfaces the backend rejection message', async () => {
  vi.mocked(attachments.list).mockResolvedValue([])
  vi.mocked(attachments.upload).mockRejectedValue(new Error('仅支持文本类附件'))
  const wrapper = render()
  await flushPromises()
  await pick(wrapper, new File(['x'], 'run.sh', { type: 'application/x-sh' }))
  await flushPromises()
  expect(wrapper.text()).toContain('仅支持文本类附件')
  wrapper.unmount()
})
