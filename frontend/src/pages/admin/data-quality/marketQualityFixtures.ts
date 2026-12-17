import type {QualityQuery,QualityReport,QualityReason,QualityMissing,FailedTaskQuery} from '../../../api/marketQuality'

export const queriedAt='2026-10-22T04:00:00Z'
export const definitionVersion='admin-market-quality-v1'
export function query(overrides:Partial<QualityQuery>={}):QualityQuery{return {market:'SH',date:'2026-10-22',...overrides}}
export function failedTasks(date='2026-10-22'):FailedTaskQuery {
  const text=`type=MARKET_REFRESH&state=FAILED&createdFrom=${date}&createdTo=${date}`
  return {type:'MARKET_REFRESH',state:'FAILED',createdFrom:date,createdTo:date,path:'/admin/tasks',query:text,link:'/admin/tasks?'+text}
}
function baseReport(date='2026-10-22'):QualityReport {
  const reasons:QualityReason[]=[
    {code:'NO_AVAILABLE_VERSION',count:1,samples:['SH600036']},
    {code:'NO_BAR',count:2,samples:['SH601318','SHI000300']},
    {code:'SUSPENDED',count:1,samples:['SH600276']},
  ]
  const missing:QualityMissing[]=[
    {instrumentId:'SH600036',reason:'NO_AVAILABLE_VERSION'},
    {instrumentId:'SH600276',reason:'SUSPENDED'},
    {instrumentId:'SH601318',reason:'NO_BAR'},
    {instrumentId:'SHI000300',reason:'NO_BAR'},
  ]
  const bySecurityType=[
    {securityType:'STOCK' as const,expectedCount:5,coveredCount:2,missingCount:3,coveragePercent:40},
    {securityType:'INDEX' as const,expectedCount:1,coveredCount:0,missingCount:1,coveragePercent:0},
  ]
  return {queriedAt,definitionVersion,market:'SH',date,expectedCount:6,coveredCount:2,missingCount:4,coveragePercent:33.33,reasons,missing,bySecurityType,detailLimit:500,detailTruncated:false,failedTasks:failedTasks(date)}
}
export function report(overrides:Partial<QualityReport>={}):QualityReport {
  const merged={...baseReport(),...overrides}
  return {...merged,failedTasks:overrides.failedTasks??failedTasks(merged.date)}
}
export function emptyReport(market='SH',date='2026-10-22'):QualityReport {
  return {queriedAt,definitionVersion,market:market as QualityReport['market'],date,expectedCount:0,coveredCount:0,missingCount:0,coveragePercent:null,reasons:[],missing:[],bySecurityType:[],detailLimit:500,detailTruncated:false,failedTasks:failedTasks(date)}
}
export function fullReport(market='HK',date='2026-10-22'):QualityReport {
  return {queriedAt,definitionVersion,market:market as QualityReport['market'],date,expectedCount:1,coveredCount:1,missingCount:0,coveragePercent:100,reasons:[],missing:[],bySecurityType:[{securityType:'HK_STOCK',expectedCount:1,coveredCount:1,missingCount:0,coveragePercent:100}],detailLimit:500,detailTruncated:false,failedTasks:failedTasks(date)}
}
export function truncatedReport(date='2026-10-22'):QualityReport {
  const missing:QualityMissing[]=[]
  for(let i=0;i<500;i++)missing.push({instrumentId:`SH6${String(i).padStart(5,'0')}`,reason:'NO_BAR'})
  const samples=missing.slice(0,10).map(item=>item.instrumentId)
  return {queriedAt,definitionVersion,market:'SH',date,expectedCount:501,coveredCount:0,missingCount:501,coveragePercent:0,reasons:[{code:'NO_AVAILABLE_VERSION',count:1,samples:[]},{code:'NO_BAR',count:500,samples}],missing,bySecurityType:[{securityType:'STOCK',expectedCount:501,coveredCount:0,missingCount:501,coveragePercent:0}],detailLimit:500,detailTruncated:true,failedTasks:failedTasks(date)}
}
