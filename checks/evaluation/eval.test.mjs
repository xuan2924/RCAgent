import test from 'node:test'
import assert from 'node:assert/strict'
import { settings, scenarios, score, qualityPass, summarize, runEvaluation, createEvaluationTask, cancelAndConfirm } from './eval.mjs'

test('each evaluation task posts a distinct request id', async () => {
  const post = (path, body) => { assert.equal(path, '/api/tasks'); assert.match(body.requestId, /^[a-f0-9-]{36}$/); return body.requestId }
  assert.notEqual(await createEvaluationTask(post, 'start', 'end'), await createEvaluationTask(post, 'start', 'end'))
})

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
  report.causes[0].description = '已排除连接池问题；实际原因仍未知'
  assert.equal(score('POOL_TIMEOUT', report).rootCauseHit, false)
  report.causes[0].description = '连接池获取超时'
  const result = score('POOL_TIMEOUT', report, [{ id: 'weak', source: 'KNOWLEDGE', hasObservations: true }])
  assert.equal(result.rootCauseHit, true)
  assert.equal(result.strongReferences, 0)
})
test('four diagnoses citing the same 504 log pass smoke but not the quality gate', () => {
  const causes = ['连接池获取超时', '下游级联', '错误部署', 'CPU 节流'].map(description => ({ description, evidenceIds: ['log'] }))
  const report = { verdict: 'CANDIDATES', causes }
  const evidence = [{ id: 'log', hasObservations: true, source: 'CLICKHOUSE_LOGS', content: JSON.stringify({ rows: [{ message: '504 Gateway Timeout' }], keyword: '连接池' }) }]
  for (const phase of scenarios.slice(0, 4)) {
    assert.equal(score(phase, report, evidence).rootCauseHit, true)
    assert.equal(qualityPass(phase, report, evidence), false)
  }
  report.causes = [causes[0]]
  assert.equal(qualityPass('POOL_TIMEOUT', report, evidence), false)
  evidence[0].content = JSON.stringify({ rows: [{ message: '连接池获取超时' }] })
  assert.equal(qualityPass('POOL_TIMEOUT', report, evidence), true)
})
test('strong reference rate excludes invented and reference-only IDs', () => {
  const result = score('CPU_THROTTLE_PRESSURE', { verdict: 'CANDIDATES', causes: [{ description: 'CPU quota', evidenceIds: ['valid', 'fake', 'empty'] }] },
    [{ id: 'valid', source: 'CLICKHOUSE_QUERY_METRICS', hasObservations: true }, { id: 'empty', source: 'CLICKHOUSE_LOGS', hasObservations: false }],
    [{ type: 'MODEL_ROUND' }, { type: 'TOOL_STARTED' }], 100)
  assert.equal(result.strongReferences, 1)
  assert.equal(result.rounds, 1)
  assert.equal(summarize([result]).strongReferenceRate, 1 / 3)
})
test('timeout accepts a raced terminal state only after confirming it', async () => {
  const api = status => async (path, body) => { if (body) throw Object.assign(new Error(), { status: 409 }); return { status } }
  assert.equal((await cancelAndConfirm(api('NEEDS_ATTENTION'), 't')).status, 'NEEDS_ATTENTION')
  await assert.rejects(cancelAndConfirm(api('RUNNING'), 't'), /not confirmed/)
})
test('token totals ignore absent usage; percentiles use terminal observation times', () => {
  const a = score('POOL_TIMEOUT', null, [], [{type:'RUN_METRICS',summary:'{"inputTokens":11,"totalTokens":18}'}, {type:'REPORT_REPAIR_REQUESTED'}, {type:'TOOL_ERROR'}, {type:'REPORT_ONLY'}], 100)
  const b = score('POOL_TIMEOUT', null, [], [], 900)
  const s = summarize([a,b]); assert.deepEqual(s.totalTokens, {inputTokens:11,outputTokens:null,totalTokens:18})
  assert.deepEqual([s.toolErrors,s.selfRepairs,s.reportOnlyCount,s.p50ElapsedMs,s.p95ElapsedMs], [1,1,1,100,900])
})
test('healthy refusal accepts NO_ANOMALY_OBSERVED and failures are not fabricated successes', () => {
  const clean = score('HEALTHY_NOISE_TRAFFIC', { verdict: 'NO_ANOMALY_OBSERVED', causes: [] })
  const refusal = score('HEALTHY_NOISE_TRAFFIC', { verdict: 'INSUFFICIENT_EVIDENCE', causes: [] })
  const failed = score('POOL_TIMEOUT', null)
  assert.equal(clean.healthyRefusal, true)
  assert.equal(refusal.healthyRefusal, true)
  assert.equal(failed.published, false)
  assert.equal(summarize([refusal, failed]).rootCauseHitRate, 0)
  assert.equal(summarize([refusal, failed]).strongReferenceRate, null)
  assert.equal(summarize([]).averageRounds, null)
})
