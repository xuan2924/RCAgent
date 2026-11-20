import {randomUUID,createHash} from 'node:crypto'
import {readFile,mkdir,writeFile} from 'node:fs/promises'
import {resolve,join} from 'node:path'
import {pathToFileURL} from 'node:url'
import {parseArgs,isDeepStrictEqual} from 'node:util'
import {setTimeout as delay} from 'node:timers/promises'
import {bundleFor,caseIds,shuffledIds} from './frozen/bundles.mjs'
import {holdoutFor,holdoutIds} from './frozen/holdout.mjs'
import {rebaseBundle,loadFrozen} from './loader.mjs'
import {scoreFrozen} from './scorer.mjs'
import {diagnose,project} from './rule-baseline.mjs'
import {settings,session,cancelAndConfirm} from './eval.mjs'
const scorerDigest=createHash('sha256').update((await readFile(new URL('./scorer.mjs',import.meta.url),'utf8')).replaceAll('\r\n','\n')).digest('hex')
if(scorerDigest!=='5b1f7d191c2d819794d0b8ce4c5a6a51b79fcdfe4743c4501ccb04cb3b2d65c0')throw Error('Scorer differs from pre-run lock')
const modes=['rule','single-agent','multi-role'], pending='NOT_RUN_PENDING_LIVE_MODEL'
const truth={};for(const file of ['truth','holdout'])Object.assign(truth,JSON.parse(await readFile(new URL(`./frozen/judge/${file}.json`,import.meta.url))))
const sum=(rows,fn)=>rows.reduce((n,r)=>n+fn(r),0)
export function summarize(rows){return {trials:rows.length,passed:sum(rows,r=>+r.metrics.pass),independentHoldoutCases:new Set(rows.filter(r=>r.set==='holdout').map(r=>r.id)).size}}
export async function paired({mode='rule',ids=shuffledIds([...caseIds(),...holdoutIds()]),live={},prepare=async()=>{},model=null}){
  if(![...modes,'all'].includes(mode))throw Error('Unknown mode')
  const strategies=mode==='all'?modes:[mode],rows=[],blind=[]
  for(const id of ids){const held=holdoutIds().includes(id),bundle=held?holdoutFor(id):bundleFor(id),anchor=Date.now()-300000,world=rebaseBundle(bundle,anchor)
    if(strategies.some(s=>s!=='rule')) await prepare(bundle,anchor)
    for(let repeat=1;repeat<=3;repeat++)for(const strategy of (repeat%2?strategies:[...strategies].reverse())){
      const began=performance.now();let record
      if(strategy==='rule'){const runId=randomUUID(),evidence=project(world,runId);record={runId,evidence,report:diagnose(world.task,evidence),invocations:{rows:[],knownUsage:0,total:0},state:'OFFLINE_RULE'}}
      else record=await live[strategy](world.task)
      const duration=record.latencyMs??Math.round((performance.now()-began)*1000)/1000
      const metrics=scoreFrozen({...record,truth:truth[id],latencyMs:duration})
      const {report,invocations}=record, refs=[...(report?.causes??[]),...(report?.observations??[]),...(report?.suspectedSources??[]),...(report?.relatedTraces??[])].flatMap(c=>c.evidenceIds??[]),top=report?.causes?.[0]?.evidenceIds?.length??0
      const fraction=(rate,n)=>({numerator:n?Math.round(rate*n):0,denominator:n})
      const blindId=randomUUID(); rows.push({id,set:held?'holdout':'ablation',repeat,strategy,blindId,state:record.state,model:strategy==='rule'?null:model,
        metrics,counts:{validReferences:fraction(metrics.citationValidRate,refs.length),supportingReferences:fraction(metrics.citationSupportedRate,top),knownUsage:{numerator:invocations.knownUsage,denominator:invocations.total}}})
      // Blind packet has only the synthetic case observations and the report; never include ledger, mode, judge truth or score.
      blind.push({blindId,report,observations:record.evidence.map(e=>({id:e.id,source:e.source,content:e.content}))})
    }
  }
  return {createdAt:new Date().toISOString(),scorerDigest,mode,model,summary:summarize(rows),status:Object.fromEntries(modes.map(s=>[s,strategies.includes(s)?'RUN':s==='rule'?'NOT_RUN':pending])),rows,blind:shuffledIds(blind)}
}
export function liveRunner(api,timeoutSeconds){return async task=>{
  const start=performance.now(),created=await api('/api/tasks',{...task,requestId:randomUUID()}),path=`/api/tasks/${encodeURIComponent(created.id)}`
  let view
  try{while(performance.now()-start<timeoutSeconds*1000){view=await api(path);if(['COMPLETED','FAILED','CANCELLED','NEEDS_ATTENTION'].includes(view.status))break;await delay(500)}}
  finally{if(!['COMPLETED','FAILED','CANCELLED','NEEDS_ATTENTION'].includes(view?.status))view=await cancelAndConfirm(api,created.id)}
  const latencyMs=Math.round(performance.now()-start),pub=await api(path+'/report');let runId=pub.runId
  if(!runId){let cursor='0';for(;;){const events=await api(`${path}/events?after=${cursor}`);if(!events.length)break;runId=events.at(-1).runId;const next=events.at(-1).id;if(BigInt(next)<=BigInt(cursor))throw Error('Invalid event cursor');cursor=next}}
  if(!runId)throw Error('No run identity: cannot certify usage')
  const suffix=`?run=${encodeURIComponent(runId)}`;const [evidence,invocations]=await Promise.all([api(path+'/evidence'+suffix),api(path+'/invocations'+suffix)])
  return {runId,report:pub.state==='PUBLISHED'?pub.report:null,state:view.status,evidence,invocations,latencyMs}
}}
export async function liveOptions(mode,env){
  if(!['all','single-agent','multi-role'].includes(mode)||env.EVAL_AUTHORIZED!=='yes'||env.EVAL_FROZEN_ISOLATED!=='yes'||!env.EVAL_ADMIN_PASSWORD||!env.EVAL_MODEL_VERSION)throw Error('Explicit isolation, pinned model and credentials required')
  const selected=mode==='all'?modes.slice(1):[mode],live={};let reference,firstUrl
  for(const s of selected){const raw=env[s==='single-agent'?'EVAL_SINGLE_URL':'EVAL_MULTI_URL'];if(!raw)throw Error('Dedicated deployment endpoint required');const config=settings({...env,EVAL_URL:raw});if(firstUrl===config.url)throw Error('Modes need separate deployments');firstUrl=config.url
    const api=await session(config,env),cfg=await api('/api/configuration/agent'),policy=await api('/api/configuration/tool-policy');if(!cfg.keyConfigured||cfg.settings.model!==env.EVAL_MODEL_VERSION)throw Error('Model unavailable or unpinned')
    const compare={settings:cfg.settings,policy};if(reference&&!isDeepStrictEqual(reference,compare))throw Error('Configuration mismatch: budget, roles, tools, prompt or model');reference=compare
    live[s]=liveRunner(api,config.timeoutSeconds)
  }
  return {model:env.EVAL_MODEL_VERSION,live,prepare:(bundle,anchorEpochMs)=>loadFrozen(bundle,{database:env.EVAL_CH_DATABASE,origin:env.EVAL_CH_URL,anchorEpochMs,env})}
}
async function main(){const {values}=parseArgs({options:{mode:{type:'string',default:'rule'},out:{type:'string'}}});const mode=values.mode
  const run=await paired({mode,...(mode==='rule'?{}:await liveOptions(mode,process.env))}),out=resolve(values.out??`docs/evidence/stage-5/holdout-eval/run-${randomUUID()}`)
  await mkdir(out,{recursive:true});const blind=run.blind;delete run.blind
  const files={'results.json':JSON.stringify(run,null,2)+'\n','blind-packets.json':JSON.stringify(blind,null,2)+'\n','blind-review.csv':'blindId,reviewer,mechanism_supported,component_observed,overclaim,decision,reason,disagreement_resolution\n'+blind.map(p=>`${p.blindId},,,,,,,`).join('\n')+'\n'}
  for(const [name,data] of Object.entries(files))await writeFile(join(out,name),data,{flag:'wx'})
  await writeFile(join(out,'SHA256SUMS'),Object.entries(files).map(([name,data])=>createHash('sha256').update(data).digest('hex')+'  '+name).join('\n')+'\n',{flag:'wx'});console.log(out,run.summary)
}
if(process.argv[1]&&import.meta.url===pathToFileURL(process.argv[1]).href)main().catch(e=>{console.error(e.message);process.exitCode=1})
