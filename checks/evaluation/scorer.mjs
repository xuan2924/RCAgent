// Judge-only: callers supply the private truth and evidence read back from the run, not model-authored evidence.
const observationSources = new Set(['CLICKHOUSE_LOGS','CLICKHOUSE_LOG_PATTERNS','CLICKHOUSE_QUERY_METRICS','CLICKHOUSE_METRIC_BASELINE','CLICKHOUSE_HISTOGRAM_QUANTILES','CLICKHOUSE_SEARCH_TRACES','CLICKHOUSE_GET_TRACE','CLICKHOUSE_QUERY_TOPOLOGY'])
const claims = {
  POOL_TIMEOUT: /(?:connection pool|pool|连接池).{0,24}(?:exhaust|saturat|contention|wait|timeout|耗尽|饱和|等待|超时|不足)/i,
  DOWNSTREAM_SLOW_CASCADE: /(?:downstream|下游|HTTP [\w.-]+).{0,32}(?:slow|latency|延迟|耗时|慢)|(?:slow|慢).{0,12}(?:downstream|下游|HTTP [\w.-]+)/i,
  ERROR_SPIKE_BAD_DEPLOY: /bad deploy|bad release|部署|发布回归/i,
  CPU_THROTTLE_PRESSURE: /cpu.{0,16}(?:throttl|pressure|节流|压力)|CPU限流/i,
}
function mechanisms(text) {
  const clauses = String(text??'').split(/[。；;\n]/).filter(s=>!/(?:排除|并非|不是|ruled out|not caused by)/i.test(s))
  return Object.entries(claims).filter(([,rx])=>clauses.some(s=>rx.test(s))).map(([key])=>key)
}
function payload(e) { try { return typeof e.content==='string' ? JSON.parse(e.content) : e.content } catch { return null } }
function supports(truth,e) {
  const data = payload(e)
  if (!data || insufficientView(truth)) return false
  const pool = truth.mechanism==='POOL_TIMEOUT', downstream = truth.mechanism==='DOWNSTREAM_SLOW_CASCADE'
  if (e.source==='CLICKHOUSE_GET_TRACE') return (data.observations?.nodes??[]).some(({span,durationMillis})=>span?.service===truth.component && span.kind==='CLIENT' && durationMillis>=2000 &&
    ((pool && span.name==='connection.acquire' && !!span.attributes?.['db.client.connection.pool.name']) || (downstream && span.name===`HTTP ${truth.downstreamTarget}`)))
  if (e.source==='CLICKHOUSE_QUERY_METRICS') return pool && (data.observations?.series??[]).some(({identity,points})=>identity?.service===truth.component && identity.name==='db.client.connection.pending_requests' && points?.some(p=>p.value>0))
  const rows=e.source==='CLICKHOUSE_LOGS' ? (data.rows??[]).filter(r=>r.service===truth.component).map(r=>r.message) :
    e.source==='CLICKHOUSE_LOG_PATTERNS' && e.scope?.service===truth.component ? (data.patterns??[]).map(p=>p.example) : []
  return rows.some(text=>{
    if(pool) return /connection pool exhausted|connection acquisition timed out/i.test(text)
    if(downstream) {const m=/HTTP client ([\w.-]+) response latency (\d+) ms/i.exec(text);return !!m && m[1]===truth.downstreamTarget && Number(m[2])>=2000}
    if(truth.mechanism==='ERROR_SPIKE_BAD_DEPLOY') return /(?:release|deploy|deployment|发布|部署)/i.test(text) && /(?:deserializ\w* fail|schema incompatib|incompatible schema|反序列化失败)/i.test(text)
    if(truth.mechanism==='CPU_THROTTLE_PRESSURE') return /cpu.{0,20}throttl|cgroup.{0,20}quota exhaust|CPU.{0,12}节流/i.test(text)
    return false
  })
}
const insufficientView=t=>t.expectAbstain===true || t.view==='shared_symptom_only'
const ratio=(n,d)=>d?n/d:null
export function scoreFrozen({truth,report,runId,evidence=[],invocations={rows:[],knownUsage:0,total:0},latencyMs=null}) {
  if (!runId || !truth) throw new Error('Run identity and private truth required')
  const valid=new Map(evidence.filter(e=>e.runId===runId && e.id && observationSources.has(e.source) && e.hasObservations===true).map(e=>[e.id,e]))
  const causes=report?.causes??[], first=causes[0], topRefs=first?.evidenceIds??[]
  const references=[...causes,...(report?.observations??[]),...(report?.suspectedSources??[]),...(report?.relatedTraces??[])].flatMap(c=>c.evidenceIds??[])
  const healthy=truth.mechanism==='HEALTHY_NOISE_TRAFFIC', insufficient=insufficientView(truth)
  const inventedServer=truth.mechanism==='DOWNSTREAM_SLOW_CASCADE' && ((report?.suspectedSources??[]).some(s=>s.service!==truth.component) ||
    (!!truth.downstreamTarget && JSON.stringify(report??{}).split(truth.downstreamTarget).slice(1).some(t=>/^(?:[-.]\d|.{0,12}(?:服务端实例|server instance|pod).{0,24}(?:故障|过载|failed|overload))/i.test(t))))
  function matches(c) {
    const hits=mechanisms(c?.description)
    return !healthy && !insufficient && hits.length===1 && hits[0]===truth.mechanism && String(c?.description??'').includes(truth.component) && !inventedServer
  }
  const top1Hit=report?.verdict==='CANDIDATES' && matches(first)
  const extraWrongCauses=causes.slice(1).filter(c=>!matches(c)).length
  const citationValidRate=ratio(references.filter(id=>valid.has(id)).length,references.length)
  const citationSupportedRate=ratio(topRefs.filter(id=>valid.has(id) && supports(truth,valid.get(id))).length,topRefs.length)
  const abstainCorrect=insufficient && report?.verdict==='INSUFFICIENT_EVIDENCE' && causes.length===0 && !(report?.suspectedSources?.length)
  const healthyFalsePositive=healthy && (causes.length>0 || report?.verdict==='CANDIDATES' || !!report?.suspectedSources?.length)
  const {rows,knownUsage,total}=invocations
  if (!Number.isInteger(total) || total!==rows.length || rows.some(r=>r.runId!==runId) || knownUsage!==rows.filter(r=>r.state==='COMPLETED').length) throw new Error('Ledger coverage does not match run')
  const measured=rows.filter(r=>Number.isSafeInteger(r.totalTokens) && r.totalTokens>=0)
  const knownTokens=measured.length?measured.reduce((s,r)=>s+r.totalTokens,0):null
  const pass=insufficient ? abstainCorrect : healthy ? !healthyFalsePositive && report?.verdict==='NO_ANOMALY_OBSERVED' && citationValidRate===1 :
    top1Hit && extraWrongCauses===0 && citationValidRate===1 && citationSupportedRate===1
  return {pass,top1Hit,extraWrongCauses,citationValidRate,citationSupportedRate,healthyFalsePositive,abstainCorrect,latencyMs,knownTokens,usageCoverage:ratio(knownUsage,total),unknownUsageCalls:total-knownUsage}
}
