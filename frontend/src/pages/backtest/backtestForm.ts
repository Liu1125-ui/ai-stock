import type {BacktestStrategy,StrategyFees,StrategyInput,StrategyKind,StrategyParameters} from '../../api/backtest'
import {parseYuanToCents} from '../../components/simulationReview'

/** F 批策略表单：金额以整数分、费率以整数 ppm 提交；换算全部用整数与 BigInt，不做浮点金额运算。 */

export interface StrategyForm{
  name:string
  kind:StrategyKind
  instrumentId:string
  startDate:string
  endDate:string
  initialCapitalYuan:string
  commissionWan:string
  minCommissionYuan:string
  stampQian:string
  transferWan:string
  slippageWan:string
  shortWindow:string
  longWindow:string
  stopLossPct?:string
  takeProfitPct?:string
  trailingStopPct?:string
  positionRatioPct?:string
  sourceStrategyId?:string
}

export const EMPTY_FORM:StrategyForm={
  name:'',kind:'BUY_HOLD',instrumentId:'',startDate:'',endDate:'',
  initialCapitalYuan:'',commissionWan:'2.5',minCommissionYuan:'5',stampQian:'0.5',transferWan:'0.1',slippageWan:'2',
  shortWindow:'',longWindow:'',
}

export const MIN_CAPITAL_FEN=100_000
export const MAX_CAPITAL_FEN=10_000_000_000
export const MAX_FEE_PPM=10_000
export const MAX_MIN_COMMISSION_FEN=100_000

/** 整数分格式化为「元.角分」文本，只做整数除法与补零。 */
export function formatFenToYuan(fen:number):string{
  if(!Number.isSafeInteger(fen))return '—'
  const negative=fen<0
  const value=BigInt(Math.abs(fen))
  const text=(value/100n).toString()+'.'+(value%100n).toString().padStart(2,'0')
  return negative?'-'+text:text
}

/**
 * 费率文本换算为 ppm（百万分之一）。万分之一最多两位小数，千分之一最多三位小数，
 * 保证结果恒为整数；超过 1% 或格式不符返回 null。
 */
export function parseRateToPpm(value:string,unit:'wan'|'qian'):number|null{
  const text=value.trim()
  const digits=unit==='wan'?2:3
  if(!new RegExp(`^\\d{1,4}(\\.\\d{1,${digits}})?$`).test(text))return null
  const [whole,frac='']=text.split('.')
  const scale=unit==='wan'?100n:1000n
  const ppm=BigInt(whole)*scale+BigInt(frac.padEnd(digits,'0'))
  if(ppm>BigInt(MAX_FEE_PPM))return null
  return Number(ppm)
}

/** ppm 换算回费率文本，用于回显已保存策略。 */
export function formatPpmToRate(ppm:number,unit:'wan'|'qian'):string{
  if(!Number.isSafeInteger(ppm)||ppm<0)return ''
  const scale=unit==='wan'?100n:1000n
  const value=BigInt(ppm)
  const whole=value/scale
  const rest=value%scale
  if(rest===0n)return whole.toString()
  return whole.toString()+'.'+rest.toString().padStart(unit==='wan'?2:3,'0').replace(/0+$/,'')
}

export interface FormError{field:keyof StrategyForm|'form';message:string}

function fail(field:FormError['field'],message:string):FormError{return {field,message}}

function parseWindow(value:string):number|null{
  const text=value.trim()
  if(!/^\d{1,3}$/.test(text))return null
  const parsed=Number(text)
  return Number.isSafeInteger(parsed)?parsed:null
}

/** 与后端一致的三年上限：2 月 29 日等溢出时回退到当月最后一天。 */
function addYears(date:string,years:number):string|null{
  const [y,m,d]=date.split('-').map(Number)
  if(!y||!m||!d)return null
  const target=new Date(Date.UTC(y+years,m-1,d))
  if(Number.isNaN(target.getTime()))return null
  if(target.getUTCMonth()!==m-1)return new Date(Date.UTC(y+years,m,0)).toISOString().slice(0,10)
  return target.toISOString().slice(0,10)
}

const RATE_FIELDS:[keyof StrategyForm,'wan'|'qian',string,string][]=[
  ['commissionWan','wan','万分之几','佣金'],
  ['stampQian','qian','千分之几','印花税'],
  ['transferWan','wan','万分之几','过户费'],
  ['slippageWan','wan','万分之几','滑点'],
]

