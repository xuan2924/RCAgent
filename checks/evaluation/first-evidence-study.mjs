// Facilitator worksheet; no simulated participants and no built-in outcomes.
import {readFile} from 'node:fs/promises'
import {pathToFileURL} from 'node:url'
const limitSeconds = 300
export function worksheet() {
  return ['A','B'].flatMap((reader,r) => Array.from({length:6},(_,slot) => {
    const i=(slot+2*r)%6
    return {reader,slot:slot+1,case:`S${i+1}`,arm:(i+r)%2?'assisted':'manual',status:null,seconds:null}
  }))
}
const median = xs => { const a=xs.toSorted((x,y)=>x-y); return a.length?(a[(a.length-1)>>1]+a[a.length>>1])/2:null }
export function summarizeStudy(rows) {
  const plan=worksheet()
  if(!Array.isArray(rows)||rows.length!==plan.length) throw Error('Incomplete study; no aggregate produced')
  for (let i=0;i<plan.length;i++) {
    const t=rows[i]
    if(!t||['reader','slot','case','arm'].some(k=>t[k]!==plan[i][k])) throw Error('Assignment differs from locked worksheet')
    if(!['correct','wrong','timeout'].includes(t.status)||!Number.isFinite(t.seconds)||t.seconds<=0||t.seconds>limitSeconds||t.status==='timeout'&&t.seconds!==limitSeconds) throw Error('Each trial needs adjudication and a valid time, including timeouts')
  }
  const arms={}
  for(const arm of ['manual','assisted']) {
    const trials=rows.filter(t=>t.arm===arm), faults=trials.filter(t=>['S1','S2','S3','S4'].includes(t.case)), controls=trials.filter(t=>!faults.includes(t))
    arms[arm]={localized:faults.filter(t=>t.status==='correct').length,faultCases:faults.length,
      wrongFaults:faults.filter(t=>t.status==='wrong').length,timedOutFaults:faults.filter(t=>t.status==='timeout').length,
      correctControls:controls.filter(t=>t.status==='correct').length,controlCases:controls.length,
      controls:controls.map(({case:id,status})=>({case:id,status})),
      medianSecondsAmongLocalized:median(faults.filter(t=>t.status==='correct').map(t=>t.seconds))}
  }
  const paired=[]
  for(const id of ['S1','S2','S3','S4']) {
    const a=rows.find(t=>t.case===id&&t.arm==='assisted'),m=rows.find(t=>t.case===id&&t.arm==='manual')
    if(a.status==='correct'&&m.status==='correct') paired.push({case:id,manualMinusAssistedSeconds:m.seconds-a.seconds})
  }
  return {arms,pairedBothCorrect:paired,pairedMedianSecondsSaved:median(paired.map(t=>t.manualMinusAssistedSeconds))}
}
if(process.argv[1]&&import.meta.url===pathToFileURL(process.argv[1]).href){
  const args=process.argv.slice(2)
  if(args.length===1&&args[0]==='--template') console.log(JSON.stringify(worksheet(),null,2))
  else if(args.length===2&&args[0]==='--summarize') console.log(JSON.stringify(summarizeStudy(JSON.parse(await readFile(args[1],'utf8'))),null,2))
  else throw Error('Use --template or --summarize <adjudicated.json>')
}
