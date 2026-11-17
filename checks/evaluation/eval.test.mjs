import test from 'node:test'
import assert from 'node:assert/strict'
import { settings, scenarios, score, summarize, runEvaluation } from './eval.mjs'

test('configuration is offline, bounded and local-only', () => {
  assert.equal(scenarios.length, 5)
  assert.equal(settings({}).sampleSeconds, 30)
  for (const EVAL_URL of ['https://example.com', 'http://user:pass@localhost', 'http://localhost/path', 'http://localhost/?token=x'])
    assert.throws(() => settings({ EVAL_URL }))
  assert.throws(() => settings({ EVAL_SAMPLE_SECONDS: '0' }))
})
test('unauthorized execution cannot make network calls', async () => {
  await assert.rejects(runEvaluation(settings({}), {}), /authorization/)
})
test('root matching uses causes, not echoed symptom or summary', () => {
  const report = { verdict: 'CANDIDATES', summary: '连接池超时', causes: [{ description: 'unknown', evidenceIds: ['weak'] }] }
  assert.equal(score('POOL_TIMEOUT', report).rootCauseHit, false)
  report.causes[0].description = '连接池获取超时'
  const result = score('POOL_TIMEOUT', report, [{ id: 'weak', source: 'KNOWLEDGE', hasObservations: true }])
  assert.equal(result.rootCauseHit, true)
  assert.equal(result.strongReferences, 0)
})
test('strong reference rate excludes invented and reference-only IDs', () => {
  const result = score('CPU_THROTTLE_PRESSURE', { verdict: 'CANDIDATES', causes: [{ description: 'CPU quota', evidenceIds: ['valid', 'fake', 'empty'] }] },
    [{ id: 'valid', source: 'CLICKHOUSE_QUERY_METRICS', hasObservations: true }, { id: 'empty', source: 'CLICKHOUSE_LOGS', hasObservations: false }],
    [{ type: 'MODEL_ROUND' }, { type: 'TOOL_STARTED' }], 100)
  assert.equal(result.strongReferences, 1)
  assert.equal(result.rounds, 1)
  assert.equal(summarize([result]).strongReferenceRate, 1 / 3)
})
test('healthy refusal and failures are not fabricated successes', () => {
  const refusal = score('HEALTHY_NOISE_TRAFFIC', { verdict: 'INSUFFICIENT_EVIDENCE', causes: [] })
  const failed = score('POOL_TIMEOUT', null)
  assert.equal(refusal.healthyRefusal, true)
  assert.equal(failed.published, false)
  assert.equal(summarize([refusal, failed]).rootCauseHitRate, 0)
  assert.equal(summarize([refusal, failed]).strongReferenceRate, null)
  assert.equal(summarize([]).averageRounds, null)
})