/** 客户端预校验，与后端口径一致：只做提示，最终以后端 422 为准。 */
export function validateStrategyForm(form:StrategyForm):FormError[]{
  const errors:FormError[]=[]
  const name=form.name.trim()
  if(!name||name.length>40)errors.push(fail('name','策略名称须为 1 至 40 个字符。'))
  if(form.kind!=='BUY_HOLD'&&form.kind!=='DUAL_MA'&&form.kind!=='MACD_CROSS'&&form.kind!=='RSI_REVERSION'&&form.kind!=='BOLL_BREAK'&&form.kind!=='CUSTOM_STRATEGY')
    errors.push(fail('kind','策略类型不支持。'))
  if(form.kind==='CUSTOM_STRATEGY'&&!(form.sourceStrategyId??'').trim())
    errors.push(fail('sourceStrategyId','请选择要回放的「我的投资策略」。'))
  if(!/^(SH|SZ)[0-9]{6}$/.test(form.instrumentId.trim().toUpperCase()))errors.push(fail('instrumentId','标的须为沪深股票代码（如 SH600030）。'))
  const start=form.startDate.trim(),end=form.endDate.trim()
  const startOk=/^\d{4}-\d{2}-\d{2}$/.test(start),endOk=/^\d{4}-\d{2}-\d{2}$/.test(end)
  if(!startOk)errors.push(fail('startDate','请选择开始日期。'))
  if(!endOk)errors.push(fail('endDate','请选择结束日期。'))
  if(startOk&&endOk){
    if(start<'2010-01-01')errors.push(fail('startDate','回测开始日期不得早于 2010-01-01。'))
    if(end<start)errors.push(fail('endDate','回测结束日期不得早于开始日期。'))
    const limit=addYears(start,3)
    if(limit&&end>limit)errors.push(fail('endDate','回测区间不得超过 3 年。'))
  }
  const capital=parseYuanToCents(form.initialCapitalYuan)
  if(capital===null)errors.push(fail('initialCapitalYuan','初始资金须为金额，最多两位小数。'))
  else if(capital<MIN_CAPITAL_FEN||capital>MAX_CAPITAL_FEN)errors.push(fail('initialCapitalYuan','初始资金须在 1,000 元至 100,000,000 元之间。'))
  for(const [field,unit,unitLabel,label] of RATE_FIELDS){
    if(parseRateToPpm(form[field]??'',unit)===null)errors.push(fail(field,`${label}费率须为非负数（${unitLabel}），且不超过 1%。`))
  }
  const minimum=parseYuanToCents(form.minCommissionYuan)
  if(minimum===null||minimum>MAX_MIN_COMMISSION_FEN)errors.push(fail('minCommissionYuan','最低佣金须为不超过 1,000 元的金额。'))
  if(form.kind==='DUAL_MA'){
    const short=parseWindow(form.shortWindow),long=parseWindow(form.longWindow)
    if(short===null||short<2||short>120)errors.push(fail('shortWindow','短期均线窗口须为 2 至 120 的整数。'))
    if(long===null||long<3||long>250)errors.push(fail('longWindow','长期均线窗口须为 3 至 250 的整数。'))
    if(short!==null&&long!==null&&short>=long)errors.push(fail('shortWindow','短期均线窗口须小于长期均线窗口。'))
  }
  const checkPct=(field:keyof StrategyForm,label:string,minInclusive:number,maxInclusive:number,allowZero:boolean)=>{
    const raw=(form[field]??'').trim()
    if(!raw)return
    const ppm=parsePercentToPpm(raw)
    if(ppm===null)errors.push(fail(field,`${label}须为有效百分比，最多四位小数。`))
    else if((allowZero?ppm<minInclusive:ppm<=minInclusive)||ppm>maxInclusive){
      errors.push(fail(field,`${label}须在 ${ppmToPercent(minInclusive)}% 至 ${ppmToPercent(maxInclusive)}% 之间。`))
    }
  }
  checkPct('stopLossPct','固定止损',0,900_000,false)
  checkPct('takeProfitPct','固定止盈',0,5_000_000,false)
  checkPct('trailingStopPct','移动止损',0,900_000,false)
  checkPct('positionRatioPct','目标仓位比例',100_000,1_000_000,true)
  return errors
}

function parsePercentToPpm(raw:string):number|null{
  const text=raw.trim()
  if(!/^\d+(\.\d{1,4})?$/.test(text))return null
  const [whole,frac='']=text.split('.')
  const ppm=Number(whole)*10_000+Number(frac.padEnd(4,'0'))
  return Number.isSafeInteger(ppm)?ppm:null
}

function ppmToPercent(ppm:number):string{
  const whole=Math.trunc(ppm/10_000)
  const frac=String(Math.abs(ppm%10_000)).padStart(4,'0').replace(/0+$/,'')
  return frac?`${whole}.${frac}`:String(whole)
}

