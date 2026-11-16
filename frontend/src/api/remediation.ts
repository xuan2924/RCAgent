import { api, json } from './client'
export interface MockState { epoch: string; revision: number; phase: 'NORMAL' | 'POOL_TIMEOUT'; changedAt: string }
export interface RemediationCatalog { configured: boolean; eligible: boolean; runId: string | null; action: 'RESTORE_MOCK_OUTPUT'; target: string; source: MockState | null; note: string }
export interface RemediationConfirmation { requestId: string; runId: string; sourceEpoch: string; expectedRevision: number; confirmed: boolean }
export interface RemediationAction { id: string; runId: string; action: string; target: string; sourceEpoch: string; expectedRevision: number; state: 'EXECUTING' | 'APPLIED' | 'REJECTED' | 'UNCERTAIN'; actor: string; confirmedAt: string; completedAt: string | null; receipt: string | null; failure: string | null }
export interface Verification {
  actionId: string; sourceEpoch: string; revision: number; start: string; end: string; evaluateAfter: string
  criteria: string; state: 'WAITING' | 'CHECKING' | 'COMPLETE'; verdict: 'SIMULATED_RECOVERED' | 'NOT_RECOVERED' | 'INSUFFICIENT_DATA' | null
  reason: string | null; observations: string | null; checkedAt: string | null
}
export const verification = { list: (task: string) => api<Verification[]>(`/tasks/${encodeURIComponent(task)}/verifications`) }
export const remediation = {
  catalog: (task: string) => api<RemediationCatalog>(`/tasks/${encodeURIComponent(task)}/remediations/catalog`),
  list: (task: string) => api<RemediationAction[]>(`/tasks/${encodeURIComponent(task)}/remediations`),
  restore: (task: string, input: RemediationConfirmation) => api<RemediationAction>(`/tasks/${encodeURIComponent(task)}/remediations/restore-mock`, json(input)),
}
