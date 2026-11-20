// Contestant input consists of ONE returned object, not this registry or its id.
import { randomInt } from 'node:crypto'
const service = 'mock-orders', instance = 'mock-orders-1'
const traceId = 'ac1334b8dd2f4040a6b240f0ce99192c', spanId = 'ac1334b8dd2f4040'
const log = { service, instance, offsetMs: 4500, eventId: '18bc9912-49ad-483f-9845-421c3de44dc0', severity: 'ERROR', message: '504 Gateway Timeout: exceeded 2500ms processing deadline', traceId, spanId }
const root = { service, instance, traceId, spanId, parentSpanId: '', offsetMs: 1900, durationMs: 2600, kind: 'SERVER', name: 'POST /orders', status: 'ERROR', statusMessage: '504', attributes: {} }
const span = { ...root, spanId: 'c39147aabbdd1244', parentSpanId: spanId, offsetMs: 1920, durationMs: 2500, kind: 'CLIENT', statusMessage: '' }
const pool = { ...span, name: 'connection.acquire', attributes: { 'db.client.connection.pool.name': 'orders-main' } }
const http = { ...span, name: 'HTTP mock-inventory', attributes: { 'server.address': 'mock-inventory' } }
const waiters = { service, instance, offsetMs: 4000, eventId: 'a65fa871-b324-4861-ad16-881115571a1b', name: 'db.client.connection.pending_requests', kind: 'GAUGE', unit: '1', labels: {}, value: 12 }
const slowCall = { ...log, eventId: 'a65fa871-b324-4861-ad16-881115571a1b', spanId: span.spanId, message: 'HTTP client mock-inventory response latency 2500 ms' }
function view(logs = [], metrics = [], spans = []) {
  return { task: { service, symptom: 'Determine what the observations support.' }, window: { startOffsetMs: 0, endOffsetMs: 10000 }, logs: [log, ...logs], metrics, spans: [root, ...spans] }
}
const cases = new Map([
  ['a187', view([], [], [http])], ['b294', view()], ['a301', view([], [waiters], [pool])],
  ['c438', view([slowCall], [], [http])], ['e594', view([], [], [pool])], ['c613', view()],
])
export function caseIds() { return [...cases.keys()] }
export function bundleFor(id) { if (!cases.has(id)) throw new Error('Unknown case'); return structuredClone(cases.get(id)) }
export function shuffledIds(ids = caseIds(), draw = randomInt) {
  const result = [...ids]
  for (let i = result.length - 1; i > 0; i--) { const j = draw(i + 1); [result[i], result[j]] = [result[j], result[i]] }
  return result
}
