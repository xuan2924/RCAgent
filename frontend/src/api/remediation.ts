import { api, json } from './client'
import type { components } from './generated/schema'

/** Generated from the backend OpenAPI contract; do not hand-maintain DTO shapes. */
export type RemediationActionOption = components['schemas']['RemediationActionOption']
export type RemediationCatalog = components['schemas']['RemediationCatalog']
export type RemediationCreateCommand = components['schemas']['RemediationCreateCommand']
export type RemediationDecision = components['schemas']['RemediationDecision']
export type RemediationRequest = components['schemas']['RemediationRequestView']
export type RecoveryVerification = components['schemas']['RecoveryVerificationView']

export type RemediationState = 'PENDING' | 'APPROVED' | 'REJECTED' | 'EXPIRED' | 'CONSUMED' | 'DISPATCHED' | 'UNCERTAIN' | 'FAILED'
export type RecoveryVerdict = 'SIMULATED_RECOVERED' | 'NOT_RECOVERED' | 'INSUFFICIENT_DATA'
export type RemediationParameters = { service?: string; [key: string]: unknown }

function base(task: string) {
  return `/tasks/${encodeURIComponent(task)}/remediation-requests`
}

export const remediation = {
  catalog: (task: string) => api<RemediationCatalog>(`${base(task)}/catalog`),
  list: (task: string) => api<RemediationRequest[]>(base(task)),
  create: (task: string, input: RemediationCreateCommand) => api<RemediationRequest>(base(task), json(input)),
  decide: (task: string, id: string, input: RemediationDecision) =>
    api<RemediationRequest>(`${base(task)}/${encodeURIComponent(id)}/decision`, json(input)),
  dispatch: (task: string, id: string) =>
    api<RemediationRequest>(`${base(task)}/${encodeURIComponent(id)}/dispatch`, { method: 'POST' }),
  verifications: (task: string, id: string) =>
    api<RecoveryVerification[]>(`${base(task)}/${encodeURIComponent(id)}/verifications`),
}
