import test from 'node:test'
import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import {bundleFor,caseIds,shuffledIds} from './frozen/bundles.mjs'
import {validateNoLeakage,rebaseBundle,loadFrozen,jsonEachRow} from './loader.mjs'
const truth=JSON.parse(readFileSync(new URL('./frozen/judge/truth.json',import.meta.url)))
const tables=['logs','metrics','spans'], anchor=1767225600123
const columns=tables.map((t,i)=>{
  const sql=readFileSync(new URL(`../../deploy/clickhouse/00${i+1}_${t}.sql`,import.meta.url),'utf8')
  const block=sql.match(new RegExp(`CREATE TABLE IF NOT EXISTS rcagent\\.${t} \\(([\\s\\S]*?)\\n\\) ENGINE`))
  if(!block) throw new Error(`missing CREATE TABLE for ${t}`)
  return block[1].split('\n').filter(line=>/^    \w+ /.test(line) && !/MATERIALIZED|DEFAULT|INDEX |PROJECTION /.test(line)).map(line=>line.trim().split(' ')[0])
})

test('six opaque views serialize to deployed writable columns with invariant relative times',()=>{
  assert.equal(caseIds().length,6)
  assert.equal(new Set(Object.values(truth).map(t=>t.mechanism+t.view)).size,6)
  const shared=[]
  for(const id of caseIds()) {
    const b=bundleFor(id); assert.ok(validateNoLeakage(b)); const a=rebaseBundle(b,anchor), c=rebaseBundle(b,anchor+37)
    assert.equal(Date.parse(a.task.end)-Date.parse(a.task.start),10000)
    for(const [i,t] of tables.entries()) for(const [j,row] of a[t].entries()) {
      assert.deepEqual(Object.keys(JSON.parse(jsonEachRow([row]))),columns[i]);
      if(t==='spans') { assert.equal(BigInt(c[t][j].startNanos)-BigInt(row.startNanos),37000000n); assert.equal(BigInt(row.endNanos)-BigInt(row.startNanos),BigInt(b[t][j].durationMs)*1000000n); assert.match(row.contentHash,/^[a-f0-9]{64}$/) }
      else assert.equal(row.timestampMillis,anchor+b[t][j].offsetMs)
    }
    if (truth[id].view==='shared_symptom_only') shared.push(b)
    const count=tables.reduce((n,t)=>n+b[t].length,0)
    assert.equal(count,({full:4,restored_single_signal:3,shared_symptom_only:2})[truth[id].view])
  }
  assert.deepEqual(shared[0],shared[1]); assert.notDeepEqual(shuffledIds(caseIds(),()=>0),caseIds())
})
test('metadata leakage, JVM noise and false DB attributes fail validation',()=>{
  for(const bad of ['mock.revision','mock.scenario.revision','mock.epoch','mock-source-runtime','jvm.memory.used','POOL_TIMEOUT','DOWNSTREAM_SLOW_CASCADE']) {
    const b=bundleFor('a187'); b.logs[0].message=bad; assert.throws(()=>validateNoLeakage(b))
  }
  const b=bundleFor('a187'), s=b.spans.at(-1); s.attributes['db.client.connection.pool.name']='main'; assert.throws(()=>validateNoLeakage(b)); delete s.attributes['db.client.connection.pool.name']; s.kind='INTERNAL'; assert.throws(()=>validateNoLeakage(b))
})
test('only explicitly isolated tables get cleared/loaded, verified once and then read-only',async()=>{
  for(const id of caseIds()) {
    const b=bundleFor(id), statements=[]; const opts={database:'rcagent_eval_unit', fetchImpl:async(url,{body})=>{
      statements.push(body); const table=tables.find(t=>body.includes(`rcagent_eval_unit.${t}`));
      return {ok:true,text:async()=>body.startsWith('SELECT')?String(b[table].length):''}
    }}
    await loadFrozen(b,opts); assert.equal(statements.filter(s=>s.startsWith('TRUNCATE')).length,3); assert.equal(statements.filter(s=>s.startsWith('SELECT')).length,3)
    assert.ok(statements.filter(s=>s.startsWith('INSERT')||s.startsWith('TRUNCATE')).every(s=>s.includes('rcagent_eval_unit.')))
    await assert.rejects(loadFrozen(b,{...opts,database:'rcagent'})); await assert.rejects(loadFrozen(b,{...opts,origin:'https://example.com'})); await assert.rejects(loadFrozen(b,{...opts,anchorEpochMs:0}))
  }
})
