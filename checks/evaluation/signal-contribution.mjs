// Paired information ablation, not a human-time or model-quality benchmark.
import {readFile} from 'node:fs/promises'
import {createHash} from 'node:crypto'
import {pathToFileURL} from 'node:url'
import {caseIds, bundleFor} from './frozen/bundles.mjs'
import {holdoutIds, holdoutFor} from './frozen/holdout.mjs'
import {rebaseBundle} from './loader.mjs'
import {diagnose, project} from './rule-baseline.mjs'
import {scoreFrozen} from './scorer.mjs'

const arms = {logs: [], logsMetrics: ['CLICKHOUSE_QUERY_METRICS'], logsTrace: ['CLICKHOUSE_GET_TRACE'], full: ['CLICKHOUSE_GET_TRACE','CLICKHOUSE_QUERY_METRICS']}
export function runCase(bundle, truth) {
  const world = rebaseBundle(bundle, Date.UTC(2026,0,1)), runId = 'paired-offline'
  const all = project(world, runId)
  return Object.fromEntries(Object.entries(arms).map(([arm, extra]) => {
    const visible = all.filter(e => e.source === 'CLICKHOUSE_LOGS' || extra.includes(e.source))
    const report = diagnose(world.task, visible)
    const m = scoreFrozen({truth, report, runId, evidence: visible})
    return [arm, {verdict: report.verdict, pass: m.pass, supportedHit: m.top1Hit && m.citationSupportedRate === 1,
      visibleSources: [...new Set(visible.map(e => e.source))], citedSources: report.causes.flatMap(c => c.evidenceIds.map(id => visible.find(e => e.id === id).source))}]
  }))
}
export async function experiment() {
  const hash = async path => createHash('sha256').update((await readFile(new URL(path,import.meta.url),'utf8')).replaceAll('\r\n','\n')).digest('hex')
  const scorer = await hash('./scorer.mjs')
  if (scorer !== '5b1f7d191c2d819794d0b8ce4c5a6a51b79fcdfe4743c4501ccb04cb3b2d65c0') throw Error('Unexpected scorer revision')
  const sets = {}
  for (const [set, ids, load, file] of [['holdout',holdoutIds(),holdoutFor,'holdout'],['developmentViews',caseIds(),bundleFor,'truth']]) {
    const truth = JSON.parse(await readFile(new URL(`./frozen/judge/${file}.json`,import.meta.url)))
    const rows = ids.map(id => ({id, arms: runCase(load(id),truth[id])}))
    sets[set] = {rows, summary: Object.fromEntries(Object.keys(arms).map(arm => [arm,{
      passed: rows.filter(r => r.arms[arm].pass).length, total: rows.length,
      gainedVsLogs: rows.filter(r => !r.arms.logs.pass && r.arms[arm].pass).map(r => r.id),
      lostVsLogs: rows.filter(r => r.arms.logs.pass && !r.arms[arm].pass).map(r => r.id)}]))}
  }
  return {method:'fixed rules; same case, projector, judge and time window; change visible sources only',scorer,ruleDigest:await hash('./rule-baseline.mjs'),sets}
}
if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) console.log(JSON.stringify(await experiment(),null,2))
