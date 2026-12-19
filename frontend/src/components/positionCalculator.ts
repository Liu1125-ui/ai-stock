import {calculateFee,type FeeRates} from './simulationFee'
import {ORDER_FEE_RATES} from './simulationOrderDraft'

export const DEFAULT_CALC_RATES:FeeRates=ORDER_FEE_RATES
const LOT=100

/**
 * 全程整数分 / BigInt 计算工具，绝不使用浮点算金额或盈亏。
 */
export function formatFenYuan(fen:bigint|number):string{
  const value=typeof fen==='bigint'?fen:BigInt(Math.trunc(fen))
  const neg=value<0n,abs=neg?-value:value
  const yuan=(abs/100n).toString().replace(/\B(?=(\d{3})+(?!\d))/g,',')
  const cents=(abs%100n).toString().padStart(2,'0')
  return (neg?'-':'')+yuan+'.'+cents
}

/** 将百分比 BigInt（基点 = 0.01%）格式化为 +12.34% / -8.00% / 0.00%。 */
export function formatBpsPercent(bps:bigint):string{
  if(bps===0n)return '0.00%'
  const neg=bps<0n,abs=neg?-bps:bps
  const whole=abs/100n
  const frac=(abs%100n).toString().padStart(2,'0')
  return (neg?'-':'+')+whole.toString()+'.'+frac+'%'
}

function roundDiv(numerator:bigint,denominator:bigint):bigint{
  if(denominator===0n)throw new Error('分母不能为零')
  const neg=(numerator<0n)!==(denominator<0n)
  const n=numerator<0n?-numerator:numerator
  const d=denominator<0n?-denominator:denominator
  const q=(n*2n+d)/(d*2n)
  return neg&&q!==0n?-q:q
}

export interface AverageDownResult{
  ok:boolean
  reason?:string
  addLots:number
  addQty:number
  addAmountFen:number
  addFeeFen:number
  newTotalQty:number
  newTotalCostFen:number
  newAvgCostFen:number
  breakevenRiseBps:bigint
}

/** 按已知加仓手数计算摊薄后真实新成本（含买入费用）及保本涨幅。 */
export function calcAverageDownByLots(input:{
  heldQty:number
  costFen:number
  buyPriceFen:number
  addLots:number
  rates?:FeeRates
}):AverageDownResult{
  const {heldQty,costFen,buyPriceFen,addLots,rates=DEFAULT_CALC_RATES}=input
  if(!Number.isSafeInteger(heldQty)||heldQty<=0)return {ok:false,reason:'当前持仓股数须为正整数。',addLots:0,addQty:0,addAmountFen:0,addFeeFen:0,newTotalQty:0,newTotalCostFen:0,newAvgCostFen:0,breakevenRiseBps:0n}
  if(!Number.isSafeInteger(costFen)||costFen<=0)return {ok:false,reason:'当前成本价须为大于 0 的金额。',addLots:0,addQty:0,addAmountFen:0,addFeeFen:0,newTotalQty:0,newTotalCostFen:0,newAvgCostFen:0,breakevenRiseBps:0n}
  if(!Number.isSafeInteger(buyPriceFen)||buyPriceFen<=0)return {ok:false,reason:'计划加仓价须为大于 0 的金额。',addLots:0,addQty:0,addAmountFen:0,addFeeFen:0,newTotalQty:0,newTotalCostFen:0,newAvgCostFen:0,breakevenRiseBps:0n}
  if(!Number.isSafeInteger(addLots)||addLots<=0)return {ok:false,reason:'加仓手数须为正整数（1 手 = 100 股）。',addLots:0,addQty:0,addAmountFen:0,addFeeFen:0,newTotalQty:0,newTotalCostFen:0,newAvgCostFen:0,breakevenRiseBps:0n}
  const addQty=addLots*LOT
  const fee=calculateFee(1,addQty,buyPriceFen,rates)
  const addAmountBig=BigInt(addQty)*BigInt(buyPriceFen)
  const oldCostBig=BigInt(heldQty)*BigInt(costFen)
  const totalCostBig=oldCostBig+addAmountBig+BigInt(fee.feeFen)
  const totalQtyBig=BigInt(heldQty+addQty)
  if(totalCostBig>BigInt(Number.MAX_SAFE_INTEGER))return {ok:false,reason:'计算金额超出安全范围。',addLots:0,addQty:0,addAmountFen:0,addFeeFen:0,newTotalQty:0,newTotalCostFen:0,newAvgCostFen:0,breakevenRiseBps:0n}
  const newAvgCostBig=roundDiv(totalCostBig,totalQtyBig)
  const breakevenRiseBps=roundDiv((newAvgCostBig-BigInt(buyPriceFen))*10000n,BigInt(buyPriceFen))
  return {
    ok:true,
    addLots,
    addQty,
    addAmountFen:Number(addAmountBig),
    addFeeFen:fee.feeFen,
    newTotalQty:heldQty+addQty,
    newTotalCostFen:Number(totalCostBig),
    newAvgCostFen:Number(newAvgCostBig),
    breakevenRiseBps,
  }
}

