import type {DailyResponse} from '../../api/market'
import type {PortfolioMoneyLine} from '../../api/portfolioAnalyses'

export function risk(lines:PortfolioMoneyLine[],sources:DailyResponse[]){
 if(!lines.length||lines.length!==sources.length)return null
 const values=Array<number>(21).fill(0)
 const dates=sources[0]!.bars.slice(-21).map(bar=>bar.date)
 if(dates.length!==21||dates.some((date,i)=>i>0&&date<=dates[i-1]!))return null
 for(const [index,line] of lines.entries()){
   const data=sources[index]!,quote=line.quote
   if(!quote.versionId||data.versionId!==quote.versionId||data.instrumentId!==line.instrumentId||
      data.state!=='AVAILABLE'||data.priceBasis!=='RAW'||data.missingTradingDates.length||
      quote.status!=='AVAILABLE'||quote.priceDate!==dates[20]||Number(quote.close)!==Number(data.bars.at(-1)?.close))return null
   const bars=data.bars.slice(-21)
   const quantity=Number(line.quantity)
   if(bars.length!==21||!(quantity>0))return null
   for(const [i,b] of bars.entries()){
     if(b.date!==dates[i]||b.tradeStatus!==1||!(Number(b.close)>0))return null
     values[i]=values[i]!+quantity*Number(b.close)
   }
 }
 const changes=values.slice(1).map((v,i)=>v/values[i]!-1)
 const mean=changes.reduce((s,x)=>s+x,0)/20
 const volatility=Math.sqrt(changes.reduce((s,x)=>s+(x-mean)**2,0)/20)*100
 return Number.isFinite(volatility)?volatility:null
}

/** 固定数量组合市值峰谷最大回撤（百分比，正数）；少于两个点或非法值返回 null。 */
export function maxDrawdown(values:number[]){
 if(values.length<2||values.some(v=>!Number.isFinite(v)||v<=0))return null
 let peak=values[0]!,worst=0
 for(const value of values){
  if(value>peak)peak=value
  const drop=(peak-value)/peak
  if(drop>worst)worst=drop
 }
 return worst*100
}

/** 两个等长序列的 Pearson 相关系数；任一方零方差或长度不一致返回 null。 */
export function pearson(x:number[],y:number[]){
 if(!x.length||x.length!==y.length)return null
 const meanX=x.reduce((s,v)=>s+v,0)/x.length,meanY=y.reduce((s,v)=>s+v,0)/y.length
 let cov=0,vx=0,vy=0
 for(let i=0;i<x.length;i++){
  const dx=x[i]!-meanX,dy=y[i]!-meanY
  cov+=dx*dy;vx+=dx*dx;vy+=dy*dy
 }
 if(!(vx>0)||!(vy>0))return null
 const value=cov/Math.sqrt(vx*vy)
 return Number.isFinite(value)?Math.max(-1,Math.min(1,value)):null
}

export interface RiskPair{a:string;b:string;value:number|null}
export interface EvaluatedRisk{
 state:'AVAILABLE'|'INSUFFICIENT'
 reasons:string[]
 volatilityPercent:number|null
 maxDrawdownPercent:number|null
 correlationState:'AVAILABLE'|'NOT_APPLICABLE'|'INSUFFICIENT'
 correlationReason:string|null
 averageCorrelation:number|null
 pairs:RiskPair[]
  /** 本视图只做固定数量日线口径的波动/回撤/相关性；行业风险展示已迁移到“资产估值与分析”的当前行业分类快照汇总。 */
  industryRisk:{state:'UNAVAILABLE';reason:string}
 notes:string[]
}

