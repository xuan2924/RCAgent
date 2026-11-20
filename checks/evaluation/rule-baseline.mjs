// Only the projector sees raw frozen rows. The competitor receives saved, bounded observations.
import {randomUUID} from 'node:crypto'
export function project(world,runId) {
  const {task}=world, ids=new Set(world.logs.filter(l=>l.service===task.service).map(l=>l.traceId))
  const evidence=[]
  const save=(source,content,observed)=>evidence.push({id:randomUUID(),runId,source,hasObservations:observed,content:JSON.stringify(content)})
  const logs=world.logs.filter(l=>l.service===task.service).sort((a,b)=>b.timestampMillis-a.timestampMillis).slice(0,20)
  save('CLICKHOUSE_LOGS',{rows:logs.map(({service,instance,severity,message})=>({service,instance,severity,message:message.slice(0,3000)}))},!!logs.length)
  for(const trace of ids){const nodes=world.spans.filter(s=>s.traceId===trace).sort((a,b)=>Number(BigInt(a.startNanos)-BigInt(b.startNanos)))
    save('CLICKHOUSE_GET_TRACE',{agentViewTruncated:nodes.length>30,observations:{nodes:nodes.slice(0,30).map(s=>({span:{service:s.service,name:s.name,kind:s.kind,status:s.status,attributes:JSON.parse(s.attributesJson)},durationMillis:Number(BigInt(s.endNanos)-BigInt(s.startNanos))/1e6}))}},!!nodes.length)}
  for(const m of world.metrics.filter(m=>m.service===task.service))save('CLICKHOUSE_QUERY_METRICS',{observations:{series:[{identity:{service:m.service,name:m.name},points:[{value:m.value}]}]}},true)
  return evidence
}
export function diagnose(task,evidence){
  const clues=[];let healthy=null,abnormal=false
  for(const e of evidence){const data=JSON.parse(e.content);const add=text=>clues.push({description:`${task.service}: ${text}`,evidenceIds:[e.id]})
    for(const r of data.rows??[]) {
      if(/connection pool exhausted/i.test(r.message)) add('connection pool exhausted')
      if(/HTTP client \S+ response latency (\d+) ms/i.exec(r.message)?.[1]>=2000)add('slow downstream client call')
      if(/release.*deserialize failed.*schema/i.test(r.message))add('bad release: incompatible schema during deserialization')
      if(/CPU throttle.*quota exhausted/i.test(r.message))add('CPU throttling during compute')
      if(r.severity==='ERROR')abnormal=true
      if(r.severity==='INFO' && /probe completed successfully/i.test(r.message)) healthy=e.id
    }
    for(const {span,durationMillis} of data.observations?.nodes??[]){if(span.status==='ERROR')abnormal=true
      if(span.kind==='CLIENT' && durationMillis>=2000){if(span.name==='connection.acquire')add('connection pool wait');else if(span.name.startsWith('HTTP '))add(`slow downstream client call ${span.name}`)}}
    for(const s of data.observations?.series??[])if(s.identity.name==='db.client.connection.pending_requests' && s.points.some(p=>p.value>0))add('connection pool contention')
  }
  const first=clues[0], normal=!first&&healthy&&!abnormal
  return {verdict:first?'CANDIDATES':normal?'NO_ANOMALY_OBSERVED':'INSUFFICIENT_EVIDENCE',summary:first?.description??(normal?'No anomaly observed':'Insufficient discriminating observations'),affectedServices:first||normal?[task.service]:[],causes:first?[first]:[],observations:first?[first]:normal?[{description:'Successful probe',evidenceIds:[healthy]}]:[],missingData:first||normal?[]:['No visible discriminating signal'],uncertainties:[],recommendations:[],relatedTraces:[],suspectedSources:[]}
}
