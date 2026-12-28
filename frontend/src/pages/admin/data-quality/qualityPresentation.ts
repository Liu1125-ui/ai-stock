import {QUALITY_MARKETS,QUALITY_REASONS} from '../../../api/marketQuality'
import type {QualityMarket,QualityQuery,QualityReasonCode,QualityReport,QualitySecurityType} from '../../../api/marketQuality'

export const MARKET_OPTIONS:ReadonlyArray<{value:QualityMarket;label:string}>=[
  {value:'SH',label:'沪市 SH'},
  {value:'SZ',label:'深市 SZ'},
  {value:'HK',label:'港股 HK'},
]
export const REASON_ORDER=QUALITY_REASONS
const MARKET_LABELS:Record<QualityMarket,string>={SH:'沪市 SH',SZ:'深市 SZ',HK:'港股 HK'}
const REASON_LABELS:Record<QualityReasonCode,string>={
  NO_AVAILABLE_VERSION:'无可用版本',
  NO_BAR:'当日无行情',
  SUSPENDED:'当日停牌',
  INVALID_BAR:'当日行情无效',
}
const REASON_NOTES:Record<QualityReasonCode,string>={
  NO_AVAILABLE_VERSION:'该证券没有状态为 AVAILABLE 的行情版本，无法核对当日数据。',
  NO_BAR:'最新可用版本存在，但该版本没有当日日线记录。',
  SUSPENDED:'当日日线的交易状态为停牌（trade_status=0）；停牌不计入覆盖。',
  INVALID_BAR:'当日日线交易状态为正常（trade_status=1），但 OHLC 非正或不满足 high≥max(open,close,low)、low≤min(open,close,high)，或交易状态异常。',
}
export function marketLabel(value:string):string{return MARKET_LABELS[value as QualityMarket]??value}
const SECURITY_TYPE_LABELS:Record<QualitySecurityType,string>={STOCK:'股票',ETF:'ETF',INDEX:'指数',HK_STOCK:'港股',DEMO:'演示',OTHER:'其他',UNKNOWN:'未知'}
export function securityTypeLabel(value:string):string{return SECURITY_TYPE_LABELS[value as QualitySecurityType]??value}
export function reasonLabel(value:string):string{return REASON_LABELS[value as QualityReasonCode]??'未识别原因'}
export function reasonNote(value:string):string{return REASON_NOTES[value as QualityReasonCode]??'未知原因，请以服务端计数为准。'}
/** 上海自然日 YYYY-MM-DD（与任务/统计页一致，按 Asia/Shanghai 解释）。 */
export function shanghaiToday(now=new Date()):string {
  const parts=new Intl.DateTimeFormat('en-CA',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit'}).formatToParts(now)
  const part=(type:string)=>parts.find(p=>p.type===type)?.value??''
  return part('year')+'-'+part('month')+'-'+part('day')
}
function shanghaiHourMinute(now=new Date()):number {
  const parts=new Intl.DateTimeFormat('en-GB',{timeZone:'Asia/Shanghai',hour:'2-digit',minute:'2-digit',hourCycle:'h23'}).formatToParts(now)
  const h=Number(parts.find(p=>p.type==='hour')?.value??'0')
  const m=Number(parts.find(p=>p.type==='minute')?.value??'0')
  return h*60+m
}
export function defaultQualityQuery(now=new Date()):QualityQuery{
  const date=new Date(shanghaiToday(now)+'T00:00:00Z')
  const day=date.getUTCDay()
  // 工作日 20:30 前（盘前/盘中/晚间批采尚未完成）默认查询上一交易日，避免误报 0.00%。
  if(day===0||day===6)date.setUTCDate(date.getUTCDate()-(day===0?2:1))
  else if(shanghaiHourMinute(now)<20*60+30)date.setUTCDate(date.getUTCDate()-(day===1?3:1))
  return {market:'SH',date:date.toISOString().slice(0,10)}
}
/** 前端查询前校验：市场枚举、合法日期、不晚于上海今天；返回空串表示通过。 */
export function validateQualityQuery(query:{market:string;date:string},now=new Date()):string {
  if(!query||!(QUALITY_MARKETS as readonly string[]).includes(query.market))return '请选择市场（沪市 SH、深市 SZ 或港股 HK）'
  const date=query.date
  if(typeof date!=='string'||!/^\d{4}-\d{2}-\d{2}$/.test(date))return '请选择有效日期（YYYY-MM-DD）'
  const parsed=new Date(date+'T00:00:00Z')
  if(!Number.isFinite(parsed.getTime())||parsed.toISOString().slice(0,10)!==date)return '请选择有效日期（YYYY-MM-DD）'
  if(date<'1000-01-01')return '查询日期无效，请选择 1000 年之后的日期'
  const today=shanghaiToday(now)
  if(date>today)return '查询日期不能晚于上海今天（'+today+'）'
  return ''
}
/** 空市场 coveragePercent=null → “无法计算”，绝不显示 100%。 */
export function formatCoverage(report:Pick<QualityReport,'coveragePercent'>):string {
  return report.coveragePercent===null?'无法计算':report.coveragePercent.toFixed(2)+'%'
}
export function coverageWidth(report:Pick<QualityReport,'coveragePercent'>):string {
  return (report.coveragePercent===null?0:Math.max(0,Math.min(100,report.coveragePercent)))+'%'
}
export function formatQueriedAt(value:string|null):string {
  if(!value)return '—'
  const date=new Date(value)
  if(!Number.isFinite(date.getTime()))return '时间不可用'
  return new Intl.DateTimeFormat('zh-CN',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',second:'2-digit',hourCycle:'h23'}).format(date)
}
