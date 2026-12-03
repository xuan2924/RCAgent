import { randomUUID } from 'node:crypto'
import { pathToFileURL } from 'node:url'
import { setTimeout as delay } from 'node:timers/promises'

export const scenarios = Object.freeze([
  'POOL_TIMEOUT', 'DOWNSTREAM_SLOW_CASCADE', 'ERROR_SPIKE_BAD_DEPLOY',
  'CPU_THROTTLE_PRESSURE', 'HEALTHY_NOISE_TRAFFIC',
])
const expected = {
  POOL_TIMEOUT: /connection.{0,30}(pool|acqui|timeout)|连接池|连接获取/i,
  DOWNSTREAM_SLOW_CASCADE: /downstream|mock-inventory|下游|级联/i,
  ERROR_SPIKE_BAD_DEPLOY: /deploy|release|schema|发布|部署|版本|字段/i,
  CPU_THROTTLE_PRESSURE: /cpu|throttl|quota|限流|配额|节流/i,
}
const negated = /(?:已排除|排除|并非|不是|无关|未发现|ruled\s+out|not\s+caused\s+by|excluded)[^。.;；\n]{0,24}/i
function matchesExpected(phase, description) {
  if (typeof description !== 'string') return false
  const pattern = expected[phase]
  const match = pattern.exec(description)
  if (!match) return false
  const prefix = description.slice(Math.max(0, match.index - 24), match.index)
  return !negated.test(prefix)
}
export function settings(env = {}) {
  const local = (value, fallback) => {
    const url = new URL(value ?? fallback)
    if (url.protocol !== 'http:' || !['127.0.0.1', 'localhost'].includes(url.hostname)
        || url.username || url.password || url.pathname !== '/' || url.search || url.hash)
      throw new Error('Only explicitly authorized localhost HTTP origins are allowed')
    return url.origin
  }
  const integer = (key, fallback, min, max) => {
    const value = Number(env[key] ?? fallback)
    if (!Number.isInteger(value) || value < min || value > max) throw new Error(`Invalid ${key}`)
    return value
  }
  return { url: local(env.EVAL_URL, 'http://127.0.0.1:8080'),
    mockUrl: local(env.EVAL_MOCK_URL, 'http://127.0.0.1:8091'),
    sampleSeconds: integer('EVAL_SAMPLE_SECONDS', 30, 10, 600),
    timeoutSeconds: integer('EVAL_TIMEOUT_SECONDS', 600, 30, 1800) }
}
// Smoke telemetry only: keyword hits and reference counts do not establish quality.
export function smokeScore(phase, report, evidence = [], events = [], elapsedMs = 0) {
  if (!scenarios.includes(phase)) throw new Error('Unknown scenario')
  const healthy = phase === 'HEALTHY_NOISE_TRAFFIC'
  const published = report != null
  const causes = report?.causes ?? []
  const references = [...causes, ...(report?.observations ?? []), ...(report?.suspectedSources ?? []), ...(report?.relatedTraces ?? [])]
    .flatMap(item => item.evidenceIds ?? [])
  const strong = new Set(evidence.filter(item => item.hasObservations === true && item.source?.startsWith('CLICKHOUSE_')).map(item => item.id))
  const metrics = events.filter(e => e.type === 'RUN_METRICS').map(e => JSON.parse(e.summary))
  const count = type => events.filter(e => e.type === type).length
  return { phase, published, totalTokens: tokenTotals(metrics), toolErrors: count('TOOL_ERROR'),
    reportOnlyCount: count('REPORT_ONLY'), selfRepairs: count('REPORT_REPAIR_REQUESTED'), rootCauseHit: !healthy && report?.verdict === 'CANDIDATES'
      && causes.some(cause => matchesExpected(phase, cause.description)),
    healthyRefusal: healthy && ['NO_ANOMALY_OBSERVED', 'INSUFFICIENT_EVIDENCE'].includes(report?.verdict) && causes.length === 0,
    references: references.length, strongReferences: references.filter(id => strong.has(id)).length,
    rounds: events.filter(event => event.type === 'MODEL_ROUND').length, elapsedMs }
}
export { smokeScore as score } // Existing callers consume the smoke counters.

