import type {UserAuditItem,ModelAuditItem} from '../../../api/audits'

export type AuditSource='USER'|'MODEL'
export interface AuditRow{
  key:string
  recordId:string
  source:AuditSource
  sourceLabel:string
  action:string
  actionLabel:string|null
  actorId:string|null
  targetId:string
  resultLabel:string
  traceId:string|null
  occurredAt:string
}
const userActions:Record<string,string>={
  ADMIN_BOOTSTRAP:'管理员初始化',
  ACCOUNT_STATUS:'账号状态修改',
  EXPERIMENT_GRANT:'实验权限修改',
  SIMULATION_LEDGER_RESET:'模拟账本归档重置',
  ANNOUNCEMENT_CREATE:'公告创建',
  ANNOUNCEMENT_UPDATE:'公告编辑',
  ANNOUNCEMENT_PUBLISH:'公告发布',
  ANNOUNCEMENT_OFFLINE:'公告下线',
}
const modelActions:Record<string,string>={
  REGISTER:'模型登记',
  PUBLISH:'发布',
  REJECT:'未采用',
  OFFLINE:'下线',
  RECOMMEND:'设为推荐',
  ROLLBACK:'回滚到此版本',
}
export function auditSourceLabel(source:AuditSource){return source==='USER'?'用户审计':'模型审计'}
export function auditActionLabel(source:AuditSource,action:string){return (source==='USER'?userActions:modelActions)[action]??null}
export function auditResultLabel(source:AuditSource,result?:string){
  if(source==='MODEL')return '已记录'
  return result?(result==='SUCCESS'?'成功':result):'—'
}
function userRow(item:UserAuditItem):AuditRow{
  return {
    key:'user:'+item.auditId,
    recordId:item.auditId,
    source:'USER',
    sourceLabel:auditSourceLabel('USER'),
    action:item.action,
    actionLabel:auditActionLabel('USER',item.action),
    actorId:item.operatorId,
    targetId:item.targetId,
    resultLabel:auditResultLabel('USER',item.result),
    traceId:item.traceId,
    occurredAt:item.occurredAt,
  }
}
function modelRow(item:ModelAuditItem):AuditRow{
  return {
    key:'model:'+item.eventId,
    recordId:item.eventId,
    source:'MODEL',
    sourceLabel:auditSourceLabel('MODEL'),
    action:item.actionCode,
    actionLabel:auditActionLabel('MODEL',item.actionCode),
    actorId:item.actorId,
    targetId:item.modelId,
    resultLabel:auditResultLabel('MODEL'),
    traceId:item.traceId??item.operationId??null,
    occurredAt:item.occurredAt,
  }
}
/** Newest first; equal timestamps keep user audits before model audits in a stable order. */
export function mergeAudits(user:UserAuditItem[],model:ModelAuditItem[]):AuditRow[]{
  return [...user.map(userRow),...model.map(modelRow)].sort((left,right)=>{
    const byTime=Date.parse(right.occurredAt)-Date.parse(left.occurredAt)
    if(byTime!==0)return byTime
    if(left.source!==right.source)return left.source==='USER'?-1:1
    return left.key.localeCompare(right.key)
  })
}
export function formatAuditTime(value:string|null|undefined){
  if(!value)return '—'
  const date=new Date(value)
  if(!Number.isFinite(date.getTime()))return '时间不可用'
  return new Intl.DateTimeFormat('zh-CN',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',second:'2-digit',hourCycle:'h23'}).format(date)
}
