import { api, json } from './client'
export interface AgentLimits { rounds: number; toolCalls: number; contextCharacters: number; responseCharacters: number }
export type DiagnosticRole = 'LOGS' | 'METRICS' | 'TRACES'
export interface RoleSettings { prompt: string; tools: string[]; limits: AgentLimits }
export interface AgentSettings { model: string; prompt: string; limits: AgentLimits; roles: Record<DiagnosticRole, RoleSettings> }
export interface ChildExecution {
  id: string; runId: string; role: DiagnosticRole; goal: string
  status: 'RUNNING' | 'COMPLETED' | 'FAILED' | 'INTERRUPTED'
  report: Report | null; failure: string | null; createdAt: string; completedAt: string | null
}
export interface AgentConfiguration { settings: AgentSettings; keyConfigured: boolean }
export interface RunEvent { id: string; runId: string; type: string; summary: string; createdAt: string }
export interface Evidence { id: string; runId: string; source: string; content: string; hasObservations: boolean; createdAt: string }
export interface Recommendation {
  action: string; risk: string; target?: string | null; steps?: string[]; commandExamples?: string[]; preconditions?: string[]; rollback?: string | null
}
export interface Report {
  verdict: 'CANDIDATES' | 'INSUFFICIENT_EVIDENCE'; summary: string; affectedServices: string[]
  causes: { description: string; evidenceIds: string[] }[]
  observations: { description: string; evidenceIds: string[] }[]
  missingData: string[]; uncertainties: string[]; recommendations: Recommendation[]
  suspectedSources?: { service: string; evidenceIds: string[] }[]
  relatedTraces?: { traceId: string; evidenceIds: string[] }[]
}
export interface Recovery {
  attempts: number; recoveries: number; maxAttempts: number; attemptTimeoutSeconds: number
  sourceRun: string | null; adoptedCheckpoint: string | null; replaySafe: boolean; status: string; reason: string | null
}
export const agent = {
  recovery: (id: string) => api<Recovery>(`/tasks/${encodeURIComponent(id)}/recovery`),
  children: (id: string) => api<ChildExecution[]>(`/tasks/${encodeURIComponent(id)}/children`),
  configuration: () => api<AgentConfiguration>('/configuration/agent'),
  configure: (settings: AgentSettings) => api<AgentConfiguration>('/configuration/agent', { ...json(settings), method: 'PUT' }),
  report: (id: string) => api<{ state: 'PUBLISHED' | 'NOT_PUBLISHED'; runId: string | null; report: Report | null }>(`/tasks/${encodeURIComponent(id)}/report`),
  evidence: (id: string, run: string) => api<Evidence[]>(`/tasks/${encodeURIComponent(id)}/evidence?run=${encodeURIComponent(run)}`),
  events: (id: string, after = '0', signal?: AbortSignal) => api<RunEvent[]>(`/tasks/${encodeURIComponent(id)}/events?after=${encodeURIComponent(after)}`, { signal }),
}
export function evidenceNavigation(content: string): { path: string; query: Record<string, string> } | null {
  try {
    const navigation = JSON.parse(content).navigation
    if (!navigation || !['/logs', '/metrics', '/traces', '/evidence'].includes(navigation.path)
      || !navigation.query || typeof navigation.query !== 'object') return null
    const query: Record<string, string> = {}
    for (const key of ['service', 'start', 'end', 'traceId', 'metricName', 'metricKind']) {
      const value = navigation.query[key]
      if (typeof value === 'string' && value.length <= 256) query[key] = value
    }
    if (!query.start || !query.end) return null
    return { path: navigation.path, query }
  } catch { return null }
}
export type StreamState = 'connecting' | 'connected' | 'reconnecting' | 'failed' | 'closed'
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
  return () => { if (!closed) { closed = true; source.close(); state('closed') } }
}
