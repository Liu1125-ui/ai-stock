import type {Trade} from './userTools'
import {book} from './userTools'
import {parseYuanToCents,quotePriceToCents} from './simulationReview'

export type PredictionLinkKind='BASIS'|'UNCERTAIN'|'POST_HOC'

export interface LinkedTradeGroup{
 predictionId:string
 stock:string
 originDate:string|null
 modelVersionId:string|null
 reason:string
 recordedAt:string|null
 predictionCreatedAt:string|null
 linkKind:PredictionLinkKind|null
 trades:Trade[]
 latestDate:string
}
export interface VerificationPointLike{
 state:string
 targetDate?:string
 referencePrice?:string
 actualPrice?:string|null
 signedError?:string|null
 absoluteError?:string|null
 normalizedAbsoluteError?:string|null
 baselineNormalizedAbsoluteError?:string|null
 directionHit?:boolean|null
}
export interface ErrorComparison{count:number;modelPercent:number|null;baselinePercent:number|null}
export interface TradePnl{qty:number;netCashFen:number;latestActualFen:number|null;latestDate:string|null;pnlFen:number|null}
export interface TimingFlags{recordedDate:string|null;backfilledTrade:boolean;afterDue:boolean}
export interface VerificationCounts{verified:number;waiting:number;failed:number;suspended:number;total:number}
export interface HoldingWindow{startDate:string|null;endDate:string|null;isHolding:boolean;heldDays:number|null;tradeDates:string[]}
export interface LedgerBreakdown{
 totalBuyQty:number
 totalSellQty:number
 netQty:number
 totalFeeFen:number
 buyAmountFen:number
 sellAmountFen:number
 avgCostFen:number|null
 realizedPnlFen:number
 floatingPnlFen:number|null
 totalPnlFen:number|null
 latestPriceFen:number|null
 latestPriceDate:string|null
 latestPriceSource:'VERIFIED'|'QUOTE'|null
 usesPriorLedgerCost:boolean
 status:'CLOSED'|'HOLDING'|'UNAVAILABLE'
}

export interface ReviewFilterState{
 stock:string
 dateFrom:string
 dateTo:string
 linkStatus:'all'|'linked'|'unlinked'|PredictionLinkKind
 verification:'all'|'complete'|'partial'|'waiting'|'issue'
}

export const EMPTY_REVIEW_FILTER:ReviewFilterState={
 stock:'',
 dateFrom:'',
 dateTo:'',
 linkStatus:'all',
 verification:'all',
}

/** 未关联预测的有效流水，按成交日期与序号倒序。 */
export function unlinkedTrades(rows:Trade[]):Trade[]{
 return rows
  .filter(row=>!row.voided&&!row.prediction?.predictionId)
  .sort((a,b)=>b.date.localeCompare(a.date)||(b.seq??0)-(a.seq??0))
}

function linkKindPriority(kind:PredictionLinkKind|null|undefined){
 if(kind==='POST_HOC')return 3
 if(kind==='UNCERTAIN')return 2
 if(kind==='BASIS')return 1
 return 0
}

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
    reason:ref.reason??'',recordedAt:ref.recordedAt??null,predictionCreatedAt:ref.predictionCreatedAt??null,
    linkKind:ref.linkKind??null,trades:[],latestDate:row.date}
   map.set(id,group)
  }
  group.trades.push(row)
  if(!group.originDate&&ref.originDate)group.originDate=ref.originDate
  if(!group.modelVersionId&&ref.modelVersionId)group.modelVersionId=ref.modelVersionId
  if(!group.reason&&ref.reason)group.reason=ref.reason
  if(ref.recordedAt&&(!group.recordedAt||ref.recordedAt>group.recordedAt))group.recordedAt=ref.recordedAt
  if(!group.predictionCreatedAt&&ref.predictionCreatedAt)group.predictionCreatedAt=ref.predictionCreatedAt
  // 同卡多笔成交时，以最保守的关联类别提示（POST_HOC > UNCERTAIN > BASIS）
  if(linkKindPriority(ref.linkKind)>linkKindPriority(group.linkKind))group.linkKind=ref.linkKind??null
  if(row.date>group.latestDate){group.latestDate=row.date;group.stock=row.id}
 }
 return [...map.values()]
  .map(group=>({...group,trades:[...group.trades].sort((a,b)=>a.date.localeCompare(b.date)||(a.seq??0)-(b.seq??0))}))
  .sort((a,b)=>b.latestDate.localeCompare(a.latestDate)||a.predictionId.localeCompare(b.predictionId))
}

