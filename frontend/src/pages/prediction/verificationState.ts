export function verificationState(state:string,date:string,cutoff?:string|null,historical=false){
 if(state==='WAITING'){
  if(!date||!cutoff)return '状态待确认'
  if(date<=cutoff)return '已到期，等待实际行情核验'
  return historical?'当时尚未到期':'尚未到期'
 }
 const labels:Record<string,string>={PENDING:'已到期，等待实际行情核验',VERIFIED:'已核验',MISSING:'已检查，行情缺失',SUSPENDED:'停牌',CALENDAR_CHANGED:'交易日历已变更',FAILED:'核验失败'}
 return Object.hasOwn(labels,state)?labels[state]:'状态待确认'
}
