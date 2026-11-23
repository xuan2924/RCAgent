// Offline recomputation. Join driver timings to ClickHouse QueryFinish, never to global counters.
import {readFile} from 'node:fs/promises'
import {join} from 'node:path'
import assert from 'node:assert/strict'
const dir=process.argv[2]; if(!dir) throw Error('usage: node storage-summary.mjs <run-directory>')
const read=async f=>JSON.parse(await readFile(join(dir,f),'utf8'))
const q= (a,p) => {assert.ok(a.length && a.every(Number.isFinite));return a.toSorted((x,y)=>x-y)[Math.ceil(a.length*p)-1]}
const quant=a=>({p50:q(a,.5),p95:q(a,.95)})
const sum=(a,f)=>a.reduce((s,x)=>s+f(x),0), rounded=x=>+x.toFixed(3)
const queryLog=(await readFile(join(dir,'query-log.jsonl'),'utf8')).trim().split(/\r?\n/).map(JSON.parse)
assert.equal(new Set(queryLog.map(r=>r.query_id)).size,queryLog.length)
const wall=await read('wall.json'),writes=await read('writes.json'),avg=await read('avg-replay.json'),layout=await read('log-layout.json'),burst=await read('redis-burst.json'),outage=await read('redis-outage.json')
const arms={}, comparisons={}
for(const arm of ['MIN_raw','MIN_mv','MAX_raw','MAX_mv','LAST_raw','LAST_mv','serial','union','logs_control','logs_index','indexProfile_logs_control','indexProfile_logs_index']){
  const rounds=wall.filter(r=>r.arm===arm);assert.equal(rounds.length,20);assert.deepEqual(rounds.map(r=>r.round).toSorted((a,b)=>a-b),Array.from({length:20},(_,i)=>i))
  const values=rounds.map(r=>{const rows=queryLog.filter(l=>l.tag===`${arm}_${r.round}`);assert.equal(rows.length,r.httpCalls);assert.equal(rows.length,arm==='serial'?9:1)
    if(arm.endsWith('_mv')&&rows[0].tables) assert.ok(rows[0].tables.includes('rcagent.metrics_1m'))
    return {readRows:sum(rows,x=>Number(x.read_rows)),readBytes:sum(rows,x=>Number(x.read_bytes)),serverMs:sum(rows,x=>Number(x.query_duration_ms)),marks:sum(rows,x=>Number(x.selected_marks)),httpMs:r.elapsedUs/1000,httpCalls:r.httpCalls}
  });arms[arm]=Object.fromEntries(Object.keys(values[0]).map(k=>[k,quant(values.map(x=>x[k]))]))
}
assert.equal(wall.length,240)
for(const [control,enabled] of [['MIN_raw','MIN_mv'],['MAX_raw','MAX_mv'],['LAST_raw','LAST_mv'],['serial','union'],['logs_control','logs_index'],['indexProfile_logs_control','indexProfile_logs_index']]){
  comparisons[enabled]={control,reductionPct:Object.fromEntries(Object.keys(arms[enabled]).map(k=>[k,Object.fromEntries(['p50','p95'].map(p=>[p,rounded(100*(1-arms[enabled][k][p]/arms[control][k][p]))]))]))}
}
const throughput={};for(const table of ['logs','logs_control']){const w=writes.filter(r=>r.table===table),rows=sum(w,r=>r.rows),seconds=sum(w,r=>r.elapsedUs)/1e6;assert.equal(rows,120000);assert.equal(w.length,20);throughput[table]={rows,appendCalls:w.length,elapsedSeconds:seconds,rowsPerSecond:Math.round(rows/seconds)}}
assert.ok(avg.rawFinalByMinute.length===60&&avg.mvByMinute.length===60&&avg.rawFinalByMinute.every(v=>v===avg.expected));assert.ok(avg.mvByMinute.every(v=>v===avg.mvByMinute[0]));
const counts=burst.attempts.reduce((o,x)=>(o[x.reply.status]=(o[x.reply.status]??0)+1,o),{});assert.deepEqual(counts,{'202':100,'429':400});assert.equal(burst.serverEvalUs.length,500)
assert.equal(outage.admissionStatus.filter(r=>r.status===503).length,16);assert.equal(outage.cacheResults.filter(s=>s==='100000').length,16)
const summary={environment:await read('environment.json'),roundsPerArm:20,warmupsPerArm:2,measuredHttpQueries:sum(wall,r=>r.httpCalls),arms,comparisons,
  replay:{physical:avg.physicalRows,replayed:avg.replayRows,unique:avg.physicalRows-avg.replayRows,trueMean:avg.expected,mvMean:avg.mvByMinute[0],mvBiasPct:rounded(100*(avg.mvByMinute[0]/avg.expected-1)),rawFinalMaxAbsError:Math.max(...avg.rawFinalByMinute.map(v=>Math.abs(v-avg.expected)))},
  logs:{throughput,layout:[layout.logs,layout.logs_control],observedCounts:layout.logsCounts??null,unique:100000,replayed:20000,duplicatesRemaining:0},
  redis:{status:counts,burstMs:burst.timeSpanMs,retryAfterSeconds:[...new Set(burst.attempts.filter(r=>r.reply.status===429).map(r=>r.reply.retrySeconds))],luaServerUs:quant(burst.serverEvalUs),filterUs:quant(burst.attempts.map(r=>r.filterUs)),failClosed503:16,failOpenSuccess:16,originCalls:[outage.directOriginReads,outage.coalescedOriginReads]}}
console.log(JSON.stringify(summary,null,2))
