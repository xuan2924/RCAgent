import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { it, expect, vi, beforeEach } from 'vitest'
import WorkspacePanel from './WorkspacePanel.vue'
import { workspace, artifactSnapshot } from '../api/workspace'

vi.mock('../api/workspace', async importOriginal => ({
  ...await importOriginal<typeof import('../api/workspace')>(),
  workspace: { get: vi.fn(), import: vi.fn(), cleanup: vi.fn() },
}))

beforeEach(() => vi.resetAllMocks())

function render(status = 'COMPLETED') {
  return mount(WorkspacePanel, {
    props: { taskId: 'task', status },
    global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] },
  })
}

it('collapses into a compact single-line bar when disabled with no materials or operations', async () => {
  vi.mocked(workspace.get).mockResolvedValue({
    enabled: false,
    available: false,
    disabledReason: 'WORKSPACE_DISABLED',
    hasMaterials: false,
    hasOperations: false,
    materialsFrozen: false,
    materials: [],
    sessions: [],
    operations: [],
  })
  const wrapper = render()
  await flushPromises()
  expect(wrapper.text()).toContain('工作区未启用')
  expect(wrapper.text()).toContain('network=none')
  expect(wrapper.find('form').exists()).toBe(false)
  wrapper.unmount()
})

it('shows historical read-only archive when disabled with existing materials or operations and disables new import', async () => {
  vi.mocked(workspace.get).mockResolvedValue({
    enabled: false,
    available: false,
    disabledReason: 'WORKSPACE_DISABLED',
    hasMaterials: true,
    hasOperations: true,
    materialsFrozen: false,
    materials: [{ path: 'materials/thread-dump.txt', bytes: 128, actor: 'admin', importedAt: 'now' }],
    sessions: [],
    operations: [{
      id: 'op-read',
      runId: 'run',
      kind: 'READ',
      path: 'materials/thread-dump.txt',
      request: '{"kind":"READ"}',
      state: 'EXITED',
      cleanupState: 'CLEANED',
      result: null,
      createdAt: 'now',
      requiresApproval: false,
    }],
  })
  const wrapper = render()
  await flushPromises()
  expect(wrapper.text()).toContain('工作区已禁用（历史只读归档）')
  expect(wrapper.text()).toContain('materials/thread-dump.txt')
  expect(wrapper.text()).toContain('只读 · 免审批')
  expect(wrapper.find('form').exists()).toBe(false)
  wrapper.unmount()
})

it('supports explicit consent import and distinguishes read-only vs approval-required operations in offline sandbox', async () => {
  vi.mocked(workspace.get).mockResolvedValue({
    enabled: true,
    available: true,
    disabledReason: null,
    hasMaterials: false,
    hasOperations: true,
    materialsFrozen: false,
    materials: [],
    sessions: [],
    operations: [
      {
        id: 'op-list',
        runId: 'run',
        kind: 'LIST',
        path: 'materials',
        request: '{"kind":"LIST"}',
        state: 'EXITED',
        cleanupState: 'CLEANED',
        result: null,
        createdAt: 'now',
        requiresApproval: false,
      },
      {
        id: 'op-shell',
        runId: 'run',
        kind: 'SHELL',
        path: 'artifacts/out.txt',
        request: '{"kind":"SHELL"}',
        state: 'EXITED',
        cleanupState: 'CLEANED',
        result: null,
        createdAt: 'now',
        requiresApproval: true,
      },
    ],
  })
  const wrapper = render('RUNNING')
  await flushPromises()
  expect(wrapper.text()).toContain('严格离线沙箱（network=none）')
  expect(wrapper.text()).toContain('只读 · 免审批')
  expect(wrapper.text()).toContain('写/命令 · 需人工审批')
  expect(wrapper.text()).not.toContain('CONNECT')

  await wrapper.get('form').trigger('submit')
  expect(workspace.import).not.toHaveBeenCalled()
  await wrapper.get('textarea').setValue('data')
  await wrapper.findAll('input[type="checkbox"]')[0]!.setValue(true)
  await wrapper.get('form').trigger('submit')
  await flushPromises()
  expect(workspace.import).toHaveBeenCalledWith('task', 'materials/notes.txt', 'data')
  wrapper.unmount()
})

it('shows read failure and accepts only successful bounded artifact snapshots', async () => {
  vi.mocked(workspace.get).mockRejectedValue(new Error('工作区不可读'))
  const wrapper = render()
  await flushPromises()
  expect(wrapper.text()).toContain('工作区不可读')
  wrapper.unmount()
  const operation = {
    id: 'op',
    runId: 'run',
    kind: 'READ',
    path: 'artifacts/report.txt',
    request: '{}',
    state: 'COMPLETED',
    cleanupState: 'CLEANED',
    createdAt: 'now',
    requiresApproval: false,
    result: JSON.stringify({
      termination: 'EXITED',
      exitCode: 0,
      truncated: false,
      stdout: JSON.stringify({ path: 'artifacts/report.txt', base64: btoa('saved'), truncated: true }),
    }),
  }
  expect(artifactSnapshot(operation)?.truncated).toBe(true)
  expect(new TextDecoder().decode(artifactSnapshot(operation)?.bytes)).toBe('saved')
  expect(artifactSnapshot({ ...operation, path: 'materials/report.txt' })).toBeNull()
})
