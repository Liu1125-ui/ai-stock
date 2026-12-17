import type {PredictionRecord} from '../../api/predictions'
import type {VerificationPoint} from '../../api/verifications'

export function cutoff(days:number, now=new Date()){
  return new Date(now.getTime()+8*3600000-(days-1)*86400000).toISOString().slice(0,10)
}

function price(value?:string|null){
  const scaled=Math.round(Number(value)*1e6)
  return Number.isSafeInteger(scaled)&&scaled>0 ? scaled : 0
}

export function collect(record:PredictionRecord, points:VerificationPoint[]){
  const origin=price(record.snapshot?.input.originRawClose)
  if(!origin||record.hidden||record.state!=='SUCCEEDED'||record.horizon!==5)return []
  const seen=new Set<number>()
  const version=record.modelSnapshot
  return points.flatMap(p=>{
    const actual=price(p.actualPrice), predicted=price(p.referencePrice)
    if(p.state!=='VERIFIED'||!actual||!predicted||!Number.isInteger(p.step)||p.step<1||p.step>5||seen.has(p.step))return []
    seen.add(p.step)
    return [{stock:record.instrumentId,version:[record.modelId,version.artifactId,'r'+version.revision].join(' · '),
      step:p.step,date:p.targetDate,model:Math.abs(predicted-actual)/origin,base:Math.abs(origin-actual)/origin,hit:p.directionHit}]
  })
}

export type Sample=ReturnType<typeof collect>[number]
export function summarize(rows:Sample[]){
 // 模型与基线只比较同一批有效日期：仅保留两者误差均为有限数值的预测点。
 const valid=rows.filter(row=>Number.isFinite(row.model)&&Number.isFinite(row.base))
 const count=valid.length
 const mean=(key:'model'|'base')=>count?valid.reduce((sum,row)=>sum+row[key],0)/count:null
 return {count,model:mean('model'),base:mean('base'),wins:valid.filter(r=>r.model<r.base).length,
  directions:valid.filter(r=>typeof r.hit==='boolean').length,hits:valid.filter(r=>r.hit===true).length}
}
export interface StepSummary extends ReturnType<typeof summarize>{step:number}
/** 第 1–5 日分项：每个 T+i 只统计该步的已核验有效样本。 */
export function summarizeByStep(rows:Sample[]):StepSummary[]{
 return [1,2,3,4,5].map(step=>({step,...summarize(rows.filter(row=>row.step===step))}))
}
