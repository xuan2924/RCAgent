import { api, json } from './client'
export type ApprovalState = 'PENDING' | 'APPROVED' | 'REJECTED' | 'CONSUMED' | 'EXPIRED' | 'INTERRUPTED'
export interface Approval {
  id: string; runId: string; tool: string; parameters: string; fingerprint: string; state: ApprovalState
  requestedAt: string; expiresAt: string; decidedBy: string | null; decidedAt: string | null; consumedAt: string | null
}
export interface ToolPolicy { tools: Record<string, 'AUTO' | 'CONFIRM' | 'DENY'>; approvalSeconds: number }
export const approvals = {
  list: (task: string) => api<Approval[]>(`/tasks/${encodeURIComponent(task)}/approvals`),
  decide: (task: string, id: string, fingerprint: string, approve: boolean) => api<Approval>(`/tasks/${encodeURIComponent(task)}/approvals/${encodeURIComponent(id)}/decision`, json({ fingerprint, approve })),
  policy: () => api<ToolPolicy>('/configuration/tool-policy'),
  configure: (policy: ToolPolicy) => api<ToolPolicy>('/configuration/tool-policy', { ...json(policy), method: 'PUT' }),
}
