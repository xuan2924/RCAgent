import { api, json } from './client'
export interface AgentLimits { rounds: number; toolCalls: number; contextCharacters: number; responseCharacters: number }
export interface AgentSettings { model: string; prompt: string; limits: AgentLimits }
export interface AgentConfiguration { settings: AgentSettings; keyConfigured: boolean }
export interface RunEvent { id: string; runId: string; type: string; summary: string; createdAt: string }
export interface Evidence { id: string; runId: string; source: string; content: string; hasObservations: boolean; createdAt: string }
export interface Report {
  verdict: 'CANDIDATES' | 'INSUFFICIENT_EVIDENCE'; summary: string; affectedServices: string[]
  causes: { description: string; evidenceIds: string[] }[]
  observations: { description: string; evidenceIds: string[] }[]
  missingData: string[]; uncertainties: string[]; recommendations: { action: string; risk: string }[]
}
export const agent = {
  configuration: () => api<AgentConfiguration>('/configuration/agent'),
  configure: (settings: AgentSettings) => api<AgentConfiguration>('/configuration/agent', { ...json(settings), method: 'PUT' }),
  report: (id: string) => api<{ state: 'PUBLISHED' | 'NOT_PUBLISHED'; runId: string | null; report: Report | null }>(`/tasks/${encodeURIComponent(id)}/report`),
  evidence: (id: string, run: string) => api<Evidence[]>(`/tasks/${encodeURIComponent(id)}/evidence?run=${encodeURIComponent(run)}`),
  events: (id: string, after = '0') => api<RunEvent[]>(`/tasks/${encodeURIComponent(id)}/events?after=${encodeURIComponent(after)}`),
}
export type StreamState = 'connecting' | 'connected' | 'reconnecting' | 'failed' | 'closed'
/** Native EventSource handles Last-Event-ID replay. Duplicate deliveries are normal. */
export function subscribeRun(id: string, receive: (event: RunEvent) => void, state: (state: StreamState) => void,
  reconcile: () => void, after = '0', create = (url: string) => new EventSource(url)) {
  let cursor = BigInt(after), closed = false
  state('connecting')
  const source = create(`/api/tasks/${encodeURIComponent(id)}/stream?after=${encodeURIComponent(after)}`)
  source.onopen = () => { if (!closed) { state('connected'); reconcile() } }
  source.onerror = () => {
    if (!closed) {
      state(source.readyState === 2 ? 'failed' : 'reconnecting')
      if (source.readyState === 2) reconcile()
    }
  }
  source.addEventListener('run-event', raw => {
    if (closed) return
    try {
      const event = JSON.parse((raw as MessageEvent).data) as RunEvent
      if (!/^\d+$/.test(event.id) || BigInt(event.id) <= cursor) return
      if (typeof event.runId !== 'string' || typeof event.type !== 'string' || typeof event.summary !== 'string') return
      cursor = BigInt(event.id); receive(event)
    } catch { state('reconnecting'); reconcile() }
  })
  return () => { if (!closed) { closed = true; source.close(); state('closed') } }
}
