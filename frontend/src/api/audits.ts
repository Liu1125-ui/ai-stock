import {request,ApiError} from './auth'

/** Administrator operation-audit read API. Only server-whitelisted fields are kept. */
export type AuditSource='USER'|'MODEL'
export interface UserAuditItem{
  auditId:string
  operatorId:string|null
  targetId:string
  action:string
  result:string
  traceId:string
  occurredAt:string
  source:'USER'
}
export interface ModelAuditItem{
  eventId:string
  operationId:string|null
  /** Derived server trace (= operationId); null for service REGISTER events. */
  traceId:string|null
  modelId:string
  actorId:string|null
  actionCode:string
  occurredAt:string
  source:'MODEL'
}
export interface AuditQuery{traceId?:string;targetId?:string;limit?:number}
function invalid():never{throw new ApiError('INVALID_RESPONSE','操作审计响应异常，请稍后重试',502)}
function text(value:unknown):string{if(typeof value!=='string')invalid();return value}
function nonEmpty(value:unknown):string{if(typeof value!=='string'||value.length===0)invalid();return value}
function nullableText(value:unknown):string|null{if(value===null||value===undefined)return null;if(typeof value!=='string')invalid();return value}
function time(value:unknown):string{const value0=text(value);if(!Number.isFinite(Date.parse(value0)))invalid();return value0}
function query(traceId?:string,limit=20,targetId?:string){
  const params=new URLSearchParams()
  const trace=(traceId??'').trim()
  const target=(targetId??'').trim()
  if(trace.length>0)params.set('traceId',trace)
  if(target.length>0)params.set('targetId',target)
  params.set('limit',String(limit))
  return params.toString()
}
function userItem(value:unknown):UserAuditItem{
  if(!value||typeof value!=='object'||Array.isArray(value))invalid()
  const raw=value as Record<string,unknown>
  if(raw.source!=='USER')invalid()
  return {
    auditId:nonEmpty(raw.auditId),
    operatorId:nullableText(raw.operatorId),
    targetId:nonEmpty(raw.targetId),
    action:nonEmpty(raw.action),
    result:nonEmpty(raw.result),
    traceId:nonEmpty(raw.traceId),
    occurredAt:time(raw.occurredAt),
    source:'USER',
  }
}
function modelItem(value:unknown):ModelAuditItem{
  if(!value||typeof value!=='object'||Array.isArray(value))invalid()
  const raw=value as Record<string,unknown>
  if(raw.source!=='MODEL')invalid()
  const operationId=nullableText(raw.operationId)
  const derived=nullableText(raw.traceId)
  return {
    eventId:nonEmpty(raw.eventId),
    operationId,
    traceId:derived??operationId,
    modelId:nonEmpty(raw.modelId),
    actorId:nullableText(raw.actorId),
    actionCode:nonEmpty(raw.actionCode),
    occurredAt:time(raw.occurredAt),
    source:'MODEL',
  }
}
function list(value:unknown):unknown[]{if(!Array.isArray(value))invalid();return value}
/** Reads the user-service audit page. Extra server fields (e.g. reason/email) are never forwarded. */
export async function listUserAudits(traceId?:string,limit=20,targetId?:string):Promise<UserAuditItem[]>{
  const data=await request<unknown>('/admin/audits?'+query(traceId,limit,targetId))
  return list(data).map(userItem)
}
/** Reads the prediction-service model audit page; traceId is mapped to operationId on the server. */
export async function listModelAudits(traceId?:string,limit=20):Promise<ModelAuditItem[]>{
  const data=await request<unknown>('/admin/model-audits?'+query(traceId,limit))
  return list(data).map(modelItem)
}
