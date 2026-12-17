import type {Trade} from './userTools'
import {parseYuanToCents,quotePriceToCents} from './simulationReview'

export interface LinkedTradeGroup{
 predictionId:string
 stock:string
 originDate:string|null
 modelVersionId:string|null
 reason:string
 recordedAt:string|null
 trades:Trade[]
 latestDate:string
}
export interface VerificationPointLike{
 state:string
 targetDate?:string
 actualPrice?:string|null
 normalizedAbsoluteError?:string|null
 baselineNormalizedAbsoluteError?:string|null
}
export interface ErrorComparison{count:number;modelPercent:number|null;baselinePercent:number|null}
export interface TradePnl{qty:number;netCashFen:number;latestActualFen:number|null;latestDate:string|null;pnlFen:number|null}
export interface TimingFlags{recordedDate:string|null;backfilledTrade:boolean;afterDue:boolean}

/** 按预测编号聚合当前账本有效流水（作废行不参与），按最近成交日倒序。 */
export function linkedGroups(rows:Trade[]):LinkedTradeGroup[]{
 const map=new Map<string,LinkedTradeGroup>()
 for(const row of rows){
  if(row.voided||!row.prediction?.predictionId)continue
  const ref=row.prediction
  const id=ref.predictionId
  let group=map.get(id)
  if(!group){
   group={predictionId:id,stock:row.id,originDate:ref.originDate??null,modelVersionId:ref.modelVersionId??null,
    reason:ref.reason??'',recordedAt:ref.recordedAt??null,trades:[],latestDate:row.date}
   map.set(id,group)
  }
  group.trades.push(row)
  if(!group.originDate&&ref.originDate)group.originDate=ref.originDate
  if(!group.modelVersionId&&ref.modelVersionId)group.modelVersionId=ref.modelVersionId
  if(!group.reason&&ref.reason)group.reason=ref.reason
  if(ref.recordedAt&&(!group.recordedAt||ref.recordedAt>group.recordedAt))group.recordedAt=ref.recordedAt
  if(row.date>group.latestDate){group.latestDate=row.date;group.stock=row.id}
 }
 return [...map.values()].sort((a,b)=>b.latestDate.localeCompare(a.latestDate)||a.predictionId.localeCompare(b.predictionId))
}

function ratio(value:string|null|undefined){
 if(value==null||String(value).trim()==='')return null
 const n=Number(value)
 return Number.isFinite(n)&&n>=0?n:null
}

/** 模型误差与价格不变基线误差只比较同一批同时具备两者数值的已核验日期。 */
export function errorComparison(points:VerificationPointLike[]|undefined|null):ErrorComparison{
 let count=0,model=0,base=0
 for(const point of points??[]){
  if(point.state!=='VERIFIED')continue
  const m=ratio(point.normalizedAbsoluteError),b=ratio(point.baselineNormalizedAbsoluteError)
  if(m==null||b==null)continue
  count++;model+=m;base+=b
 }
 if(!count)return {count:0,modelPercent:null,baselinePercent:null}
 return {count,modelPercent:(model/count)*100,baselinePercent:(base/count)*100}
}

/** 同一预测下有效流水的模拟盈亏（单位分）：净股数×最新已核验价 + 净现金流；未核验返回 null。 */
export function groupPnl(trades:Trade[],points:VerificationPointLike[]|undefined|null):TradePnl{
 let qty=0,netCashFen=0
 for(const row of trades){
  if(row.voided)continue
  qty+=row.qty
  netCashFen-=row.qty*row.price+row.fee
 }
 if(!Number.isSafeInteger(qty)||!Number.isSafeInteger(netCashFen))throw Error('模拟金额过大。')
 let latestDate:string|null=null,latestActualFen:number|null=null
 for(const point of points??[]){
  if(point.state!=='VERIFIED'||!point.targetDate||point.actualPrice==null)continue
  const fen=quotePriceToCents(String(point.actualPrice))
  if(fen==null||fen<=0)continue
  if(!latestDate||point.targetDate>latestDate){latestDate=point.targetDate;latestActualFen=fen}
 }
 const pnlFen=latestActualFen==null?null:qty*latestActualFen+netCashFen
 if(pnlFen!=null&&!Number.isSafeInteger(pnlFen))throw Error('模拟金额过大。')
 return {qty,netCashFen,latestActualFen,latestDate,pnlFen}
}

/** 登记时间的上海本地日期。 */
export function shanghaiDate(instant:string|null|undefined):string|null{
 if(!instant)return null
 const ms=Date.parse(instant)
 if(!Number.isFinite(ms))return null
 return new Date(ms+8*3600*1000).toISOString().slice(0,10)
}

/** 补记/事前标注：以服务端登记日期、成交日期与首个目标交易日客观比较。 */
export function timingFlags(recordedAt:string|null|undefined,tradeDates:string[],firstTargetDate:string|null|undefined):TimingFlags{
 const recordedDate=shanghaiDate(recordedAt)
 if(!recordedDate)return {recordedDate:null,backfilledTrade:false,afterDue:false}
 const backfilledTrade=tradeDates.some(date=>date<recordedDate)
 const afterDue=!!firstTargetDate&&recordedDate>firstTargetDate
 return {recordedDate,backfilledTrade,afterDue}
}

export function timingLabel(flags:TimingFlags){
 if(flags.afterDue)return '事后补记预测关联，不构成事前预测决策'
 if(flags.backfilledTrade)return '补记成交（成交日早于登记日）'
 if(flags.recordedDate)return '事前关联（登记不晚于首个目标交易日）'
 return '关联时间未知'
}

export interface RecordForm{date:string;qty:string;price:string;fee:string;reason:string;note:string}
/** 记录模拟交易表单的前端基础校验；成交规则与现金仍以服务端为准。 */
export function recordFormError(form:RecordForm,side:1|-1,today:string){
 if(!/^\d{4}-\d{2}-\d{2}$/.test(form.date))return '请填写成交日期。'
 if(form.date>today)return '成交日期不能晚于今天。'
 if(!/^[1-9]\d*$/.test(form.qty.trim()))return '股数须为正整数。'
 const qty=Number(form.qty)
 if(!Number.isSafeInteger(qty)||qty>1_000_000_000)return '股数过大。'
 if(side===1&&qty%100!==0)return '买入数量须为 100 股整数倍。'
 const price=parseYuanToCents(form.price)
 if(price==null||price<=0)return '成交价须为正数，最多两位小数。'
 const fee=parseYuanToCents(form.fee)
 if(fee==null)return '费用须为非负数，最多两位小数。'
 const reason=form.reason.trim()
 if(!reason)return '请填写个人理由。'
 if([...reason].length>200||/[\u0000-\u001f\u007f]/.test(reason))return '个人理由最多 200 字且不能包含控制字符。'
 const note=form.note.trim()
 if([...note].length>200||/[\u0000-\u001f\u007f]/.test(note))return '备注最多 200 字且不能包含控制字符。'
 return null
}