/** 登记时间的上海本地日期。 */
export function shanghaiDate(instant:string|null|undefined):string|null{
 if(!instant)return null
 const ms=Date.parse(instant)
 if(!Number.isFinite(ms))return null
 return new Date(ms+8*3600*1000).toISOString().slice(0,10)
}

/** 客观判定候选预测相对该笔成交的时间先后关系。 */
export function classifyPredictionLink(
 trade:Pick<Trade,'date'|'orderCreatedAt'>,
 candidate:{createdAt?:string|null;originDate?:string|null},
):PredictionLinkKind{
 const createdMs=candidate.createdAt?Date.parse(candidate.createdAt):Number.NaN
 const orderMs=trade.orderCreatedAt?Date.parse(trade.orderCreatedAt):Number.NaN
 if(Number.isFinite(orderMs)&&Number.isFinite(createdMs)){
  if(createdMs<=orderMs&&(!candidate.originDate||candidate.originDate<=trade.date))return 'BASIS'
  return 'POST_HOC'
 }
 const createdDate=shanghaiDate(candidate.createdAt)
 if(!createdDate)return 'UNCERTAIN'
 if(createdDate>trade.date||(candidate.originDate&&candidate.originDate>trade.date))return 'POST_HOC'
 if(createdDate<trade.date)return 'BASIS'
 return 'UNCERTAIN'
}

export function linkKindInfo(kind:PredictionLinkKind|null|undefined,fallbackFlags?:TimingFlags){
 if(kind==='BASIS')return {label:'交易依据',warn:false,desc:'预测在下单前已生成，可作为当时参考依据复盘。'}
 if(kind==='POST_HOC')return {label:'事后对照',warn:true,desc:'预测在交易后才生成，仅作事后对照，不代表事前交易依据。'}
 if(kind==='UNCERTAIN')return {label:'时间顺序待确认',warn:true,desc:'手工流水仅有成交日期，与预测生成在同一天，无法确认先后顺序。'}
 if(fallbackFlags?.afterDue)return {label:'事后补记预测关联，不构成事前预测决策',warn:true,desc:'登记日晚于预测首个目标交易日：属于事后补记的关联，不构成事前预测决策，仅作事后复盘参考。'}
 if(fallbackFlags?.backfilledTrade)return {label:'补记成交（成交日早于登记日）',warn:true,desc:'成交日早于服务端登记日，按登记时间如实标注。'}
 if(fallbackFlags?.recordedDate)return {label:'事前关联（登记不晚于首个目标交易日）',warn:false,desc:'登记不晚于首个目标交易日，按原流水与登记时间保留。'}
 return {label:'关联时间未知',warn:true,desc:'缺少完整时间戳，无法确认关联先后顺序。'}
}

