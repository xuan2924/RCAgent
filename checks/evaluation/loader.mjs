import { createHash } from 'node:crypto'

const tables = ['logs', 'metrics', 'spans']
const forbidden = /mock[._-](?:scenario[._-])?(?:revision|epoch)|mock-source-runtime|jvm[._-]|POOL_TIMEOUT|DOWNSTREAM_SLOW_CASCADE|ERROR_SPIKE_BAD_DEPLOY|CPU_THROTTLE_PRESSURE|HEALTHY_NOISE_TRAFFIC|shared_symptom_only|restored_single_signal/i
export function validateNoLeakage(bundle) {
  if (forbidden.test(JSON.stringify(bundle))) throw new Error('Scenario metadata or runtime noise in contestant input')
  if (Object.keys(bundle).some(k => !['task','window',...tables].includes(k)) || Object.keys(bundle.task).some(k => !['service','symptom'].includes(k))) throw new Error('Unexpected contestant metadata')
  for (const span of bundle.spans) {
    if (Object.hasOwn(span.attributes, 'db.client.connection.pool.name') && span.name !== 'connection.acquire') throw new Error('Spurious pool attribute')
    if (/^HTTP mock-inventory$|^connection\.acquire$/.test(span.name) && span.kind !== 'CLIENT') throw new Error('Expected client-side observation')
  }
  return true
}
const sortedJson = map => JSON.stringify(Object.fromEntries(Object.entries(map).sort(([a],[b]) => a < b ? -1 : a > b ? 1 : 0)))
export function rebaseBundle(bundle, anchorEpochMs = Date.now() - 300_000) {
  validateNoLeakage(bundle)
  const {startOffsetMs:start, endOffsetMs:end} = bundle.window
  if (![anchorEpochMs,start,end].every(Number.isSafeInteger) || start >= end) throw new Error('Invalid frozen window')
  const millis = offset => {
    if (!Number.isSafeInteger(offset) || offset < start || offset >= end) throw new Error('Observation outside window')
    return anchorEpochMs + offset
  }
  const window = {start:new Date(anchorEpochMs + start).toISOString(), end:new Date(anchorEpochMs + end).toISOString()}
  const logs = bundle.logs.map(r => ({eventId:r.eventId,timestampMillis:millis(r.offsetMs),service:r.service,instance:r.instance,severity:r.severity,message:r.message,traceId:r.traceId??null,spanId:r.spanId??null}))
  const metrics = bundle.metrics.map(r => ({eventId:r.eventId,timestampMillis:millis(r.offsetMs),service:r.service,instance:r.instance,name:r.name,kind:r.kind,unit:r.unit,labels:Object.fromEntries(Object.entries(r.labels??{}).map(([k,v])=>[k,String(v)])),value:r.value}))
  const spans = bundle.spans.map(r => {
    if (!Number.isSafeInteger(r.durationMs) || r.durationMs < 0 || r.offsetMs + r.durationMs > end) throw new Error('Invalid span duration')
    const nanos = BigInt(millis(r.offsetMs)) * 1_000_000n
    const row = {traceId:r.traceId,spanId:r.spanId,parentSpanId:r.parentSpanId??'',service:r.service,instance:r.instance,name:r.name,kind:r.kind,
      startNanos:String(nanos),endNanos:String(nanos+BigInt(r.durationMs)*1_000_000n),status:r.status,statusMessage:r.statusMessage,attributesJson:sortedJson(r.attributes)}
    return {...row,contentHash:createHash('sha256').update(JSON.stringify(row)).digest('hex')}
  })
  return {task:{...bundle.task,...window},logs,metrics,spans}
}
export const jsonEachRow = rows => rows.map(row => JSON.stringify(row)+'\n').join('')

/** Dedicated localhost eval database only. Await before launching readers; never schedule a writer. */
export async function loadFrozen(bundle, {database, origin='http://127.0.0.1:8123', anchorEpochMs, fetchImpl=fetch, env=process.env} = {}) {
  if (!/^rcagent_eval_[a-z0-9_]{1,40}$/.test(database??'')) throw new Error('Dedicated rcagent_eval_* database required')
  const url = new URL(origin)
  if (!['localhost','127.0.0.1','[::1]'].includes(url.hostname) || url.protocol !== 'http:' || url.username || url.password || url.pathname !== '/' || url.search || url.hash) throw new Error('Dedicated local ClickHouse origin required')
  const world = rebaseBundle(bundle,anchorEpochMs)
  const now = Date.now()
  if (Date.parse(world.task.start) < now - 29*86400000 || Date.parse(world.task.end) > now) throw new Error('Frozen window must be recent and in the past')
  async function post(body) {
    const headers = {'X-ClickHouse-User':env.EVAL_CH_USER??'default','X-ClickHouse-Key':env.EVAL_CH_PASSWORD??''}
    const res = await fetchImpl(url,{method:'POST',redirect:'error',headers,body,signal:AbortSignal.timeout(15000)})
    if (!res.ok) throw new Error(`ClickHouse load failed: HTTP ${res.status}`)
    return (await res.text()).trim()
  }
  await post(`CREATE DATABASE IF NOT EXISTS ${database}`)
  for (const table of tables) {
    const name = `${database}.${table}`
    await post(`CREATE TABLE IF NOT EXISTS ${name} AS rcagent.${table}`)
    await post(`TRUNCATE TABLE ${name} SYNC`)
    if (world[table].length) await post(`INSERT INTO ${name} FORMAT JSONEachRow\n${jsonEachRow(world[table])}`)
    if (await post(`SELECT count() FROM ${name} FINAL`) !== String(world[table].length)) throw new Error(`Frozen row count mismatch: ${table}`)
  }
  return {database,task:world.task}
}
