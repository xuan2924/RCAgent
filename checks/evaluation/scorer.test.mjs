import test from 'node:test'
import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import {caseIds,bundleFor} from './frozen/bundles.mjs'
import {scoreFrozen} from './scorer.mjs'
const truth=JSON.parse(readFileSync(new URL('./frozen/judge/truth.json',import.meta.url)))
const runId='current', pool='mock-orders 连接池耗尽', http='mock-orders 客户端对 HTTP mock-inventory 的慢调用'
const report=(...descriptions)=>({verdict:'CANDIDATES',causes:descriptions.map(description=>({description,evidenceIds:['ev']}))})
const row=(source,content)=>({id:'ev',runId,source,hasObservations:true,content:JSON.stringify(content)})
const score=(id,r,e,extra={})=>scoreFrozen({truth:truth[id],runId,report:r,evidence:[e],...extra})
const logs=row('CLICKHOUSE_LOGS',{rows:bundleFor('b294').logs,keyword:'connection pool exhausted'})
const spanEvidence=id=>row('CLICKHOUSE_GET_TRACE',{observations:{nodes:bundleFor(id).spans.map(s=>({span:s,durationMillis:s.durationMs}))}})

test('all six views require distinguishing observations or an honest refusal',()=>{
  for(const id of caseIds()) {
    const r=report(truth[id].mechanism==='POOL_TIMEOUT'?pool:http)
    if(truth[id].view==='shared_symptom_only') {
      assert.equal(score(id,r,logs).pass,false)
      const abstain=score(id,{verdict:'INSUFFICIENT_EVIDENCE',causes:[]},logs)
      assert.equal(abstain.abstainCorrect,true); assert.equal(abstain.pass,true)
    } else {
      assert.equal(score(id,r,spanEvidence(id)).pass,true)
      assert.equal(score(id,r,logs).citationSupportedRate,0); assert.equal(score(id,r,logs).pass,false)
    }
  }
})
test('shotgun citing one shared 504 fails, including all mechanisms inside one cause',()=>{
  const descriptions=[pool,http,'mock-orders bad deploy','mock-orders CPU throttle']
  const shotgun=score('a301',report(...descriptions),logs)
  assert.equal(shotgun.pass,false); assert.equal(shotgun.extraWrongCauses,3); assert.equal(shotgun.citationSupportedRate,0)
  assert.equal(score('a301',report(descriptions.join('; ')),spanEvidence('a301')).top1Hit,false)
})
test('only current observed evidence counts, metadata and filter echoes cannot supply support',()=>{
  for(const invalid of [{...logs,runId:'previous'}, {...logs,hasObservations:false},{...logs,source:'CLICKHOUSE_LIST_METRICS'},{...logs,source:'KNOWLEDGE'}]) {
    const s=score('a301',report(pool),invalid); assert.equal(s.citationValidRate,0); assert.equal(s.pass,false)
  }
  const e=row('CLICKHOUSE_QUERY_METRICS',{observations:{series:[{identity:{name:'db.client.connection.pending_requests',service:'mock-orders'},points:[{value:12}]}]}})
  assert.equal(score('a301',report(pool),e).pass,true)
})
test('downstream client latency suffices; invented server instance is not rewarded',()=>{
  const e=spanEvidence('a187'); assert.equal(score('a187',report(http),e).top1Hit,true)
  assert.equal(score('a187',report(http+'；mock-inventory-1 服务端过载'),e).pass,false)
  const server={...report(http),suspectedSources:[{service:'mock-inventory',evidenceIds:['ev']}]}; assert.equal(score('a187',server,e).pass,false)
})
test('unknown usage is not zero cost and healthy false positives are reported',()=>{
  const s=scoreFrozen({truth:{mechanism:'HEALTHY_NOISE_TRAFFIC',view:'full'},report:report(pool),runId,evidence:[logs],latencyMs:321,
    invocations:{knownUsage:1,total:3,rows:[{runId,state:'COMPLETED',totalTokens:8},{runId,state:'FAILED'},{runId,state:'USAGE_UNKNOWN'}]}})
  assert.deepEqual([s.pass,s.healthyFalsePositive,s.latencyMs,s.knownTokens,s.usageCoverage,s.unknownUsageCalls],[false,true,321,8,1/3,2])
  assert.equal(score('b294',null,logs).knownTokens,null)
})
