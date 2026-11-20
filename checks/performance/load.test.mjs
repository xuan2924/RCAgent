import { test } from 'node:test'
import { histogram } from './plateau.mjs'

test('diagnosis quantiles retain sample count, zero latency and the overflow bucket', () => {
  assert.equal(histogram([]).p95UpperBoundMs, null)
  assert.deepEqual(histogram([0, 40000]), { samples:2, p50UpperBoundMs:1, p95UpperBoundMs:'>30000', p99UpperBoundMs:'>30000' })
})
import assert from 'node:assert/strict'
import { settings, batch, statistics, observe, percentileUpperBound, runLoad } from './load.mjs'

test('validates isolated URL and bounded knobs without contacting any service', () => {
  const config = settings({ PERF_RUN: 'unit-check' })
  assert.equal(config.project, 'rcagent-perf-unit-check')
  assert.equal(config.durationSeconds, 120)
  for (const bad of [{ PERF_URL: 'http://127.0.0.1:8080' }, { PERF_URL: 'https://production.invalid:18080' },
    { PERF_BATCH_SIZE: '501' }, { PERF_DURATION_SECONDS: 'NaN' }, { PERF_INGEST_RPS: '0', PERF_QUERY_RPS: '0' },
    { PERF_RUN: '../developer-data' }]) assert.throws(() => settings({ PERF_RUN: 'unit-check', ...bad }))
})
test('uses actual log protocol with unique immutable event identities and bounded JSON batch', () => {
  const config = settings({ PERF_RUN: 'unit-check', PERF_BATCH_SIZE: '500' })
  const rows = batch(config, '2026-01-01T00:00:00.000Z')
  assert.equal(new Set(rows.map(row => row.eventId)).size, 500)
  assert.equal(rows[0].service, 'perf-unit-check')
  assert.equal(rows[0].timestamp, '2026-01-01T00:00:00.000Z')
  assert.equal(rows[0].traceId, null)
  assert.ok(Buffer.byteLength(JSON.stringify(rows)) < 512 * 1024)
})
test('latency percentiles are explicitly histogram upper bounds, not exact measurements', () => {
  const stats = statistics()
  assert.equal(percentileUpperBound(stats, 0.95), null)
  for (const latency of [2, 4, 7, 19, 49, 51, 99, 101, 201, 501]) observe(stats, latency)
  assert.equal(percentileUpperBound(stats, 0.5), 50)
  assert.equal(percentileUpperBound(stats, 0.95), 1000)
})
test('execution refuses before any network request without explicit authorization', async () => {
  const original = globalThis.fetch
  globalThis.fetch = () => { throw new Error('Network must not be used by static tests') }
  try { await assert.rejects(runLoad(settings({ PERF_RUN: 'unit-check' }), {}), /authorization/) }
  finally { globalThis.fetch = original }
})
