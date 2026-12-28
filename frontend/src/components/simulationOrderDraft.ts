import {calculateFee, type FeeRates} from './simulationFee'
import {parseYuanToCents} from './simulationReview'

/** 与服务端模拟委托一致的固定模拟费率：佣金万分之 2.5（最低 5 元）、卖出印花税万分之 5、过户费万分之 0.1。 */
export const ORDER_FEE_RATES:FeeRates={commissionWan:'2.5',minimumYuan:'5',stampWan:'5',transferWan:'0.1'}
export const BUY_LOT=100
export const STAR_MIN_BUY=200

export function isStarBoard(instrumentId?:string):boolean{
 return /^SH688\d{3}$/i.test((instrumentId??'').trim())
}
export function minBuyQty(instrumentId?:string):number{
 return isStarBoard(instrumentId)?STAR_MIN_BUY:BUY_LOT
}
export function buyStep(instrumentId?:string):number{
 return isStarBoard(instrumentId)?1:BUY_LOT
}

export interface BuyCapacity{
 /** 最大可买股数（100 股整数倍） */
 qty:number
 /** 限价金额（分） */
 amountFen:number
 /** 买入费用上限（分） */
 feeFen:number
 /** 限价金额 + 费用上限（分），须不超过可用资金 */
 totalFen:number
}

const EMPTY:BuyCapacity={qty:0,amountFen:0,feeFen:0,totalFen:0}

/**
 * 快捷比例与上限：给定可用资金（调用方须传入已扣除未完成买入委托冻结后的可用现金）与限价，
 * 按整手 100 股与“限价金额 + 买入费用上限”求最大可买数量。仅用于填表，不提交委托。
 */
export function maxBuyCapacity(availableCashFen:number, priceFen:number, rates:FeeRates=ORDER_FEE_RATES, instrumentId?:string):BuyCapacity{
 if(!Number.isSafeInteger(availableCashFen)||availableCashFen<=0)return EMPTY
 if(!Number.isSafeInteger(priceFen)||priceFen<=0)return EMPTY
 const minQty=minBuyQty(instrumentId)
 const step=buyStep(instrumentId)
 const maxShares=Math.floor(availableCashFen/priceFen)
 if(maxShares<minQty)return EMPTY
 const maxSteps=Math.floor((maxShares-minQty)/step)
 const cost=(steps:number)=>{
  if(steps<0)return null
  const qty=minQty+steps*step
  const amountFen=qty*priceFen
  if(!Number.isSafeInteger(amountFen))return null
  const feeFen=calculateFee(1,qty,priceFen,rates).feeFen
  const totalFen=amountFen+feeFen
  return Number.isSafeInteger(totalFen)&&totalFen<=availableCashFen?{qty,amountFen,feeFen,totalFen}:null
 }
 if(!cost(0))return EMPTY
 let lo=0,hi=maxSteps
 while(lo<hi){
  const mid=Math.ceil((lo+hi)/2)
  if(cost(mid))lo=mid;else hi=mid-1
 }
 const best=cost(lo)
 return best??EMPTY
}

/** 买入快捷比例：在最大整手可买数量内按比例向下取整到整手 100 股；全部返回最大整手数量。 */
export function buyRatioQuantity(maxQty:number, numerator:number, denominator:number, lot=BUY_LOT):number{
 if(!Number.isSafeInteger(maxQty)||maxQty<=0)return 0
 if(numerator<=0||denominator<=0||numerator>denominator)return 0
 if(numerator===denominator)return Math.floor(maxQty/lot)*lot
 return Math.floor(Math.floor(maxQty*numerator/denominator)/lot)*lot
}

/** 卖出快捷比例：按未冻结可卖股数向下取整（卖出允许零股，不强制整手）；全部返回全部可卖数量。 */
export function sellRatioQuantity(availableQty:number, numerator:number, denominator:number):number{
 if(!Number.isSafeInteger(availableQty)||availableQty<=0)return 0
 if(numerator<=0||denominator<=0||numerator>denominator)return 0
 if(numerator===denominator)return availableQty
 return Math.floor(availableQty*numerator/denominator)
}

