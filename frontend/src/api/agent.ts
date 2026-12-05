import { api, json } from './client'
import type { components } from './generated/schema'
export type AgentLimits = components['schemas']['AgentLimits']
export type AgentSettings = components['schemas']['AgentSettings']
export type AgentSettingsView = components['schemas']['AgentSettingsView']
export type RunEvent = components['schemas']['AgentRunEvent']
export type Evidence = components['schemas']['AgentRunEvidence']
export type Recommendation = components['schemas']['Recommendation']
export type Report = components['schemas']['DiagnosticReport']
export type ReportView = components['schemas']['ReportView']
export type TaskAttempts = components['schemas']['TaskAttemptsView']
export const agent = {
  attempts: (id: string, signal?: AbortSignal) => api<TaskAttempts>(`/tasks/${encodeURIComponent(id)}/attempts`, { signal }),
  configuration: (signal?: AbortSignal) => api<AgentSettingsView>('/configuration/agent', { signal }),
  configure: (settings: AgentSettings) => api<AgentSettingsView>('/configuration/agent', { ...json(settings), method: 'PUT' }),
  report: (id: string, signal?: AbortSignal) => api<ReportView>(`/tasks/${encodeURIComponent(id)}/report`, { signal }),
  evidence: (id: string, run: string, signal?: AbortSignal) => api<Evidence[]>(`/tasks/${encodeURIComponent(id)}/evidence?run=${encodeURIComponent(run)}`, { signal }),
  events: (id: string, after = '0', signal?: AbortSignal) => api<RunEvent[]>(`/tasks/${encodeURIComponent(id)}/events?after=${encodeURIComponent(after)}`, { signal }),
}
export type StreamState = 'connecting' | 'connected' | 'reconnecting' | 'failed' | 'closed'
const openSubscriptions = new Set<() => void>()
/** Session expiry: close every open run subscription directly instead of waiting for views to unmount. */
export function closeAllRunSubscriptions() { for (const close of [...openSubscriptions]) close() }
/** Transport only: native EventSource owns Last-Event-ID; the query synchronizer merges replay. */
export function subscribeRun(id: string, receive: (event: RunEvent) => void, state: (state: StreamState) => void,
  reconcile: () => void, after = '0', create = (url: string) => new EventSource(url)) {
  let closed = false, failed = false
  state('connecting')
  const source = create(`/api/tasks/${encodeURIComponent(id)}/stream?after=${encodeURIComponent(after)}`)
  source.onopen = () => { if (!closed && !failed) { state('connected'); reconcile() } }
  source.onerror = () => {
    if (!closed && !failed) {
      failed = source.readyState === 2
      state(source.readyState === 2 ? 'failed' : 'reconnecting')
      if (source.readyState === 2) reconcile()
    }
  }
  source.addEventListener('run-event', raw => {
    if (closed || failed) return
    try {
      const event = JSON.parse((raw as MessageEvent).data) as RunEvent
      if (!/^\d+$/.test(event.id)) return
      if (typeof event.runId !== 'string' || typeof event.type !== 'string' || typeof event.summary !== 'string') return
      receive(event)
    } catch { state('reconnecting'); reconcile() }
  })
  const dispose = () => { if (!closed) { closed = true; openSubscriptions.delete(dispose); source.close(); state('closed') } }
  openSubscriptions.add(dispose)
  return dispose
}
