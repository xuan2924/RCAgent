import { expect, it } from 'vitest'
import type { RecoveryVerification, RecoveryVerdict } from '../api/remediation'
import {
  RECOVERY_POLL_MILLIS,
  recoveryPollingInterval,
  recoveryVerdictLabel,
  recoveryVerdictTone,
  remediationStateLabel,
  remediationStateTone,
} from './remediation'

function version(verdict: RecoveryVerdict, terminal: boolean): RecoveryVerification {
  return {
    requestId: 'req-1',
    version: 1,
    taskId: 'task',
    ruleKey: 'baseline-health-v1',
    windowStart: '2026-12-03T00:00:00Z',
    windowEnd: '2026-12-03T00:01:00Z',
    verdict,
    reason: 'reason',
    observations: {},
    checkedAt: '2026-12-03T00:01:01Z',
    terminal,
  }
}

it('stops polling for every terminal verdict, not only simulated recovery', () => {
  expect(recoveryPollingInterval([])).toBe(RECOVERY_POLL_MILLIS)
  expect(recoveryPollingInterval([version('SIMULATED_RECOVERED', true)])).toBe(false)
  expect(recoveryPollingInterval([version('NOT_RECOVERED', true)])).toBe(false)
  expect(recoveryPollingInterval([version('INSUFFICIENT_DATA', true)])).toBe(false)
  expect(recoveryPollingInterval([version('NOT_RECOVERED', false)])).toBe(RECOVERY_POLL_MILLIS)
  expect(
    recoveryPollingInterval([version('NOT_RECOVERED', false), version('INSUFFICIENT_DATA', true)]),
  ).toBe(false)
})

it('maps remediation and recovery labels and tones from one module', () => {
  expect(remediationStateLabel('PENDING')).toBe('待审批')
  expect(remediationStateTone('PENDING')).toBe('warning')
  expect(remediationStateTone('FUTURE_STATE')).toBe('default')
  expect(recoveryVerdictLabel('NOT_RECOVERED')).toBe('未恢复')
  expect(recoveryVerdictTone('INSUFFICIENT_DATA')).toBe('warning')
  expect(recoveryVerdictLabel('FUTURE_VERDICT')).toBe('未知结论')
  expect(recoveryVerdictTone('FUTURE_VERDICT')).toBe('neutral')
})
