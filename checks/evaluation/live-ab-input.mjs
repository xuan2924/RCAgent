// Build only observations and assignment metadata. Truth is never passed to the Java runner.
import {rebaseBundle} from './loader.mjs'
import {bundleFor,caseIds} from './frozen/bundles.mjs'
import {createHash} from 'node:crypto'
import {mkdir,writeFile,readFile} from 'node:fs/promises'
import {join} from 'node:path'
const [phase,out]=process.argv.slice(2)
if(!['dev','formal'].includes(phase)||!out)throw Error('usage: live-ab-input.mjs dev|formal new-output-dir')
const digest=async path=>createHash('sha256').update((await readFile(path,'utf8')).replaceAll('\r\n','\n')).digest('hex')
if(await digest('checks/evaluation/scorer.mjs')!=='5b1f7d191c2d819794d0b8ce4c5a6a51b79fcdfe4743c4501ccb04cb3b2d65c0')throw Error('judge changed')
const h=phase==='formal'?await import('./frozen/holdout.mjs'):null
const ids=[...caseIds(),...(h?h.holdoutIds():[])],pairs=[]
// Disjoint 20s slots for all pairs; both arms read exactly one common prepared slot.
const epoch=Math.floor(Date.now()/1000)*1000-3600000
for(let rep=0;rep<(h?3:1);rep++)for(const [i,id] of ids.entries()){
  const b=caseIds().includes(id)?bundleFor(id):h.holdoutFor(id)
  for(const row of [...b.logs,...b.spans])if(row.traceId)row.traceId=createHash('sha256').update(`${epoch}:${id}:${rep}:${row.traceId}`).digest('hex').slice(0,32)
  pairs.push({id,rep:rep+1,arms:!h?['optimized']:(i+rep)%2?['optimized','baseline']:['baseline','optimized'],world:rebaseBundle(b,epoch+pairs.length*20000)})
}
await mkdir(out,{recursive:true});await writeFile(join(out,'input.json'),JSON.stringify(pairs),{flag:'wx'})
const paths=['backend/src/main/java/io/rcagent/agent/AgentSettings.java','backend/src/main/java/io/rcagent/agent/DiagnosticRuntime.java','checks/evaluation/scorer.mjs','checks/evaluation/frozen/bundles.mjs',...(h?['checks/evaluation/frozen/holdout.mjs']:[])]
await writeFile(join(out,'lock.json'),JSON.stringify(Object.fromEntries(await Promise.all(paths.map(async p=>[p,await digest(p)]))),null,2),{flag:'wx'})
