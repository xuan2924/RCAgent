import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { expect, it, vi } from 'vitest'
import { remediation, type RecoveryVerification } from '../../api/remediation'
import RecoveryVerificationTimeline from './RecoveryVerificationTimeline.vue'

vi.mock('../../api/remediation', () => ({ remediation: { verifications: vi.fn() } }))

function version(overrides: Partial<RecoveryVerification> = {}): RecoveryVerification {
  return {
    requestId: 'req-1',
    version: 1,
    taskId: 'task',
    ruleKey: 'baseline-health-v1',
    windowStart: '2026-12-03T00:00:00Z',
    windowEnd: '2026-12-03T00:01:00Z',
    verdict: 'NOT_RECOVERED',
    reason: 'RULE_NOT_MET:downstream-duration',
    observations: { rules: [{ key: 'downstream-duration', status: 'NOT_MET' }] },
    checkedAt: '2026-12-03T00:01:01Z',
    terminal: false,
    ...overrides,
  }
}

function render() {
  return mount(RecoveryVerificationTimeline, {
    props: { taskId: 'task', requestId: 'req-1' },
    global: {
      plugins: [
        [VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }],
      ],
    },
  })
}

it('shows every appended version and its verdict in order', async () => {
  vi.mocked(remediation.verifications).mockResolvedValue([
    version(),
    version({ version: 2, verdict: 'SIMULATED_RECOVERED', reason: 'ALL_RULES_MET', checkedAt: '2026-12-03T00:02:01Z' }),
  ])
  const wrapper = render()
  await flushPromises()

  expect(remediation.verifications).toHaveBeenCalledExactlyOnceWith('task', 'req-1')
  expect(wrapper.text()).toContain('第 1 次校验')
  expect(wrapper.text()).toContain('未恢复')
  expect(wrapper.text()).toContain('RULE_NOT_MET:downstream-duration')
  expect(wrapper.text()).toContain('第 2 次校验')
  expect(wrapper.text()).toContain('模拟恢复')
  expect(wrapper.text()).toContain('ALL_RULES_MET')
  expect(wrapper.text()).toContain('baseline-health-v1')
  expect(wrapper.text()).toContain('回执本身不构成恢复证据')
  wrapper.unmount()
})

it('an insufficient-data version is never labelled as recovered', async () => {
  vi.mocked(remediation.verifications).mockResolvedValue([
    version({ verdict: 'INSUFFICIENT_DATA', reason: 'INGESTION_LAGGING' }),
  ])
  const wrapper = render()
  await flushPromises()

  expect(wrapper.text()).toContain('数据不足')
  expect(wrapper.text()).toContain('INGESTION_LAGGING')
  expect(wrapper.text()).not.toContain('模拟恢复')
  wrapper.unmount()
})

it('shows an explicit waiting state before the first re-check is appended', async () => {
  vi.mocked(remediation.verifications).mockResolvedValue([])
  const wrapper = render()
  await flushPromises()

  expect(wrapper.text()).toContain('暂无恢复校验记录')
  wrapper.unmount()
})

it('an unreadable verdict is displayed as unknown rather than healthy', async () => {
  vi.mocked(remediation.verifications).mockResolvedValue([version({ verdict: 'FUTURE_VERDICT' })])
  const wrapper = render()
  await flushPromises()

  expect(wrapper.text()).toContain('未知结论')
  expect(wrapper.text()).toContain('FUTURE_VERDICT')
  expect(wrapper.text()).not.toContain('模拟恢复')
  wrapper.unmount()
})

it('a failed history read is retryable without inventing versions', async () => {
  vi.mocked(remediation.verifications).mockRejectedValueOnce(new Error('校验历史不可读'))
  const wrapper = render()
  await flushPromises()

  expect(wrapper.text()).toContain('校验历史不可读')
  expect(wrapper.findAll('button').some(button => button.text() === '重试')).toBe(true)
  wrapper.unmount()
})
