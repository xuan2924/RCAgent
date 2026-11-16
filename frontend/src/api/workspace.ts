import { api, json } from './client'
export interface WorkspaceOperation { id: string; runId: string; kind: string; path: string; request: string; state: string; cleanupState: string; result: string | null; createdAt: string }
export interface WorkspaceView {
  enabled: boolean; materialsFrozen: boolean
  networkTargets: string[]
  networks: { operationId: string; runId: string; target: string; pinnedIpv4: string; networkName: string; networkId: string | null; proxyName: string; proxyId: string | null; state: string }[]
  materials: { path: string; bytes: number; actor: string; importedAt: string }[]
  operations: WorkspaceOperation[]
  sessions: { runId: string; state: string; expiresAt: string }[]
}
export const workspace = {
  get: (task: string) => api<WorkspaceView>(`/tasks/${encodeURIComponent(task)}/workspace`),
  import: (task: string, path: string, content: string) => api<void>(`/tasks/${encodeURIComponent(task)}/workspace/materials`, json({ path, content, confirmed: true })),
  cleanup: (task: string, run: string) => api<void>(`/tasks/${encodeURIComponent(task)}/workspace/sessions/${encodeURIComponent(run)}/cleanup`, json({ confirmed: true })),
}
export function artifactSnapshot(operation: WorkspaceOperation): { bytes: Uint8Array; truncated: boolean } | null {
  if (operation.kind !== 'READ' || !operation.path.startsWith('artifacts/') || !operation.result) return null
  try {
    const result = JSON.parse(operation.result)
    if (result.termination !== 'EXITED' || result.exitCode !== 0 || result.truncated) return null
    const file = JSON.parse(result.stdout)
    if (file.path !== operation.path || typeof file.base64 !== 'string' || file.base64.length > 5500) return null
    return { bytes: Uint8Array.from(atob(file.base64), character => character.charCodeAt(0)), truncated: file.truncated === true }
  } catch { return null }
}
