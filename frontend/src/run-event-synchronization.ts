import { isTaskActive } from './api/tasks'
import { computed, reactive, ref, watch } from 'vue'
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { agent, subscribeRun, type RunEvent, type StreamState } from './api/agent'

const historyLimit = 2000
const connectedTasks = reactive(new Set<string>())
/** True while the task's SSE stream is connected; its events invalidate the queries, so pollers stand down. */
export function streamConnected(taskId: string) { return connectedTasks.has(taskId) }
function mergeEvents(previous: RunEvent[] = [], incoming: RunEvent[] = []) {
  const byId = new Map<string, RunEvent>()
  // Events are immutable. A delayed history response cannot replace an observed event.
  for (const event of [...previous, ...incoming]) {
    if (/^\d+$/.test(event.id) && !byId.has(event.id)) byId.set(event.id, event)
  }
  return [...byId.values()].sort((a, b) => BigInt(a.id) < BigInt(b.id) ? -1 : BigInt(a.id) > BigInt(b.id) ? 1 : 0).slice(-historyLimit)
}

/** Vue Query is the only event store; this owns transport lifetime and reconciliation. */
export function useRunEventSynchronization(taskId: () => string, status: () => string) {
  const client = useQueryClient()
  const state = ref<StreamState>('closed'), retry = ref(0)
  const active = computed(() => isTaskActive(status()))
  const events = useQuery({
    queryKey: ['run-events', taskId],
    structuralSharing: (previous, incoming) => mergeEvents(previous as RunEvent[] | undefined, incoming as RunEvent[]),
    queryFn: async ({ queryKey, signal }) => {
      const id = queryKey[1] as string
      let result: RunEvent[] = [], cursor = '0'
      for (let page = 0; page < 20; page++) {
        const batch = await agent.events(id, cursor, signal)
        result = mergeEvents(result, batch)
        if (batch.length < 100) break
        const next = result.at(-1)?.id ?? cursor
        if (BigInt(next) <= BigInt(cursor)) break
        cursor = next
      }
      return result
    },
  })
  function invalidate(id: string, keys: string[]) {
    for (const key of keys) void client.invalidateQueries({ queryKey: key === 'tasks' ? [key] : [key, id] })
  }
  watch([taskId, active, retry], ([id, running], _, cleanup) => {
    let disposed = false
    const reconcile = () => {
      if (!disposed) invalidate(id, ['run-events', 'report', 'child-executions', 'run-evidence', 'approvals', 'task', 'tasks', 'recovery'])
    }
    if (!running) { state.value = 'closed'; connectedTasks.delete(id); reconcile(); return }
    if (typeof EventSource === 'undefined') return
    const cursor = client.getQueryData<RunEvent[]>(['run-events', id])?.at(-1)?.id ?? '0'
    const close = subscribeRun(id, event => {
      if (disposed) return
      const key = ['run-events', id]
      const previous = client.getQueryData<RunEvent[]>(key)
      if (previous?.some(item => item.id === event.id)) return
      client.setQueryData(key, mergeEvents(previous, [event]))
      if (event.type === 'EVIDENCE_SAVED') invalidate(id, ['run-evidence'])
      if (event.type === 'REPORT_DRAFT') invalidate(id, ['report'])
      if (event.type.startsWith('CHILD_')) invalidate(id, ['child-executions'])
      if (event.type.startsWith('APPROVAL_')) invalidate(id, ['approvals'])
      // Event summaries never determine task status or report publication.
      invalidate(id, ['task', 'tasks', 'recovery'])
    }, value => {
      if (disposed) return
      state.value = value
      if (value === 'connected') connectedTasks.add(id)
      else connectedTasks.delete(id)
    }, reconcile, cursor)
    cleanup(() => { disposed = true; connectedTasks.delete(id); close() })
  }, { immediate: true })
  return { events, state, reconnect: () => { retry.value++ } }
}