/** 按目标均价反算所需最小整手数（二分搜索，含买入手续费）。 */
export function calcAverageDownByTarget(input:{
  heldQty:number
  costFen:number
  buyPriceFen:number
  targetCostFen:number
  rates?:FeeRates
}):AverageDownResult{
  const {heldQty,costFen,buyPriceFen,targetCostFen,rates=DEFAULT_CALC_RATES}=input
  if(!Number.isSafeInteger(heldQty)||heldQty<=0)return calcAverageDownByLots({heldQty,costFen,buyPriceFen,addLots:0,rates})
  if(!Number.isSafeInteger(costFen)||costFen<=0||!Number.isSafeInteger(buyPriceFen)||buyPriceFen<=0||!Number.isSafeInteger(targetCostFen)||targetCostFen<=0){
    return {ok:false,reason:'价格输入须为大于 0 的金额。',addLots:0,addQty:0,addAmountFen:0,addFeeFen:0,newTotalQty:0,newTotalCostFen:0,newAvgCostFen:0,breakevenRiseBps:0n}
  }
  if(buyPriceFen>=costFen){
    return {ok:false,reason:'计划加仓价不低于当前成本价，无法通过加仓摊低均价。',addLots:0,addQty:0,addAmountFen:0,addFeeFen:0,newTotalQty:0,newTotalCostFen:0,newAvgCostFen:0,breakevenRiseBps:0n}
  }
  if(targetCostFen>=costFen){
    return {ok:false,reason:'目标均价已高于或等于当前成本，无需加仓摊薄。',addLots:0,addQty:0,addAmountFen:0,addFeeFen:0,newTotalQty:0,newTotalCostFen:0,newAvgCostFen:0,breakevenRiseBps:0n}
  }
  if(targetCostFen<=buyPriceFen){
    return {ok:false,reason:'目标均价必须高于计划加仓价（含费用后无法跌破加仓价）。',addLots:0,addQty:0,addAmountFen:0,addFeeFen:0,newTotalQty:0,newTotalCostFen:0,newAvgCostFen:0,breakevenRiseBps:0n}
  }
  // 先用不含费解析式估算下界并扩容上限（最多 100000 手防无限循环）
  const maxLots=100000
  const check=(lots:number)=>calcAverageDownByLots({heldQty,costFen,buyPriceFen,addLots:lots,rates})
  const probeMax=check(maxLots)
  if(!probeMax.ok||probeMax.newAvgCostFen>targetCostFen){
    return {ok:false,reason:'在 100,000 手整手上限内无法达到该目标均价（目标价离加仓价过近或费用占比过高）。',addLots:0,addQty:0,addAmountFen:0,addFeeFen:0,newTotalQty:0,newTotalCostFen:0,newAvgCostFen:0,breakevenRiseBps:0n}
  }
  let lo=1,hi=maxLots
  while(lo<hi){
    const mid=Math.floor((lo+hi)/2)
    const r=check(mid)
    if(r.ok&&r.newAvgCostFen<=targetCostFen)hi=mid
    else lo=mid+1
  }
  return check(lo)
}

export interface IntradayTResult{
  ok:boolean
  reason?:string
  grossDiffFen:number
  buyFeeFen:number
  sellFeeFen:number
  totalFeeFen:number
  netProfitFen:number
  perShareCostDeltaFen:bigint
  breakEvenSpreadFen:number
}

