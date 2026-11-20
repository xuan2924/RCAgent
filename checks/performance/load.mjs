import { randomUUID } from 'node:crypto'
import { mkdir, readFile, writeFile } from 'node:fs/promises'
import { pathToFileURL } from 'node:url'
import { setTimeout as delay } from 'node:timers/promises'

export function settings(env) {
  const integer = (name, fallback, min, max) => {
    const value = Number(env[name] ?? fallback)
    if (!Number.isInteger(value) || value < min || value > max) throw new Error(`Invalid ${name}`)
    return value
  }
  const run = env.PERF_RUN
  if (!/^[a-z0-9][a-z0-9-]{2,31}$/.test(run ?? '')) throw new Error('PERF_RUN must be a unique 3–32 character run identifier')
  const url = new URL(env.PERF_URL ?? 'http://127.0.0.1:18080')
  if (url.protocol !== 'http:' || !['127.0.0.1', 'localhost'].includes(url.hostname) || Number(url.port) < 18080
      || url.username || url.password || url.pathname !== '/' || url.search || url.hash) throw new Error('Use a dedicated localhost port >=18080 without credentials in URL')
  const config = { run, project: `rcagent-perf-${run}`, url: url.origin, service: `perf-${run}`,
    durationSeconds: integer('PERF_DURATION_SECONDS', 120, 1, 3600),
    batchSize: integer('PERF_BATCH_SIZE', 100, 1, 500),
    ingestRps: integer('PERF_INGEST_RPS', 10, 0, 1000),
    queryRps: integer('PERF_QUERY_RPS', 1, 0, 100),
    ingestConcurrency: integer('PERF_INGEST_CONCURRENCY', 4, 1, 64),
    queryConcurrency: integer('PERF_QUERY_CONCURRENCY', 2, 1, 32) }
  if (!config.ingestRps && !config.queryRps) throw new Error('At least one load rate must be positive')
  return config
}
const buckets = [1, 5, 10, 25, 50, 100, 250, 500, 1000, 2000, 5000, 10000, 30000, Infinity]
export function statistics() { return { scheduled: 0, skipped: 0, attempted: 0, succeeded: 0, failed: 0, uncertain: 0, acceptedRows: 0,
  emptyQueries: 0, statuses: {}, latencyBuckets: buckets.map(() => 0) } }
