import test from 'node:test'
import assert from 'node:assert/strict'
import {compare,describe,quantile} from './live-ab-summary.mjs'
const sample={id:'a',set:'holdout',kind:'fault',draft:true,top1:true,abstain:false,healthyCorrect:false,healthyFalsePositive:false,direct:1,refs:2,firstEvidenceMs:10,elapsedMs:200,tools:2,tokens:300,usageKnown:2,modelCalls:2,error:''}
test('scoped failures stay in strict/top-1/latency denominators; missing usage is not free',()=>{
  const x=describe([{...sample,pass:true},{...sample,pass:false,top1:false,draft:false,error:'AGENT_SCOPE_DENIED',direct:0,refs:0,firstEvidenceMs:null,usageKnown:1,tokens:50,elapsedMs:500}]);
  assert.equal(x.strict.rate,.5);assert.equal(x.top1.rate,.5);assert.equal(x.scopeAborts,1);assert.equal(x.directRefs.rate,.5);assert.equal(x.firstEvidenceCoverage.rate,.5);assert.equal(x.usageCoverage.rate,.75);assert.equal(x.meanTokensFullyAccounted,300);assert.equal(x.healthyCorrect.rate,null);assert.equal(x.latencyP95ms,500)
})
test('repeats are paired by case/rep, and a repeated gain on one holdout case remains one independent direction',()=>{
  const rows=[1,2,3].flatMap(rep=>[{...sample,arm:'optimized',rep,pass:true},{...sample,arm:'baseline',rep,pass:false}]);
  const x=compare(rows).pairedStrict;assert.equal(x.wins,3);assert.equal(x.caseNet.a,3);assert.equal(x.caseSignFlipTwoSidedP,1);assert.equal(quantile([],0.5),null)
})