/** 推荐顺序：交易依据（最近生成优先） > 时间顺序待确认 > 事后对照。 */
export function rankCandidatePredictions<T extends {createdAt?:string|null;originDate?:string|null;predictionId:string}>(
 trade:Pick<Trade,'date'|'orderCreatedAt'>,
 candidates:T[],
):Array<{item:T;kind:PredictionLinkKind}>{
 const order:Record<PredictionLinkKind,number>={BASIS:0,UNCERTAIN:1,POST_HOC:2}
 return candidates
  .map(item=>({item,kind:classifyPredictionLink(trade,item)}))
  .sort((a,b)=>{
   if(order[a.kind]!==order[b.kind])return order[a.kind]-order[b.kind]
   const at=a.item.createdAt?Date.parse(a.item.createdAt):0
   const bt=b.item.createdAt?Date.parse(b.item.createdAt):0
   if(a.kind==='POST_HOC')return at-bt||a.item.predictionId.localeCompare(b.item.predictionId)
   return bt-at||a.item.predictionId.localeCompare(b.item.predictionId)
  })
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

export function verificationCounts(points:VerificationPointLike[]|undefined|null):VerificationCounts{
 const list=points??[]
 let verified=0,waiting=0,failed=0,suspended=0
 for(const p of list){
  if(p.state==='VERIFIED')verified++
  else if(p.state==='WAITING'||p.state==='PENDING')waiting++
  else if(p.state==='SUSPENDED')suspended++
  else failed++
 }
 return {verified,waiting,failed,suspended,total:list.length||5}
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

/** 结合完整账本移动平均成本计算该预测关联成交的已实现/浮动盈亏，保证与模拟账本一致。 */
export function groupLedgerBreakdown(
 groupTrades:Trade[],
 allTrades:Trade[],
 points:VerificationPointLike[]|undefined|null,
 fallbackQuote?:{close?:string|null;asOf?:string|null}|null,
):LedgerBreakdown{
 const activeGroup=groupTrades.filter(t=>!t.voided)
 let totalBuyQty=0,totalSellQty=0,totalFeeFen=0,buyAmountFen=0,sellAmountFen=0
 for(const t of activeGroup){
  totalFeeFen+=t.fee
  if(t.qty>0){totalBuyQty+=t.qty;buyAmountFen+=t.qty*t.price}
  else{totalSellQty+=-t.qty;sellAmountFen+=(-t.qty)*t.price}
 }
 const stock=activeGroup[0]?.id??''
 const activeStockLedger=allTrades
  .filter(t=>!t.voided&&t.id===stock)
  .sort((a,b)=>a.date.localeCompare(b.date)||(a.seq??0)-(b.seq??0))
 const groupSeqs=new Set(activeGroup.map(t=>t.seq).filter((s):s is number=>s!=null))

 let latestPriceFen:number|null=null,latestPriceDate:string|null=null,latestPriceSource:'VERIFIED'|'QUOTE'|null=null
 for(const point of points??[]){
  if(point.state!=='VERIFIED'||!point.targetDate||point.actualPrice==null)continue
  const fen=quotePriceToCents(String(point.actualPrice))
  if(fen==null||fen<=0)continue
  if(!latestPriceDate||point.targetDate>latestPriceDate){latestPriceDate=point.targetDate;latestPriceFen=fen;latestPriceSource='VERIFIED'}
 }
 if(latestPriceFen==null&&fallbackQuote?.close){
  const fen=quotePriceToCents(fallbackQuote.close)
  if(fen!=null&&fen>0){latestPriceFen=fen;latestPriceDate=fallbackQuote.asOf??null;latestPriceSource='QUOTE'}
 }

 let realizedPnlFen=0,netQty=totalBuyQty-totalSellQty,avgCostFen:number|null=null,usesPriorLedgerCost=false
 let ledgerSucceeded=false
 if(activeStockLedger.length>0&&groupSeqs.size>0){
  try{
   let held=0,cost=0
   let groupRealized=0
   for(const r of activeStockLedger){
    const amount=r.qty*r.price
    if(r.qty>0){
     held+=r.qty
     cost+=amount+r.fee
    }else{
     const sellQty=-r.qty
     const removed=Number((BigInt(cost)*BigInt(sellQty)+BigInt(Math.floor(held/2)))/BigInt(held))
     const profit=-amount-r.fee-removed
     cost-=removed
     held-=sellQty
     if(groupSeqs.has(r.seq!)){
      groupRealized+=profit
      if(totalBuyQty<totalSellQty)usesPriorLedgerCost=true
     }
    }
   }
   realizedPnlFen=groupRealized
   const totalLedger=book(activeStockLedger)[stock]
   if(totalLedger&&totalLedger.qty>0)avgCostFen=Math.round(totalLedger.cost/totalLedger.qty)
   if(totalBuyQty===0&&totalSellQty>0)netQty=0
   ledgerSucceeded=true
  }catch{
   ledgerSucceeded=false
  }
 }
 if(!ledgerSucceeded){
  if(totalBuyQty>0)avgCostFen=Math.round((buyAmountFen+totalFeeFen)/totalBuyQty)
  if(totalBuyQty>0&&totalSellQty>=totalBuyQty)realizedPnlFen=sellAmountFen-buyAmountFen-totalFeeFen
 }

 const remainingGroupQty=Math.max(0,totalBuyQty-totalSellQty)
 const status:LedgerBreakdown['status']=remainingGroupQty===0?(totalSellQty>0?'CLOSED':'UNAVAILABLE'):'HOLDING'
 if(status==='CLOSED'){
  return {
   totalBuyQty,totalSellQty,netQty:0,totalFeeFen,buyAmountFen,sellAmountFen,avgCostFen,
   realizedPnlFen,floatingPnlFen:0,totalPnlFen:realizedPnlFen,
   latestPriceFen,latestPriceDate,latestPriceSource,usesPriorLedgerCost,status,
  }
 }
 if(status==='HOLDING'&&latestPriceFen!=null){
  const costBasis=ledgerSucceeded&&avgCostFen!=null
   ?avgCostFen*remainingGroupQty
   :(buyAmountFen+totalFeeFen)-(totalSellQty>0&&totalBuyQty>0?Math.round((buyAmountFen+totalFeeFen)*totalSellQty/totalBuyQty):0)
  const floatingPnlFen=remainingGroupQty*latestPriceFen-costBasis
  return {
   totalBuyQty,totalSellQty,netQty:remainingGroupQty,totalFeeFen,buyAmountFen,sellAmountFen,avgCostFen,
   realizedPnlFen,floatingPnlFen,totalPnlFen:realizedPnlFen+floatingPnlFen,
   latestPriceFen,latestPriceDate,latestPriceSource,usesPriorLedgerCost,status,
  }
 }
 return {
  totalBuyQty,totalSellQty,netQty:remainingGroupQty,totalFeeFen,buyAmountFen,sellAmountFen,avgCostFen,
  realizedPnlFen,floatingPnlFen:null,totalPnlFen:null,
  latestPriceFen,latestPriceDate,latestPriceSource,usesPriorLedgerCost,status:'UNAVAILABLE',
 }
}

/** 计算用户在五日预测窗口上的实际持有区间。 */
export function tradeHoldingWindow(trades:Trade[],points:VerificationPointLike[]):HoldingWindow{
 const active=[...trades].filter(t=>!t.voided).sort((a,b)=>a.date.localeCompare(b.date)||(a.seq??0)-(b.seq??0))
 if(!active.length)return {startDate:null,endDate:null,isHolding:false,heldDays:null,tradeDates:[]}
 let held=0
 for(const t of active)held+=t.qty
 const startDate=active.find(t=>t.qty>0)?.date??active[0]!.date
 const lastSell=active.filter(t=>t.qty<0).at(-1)?.date??null
 const lastVerified=points.filter(p=>p.state==='VERIFIED'&&p.targetDate).map(p=>p.targetDate!).sort().at(-1)??null
 const endDate=held<=0?lastSell:(lastVerified&&lastVerified>=startDate?lastVerified:active.at(-1)!.date)
 let heldDays:number|null=null
 if(startDate&&endDate){
  const diff=Math.round((Date.parse(endDate)-Date.parse(startDate))/(24*3600*1000))
  if(Number.isFinite(diff)&&diff>=0)heldDays=diff+1
 }
 return {
  startDate,
  endDate,
  isHolding:held>0,
  heldDays,
  tradeDates:[...new Set(active.map(t=>t.date))],
 }
}

export function effectiveLinkKind(group:LinkedTradeGroup,firstTargetDate:string|null|undefined):PredictionLinkKind|'UNKNOWN'{
 if(group.linkKind)return group.linkKind
 const f=timingFlags(group.recordedAt,group.trades.map(t=>t.date),firstTargetDate)
 if(f.afterDue)return 'POST_HOC'
 if(f.backfilledTrade)return 'UNCERTAIN'
 if(f.recordedDate)return 'BASIS'
 return 'UNKNOWN'
}

export function matchesVerificationFilter(counts:VerificationCounts,filter:ReviewFilterState['verification']):boolean{
 if(filter==='all')return true
 if(filter==='complete')return counts.verified>=5
 if(filter==='partial')return counts.verified>0&&counts.verified<5
 if(filter==='waiting')return counts.verified===0&&counts.failed===0&&counts.suspended===0
 if(filter==='issue')return counts.failed>0||counts.suspended>0
 return true
}

export function matchesStockQuery(stockId:string,stockName:string|undefined,query:string):boolean{
 const q=query.trim().toLowerCase()
 if(!q)return true
 return stockId.toLowerCase().includes(q)||(stockName?stockName.toLowerCase().includes(q):false)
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