/** 一次校验后同时给出波动、21 日固定数量组合市值回撤与相关性；数据不足时不输出任何数字结论。 */
export function evaluateRisk(lines:PortfolioMoneyLine[],sources:DailyResponse[]):EvaluatedRisk{
 const blank=(reasons:string[]):EvaluatedRisk=>({
  state:'INSUFFICIENT',reasons,volatilityPercent:null,maxDrawdownPercent:null,
  correlationState:'INSUFFICIENT',correlationReason:reasons[0]||'数据不足',averageCorrelation:null,pairs:[],
  industryRisk:{state:'UNAVAILABLE',reason:'本视图仅计算波动、回撤与相关性；行业风险请查看“资产估值与分析”中按当前行业分类快照汇总的结果'},
  notes:['相关性与波动基于最近 21 个共同交易日、20 个日收益率，样本较短仅作参考，不构成确定结论。','假设持仓数量在 21 个交易日内保持不变；除权除息与实际交易未计入。']
 })
 if(!lines.length||lines.length!==sources.length)return blank(['缺少原版本日线数据或持仓为空，未计算组合风险指标。'])
 const dates=sources[0]!.bars.slice(-21).map(bar=>bar.date)
 if(dates.length!==21||dates.some((date,i)=>i>0&&date<=dates[i-1]!))return blank(['原版本日线不足 21 个交易日或日期顺序异常，未计算组合风险指标。'])
 const reasons:string[]=[]
 const values=Array<number>(21).fill(0)
 const returnsByLine:number[][]=[]
 for(const [index,line] of lines.entries()){
  const data=sources[index]!,quote=line.quote
  const bars=data.bars.slice(-21)
  const quantity=Number(line.quantity)
  const problem=(()=>{
   if(!quote.versionId||data.versionId!==quote.versionId||data.instrumentId!==line.instrumentId||
      data.state!=='AVAILABLE'||data.priceBasis!=='RAW'||data.missingTradingDates.length||
      quote.status!=='AVAILABLE'||quote.priceDate!==dates[20]||Number(quote.close)!==Number(data.bars.at(-1)?.close))return '原版本日线不足、日期不齐或状态异常'
   if(bars.length!==21||!(quantity>0))return '数量或日线数量无效'
   for(const [i,b] of bars.entries()){
    if(b.date!==dates[i]||b.tradeStatus!==1||!(Number(b.close)>0))return '存在停牌或缺价日期'
   }
   return null
  })()
  if(problem){reasons.push(`${line.instrumentId}：${problem}`);continue}
  for(const [i,b] of bars.entries())values[i]=values[i]!+quantity*Number(b.close)
  const series=bars.map(b=>Number(b.close))
  returnsByLine.push(series.slice(1).map((v,i)=>v/series[i]!-1))
 }
 if(reasons.length)return blank(reasons)
 const changes=values.slice(1).map((v,i)=>v/values[i]!-1)
 const mean=changes.reduce((s,x)=>s+x,0)/20
 const volatility=Math.sqrt(changes.reduce((s,x)=>s+(x-mean)**2,0)/20)*100
 const drawdown=maxDrawdown(values)
 if(!Number.isFinite(volatility)||drawdown===null)return blank(['组合市值序列无效，未计算组合风险指标。'])
 const pairs:RiskPair[]=[]
 let sum=0,valid=0
 for(let i=0;i<lines.length;i++){
  for(let j=i+1;j<lines.length;j++){
   const value=pearson(returnsByLine[i]!,returnsByLine[j]!)
   pairs.push({a:lines[i]!.instrumentId,b:lines[j]!.instrumentId,value})
   if(value!==null){sum+=value;valid++}
  }
 }
 let correlationState:EvaluatedRisk['correlationState']='AVAILABLE'
 let correlationReason:string|null=null
 let averageCorrelation:number|null=null
 if(lines.length===1){
  correlationState='NOT_APPLICABLE';correlationReason='仅一只持仓，无需计算相关性'
 }else if(valid===0){
  correlationState='INSUFFICIENT';correlationReason='持仓收益率无波动（零方差），无法计算相关性'
 }else averageCorrelation=sum/valid
 return {
  state:'AVAILABLE',reasons:[],volatilityPercent:volatility,maxDrawdownPercent:drawdown,
  correlationState,correlationReason,averageCorrelation,pairs,
  industryRisk:{state:'UNAVAILABLE',reason:'本视图仅计算波动、回撤与相关性；行业风险请查看“资产估值与分析”中按当前行业分类快照汇总的结果'},
  notes:['相关性与波动基于最近 21 个共同交易日、20 个日收益率，样本较短仅作参考，不构成确定结论。','假设持仓数量在 21 个交易日内保持不变；除权除息与实际交易未计入。']
 }
}