/** 卖出可用数量 = 当前模拟持仓 − 未完成卖出委托冻结股数（下限 0）。 */
export function availableSellQuantity(heldQty:number, frozenSellQty:number):number{
 const held=Number.isSafeInteger(heldQty)&&heldQty>0?heldQty:0
 const frozen=Number.isSafeInteger(frozenSellQty)&&frozenSellQty>0?frozenSellQty:0
 return Math.max(0,held-frozen)
}

export interface OrderPreview{
 side:1|-1
 qty:number
 priceFen:number
 amountFen:number
 commissionFen:number
 stampFen:number
 transferFen:number
 feeFen:number
 /** 买入为冻结总额（成交金额+费用上限）；卖出为预计到账金额（成交金额−费用）。 */
 settlementFen:number
 /** 卖出时按移动平均成本分摊的持仓成本（分）。 */
 allocatedCostFen:number|null
 /** 卖出时预计实现盈亏（分）：到账金额 − 分摊成本。 */
 realizedPnlFen:number|null
 /** 卖出时预计收益率（%）。 */
 returnPercent:number|null
 /** 买入后预计剩余可用资金（分）。 */
 cashAfterFen:number|null
}

/** 委托前收益与费用预览（纯函数，与服务端 SimulationOrderFee 和前端 book() 口径一致）。 */
export function calculateOrderPreview(params:{
 side:1|-1
 qty:number
 priceFen:number
 heldQty?:number
 holdingCostFen?:number
 availableCashFen?:number|null
 rates?:FeeRates
}):OrderPreview|null{
 const {side,qty,priceFen,heldQty=0,holdingCostFen=0,availableCashFen=null,rates=ORDER_FEE_RATES}=params
 if(!Number.isSafeInteger(qty)||qty<=0||!Number.isSafeInteger(priceFen)||priceFen<=0)return null
 const amountBig=BigInt(qty)*BigInt(priceFen)
 if(amountBig>9007199254740991n)return null
 const amountFen=Number(amountBig)
 let fee
 try{fee=calculateFee(side,qty,priceFen,rates)}catch{return null}
 if(side===1){
  const settlementFen=amountFen+fee.feeFen
  if(!Number.isSafeInteger(settlementFen))return null
  const cashAfterFen=availableCashFen!=null&&Number.isSafeInteger(availableCashFen)?availableCashFen-settlementFen:null
  return {side,qty,priceFen,amountFen,...fee,settlementFen,allocatedCostFen:null,realizedPnlFen:null,returnPercent:null,cashAfterFen}
 }
 const settlementFen=amountFen-fee.feeFen
 let allocatedCostFen:number|null=null,realizedPnlFen:number|null=null,returnPercent:number|null=null
 if(Number.isSafeInteger(heldQty)&&heldQty>0&&qty<=heldQty&&Number.isSafeInteger(holdingCostFen)&&holdingCostFen>=0){
  const removed=(BigInt(holdingCostFen)*BigInt(qty)+BigInt(Math.floor(heldQty/2)))/BigInt(heldQty)
  if(removed<=9007199254740991n){
   allocatedCostFen=Number(removed)
   realizedPnlFen=settlementFen-allocatedCostFen
   returnPercent=allocatedCostFen>0?(realizedPnlFen/allocatedCostFen)*100:null
  }
 }
 return {side,qty,priceFen,amountFen,...fee,settlementFen,allocatedCostFen,realizedPnlFen,returnPercent,cashAfterFen:null}
}

/** 将委托价增减指定分值（默认 1 分 = 0.01 元），下限 0.01 元。 */
export function stepLimitPrice(current:string,deltaFen:number):string{
 const parsed=parseYuanToCents(current)
 if(parsed==null||parsed<=0)return deltaFen>0?(deltaFen/100).toFixed(2):''
 const next=Math.max(1,Math.min(100_000_000,parsed+deltaFen))
 return (Math.trunc(next/100))+'.'+String(next%100).padStart(2,'0')
}