// Offline scenario gate: a fault needs focused claims and matching saved observations,
// not just the requested keyword echoed in navigation or an unrelated nonempty result.
export function qualityPass(phase, report, evidence = []) {
  if (!report) return false
  const strong = new Map(evidence.filter(e => e.hasObservations && e.source?.startsWith('CLICKHOUSE_')).map(e => [e.id, e]))
  if (phase === 'HEALTHY_NOISE_TRAFFIC') return report.verdict === 'NO_ANOMALY_OBSERVED' && !report.causes?.length
    && report.observations?.some(obs => obs.evidenceIds?.some(id => strong.has(id))) === true
  if (!expected[phase] || report.verdict !== 'CANDIDATES' || !report.causes?.length) return false
  return report.causes.every(cause => matchesExpected(phase, cause.description)
    && !Object.keys(expected).some(other => other !== phase && matchesExpected(other, cause.description))
    && cause.evidenceIds?.every(id => strong.has(id)) && cause.evidenceIds.some(id => {
      const content = strong.get(id).content
      try {
        const data = JSON.parse(content)
        return matchesExpected(phase, JSON.stringify(data.rows ?? data.patterns ?? data.observations))
      } catch { return false }
    }))
}
function tokenTotals(rows) {
  return Object.fromEntries(['inputTokens', 'outputTokens', 'totalTokens'].map(key => {
    const known = rows.map(row => row[key]).filter(Number.isSafeInteger)
    return [key, known.length ? known.reduce((a, b) => a + b, 0) : null]
  }))
}
const terminal = status => ['COMPLETED', 'FAILED', 'CANCELLED', 'NEEDS_ATTENTION'].includes(status)
export async function cancelAndConfirm(api, taskId) {
  try { await api(`/api/tasks/${taskId}/cancel`, {}) }
  catch (e) { if (e.status !== 409) throw e }
  const view = await api(`/api/tasks/${taskId}`)
  if (!terminal(view.status)) throw new Error('Task cancellation not confirmed')
  return view
}
export function summarize(results) {
  const faults = results.filter(item => item.phase !== 'HEALTHY_NOISE_TRAFFIC')
  const healthy = results.filter(item => item.phase === 'HEALTHY_NOISE_TRAFFIC')
  const sum = key => results.reduce((total, item) => total + item[key], 0)
  const times = results.map(item => item.elapsedMs).sort((a, b) => a - b)
  const percentile = p => times.length ? times[Math.ceil(times.length * p) - 1] : null
  return { qualityPassCount: results.filter(item => item.qualityPass).length, totalTokens: tokenTotals(results.map(item => item.totalTokens)), toolErrors: sum('toolErrors'),
    reportOnlyCount: sum('reportOnlyCount'), selfRepairs: sum('selfRepairs'),
    p50ElapsedMs: percentile(0.50), p95ElapsedMs: percentile(0.95), scenarios: results.length, published: results.filter(item => item.published).length,
    rootCauseHitRate: faults.length ? faults.filter(item => item.rootCauseHit).length / faults.length : null,
    healthyRefusalRate: healthy.length ? healthy.filter(item => item.healthyRefusal).length / healthy.length : null,
    strongReferenceRate: sum('references') ? sum('strongReferences') / sum('references') : null,
    averageRounds: results.length ? sum('rounds') / results.length : null,
    averageElapsedMs: results.length ? sum('elapsedMs') / results.length : null }
}
async function request(url, options = {}) {
  const response = await fetch(url, { ...options, redirect: 'error', signal: AbortSignal.timeout(10000) })
  if (!response.ok) throw Object.assign(new Error(`Evaluation HTTP status ${response.status}`), { status: response.status })
  return response
}
export async function session(config, env) {
  const cookies = new Map()
  const update = response => {
    for (const cookie of response.headers.getSetCookie()) {
      const pair = cookie.split(';')[0], split = pair.indexOf('=')
      cookies.set(pair.slice(0, split), pair.slice(split + 1))
    }
  }
  const cookie = () => [...cookies].map(([key, value]) => `${key}=${value}`).join('; ')
  let response = await request(`${config.url}/api/session/csrf`)
  update(response)
  const csrf = await response.json()
  response = await request(`${config.url}/api/session/login`, { method: 'POST',
    headers: { Cookie: cookie(), [csrf.headerName]: csrf.token, 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ username: env.EVAL_ADMIN_USERNAME ?? 'admin', password: env.EVAL_ADMIN_PASSWORD }) })
  update(response)
  // Spring rotates CSRF/session state at authentication. Do not reuse the pre-login token.
  response = await request(`${config.url}/api/session/csrf`, { headers: { Cookie: cookie() } })
  update(response)
  const current = await response.json()
  return async (path, body) => {
    const response = await request(`${config.url}${path}`, { method: body === undefined ? 'GET' : 'POST',
      headers: { Cookie: cookie(), [current.headerName]: current.token, 'Content-Type': 'application/json' },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }) })
    update(response)
    return response.status === 204 ? null : response.json()
  }
}
export function createEvaluationTask(api, start, end) {
  return api('/api/tasks', { requestId: randomUUID(), service: 'mock-orders', start, end,
    symptom: '检查此窗口是否存在可证实的服务异常；给出有观测证据支撑的候选原因。证据不足时明确拒绝归因。' })
}
export async function runEvaluation(config, env) {
  if (env.EVAL_AUTHORIZED !== 'yes' || !env.EVAL_ADMIN_PASSWORD || !env.MOCK_CONTROL_TOKEN)
    throw new Error('Explicit authorization and environment-only credentials required')
  const api = await session(config, env)
  const mock = async (path, body) => {
    const response = await request(`${config.mockUrl}/api/mock/${path}`, { method: body === undefined ? 'GET' : 'POST',
      headers: { Authorization: `Bearer ${env.MOCK_CONTROL_TOKEN}`, 'Content-Type': 'application/json' },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }) })
    return response.json()
  }
  let state = await mock('state')
  if (state.phase !== 'NORMAL') throw new Error('Evaluation requires initial NORMAL state')
  const change = async phase => {
    const receipt = await mock('phase', { requestId: randomUUID(), expectedEpoch: state.epoch, expectedRevision: state.revision, phase })
    state = receipt.currentState
    if (state.phase !== phase) throw new Error('Mock phase was changed by another operator')
  }
  const results = []
  let taskId, needsCleanup = false
  try {
    for (const phase of scenarios) {
      await change(phase)
      await delay(3000) // keep prior long spans outside the evaluation window
      const start = new Date().toISOString()
      await delay(config.sampleSeconds * 1000)
      const end = new Date().toISOString(), began = performance.now()
      const task = await createEvaluationTask(api, start, end)
      taskId = task.id
      needsCleanup = true
      let view
      while (performance.now() - began < config.timeoutSeconds * 1000) {
        view = await api(`/api/tasks/${taskId}`)
        if (terminal(view.status)) break
        await delay(1000)
      }
      const timedOut = !terminal(view?.status)
      if (timedOut) view = await cancelAndConfirm(api, taskId)
      const elapsedMs = performance.now() - began
      needsCleanup = false
      const publication = await api(`/api/tasks/${taskId}/report`)
      const report = publication.state === 'PUBLISHED' ? publication.report : null
      const evidence = report ? await api(`/api/tasks/${taskId}/evidence?run=${encodeURIComponent(publication.runId)}`) : []
      const events = []
      let after = '0'
      for (let page = 0; page < 100; page++) {
        const batch = await api(`/api/tasks/${taskId}/events?after=${after}`)
        if (!batch.length) break
        events.push(...batch)
        const next = batch.at(-1).id
        if (BigInt(next) <= BigInt(after)) throw new Error('Invalid event cursor')
        after = next
      }
      results.push({ ...smokeScore(phase, report, evidence, events, elapsedMs), qualityPass: qualityPass(phase, report, evidence), taskId, timedOut,
        state: report ? 'PUBLISHED' : view?.status ?? 'TIMEOUT' })
      taskId = undefined
      await change('NORMAL')
    }
  } finally {
    // CAS restoration never overwrites another operator's newer revision. Failures remain visible.
    try { if (needsCleanup) await cancelAndConfirm(api, taskId) }
    finally { if (state.phase !== 'NORMAL') await change('NORMAL') }
  }
  return { results, summary: summarize(results),
    notice: 'Root matching is a bilingual keyword heuristic, not proof of causality. Strong references require saved ClickHouse observations. Rounds count single-agent model calls; in-run approvals do not exist.' }
}
async function main() {
  const config = settings(process.env)
  if (!process.argv.includes('--execute')) {
    console.log(JSON.stringify({ state: 'NOT_RUN', config, scenarios }, null, 2)); return
  }
  console.log(JSON.stringify(await runEvaluation(config, process.env), null, 2))
}
if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) main().catch(() => {
  console.error('Evaluation failed; inspect local task and mock state. Credentials and remote payloads are not printed.')
  process.exitCode = 1
})
