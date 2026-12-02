import type { RecoveryVerification, RecoveryVerdict, RemediationState } from '../api/remediation'

export type RemediationBadgeTone = 'success' | 'danger' | 'warning' | 'info' | 'neutral' | 'default'
export type RecoveryBadgeTone = 'success' | 'danger' | 'warning'

/** One mapping for every remediation state shown in the approval panel. */
export const remediationStateLabels: Record<RemediationState, string> = {
  PENDING: '待审批',
  APPROVED: '已批准待下发',
  REJECTED: '已拒绝',
  EXPIRED: '已过期',
  CONSUMED: '下发中',
  DISPATCHED: '已下发',
  UNCERTAIN: '结果不确定',
  FAILED: '下发失败',
}

export const remediationStateTones: Record<RemediationState, RemediationBadgeTone> = {
  PENDING: 'warning',
  APPROVED: 'info',
  REJECTED: 'danger',
  EXPIRED: 'neutral',
  CONSUMED: 'info',
  DISPATCHED: 'success',
  UNCERTAIN: 'danger',
  FAILED: 'danger',
}

export function remediationStateLabel(state?: string): string {
  return remediationStateLabels[(state ?? '') as RemediationState] ?? state ?? '-'
}

export function remediationStateTone(state?: string): RemediationBadgeTone {
  return remediationStateTones[(state ?? '') as RemediationState] ?? 'default'
}

/** One mapping for the append-only recovery timeline. */
export const recoveryVerdictLabels: Record<RecoveryVerdict, string> = {
  SIMULATED_RECOVERED: '模拟恢复',
  NOT_RECOVERED: '未恢复',
  INSUFFICIENT_DATA: '数据不足',
}

export const recoveryVerdictTones: Record<RecoveryVerdict, RecoveryBadgeTone> = {
  SIMULATED_RECOVERED: 'success',
  NOT_RECOVERED: 'danger',
  INSUFFICIENT_DATA: 'warning',
}

export function recoveryVerdictLabel(verdict?: string): string {
  return recoveryVerdictLabels[(verdict ?? '') as RecoveryVerdict] ?? '未知结论'
}

export function recoveryVerdictTone(verdict?: string): RecoveryBadgeTone | 'neutral' {
  return recoveryVerdictTones[(verdict ?? '') as RecoveryVerdict] ?? 'neutral'
}

/** The backend decides terminality: recovered, exhausted checks, or an unrecoverable verdict. */
export function recoveryIsTerminal(version?: Pick<RecoveryVerification, 'terminal'>): boolean {
  return version?.terminal === true
}

export const RECOVERY_POLL_MILLIS = 5000

export function recoveryPollingInterval(
  versions: Pick<RecoveryVerification, 'terminal'>[],
): number | false {
  return recoveryIsTerminal(versions.at(-1)) ? false : RECOVERY_POLL_MILLIS
}