export function observe(stats, millis) { stats.latencyBuckets[buckets.findIndex(bound => millis <= bound)]++ }
export function percentileUpperBound(stats, fraction) {
  const total = stats.latencyBuckets.reduce((sum, count) => sum + count, 0)
  if (!total) return null
  const rank = Math.ceil(total * fraction)
  let cumulative = 0
  for (let i = 0; i < buckets.length; i++) {
    cumulative += stats.latencyBuckets[i]
    if (cumulative >= rank) return Number.isFinite(buckets[i]) ? buckets[i] : '>30000'
  }
}
export function batch(config, timestamp = new Date().toISOString()) {
  return Array.from({ length: config.batchSize }, () => ({ eventId: randomUUID(), timestamp, service: config.service,
    instance: 'performance-source', severity: 'INFO', message: 'Synthetic throughput measurement; not a fault scenario', traceId: null, spanId: null }))
}
async function request(url, options = {}) {
  return fetch(url, { ...options, redirect: 'error', signal: AbortSignal.timeout(10000) })
}
async function login(config, env) {
  const csrf = await request(`${config.url}/api/session/csrf`)
  if (!csrf.ok) throw new Error('Could not obtain performance session')
  const token = await csrf.json()
  const cookies = csrf.headers.getSetCookie().map(value => value.split(';')[0]).join('; ')
  const response = await request(`${config.url}/api/session/login`, { method: 'POST',
    headers: { Cookie: cookies, [token.headerName]: token.token, 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ username: env.PERF_ADMIN_USERNAME ?? 'admin', password: env.PERF_ADMIN_PASSWORD ?? '' }) })
  if (response.status !== 204) throw new Error('Performance administrator login failed')
  await response.arrayBuffer()
  return response.headers.getSetCookie().map(value => value.split(';')[0]).join('; ') || cookies
}
export async function runLoad(config, env) {
  if (env.PERF_AUTHORIZED !== 'yes' || env.PERF_PROJECT !== config.project) throw new Error('Explicit authorization and matching isolated PERF_PROJECT required')
  const marker = (await readFile(new URL(`./.runs/${config.run}`, import.meta.url), 'utf8')).trim().split('\n')
  if (marker[0] !== config.project || marker[1] !== new URL(config.url).port) throw new Error('Isolated run marker or port mismatch')
  if (config.ingestRps && !env.INGESTION_TOKEN) throw new Error('INGESTION_TOKEN required')
  if (config.queryRps && !env.PERF_ADMIN_PASSWORD) throw new Error('PERF_ADMIN_PASSWORD required for query load')
  const cookie = config.queryRps ? await login(config, env) : ''
  const ingest = statistics(), query = statistics()
  const startedAt = new Date().toISOString(), started = performance.now(), deadline = started + config.durationSeconds * 1000
  const windowStart = new Date(Date.now() - 60000).toISOString()
  async function operation(kind, stats) {
    const began = performance.now(); stats.attempted++
    try {
      const response = kind === 'ingest' ? await request(`${config.url}/api/ingest/logs`, { method: 'POST',
        headers: { Authorization: `Bearer ${env.INGESTION_TOKEN}`, 'Content-Type': 'application/json' }, body: JSON.stringify(batch(config)) }) :
        await request(`${config.url}/api/logs?${new URLSearchParams({ service: config.service, start: windowStart,
          end: new Date().toISOString(), limit: '200', offset: '0' })}`, { headers: { Cookie: cookie } })
      stats.statuses[response.status] = (stats.statuses[response.status] ?? 0) + 1
      if (!response.ok) { await response.arrayBuffer(); stats.failed++; if (kind === 'ingest' && response.status >= 500) stats.uncertain++; return }
      const result = await response.json()
      if (kind === 'ingest') {
        if (response.status !== 202 || result.accepted !== config.batchSize || result.state !== 'KAFKA_ACCEPTED') { stats.failed++; stats.uncertain++; return }
        stats.acceptedRows += result.accepted
      } else {
        if (!Array.isArray(result.rows) || !['READY', 'NO_DATA'].includes(result.state)) { stats.failed++; return }
        if (!result.rows.length) stats.emptyQueries++
      }
      stats.succeeded++
    } catch { stats.failed++; if (kind === 'ingest') stats.uncertain++ }
    finally { observe(stats, performance.now() - began) }
  }
  await Promise.all([openLane(config.ingestRps, config.ingestConcurrency, ingest, started, deadline, () => operation('ingest', ingest)), openLane(config.queryRps, config.queryConcurrency, query, started, deadline, () => operation('query', query))])
  const elapsedSeconds = (performance.now() - started) / 1000
  for (const stats of [ingest, query]) {
    stats.latencyP50UpperBoundMs = percentileUpperBound(stats, 0.5)
    stats.latencyP95UpperBoundMs = percentileUpperBound(stats, 0.95)
    stats.latencyP99UpperBoundMs = percentileUpperBound(stats, 0.99)
  }
  return { state: 'MEASURED_HTTP_ONLY', startedAt, endedAt: new Date().toISOString(), nodeVersion: process.version,
    config, elapsedSeconds, dispatchSeconds: config.durationSeconds, ingest, query,
    acceptedRowsPerElapsedSecond: ingest.acceptedRows / elapsedSeconds,
    notice: 'Kafka acceptance only, not ClickHouse persistence throughput. Query emptiness is not health. Histogram quantiles are upper bounds; failures included. Drain time is included. No automatic retries of uncertain requests.' }
}
export async function openLane(rate, concurrency, stats, started, deadline, operation) {
    if (!rate) return
    const pending = new Set()
    let next = started
    while (performance.now() < deadline) {
      const now = performance.now()
      if (now < next) { await delay(Math.min(next - now, 100)); continue }
      // Missed slots are discarded, not replayed as a misleading catch-up burst.
      const due = Math.floor((now - next) / (1000 / rate)) + 1
      next += due * 1000 / rate
      stats.scheduled += due; stats.skipped += due - 1
      if (pending.size >= concurrency) { stats.skipped++; continue }
      const work = operation().finally(() => pending.delete(work)); pending.add(work)
    }
    await Promise.all(pending)
}
async function main() {
  const config = settings(process.env)
  if (!process.argv.includes('--execute')) { console.log(JSON.stringify({ state: 'NOT_RUN', config, notice: 'Dry configuration only; no network calls' }, null, 2)); return }
  const result = await runLoad(config, process.env)
  const directory = new URL('./results/', import.meta.url)
  await mkdir(directory, { recursive: true })
  await writeFile(new URL(`performance-${config.run}.json`, directory), JSON.stringify(result, null, 2), { flag: 'wx', mode: 0o600 })
  console.log(`Recorded checks/performance/results/performance-${config.run}.json; credentials are not included`)
}
if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) main().catch(error => {
  // Only our controlled errors are displayed; fetch errors can contain URLs/headers.
  console.error('Performance execution failed; check isolated environment and authorization. No credentials or raw remote error are printed.')
  process.exitCode = 1
})
