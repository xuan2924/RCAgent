// Independent synthetic fixtures: no mock-orders topology, IDs, common log text or window reused.
import {createHash} from 'node:crypto'
const ids=['19af','ea72','c91d','186c','64db','7ca3']
export const holdoutIds=()=>[...ids]
const hash=s=>createHash('sha256').update(s).digest('hex')
export function holdoutFor(id) {
  const i=ids.indexOf(id); if(i<0) throw Error('Unknown holdout')
  const service=['settlement','shipment','catalog-reader','render-worker','mail-router','receipt-api'][i]
  const instance=service+'-az2', traceId=hash(service).slice(0,32), shared={service,instance,traceId}
  const span=(n,parent,name,kind,offsetMs,durationMs,status='OK')=>({...shared,spanId:n.toString(16).padStart(16,'0'),parentSpanId:parent?parent.toString(16).padStart(16,'0'):'',name,kind,offsetMs,durationMs,status,statusMessage:'',attributes:{}})
  const spans=[span(1,0,['settle batch','dispatch shipment','catalog refresh','encode frame','deliver message','issue receipt'][i],'SERVER',500, i===4?18:4200,i===4?'OK':'ERROR')]
  const logs=[], metrics=[]
  function log(message,severity='ERROR') { const h=hash(message); logs.push({...shared,eventId:`${h.slice(0,8)}-${h.slice(8,12)}-4${h.slice(13,16)}-a${h.slice(17,20)}-${h.slice(20,32)}`,spanId:spans[0].spanId,offsetMs:4750,severity,message}) }
  if(i===0) {spans.push(span(2,1,'reserve ledger','INTERNAL',600,3200));log('Connection pool exhausted while reserving ledger session')}
  if(i===1) {spans.push(span(2,1,'dispatch parcel','INTERNAL',560,3000),span(3,2,'HTTP carrier-directory','CLIENT',615,2800));log('Parcel dispatch exceeded service deadline')}
  if(i===2) {spans.push(span(2,1,'decode catalogue record','INTERNAL',550,15,'ERROR'));log('release r17: deserialize failed: incompatible schema for field item_number')}
  if(i===3) {spans.push(span(2,1,'compute.render','INTERNAL',550,3300));log('CPU throttle: cgroup quota exhausted during frame compute')}
  if(i===4) {log('Periodic health probe completed successfully','INFO');spans.push(span(2,1,'ack mail','INTERNAL',505,8))}
  if(i===5) {log('Response deadline exceeded');for(let n=2;n<=30;n++)spans.push(span(n,1,'dispatch stage','INTERNAL',500+n*10,8));spans.push(span(31,1,'HTTP tax-directory','CLIENT',900,2700))}
  return {task:{service,symptom:'Assess this observation interval and cite evidence.'},window:{startOffsetMs:0,endOffsetMs:12000},logs,metrics,spans}
}
