import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { it, expect, vi } from 'vitest'
import WorkspacePanel from './WorkspacePanel.vue'
import { workspace, artifactSnapshot } from '../api/workspace'
vi.mock('../api/workspace', async importOriginal => ({ ...await importOriginal<typeof import('../api/workspace')>(), workspace: { get: vi.fn(), import: vi.fn(), cleanup: vi.fn() } }))
function render() { return mount(WorkspacePanel, { props: { taskId: 'task', status: 'COMPLETED' }, global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } }) }
it('shows disabled capability and explicit consent for material import', async () => {
  vi.mocked(workspace.get).mockResolvedValue({ enabled: false, materialsFrozen: false, materials: [], sessions: [], operations: [], networkTargets: [], networks: [] })
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('部署未启用工作区执行'); expect(wrapper.text()).toContain('暂无已执行工作区操作')
  await wrapper.get('form').trigger('submit'); expect(workspace.import).not.toHaveBeenCalled()
  await wrapper.get('textarea').setValue('data')
  await wrapper.findAll('input[type="checkbox"]')[0]!.setValue(true)
  await wrapper.get('form').trigger('submit'); await flushPromises()
  expect(workspace.import).toHaveBeenCalledWith('task', 'materials/notes.txt', 'data'); wrapper.unmount()
})
it('distinguishes deployment targets from approval and displays pending network identity', async () => {
  vi.mocked(workspace.get).mockResolvedValue({ enabled: true, materialsFrozen: true, materials: [], sessions: [], operations: [], networkTargets: ['docs.example.org:443'], networks: [{ operationId: 'op', runId: 'run', target: 'docs.example.org:443', pinnedIpv4: '8.8.8.8', networkName: 'net', networkId: 'network-id', proxyName: 'proxy', proxyId: null, state: 'CLEANUP_PENDING' }] })
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('白名单不是执行授权'); expect(wrapper.text()).toContain('docs.example.org:443')
  expect(wrapper.text()).toContain('CLEANUP_PENDING'); expect(wrapper.text()).toContain('创建回执未绑定')
  expect(wrapper.text()).not.toContain('undefined'); wrapper.unmount()
})
it('shows read failure and accepts only successful bounded artifact snapshots', async () => {
  vi.mocked(workspace.get).mockRejectedValue(new Error('工作区不可读'))
  const wrapper = render(); await flushPromises(); expect(wrapper.text()).toContain('工作区不可读'); wrapper.unmount()
  const operation = { id: 'op', runId: 'run', kind: 'READ', path: 'artifacts/report.txt', request: '{}', state: 'COMPLETED', cleanupState: 'CLEANED', createdAt: 'now', result: JSON.stringify({ termination: 'EXITED', exitCode: 0, truncated: false, stdout: JSON.stringify({ path: 'artifacts/report.txt', base64: btoa('saved'), truncated: true }) }) }
  expect(artifactSnapshot(operation)?.truncated).toBe(true)
  expect(new TextDecoder().decode(artifactSnapshot(operation)?.bytes)).toBe('saved')
  expect(artifactSnapshot({ ...operation, path: 'materials/report.txt' })).toBeNull()
})
