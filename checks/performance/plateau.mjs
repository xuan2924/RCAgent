import {settings,statistics,observe,openLane,percentileUpperBound,runLoad} from './load.mjs'
import {session} from '../evaluation/eval.mjs'
import {randomUUID} from 'node:crypto'
import {execFile} from 'node:child_process'
import {promisify} from 'node:util'
import {readFile,mkdir,writeFile} from 'node:fs/promises'
import {setTimeout as delay} from 'node:timers/promises'
import {pathToFileURL} from 'node:url'
const exec=promisify(execFile)
export function histogram(values){const stats=statistics();for(const n of values)observe(stats,n);return {samples:values.length,p50UpperBoundMs:percentileUpperBound(stats,.5),p95UpperBoundMs:percentileUpperBound(stats,.95),p99UpperBoundMs:percentileUpperBound(stats,.99)}}
export async function plateau(env){
  const cfg=settings(env),tier=env.PERF_TIER,rps=Number(env.PERF_DIAGNOSIS_RPS)
  if(!/^[a-z][a-z0-9-]{0,16}$/.test(tier)||!Number.isFinite(rps)||rps<=0||rps>25)throw Error('Invalid tier or diagnostic RPS')
  const marker=(await readFile(new URL(`./.runs/${cfg.run}`,import.meta.url),'utf8')).trim().split(/\r?\n/)
  if(env.PERF_AUTHORIZED!=='yes'||env.PERF_PROJECT!==cfg.project||marker[0]!==cfg.project||marker[1]!==new URL(cfg.url).port)throw Error('Dedicated authorized project required')
  cfg.service+=`-${tier}`
  const names={};for(const svc of ['postgres','clickhouse','kafka','backend']){
    const ids=(await exec('docker',['ps','-q','--filter',`label=com.docker.compose.project=${cfg.project}`,'--filter',`label=com.docker.compose.service=${svc}`])).stdout.trim().split(/\r?\n/)
    if(ids.length!==1||!ids[0])throw Error(`Missing dedicated ${svc}`); names[svc]=ids[0]
  }
  const dx=async(s,...args)=>(await exec('docker',['exec',names[s],...args],{timeout:25000})).stdout.trim()
  const pg=q=>dx('postgres','psql','-XAt','-v','ON_ERROR_STOP=1','-U','rcagent','-d','rcagent','-c',q)
  const ch=q=>dx('clickhouse','sh','-c','exec clickhouse-client --user "$CLICKHOUSE_USER" --password "$CLICKHOUSE_PASSWORD" --database rcagent --query "$1"','sh',q)
  const where=`service='${cfg.service}'`,active=`${where} AND status IN ('QUEUED','RUNNING','WAITING_APPROVAL')`
  if(Number(await pg(`SELECT count(*) FROM diagnosis_task WHERE ${where}`))||Number(await ch(`SELECT count() FROM logs WHERE ${where}`)))throw Error('Tier already used')
  const api=await session({url:cfg.url},{EVAL_ADMIN_PASSWORD:env.PERF_ADMIN_PASSWORD,EVAL_ADMIN_USERNAME:env.PERF_ADMIN_USERNAME});const stats=statistics(),queueSamples=[]
  let running=true
  const sample=(async()=>{while(running){const row=await pg(`SELECT count(*) FILTER(WHERE status='QUEUED'),COALESCE(max(extract(epoch FROM(clock_timestamp()-created_at))*1000) FILTER(WHERE status='QUEUED'),0)::int,(SELECT count(*) FROM pg_stat_activity WHERE wait_event_type='Lock') FROM diagnosis_task WHERE ${active}`);queueSamples.push(row.split('|').map(Number));await delay(2000)}})()
  const start=performance.now(),deadline=start+cfg.durationSeconds*1000
  try{
    const diagnosis=openLane(rps,8,stats,start,deadline,async()=>{stats.attempted++;let t=performance.now();try{const end=new Date();await api('/api/tasks',{service:cfg.service,symptom:'Synthetic queue measurement',start:new Date(+end-60000).toISOString(),end:end.toISOString(),requestId:randomUUID()});stats.succeeded++;stats.statuses[201]=(stats.statuses[201]??0)+1}catch(e){stats.failed++;stats.statuses[e.status??'network']=(stats.statuses[e.status??'network']??0)+1;if(!e.status||e.status>=500)stats.uncertain++}finally{observe(stats,performance.now()-t)}})
    const [telemetry]=await Promise.all([runLoad(cfg,env),diagnosis]);let finalRows=0,backlog=0;const drain=performance.now()
    do{finalRows=Number(await ch(`SELECT count() FROM logs FINAL WHERE ${where}`));backlog=Number(await pg(`SELECT count(*) FROM diagnosis_task WHERE ${active}`));if(finalRows>=telemetry.ingest.acceptedRows&&!backlog)break;await delay(500)}while(performance.now()-drain<60000)
    const taskRows=(await pg(`SELECT status,coalesce(failure,''),attempts,coalesce((extract(epoch FROM(started_at-t.created_at))*1000)::int,-1),coalesce((extract(epoch FROM(r.created_at-started_at))*1000)::int,-1),completed_run IS NOT NULL FROM diagnosis_task t LEFT JOIN agent_report r ON r.run_id=t.completed_run WHERE ${where}`)).split(/\r?\n/).filter(Boolean).map(s=>s.split('|'))
    const cli='KAFKA_HEAP_OPTS="-Xms16m -Xmx64m" /opt/kafka/bin/'
    const lag=await dx('kafka','sh','-c',`${cli}kafka-consumer-groups.sh --bootstrap-server kafka:9092 --group rcagent-logs-v1 --describe`)
    const lagRows=lag.split(/\r?\n/).map(s=>s.trim().split(/\s+/)).filter(s=>s[1]==='rcagent.logs.v1');if(!lagRows.length||lagRows.some(s=>!/^\d+$/.test(s[5]) && !(s[3]==='-' && s[4]==='0' && s[5]==='-')))throw Error('Unknown lag')
    const invalid=await dx('kafka','sh','-c',`${cli}kafka-get-offsets.sh --bootstrap-server kafka:9092 --topic rcagent.logs.v1.invalid`)
    if(!invalid.match(/^rcagent\.logs\.v1\.invalid:\d+:\d+/m))throw Error('Unknown invalid topic offsets')
    const visibility=await ch(`SELECT count(),quantilesExact(0.5,0.95,0.99)(toUnixTimestamp64Milli(ingestedAt)-timestampMillis) FROM logs FINAL WHERE ${where}`)
    return {tier,telemetry,diagnosis:{rps,offered:stats.scheduled,...stats,admitted:taskRows.length,claimed:taskRows.filter(r=>+r[2]>0).length,published:taskRows.filter(r=>r[5]==='t').length,expired:taskRows.filter(r=>r[1]==='QUEUE_TIMEOUT').length,failures:[...new Set(taskRows.map(r=>r[1]).filter(Boolean))],queueDelay:histogram(taskRows.map(r=>+r[3]).filter(n=>n>=0)),serviceToDraft:histogram(taskRows.map(r=>+r[4]).filter(n=>n>=0)),maxSampledQueueAgeMs:Math.max(...queueSamples.map(r=>r[1])),maxSampledLockWaiters:Math.max(...queueSamples.map(r=>r[2])),queueSamples},reconciliation:{finalRows,acceptedRows:telemetry.ingest.acceptedRows,remainingOpen:backlog,lag:lagRows.reduce((n,r)=>n+(r[5]==='-'?0:Number(r[5])),0),invalidEndOffsets:invalid,visibilityMsCountAndQuantiles:visibility}}
  } finally {running=false;await sample}
}
if(process.argv[1]&&import.meta.url===pathToFileURL(process.argv[1]).href){plateau(process.env).then(async r=>{const d=new URL('./results/',import.meta.url);await mkdir(d,{recursive:true});await writeFile(new URL(`${r.telemetry.config.run}-${r.tier}.json`,d),JSON.stringify(r,null,2),{flag:'wx'});console.log(r.tier,r.diagnosis.admitted,r.diagnosis.published,r.reconciliation.finalRows)}).catch(e=>{console.error('Plateau failed:',e.status??e.code??e.name);process.exitCode=1})}
