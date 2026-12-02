import { api, json } from './client'
import type { components } from './generated/schema'

/** Generated from the backend OpenAPI contract; do not hand-maintain DTO shapes. */
export type RemediationActionOption = components['schemas']['RemediationActionOption']
export type RemediationCatalog = components['schemas']['RemediationCatalog']
export type RemediationCreateCommand = components['schemas']['RemediationCreateCommand']
export type RemediationDecision = components['schemas']['RemediationDecision']
export type RemediationRequest = components['schemas']['RemediationRequestView']
export type RecoveryVerification = components['schemas']['RecoveryVerificationView']

export type RemediationState = RemediationRequest['state']
export type RecoveryVerdict = 'SIMULATED_RECOVERED' | 'NOT_RECOVERED' | 'INSUFFICIENT_DATA'

function base(task: string) {
  return `/tasks/${encodeURIComponent(task)}/remediation-requests`
}

export const remediation = {
  catalog: (task: string, signal?: AbortSignal) => api<RemediationCatalog>(`${base(task)}/catalog`, { signal }),
  list: (task: string, signal?: AbortSignal) => api<RemediationRequest[]>(base(task), { signal }),
  create: (task: string, input: RemediationCreateCommand) => api<RemediationRequest>(base(task), json(input)),
  decide: (task: string, id: string, input: RemediationDecision) =>
    api<RemediationRequest>(`${base(task)}/${encodeURIComponent(id)}/decision`, json(input)),
  dispatch: (task: string, id: string) =>
    api<RemediationRequest>(`${base(task)}/${encodeURIComponent(id)}/dispatch`, { method: 'POST' }),
  verifications: (task: string, id: string) =>
    api<RecoveryVerification[]>(`${base(task)}/${encodeURIComponent(id)}/verifications`),
}
