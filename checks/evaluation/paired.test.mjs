import test from 'node:test'
import assert from 'node:assert/strict'
import {readFile} from 'node:fs/promises'
import {holdoutIds,holdoutFor} from './frozen/holdout.mjs'
import {caseIds,bundleFor} from './frozen/bundles.mjs'
import {validateNoLeakage,rebaseBundle} from './loader.mjs'
import {project,diagnose} from './rule-baseline.mjs'
import {scoreFrozen} from './scorer.mjs'
import {paired,liveRunner,liveOptions} from './paired-eval.mjs'
const truth=JSON.parse(await readFile(new URL('./frozen/judge/holdout.json',import.meta.url)))
test('holdout uses independent service/trace identities and distinct topology templates',()=>{
  const dev=caseIds().map(bundleFor), hs=holdoutIds().map(holdoutFor)
  assert.equal(hs.length,6);assert.equal(new Set(hs.map(b=>b.task.service)).size,6)
  for(const b of hs){assert.ok(validateNoLeakage(b));assert.ok(dev.every(d=>d.task.service!==b.task.service&&d.spans[0].traceId!==b.spans[0].traceId));rebaseBundle(b)}
})
test('the sole slow CLIENT span at position 31 never reaches contestant or its citations',()=>{
  const b=holdoutFor('7ca3');const world=rebaseBundle(b);assert.equal(b.spans.length,31);assert.equal(b.spans[30].kind,'CLIENT')
  const runId='r',evidence=project(world,runId),trace=JSON.parse(evidence.find(e=>e.source==='CLICKHOUSE_GET_TRACE').content)
  assert.equal(trace.agentViewTruncated,true);assert.equal(trace.observations.nodes.length,30);assert.ok(!JSON.stringify(evidence).includes('tax-directory'))
  const report=diagnose(world.task,evidence);const s=r=>scoreFrozen({truth:truth['7ca3'],runId,report:r,evidence});assert.equal(s(report).pass,true)
  assert.equal(s({...report,verdict:'CANDIDATES',causes:[{description:'receipt-api slow downstream',evidenceIds:[evidence[0].id]}]}).pass,false)
})
test('new mechanisms require specific observations, never the generic deadline symptom',()=>{
  for(const id of ['c91d','186c','ea72']){const b=holdoutFor(id),world=rebaseBundle(b),runId='r',evidence=project(world,runId),report=diagnose(world.task,evidence)
    const score=e=>scoreFrozen({truth:truth[id],report,runId,evidence:e});assert.equal(score(evidence).pass,true)
    assert.equal(score(evidence.map(e=>({...e,source:'CLICKHOUSE_LOGS',content:JSON.stringify({rows:[{service:b.task.service,message:'504 exceeded 2500ms processing deadline'}]})}))).citationSupportedRate,0)
  }
})
test('runner loads one world per case and repeats each strategy three times with identical input',async()=>{
  let loads=0;const seen=[];const fake=async task=>{seen.push(task);return {runId:'r',report:null,evidence:[],invocations:{rows:[],total:0,knownUsage:0},state:'FAILED'}}
  const run=await paired({mode:'all',ids:['19af'],prepare:async()=>{loads++},live:{'single-agent':fake,'multi-role':fake}})
  assert.equal(loads,1);assert.equal(seen.length,6);assert.equal(new Set(seen.map(t=>JSON.stringify(t))).size,1);assert.equal(run.rows.length,9);assert.equal(run.summary.independentHoldoutCases,1)
  assert.equal(run.rows.filter(r=>r.strategy!=='rule'&&!r.metrics.pass).length,6)
})
test('live trial reads the published run ledger rather than inferring usage from rounds',async()=>{
  const paths=[];const api=async(path,body)=>{paths.push(path);if(body){assert.ok(body.requestId);return {id:'t'}}if(path.endsWith('/report'))return {state:'PUBLISHED',runId:'r',report:{}};if(path.includes('/invocations?'))return {knownUsage:0,total:1,rows:[{runId:'r',state:'USAGE_UNKNOWN'}]};if(path.includes('/evidence?'))return [];return {status:'COMPLETED'}}
  assert.equal((await liveRunner(api,1)({service:'demo'})).invocations.total,1);assert.ok(paths.includes('/api/tasks/t/invocations?run=r'));await assert.rejects(liveOptions('all',{}))
})
