// Judge after the runs have finished. Do not regenerate truth from model output.
import {readFile,readdir} from 'node:fs/promises'
import {join} from 'node:path'
import {createHash} from 'node:crypto'
import {pathToFileURL} from 'node:url'
import {scoreFrozen} from './scorer.mjs'
const json=async p=>JSON.parse(await readFile(p,'utf8'))
const sum=(a,f)=>a.reduce((s,r)=>s+f(r),0),frac=(n,d)=>({n,d,rate:d?n/d:null})
export function quantile(values,p){const a=values.toSorted((x,y)=>x-y);return a.length?a[Math.ceil(p*a.length)-1]:null}
function scores(r,t,set){
  const u=r.invocations, invocations={rows:u,total:u.length,knownUsage:u.filter(x=>x.state==='COMPLETED').length}
  const judge=report=>scoreFrozen({truth:t,runId:r.runId,evidence:r.evidence,report,invocations})
  const m=judge(r.report),refs=r.report?.causes[0]?.evidenceIds??[],kind=t.expectAbstain?'insufficient':t.mechanism==='HEALTHY_NOISE_TRAFFIC'?'healthy':'fault'
  const supported=id=>judge({causes:[{evidenceIds:[id]}]}).citationSupportedRate===1
  return {set,id:r.id,rep:r.rep,arm:r.arm,kind,pass:m.pass,draft:!!r.report,error:r.error,top1:m.top1Hit,abstain:m.abstainCorrect,
    healthyCorrect:r.report?.verdict==='NO_ANOMALY_OBSERVED'&&!m.healthyFalsePositive,healthyFalsePositive:m.healthyFalsePositive,
    direct:refs.filter(supported).length,refs:refs.length,firstEvidenceMs:r.evidence.find(e=>supported(e.id))?.ms??null,elapsedMs:r.elapsedMs,
    tools:r.toolAttempts,tokens:m.knownTokens,usageKnown:invocations.knownUsage,modelCalls:u.length}
}
export function describe(rows){
  const count=(fn,subset=rows)=>frac(subset.filter(fn).length,subset.length), faults=rows.filter(r=>r.kind==='fault'),healthy=rows.filter(r=>r.kind==='healthy'),insuff=rows.filter(r=>r.kind==='insufficient'),first=faults.flatMap(r=>r.firstEvidenceMs==null?[]:[r.firstEvidenceMs]),elapsed=rows.map(r=>r.elapsedMs)
  const complete=rows.filter(r=>r.usageKnown===r.modelCalls && r.tokens!=null)
  return {strict:count(r=>r.pass),draft:count(r=>r.draft),scopeAborts:rows.filter(r=>r.error==='AGENT_SCOPE_DENIED').length,errors:Object.fromEntries([...new Set(rows.map(r=>r.error).filter(Boolean))].map(e=>[e,rows.filter(r=>r.error===e).length])),
    top1:count(r=>r.top1,faults),directRefs:frac(sum(rows,r=>r.direct),sum(rows,r=>r.refs)),correctAbstain:count(r=>r.abstain,insuff),
    healthyCorrect:count(r=>r.healthyCorrect,healthy),healthyFalsePositive:count(r=>r.healthyFalsePositive,healthy),
    latencyP50ms:quantile(elapsed,.5),latencyP95ms:quantile(elapsed,.95),firstEvidenceP50ms:quantile(first,.5),firstEvidenceCoverage:frac(first.length,faults.length),
    averageTools:sum(rows,r=>r.tools)/rows.length,meanTokensFullyAccounted:complete.length?sum(complete,r=>r.tokens)/complete.length:null,
    fullyAccountedRuns:complete.length,totalKnownTokens:sum(rows,r=>r.tokens??0),usageCoverage:frac(sum(rows,r=>r.usageKnown),sum(rows,r=>r.modelCalls))}
}
export function compare(rows){
  const b=rows.filter(r=>r.arm==='baseline'),o=rows.filter(r=>r.arm==='optimized');if(!b.length) return {optimized:describe(o)}
  let wins=0,losses=0,bothPass=0,bothFail=0;const deltas={}
  for(const base of b){const opt=o.find(r=>r.id===base.id&&r.rep===base.rep);if(!opt)throw Error('Incomplete pair');if(base.pass===opt.pass){if(base.pass)bothPass++;else bothFail++}else if(opt.pass)wins++;else losses++
    deltas[base.id]=(deltas[base.id]??0)+Number(opt.pass)-Number(base.pass)}
  // Exact case-level paired sign flip, 3 repeats within each case kept together (holdout only).
  const d=Object.values(deltas).filter(Boolean),obs=Math.abs(d.reduce((s,x)=>s+x,0)),p=Array.from({length:2**d.length},(_,mask)=>Math.abs(d.reduce((s,x,i)=>s+((mask>>i)&1?-x:x),0))).filter(v=>v>=obs).length/2**d.length
  return {baseline:describe(b),optimized:describe(o),pairedStrict:{wins,losses,bothPass,bothFail,caseNet:deltas,...(rows.every(r=>r.set==='holdout')?{caseSignFlipTwoSidedP:p}:{})}}
}
export async function summarize(dir,dev=false){
  const digest=createHash('sha256').update((await readFile(new URL('./scorer.mjs',import.meta.url),'utf8')).replaceAll('\r\n','\n')).digest('hex')
  if(digest!=='5b1f7d191c2d819794d0b8ce4c5a6a51b79fcdfe4743c4501ccb04cb3b2d65c0')throw Error('Different scorer')
  const development=await json(new URL('./frozen/judge/truth.json',import.meta.url)),held=dev?{}:await json(new URL('./frozen/judge/holdout.json',import.meta.url)),rows=[],runs=new Set(),files=await readdir(join(dir,'receipts'))
  for(const [id,t] of Object.entries({...development,...held})) for(let rep=1;rep<=(dev?1:3);rep++) for(const arm of dev?['optimized']:['baseline','optimized']){
    const r=await json(join(dir,'receipts',`${id}-${rep}-${arm}.json`));if(r.id!==id||r.rep!==rep||r.arm!==arm||!r.runId||runs.has(r.runId))throw Error('Mismatched run identity');runs.add(r.runId);rows.push(scores(r,t,id in held?'holdout':'ablation'))
  }
  if(files.length!==rows.length)throw Error('Unexpected receipts');const result={model:'deepseek-flash',baselineCommit:'4c046e1',judge:digest,all:compare(rows),ablation:compare(rows.filter(r=>r.set==='ablation'))};if(!dev)result.holdout=compare(rows.filter(r=>r.set==='holdout'));return {...result,rows}
}
if(process.argv[1]&&import.meta.url===pathToFileURL(process.argv[1]).href)console.log(JSON.stringify(await summarize(process.argv[2],process.argv[3]==='--dev'),null,2))
