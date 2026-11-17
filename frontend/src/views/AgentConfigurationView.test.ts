import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import AgentConfigurationView from './AgentConfigurationView.vue'
import { agent } from '../api/agent'

vi.mock('../api/agent', () => ({ agent: { configuration: vi.fn(), configure: vi.fn() } }))
const limits = { rounds: 8, toolCalls: 16, contextCharacters: 60000, responseCharacters: 16000 }
const settings = {
  model: 'deepseek-chat',
  prompt: '谨慎诊断',
  limits,
  roles: {
    LOGS: { prompt: '日志分析', tools: ['query_logs'], limits },
    METRICS: { prompt: '指标分析', tools: ['query_metrics'], limits },
    TRACES: { prompt: '链路分析', tools: ['get_trace'], limits },
  },
}

beforeEach(() => vi.resetAllMocks())

function render() {
  return mount(AgentConfigurationView, {
    global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] },
  })
}

it('edits a copy via compact role cards and drawer, saves non-secret settings, and displays only credential availability', async () => {
  vi.mocked(agent.configuration).mockResolvedValue({ settings, keyConfigured: false })
  vi.mocked(agent.configure).mockResolvedValue({ settings, keyConfigured: false })
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('未配置')
  expect(wrapper.find('input[type=password]').exists()).toBe(false)
  await wrapper.find('input').setValue('another-model')
  expect(settings.model).toBe('deepseek-chat')

  const roleCards = wrapper.findAll('article[aria-label]')
  expect(roleCards).toHaveLength(3)
  expect(roleCards[0]!.text()).toContain('query_logs')
  expect(roleCards[0]!.text()).toContain('最大 8 轮 · 16 次调用 · 60k 字符上下文')

  await roleCards[0]!.find('button').trigger('click')
  await flushPromises()
  const logsDrawer = wrapper.find('fieldset')
  await logsDrawer.find('textarea').setValue('仅分析日志观测')
  await logsDrawer.find('input[type=checkbox]').setValue(false)
  expect(settings.roles.LOGS.tools).toEqual(['query_logs'])

  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(agent.configure).toHaveBeenCalledWith(expect.objectContaining({
    model: 'another-model',
    roles: expect.objectContaining({ LOGS: expect.objectContaining({ prompt: '仅分析日志观测', tools: [] }) }),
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

it('submits the workspace tool identity from a role checkbox, never a styling token', async () => {
  vi.mocked(agent.configuration).mockResolvedValue({ settings, keyConfigured: false })
  vi.mocked(agent.configure).mockResolvedValue({ settings, keyConfigured: false })
  const wrapper = render(); await flushPromises()
  await wrapper.find('article[aria-label="日志角色"] button').trigger('click'); await flushPromises()
  const workspaceLabel = wrapper.findAll('fieldset label').find(label => label.text().trim() === 'workspace')
  expect(workspaceLabel).toBeDefined()
  await workspaceLabel!.find('input[type=checkbox]').setValue(true)
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(agent.configure).toHaveBeenCalledWith(expect.objectContaining({ roles: expect.objectContaining({ LOGS: expect.objectContaining({ tools: ['query_logs', 'workspace'] }) }) }))
  wrapper.unmount()
})
