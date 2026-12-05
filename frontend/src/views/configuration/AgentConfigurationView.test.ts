import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import AgentConfigurationView from './AgentConfigurationView.vue'
import { agent } from '../../api/agent'

vi.mock('../../api/agent', () => ({ agent: { configuration: vi.fn(), configure: vi.fn() } }))
const limits = { rounds: 8, toolCalls: 16, contextCharacters: 60000, responseCharacters: 16000 }
const settings = { model: 'deepseek-chat', prompt: '谨慎诊断', limits }

beforeEach(() => vi.resetAllMocks())

function render() {
  return mount(AgentConfigurationView, {
    global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] },
  })
}

it('edits a single-agent copy, saves non-secret settings, and displays only credential availability', async () => {
  vi.mocked(agent.configuration).mockResolvedValue({ settings, keyConfigured: false })
  vi.mocked(agent.configure).mockResolvedValue({ settings, keyConfigured: false })
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('未配置')
  expect(wrapper.find('input[type=password]').exists()).toBe(false)
  expect(wrapper.text()).not.toContain('预定义子角色')
  await wrapper.find('input').setValue('another-model')
  expect(settings.model).toBe('deepseek-chat')

  await wrapper.find('textarea').setValue('仅做只读诊断')
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(agent.configure).toHaveBeenCalledWith(expect.objectContaining({
    model: 'another-model',
    prompt: '仅做只读诊断',
    limits,
  }))
  expect(wrapper.text()).toContain('配置已保存')
  wrapper.unmount()
})

it('shows configuration fetch failure with retry', async () => {
  vi.mocked(agent.configuration).mockRejectedValue(new Error('配置不可读取'))
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('配置不可读取')
  expect(wrapper.text()).toContain('重试')
  wrapper.unmount()
})
