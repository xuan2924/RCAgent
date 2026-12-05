import { afterEach, describe, expect, it, vi } from 'vitest'
import { reportFeedback } from './report-feedback'

afterEach(() => vi.unstubAllGlobals())

const view = {
  id: 'f1', runId: 'run-1', taskId: 'task-1', accurate: true,
  actualRootCause: '连接池配置遗漏', note: '已确认',
  submittedBy: 'operator', submittedAt: '2026-12-03T01:00:00Z', updatedAt: '2026-12-03T01:00:00Z',
}

function stubFetch(body: unknown) {
  const calls: { url: string; init: RequestInit }[] = []
  vi.stubGlobal('fetch', vi.fn(async (url: string, init: RequestInit = {}) => {
    calls.push({ url, init })
    if (url === '/api/session/csrf') return new Response(JSON.stringify({ headerName: 'X-CSRF-TOKEN', token: 'tok' }), { status: 200 })
    return new Response(JSON.stringify(body), { status: 200 })
  }))
  return calls
}

describe('report feedback api', () => {
  it('lists feedback for the task report', async () => {
    const calls = stubFetch([view])

    expect(await reportFeedback.list('task/1')).toEqual([view])
    expect(calls[0]!.url).toBe('/api/tasks/task%2F1/report/feedback')
  })

  it('submits accuracy feedback as JSON with the CSRF header', async () => {
    const calls = stubFetch(view)

    expect(await reportFeedback.submit('task-1', { accurate: true, actualRootCause: '连接池配置遗漏' })).toEqual(view)

    const write = calls.find(call => call.init.method === 'POST')!
    expect(write.url).toBe('/api/tasks/task-1/report/feedback')
    expect(new Headers(write.init.headers).get('X-CSRF-TOKEN')).toBe('tok')
    expect(new Headers(write.init.headers).get('Content-Type')).toBe('application/json')
    expect(JSON.parse(write.init.body as string)).toEqual({ accurate: true, actualRootCause: '连接池配置遗漏' })
  })
})
