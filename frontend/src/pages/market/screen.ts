import type {DailyPoint} from '../../api/market'

export const rules={
 ma:'MA5 上穿 MA20',macd:'DIF 上穿 DEA',high:'收盘突破前 20 日最高价',
 volume:'成交量达到前 5 日均量的 2 倍',rise:'近 5 日收盘涨幅为正',rsi:'RSI14 大于 50'
} as const
export type Rule=keyof typeof rules
export const ruleDetails:Record<Rule,string>={
 ma:'前一日 MA5 <= MA20 且当日 MA5 > MA20',
 macd:'前一日 DIF <= DEA 且当日 DIF > DEA',
 high:'收盘价 > 前 20 个交易日最高价（不含当日）',
 volume:'当日成交量 >= 前 5 个交易日平均成交量 × 2（不含当日）',
 rise:'收盘价 > 5 个交易日前收盘价',
 rsi:'RSI14 > 50'
}

function numberValue(value:string|null|undefined):number|null{
 if(value==null||!String(value).trim())return null
 const parsed=Number(value)
 return Number.isFinite(parsed)?parsed:null
}
function positive(value:string|null|undefined):number|null{
 const parsed=numberValue(value)
 return parsed!=null&&parsed>0?parsed:null
}

export function match(bars:readonly DailyPoint[],rule:Rule):boolean|null{
 const rows=bars.filter(b=>b.tradeStatus===1)
 const last=rows.at(-1)
 if(!last)return null
 if(rule==='rsi'){
  const rsi=numberValue(last.rsi14)
  return rsi==null?null:rsi>50
 }
 if(rule==='volume'){
  if(rows.length<6)return null
  const lastVolume=positive(last.volumeShares)
  if(lastVolume==null)return null
  let sum=0
  for(const bar of rows.slice(-6,-1)){
   const volume=positive(bar.volumeShares)
   if(volume==null)return null
   sum+=volume
  }
  return lastVolume*5>=sum*2
 }
 if(rule==='high'){
  if(rows.length<21)return null
  const close=positive(last.close)
  if(close==null)return null
  let highest:number|null=null
  for(const bar of rows.slice(-21,-1)){
   const high=positive(bar.high)
   if(high==null)return null
   if(highest==null||high>highest)highest=high
  }
  return highest!=null&&close>highest
 }
 if(rule==='rise'){
  if(rows.length<6)return null
  const close=positive(last.close),base=positive(rows.at(-6)!.close)
  if(close==null||base==null)return null
  return close>base
 }
 const prev=rows.at(-2)
 if(!prev)return null
 const fast=rule==='ma'?'ma5':'dif',slow=rule==='ma'?'ma20':'dea'
 const prevFast=numberValue(prev[fast]),prevSlow=numberValue(prev[slow])
 const lastFast=numberValue(last[fast]),lastSlow=numberValue(last[slow])
 if(prevFast==null||prevSlow==null||lastFast==null||lastSlow==null)return null
 return prevFast<=prevSlow&&lastFast>lastSlow
}

export const featureScoreVersion='feature-score-v1'
export const factorWeights={trend:25,momentum:25,volume:15,rsi:20,breakout:15} as const
export const factorLabels={
 trend:'收盘价高于 MA20',
 momentum:'近 5 个交易日涨幅为正',
 volume:'当日成交量不低于前 5 日均量',
 rsi:'RSI14 位于 50 到 75',
 breakout:'收盘价高于前 20 日最高收盘价'
} as const
export type FactorKey=keyof typeof factorWeights
export interface FeatureScoreResult{score:number;version:typeof featureScoreVersion;factors:Record<FactorKey,boolean>}

/** feature-score-v1：只用最近 21 个正常交易日；数据不足返回 null，不按 0 分计，不是上涨概率。 */
export function featureScore(bars:readonly DailyPoint[]):FeatureScoreResult|null{
 const rows=bars.filter(b=>b!=null&&b.tradeStatus===1)
 if(rows.length<21)return null
 const window=rows.slice(-21)
 const last=window[20]!
 const close=positive(last.close),ma20=numberValue(last.ma20),rsi=numberValue(last.rsi14),lastVolume=positive(last.volumeShares)
 if(close==null||ma20==null||rsi==null||lastVolume==null)return null
 const base=positive(window[15]!.close)
 if(base==null)return null
 let volumeSum=0,highest:number|null=null
 for(let index=0;index<20;index++){
  const prior=window[index]!,priorClose=positive(prior.close)
  if(priorClose==null)return null
  if(highest==null||priorClose>highest)highest=priorClose
  if(index>=15){
   const priorVolume=positive(prior.volumeShares)
   if(priorVolume==null)return null
   volumeSum+=priorVolume
  }
 }
 const factors:Record<FactorKey,boolean>={
  trend:close>ma20,
  momentum:close>base,
  volume:lastVolume*5>=volumeSum,
  rsi:rsi>=50&&rsi<=75,
  breakout:highest!=null&&close>highest
 }
 let score=0
 for(const key of Object.keys(factorWeights) as FactorKey[])if(factors[key])score+=factorWeights[key]
 return {score,version:featureScoreVersion,factors}
}