/** 日内做 T（先卖后买或先买后卖相同股数）净收益与盈亏平衡价差测算。 */
export function calcIntradayT(input:{
  qty:number
  sellPriceFen:number
  buyPriceFen:number
  rates?:FeeRates
}):IntradayTResult{
  const {qty,sellPriceFen,buyPriceFen,rates=DEFAULT_CALC_RATES}=input
  if(!Number.isSafeInteger(qty)||qty<=0)return {ok:false,reason:'做 T 股数须为正整数。',grossDiffFen:0,buyFeeFen:0,sellFeeFen:0,totalFeeFen:0,netProfitFen:0,perShareCostDeltaFen:0n,breakEvenSpreadFen:0}
  if(!Number.isSafeInteger(sellPriceFen)||sellPriceFen<=0||!Number.isSafeInteger(buyPriceFen)||buyPriceFen<=0){
    return {ok:false,reason:'卖出价与买入价须为大于 0 的金额。',grossDiffFen:0,buyFeeFen:0,sellFeeFen:0,totalFeeFen:0,netProfitFen:0,perShareCostDeltaFen:0n,breakEvenSpreadFen:0}
  }
  const buyFee=calculateFee(1,qty,buyPriceFen,rates).feeFen
  const sellFee=calculateFee(-1,qty,sellPriceFen,rates).feeFen
  const totalFeeFen=buyFee+sellFee
  const grossDiffFen=(sellPriceFen-buyPriceFen)*qty
  const netProfitFen=grossDiffFen-totalFeeFen
  // 摊薄金额以 1e-4 元精度保留（即分 × 100）
  const perShareCostDeltaFen=roundDiv(BigInt(netProfitFen)*100n,BigInt(qty))
  const breakEvenSpreadFen=Number((BigInt(totalFeeFen)+BigInt(qty)-1n)/BigInt(qty))
  return {ok:true,grossDiffFen,buyFeeFen:buyFee,sellFeeFen:sellFee,totalFeeFen,netProfitFen,perShareCostDeltaFen,breakEvenSpreadFen}
}

export interface StopLevel{percent:number;priceFen:number;maxLossFen:number}
export interface BreakevenResult{
  ok:boolean
  reason?:string
  unrealizedPnlFen:number
  unrealizedBps:bigint
  breakevenRiseBps:bigint
  stops:StopLevel[]
}

/** 当前浮盈亏%、回本所需涨幅（如亏 20% 需涨 25%）与自定义止损位最大亏损测算。 */
export function calcBreakevenAndStops(input:{
  costFen:number
  currentPriceFen:number
  heldQty:number
  stopPercents?:number[]
}):BreakevenResult{
  const {costFen,currentPriceFen,heldQty,stopPercents=[5,8,10]}=input
  if(!Number.isSafeInteger(costFen)||costFen<=0||!Number.isSafeInteger(currentPriceFen)||currentPriceFen<=0||!Number.isSafeInteger(heldQty)||heldQty<=0){
    return {ok:false,reason:'成本价、现价与股数须均大于 0。',unrealizedPnlFen:0,unrealizedBps:0n,breakevenRiseBps:0n,stops:[]}
  }
  const costBig=BigInt(costFen),currBig=BigInt(currentPriceFen),qtyBig=BigInt(heldQty)
  const unrealizedPnlFen=Number((currBig-costBig)*qtyBig)
  const unrealizedBps=roundDiv((currBig-costBig)*10000n,costBig)
  const breakevenRiseBps=currBig<costBig?roundDiv((costBig-currBig)*10000n,currBig):0n
  const stops=stopPercents
    .filter(p=>Number.isFinite(p)&&p>0&&p<100)
    .map(percent=>{
      const bps=BigInt(Math.round(percent*100))
      const priceFen=Number(roundDiv(costBig*(10000n-bps),10000n))
      const maxLossFen=Number((costBig-BigInt(priceFen))*qtyBig)
      return {percent,priceFen,maxLossFen}
    })
  return {ok:true,unrealizedPnlFen,unrealizedBps,breakevenRiseBps,stops}
}

export type WarningLevel='ok'|'warn'|'danger'
export interface WeightWarningItem{key:string;label:string;weightPercent:number;level:WarningLevel}

export function classifyWeight(weightPercent:number,yellowThreshold:number,redThreshold:number):WarningLevel{
  if(!Number.isFinite(weightPercent))return 'ok'
  if(weightPercent>=redThreshold)return 'danger'
  if(weightPercent>=yellowThreshold)return 'warn'
  return 'ok'
}

export function evaluatePositionWarnings(input:{
  positions:Array<{instrumentId:string;label:string;weightPercent:number}>
  industries:Array<{industry:string;weightPercent:number}>
  singleYellowPct:number
  singleRedPct:number
  industryYellowPct:number
  industryRedPct:number
}):{positions:WeightWarningItem[];industries:WeightWarningItem[]}{
  return {
    positions:input.positions.map(p=>({
      key:p.instrumentId,
      label:p.label,
      weightPercent:p.weightPercent,
      level:classifyWeight(p.weightPercent,input.singleYellowPct,input.singleRedPct),
    })),
    industries:input.industries.map(g=>({
      key:g.industry,
      label:g.industry,
      weightPercent:g.weightPercent,
      level:classifyWeight(g.weightPercent,input.industryYellowPct,input.industryRedPct),
    })),
  }
}
