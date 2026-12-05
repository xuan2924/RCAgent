import { expect, it, vi } from 'vitest'
import { subscribeRun } from './agent-run'
it('forwards replay for query merging, reconciles reconnects, and ignores deliveries after disposal', () => {
  const source = { readyState: 1, onopen: null as null | (() => void), onerror: null as null | (() => void), addEventListener: vi.fn(), close: vi.fn() }
  const receive = vi.fn(), state = vi.fn(), reconcile = vi.fn()
  const close = subscribeRun('task', receive, state, reconcile, '0', () => source as unknown as EventSource)
  const deliver = source.addEventListener.mock.calls[0]![1] as (event: { data: string }) => void
  const event = { id: '9007199254740993', runId: 'run', type: 'EVIDENCE_SAVED', summary: 'evidence', createdAt: 'now' }
  source.onopen!(); deliver({ data: JSON.stringify(event) }); deliver({ data: JSON.stringify(event) })
  expect(receive).toHaveBeenCalledTimes(2)
  source.onerror!(); expect(state).toHaveBeenLastCalledWith('reconnecting')
  source.onopen!(); expect(reconcile).toHaveBeenCalledTimes(2)
  source.readyState = 2; source.onerror!(); expect(state).toHaveBeenLastCalledWith('failed')
  expect(reconcile).toHaveBeenCalledTimes(3)
  close(); close(); expect(source.close).toHaveBeenCalledTimes(1)
  deliver({ data: JSON.stringify({ ...event, id: '9007199254740994' }) })
  expect(receive).toHaveBeenCalledTimes(2)
})