/** 把表单转换为提交体；仅在 validateStrategyForm 无错误时调用。 */
export function toStrategyInput(form:StrategyForm,strategyId:string):StrategyInput{
  const fees:StrategyFees={
    commissionPpm:parseRateToPpm(form.commissionWan,'wan')??0,
    minCommissionFen:parseYuanToCents(form.minCommissionYuan)??0,
    stampPpm:parseRateToPpm(form.stampQian,'qian')??0,
    transferPpm:parseRateToPpm(form.transferWan,'wan')??0,
    slippagePpm:parseRateToPpm(form.slippageWan,'wan')??0,
  }
  const pctToPpm=(raw?:string):number|null=>{
    const text=(raw??'').trim()
    if(!text)return null
    const parsed=parsePercentToPpm(text)
    return parsed!==null&&parsed>0?parsed:null
  }
  const baseParams:StrategyParameters=form.kind==='DUAL_MA'
    ?{shortWindow:parseWindow(form.shortWindow),longWindow:parseWindow(form.longWindow)}
    :form.kind==='MACD_CROSS'
      ?{shortWindow:null,longWindow:null,fastWindow:12,slowWindow:26,signalWindow:9}
      :form.kind==='RSI_REVERSION'
        ?{shortWindow:null,longWindow:null,rsiPeriod:14,oversold:30,overbought:70}
        :form.kind==='BOLL_BREAK'
          ?{shortWindow:null,longWindow:null,bollPeriod:20,bollK:2}
          :form.kind==='CUSTOM_STRATEGY'
            ?{shortWindow:null,longWindow:null,sourceStrategyId:(form.sourceStrategyId??'').trim()||null}
            :{shortWindow:null,longWindow:null}
  const stopLossPpm=pctToPpm(form.stopLossPct)
  const takeProfitPpm=pctToPpm(form.takeProfitPct)
  const trailingStopPpm=pctToPpm(form.trailingStopPct)
  const positionRatioPpm=pctToPpm(form.positionRatioPct)
  const parameters:StrategyParameters={
    ...baseParams,
    ...(stopLossPpm!==null?{stopLossPpm}:{}),
    ...(takeProfitPpm!==null?{takeProfitPpm}:{}),
    ...(trailingStopPpm!==null?{trailingStopPpm}:{}),
    ...(positionRatioPpm!==null?{positionRatioPpm}:{}),
  }
  return {
    strategyId,
    name:form.name.trim(),
    kind:form.kind,
    instrumentId:form.instrumentId.trim().toUpperCase(),
    startDate:form.startDate.trim(),
    endDate:form.endDate.trim(),
    initialCapitalFen:parseYuanToCents(form.initialCapitalYuan)??0,
    fees,
    parameters,
  }
}

/** 把已保存策略回填为表单，用于查看与复用配置。 */
export function toStrategyForm(strategy:BacktestStrategy):StrategyForm{
  return {
    name:strategy.name,
    kind:strategy.kind,
    instrumentId:strategy.instrumentId,
    startDate:strategy.startDate,
    endDate:strategy.endDate,
    initialCapitalYuan:formatFenToYuan(strategy.initialCapitalFen),
    commissionWan:formatPpmToRate(strategy.fees.commissionPpm,'wan'),
    minCommissionYuan:formatFenToYuan(strategy.fees.minCommissionFen),
    stampQian:formatPpmToRate(strategy.fees.stampPpm,'qian'),
    transferWan:formatPpmToRate(strategy.fees.transferPpm,'wan'),
    slippageWan:formatPpmToRate(strategy.fees.slippagePpm,'wan'),
    shortWindow:strategy.parameters.shortWindow===null?'':String(strategy.parameters.shortWindow),
    longWindow:strategy.parameters.longWindow===null?'':String(strategy.parameters.longWindow),
    stopLossPct:strategy.parameters.stopLossPpm==null?'':ppmToPercent(strategy.parameters.stopLossPpm),
    takeProfitPct:strategy.parameters.takeProfitPpm==null?'':ppmToPercent(strategy.parameters.takeProfitPpm),
    trailingStopPct:strategy.parameters.trailingStopPpm==null?'':ppmToPercent(strategy.parameters.trailingStopPpm),
    positionRatioPct:strategy.parameters.positionRatioPpm==null?'':ppmToPercent(strategy.parameters.positionRatioPpm),
    sourceStrategyId:strategy.parameters.sourceStrategyId??'',
  }
}

export const KIND_LABEL:Record<StrategyKind,string>={BUY_HOLD:'买入持有',DUAL_MA:'双均线',MACD_CROSS:'MACD 趋势交叉',RSI_REVERSION:'RSI 超卖超买',BOLL_BREAK:'布林带反转',CUSTOM_STRATEGY:'自定义策略回放'}

/** 胜率在无平仓时为空，展示为「暂无数据」而不是 0。 */
export function winRateLabel(winRatePercent:string|null):string{
  return winRatePercent===null||winRatePercent===''?'暂无数据':winRatePercent+'%'
}

/** 金额（分）展示为「元」文本；空值显示「—」。 */
export function money(fen:number|null|undefined):string{
  return fen===null||fen===undefined?'—':formatFenToYuan(fen)
}
