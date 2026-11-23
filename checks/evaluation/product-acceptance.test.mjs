import test from 'node:test'
import assert from 'node:assert/strict'
import {experiment} from './signal-contribution.mjs'
import {worksheet,summarizeStudy} from './first-evidence-study.mjs'

test('compares the same six independent cases, never cites a hidden source',async()=>{
  const {sets}=await experiment()
  for(const {rows} of Object.values(sets)) for(const {arms} of rows) for(const [arm,r] of Object.entries(arms)) {
    if(arm==='logs') assert.deepEqual(r.visibleSources,['CLICKHOUSE_LOGS'])
    for(const s of r.citedSources) assert.ok(r.visibleSources.includes(s))
  }
  const h=sets.holdout
  assert.deepEqual(h.summary.logsTrace.gainedVsLogs,['ea72'])
  assert.equal(h.rows.find(r=>r.id==='ea72').arms.logsTrace.supportedHit,true)
  assert.equal(h.rows.find(r=>r.id==='7ca3').arms.full.verdict,'INSUFFICIENT_EVIDENCE')
})
test('assignments cross both method and reader and reject incomplete/relabelled evidence',()=>{
  const blank=worksheet()
  for(const reader of ['A','B']) {
    const rows=blank.filter(r=>r.reader===reader)
    assert.equal(new Set(rows.map(r=>r.case)).size,6)
    assert.equal(rows.filter(r=>r.arm==='assisted').length,3)
  }
  assert.throws(()=>summarizeStudy(blank))
  const rows=blank.map(t=>({...t,status:'correct',seconds:50}))
  rows[1].arm=rows[0].arm
  assert.throws(()=>summarizeStudy(rows))
})
test('failures stay in denominators; healthy and insufficient cases do not enter time-to-localize',()=>{
  const rows=worksheet().map(t=>({...t,status:'correct',seconds:t.arm==='manual'?90:60}))
  Object.assign(rows.find(r=>r.case==='S1'&&r.arm==='assisted'),{status:'timeout',seconds:300})
  Object.assign(rows.find(r=>r.case==='S2'&&r.arm==='assisted'),{status:'wrong'})
  Object.assign(rows.find(r=>r.case==='S5'&&r.arm==='manual'),{status:'wrong'})
  const result=summarizeStudy(rows)
  assert.equal(result.arms.assisted.localized,2); assert.equal(result.arms.assisted.faultCases,4)
  assert.equal(result.arms.assisted.timedOutFaults,1); assert.equal(result.arms.manual.correctControls,1)
  assert.equal(result.pairedBothCorrect.length,2); assert.equal(result.pairedMedianSecondsSaved,30)
  for(const r of rows) Object.assign(r,{status:'timeout',seconds:300})
  assert.equal(summarizeStudy(rows).pairedMedianSecondsSaved,null)
})
